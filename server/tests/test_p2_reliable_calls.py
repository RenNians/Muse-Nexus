"""P2 可靠来电引擎自动化测试：离线补呼队列、闹钟防赖床重呼、通话记录与字幕落盘及 MCP 查询。"""

from __future__ import annotations

import json
from pathlib import Path
import time

from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app
from app.signaling.history import CallHistoryStore


def _env(event_type: str, payload: dict) -> dict:
    return {
        "v": "1.0",
        "id": f"m_{event_type}_{int(time.time() * 1000)}",
        "ts": int(time.time() * 1000),
        "type": event_type,
        "payload": payload,
    }


def _mcp_call(client: TestClient, token: str, method: str, params: dict | None = None, req_id: int = 1) -> dict:
    body = {"jsonrpc": "2.0", "id": req_id, "method": method}
    if params is not None:
        body["params"] = params
    resp = client.post(
        "/mcp",
        headers={"Authorization": f"Bearer {token}"},
        json=body,
    )
    assert resp.status_code == 200
    return resp.json()


def test_offline_call_queue_flushes_on_device_reconnect(tmp_path: Path) -> None:
    """验证设备离线时调用 MCP ring_user_phone 自动入队，设备重连鉴权后立刻补拨。"""
    settings = Settings(
        device_tokens="p2-device-token",
        mcp_bearer_token="p2-mcp-token",
        voice_adapter="mock_p0",
        call_history_path=str(tmp_path / "history.json"),
        offline_queue_ttl_sec=120,
    )
    app = create_app(settings=settings)
    client = TestClient(app)

    # 1) 手机未在线时，Muse 通过 /mcp 拨号应自动进入离线待呼队列
    res = _mcp_call(
        client,
        "p2-mcp-token",
        "tools/call",
        {
            "name": "ring_user_phone",
            "arguments": {
                "caller_name": "念念",
                "greeting_text": "刚才你进电梯没信号，现在出来啦记得看消息哦。",
                "mode": "normal",
            },
        },
    )
    payload = json.loads(res["result"]["content"][0]["text"])
    assert res["result"]["isError"] is False
    assert payload["status"] == "queued_offline"
    assert payload["device_id"] == "*"

    # 2) 手机重连 WebSocket 完成握手后，紧接着自动收到 call.invite 补拨
    with client.websocket_connect("/ws/v1/device") as ws:
        ws.send_json(_env("auth.hello", {"device_id": "ace3", "token": "p2-device-token"}))
        auth_ok = ws.receive_json()
        assert auth_ok["type"] == "auth.ok"

        invite = ws.receive_json()
        assert invite["type"] == "call.invite"
        assert invite["payload"]["caller_name"] == "念念"
        assert "电梯" in invite["payload"]["greeting_text"]

        ws.send_json(_env("call.end", {"call_id": invite["payload"]["call_id"]}))


def test_alarm_wakeup_retries_after_reject_and_stops_when_answered(tmp_path: Path) -> None:
    """验证 alarm_wakeup 模式被拒接后自动重呼，用户接听并正常挂断后不再重呼。"""
    settings = Settings(
        device_tokens="p2-alarm-token",
        mcp_bearer_token="p2-mcp-token",
        voice_adapter="mock_p0",
        call_history_path=str(tmp_path / "alarm_history.json"),
        alarm_max_retries=2,
        alarm_retry_delay_sec=0.05,
    )
    app = create_app(settings=settings)
    client = TestClient(app)

    with client.websocket_connect("/ws/v1/device") as ws:
        ws.send_json(_env("auth.hello", {"device_id": "ace3", "token": "p2-alarm-token"}))
        assert ws.receive_json()["type"] == "auth.ok"

        # 触发闹钟模式来电
        res = _mcp_call(
            client,
            "p2-mcp-token",
            "tools/call",
            {
                "name": "ring_user_phone",
                "arguments": {
                    "device_id": "ace3",
                    "caller_name": "念念闹钟",
                    "greeting_text": "起床啦，八点早课要迟到了！",
                    "mode": "alarm_wakeup",
                },
            },
        )
        first_call = json.loads(res["result"]["content"][0]["text"])
        assert first_call["status"] == "ringing"

        invite1 = ws.receive_json()
        assert invite1["type"] == "call.invite"
        assert invite1["payload"]["mode"] == "alarm_wakeup"

        # 赖床直接拒接第 1 通
        ws.send_json(_env("call.reject", {"call_id": invite1["payload"]["call_id"], "reason": "user_rejected"}))

        # 短暂等待后，服务端应自动发起第 2 通重呼
        invite2 = ws.receive_json()
        assert invite2["type"] == "call.invite"
        assert invite2["payload"]["call_id"] != invite1["payload"]["call_id"]

        # 第 2 通乖乖接听后挂断，不应再触发第 3 通
        ws.send_json(_env("call.accept", {"call_id": invite2["payload"]["call_id"]}))
        # 消费至少一帧 P0 音频后挂断
        _ = ws.receive_json()
        ws.send_json(_env("call.end", {"call_id": invite2["payload"]["call_id"]}))
        time.sleep(0.12)

    # 校验历史记录中准确记录了 1 次 rejected + 1 次 answered (retry_attempt=1)
    hist_res = _mcp_call(
        client,
        "p2-mcp-token",
        "tools/call",
        {"name": "get_recent_calls", "arguments": {"limit": 5, "include_transcript": False}},
    )
    hist = json.loads(hist_res["result"]["content"][0]["text"])
    assert hist["count"] == 2
    assert hist["calls"][0]["outcome"] == "answered"
    assert hist["calls"][0]["retry_attempt"] == 1
    assert hist["calls"][1]["outcome"] == "rejected"
    assert hist["calls"][1]["retry_attempt"] == 0


def test_call_history_transcript_persistence_and_mcp_tool(tmp_path: Path) -> None:
    """验证通话记录与对话字幕写入本地 JSON 后可跨重启恢复，并可通过 MCP get_recent_calls 查询。"""
    history_file = tmp_path / "call_history.json"
    settings = Settings(
        device_tokens="p2-hist-token",
        mcp_bearer_token="p2-mcp-token",
        voice_adapter="pipeline",
        vad_provider="energy",
        voiceprint_enabled=False,
        dashscope_api_key="",
        asr_api_key="",
        llm_api_key="",
        tts_api_key="",
        call_history_path=str(history_file),
    )
    app = create_app(settings=settings)
    client = TestClient(app)

    # 校验 tools/list 已暴露 get_recent_calls
    tools_res = _mcp_call(client, "p2-mcp-token", "tools/list")
    tool_names = [t["name"] for t in tools_res["result"]["tools"]]
    assert "get_recent_calls" in tool_names

    with client.websocket_connect("/ws/v1/device") as ws:
        ws.send_json(_env("auth.hello", {"device_id": "ace3", "token": "p2-hist-token"}))
        assert ws.receive_json()["type"] == "auth.ok"

        ring = _mcp_call(
            client,
            "p2-mcp-token",
            "tools/call",
            {
                "name": "ring_user_phone",
                "arguments": {
                    "caller_name": "念念",
                    "greeting_text": "晚上记得喝温水哦",
                },
            },
        )
        call_id = json.loads(ring["result"]["content"][0]["text"])["call_id"]
        assert ws.receive_json()["type"] == "call.invite"
        ws.send_json(_env("call.accept", {"call_id": call_id}))

        # 等待开场白字幕下发并落盘
        first_msg = ws.receive_json()
        assert first_msg["type"] == "call.transcript"
        ws.send_json(_env("call.end", {"call_id": call_id}))

    # 通过 MCP 查询近期通话，确认字幕已包含开场白
    recent = _mcp_call(
        client,
        "p2-mcp-token",
        "tools/call",
        {"name": "get_recent_calls", "arguments": {"limit": 3, "include_transcript": True}},
    )
    data = json.loads(recent["result"]["content"][0]["text"])
    assert data["count"] == 1
    rec = data["calls"][0]
    assert rec["call_id"] == call_id
    assert rec["outcome"] == "answered"
    assert any("温水" in t["text"] for t in rec["transcript"])

    # 模拟服务端重启：重新加载 JSON 文件仍可完整读取历史记录与字幕
    reloaded = CallHistoryStore(storage_path=history_file)
    reloaded_rec = reloaded.get_record(call_id)
    assert reloaded_rec is not None
    assert reloaded_rec["outcome"] == "answered"
    assert any("温水" in t["text"] for t in reloaded_rec["transcript"])
