"""P0 端到端链路自动化测试：覆盖鉴权、防重放、来电、接听出声、挂断复位与反向唤醒。"""

from __future__ import annotations

import base64
import json
import time

from fastapi.testclient import TestClient

from app.config import Settings
from app.gateway.security import compute_webhook_signature
from app.main import create_app


def _make_test_client() -> tuple[TestClient, Settings]:
    """构建带独立测试密钥的 TestClient，避免读取本机 .env。"""
    settings = Settings(
        webhook_secret="unit-test-secret-xyz",
        device_tokens="device-token-alpha",
        webhook_max_skew_sec=300,
        voice_adapter="mock_p0",
        call_history_path="",
    )
    app = create_app(settings=settings)
    return TestClient(app), settings


def _sign_headers(secret: str, body: bytes, ts: int | None = None) -> dict[str, str]:
    """为测试 HTTP 请求生成合法 HMAC 签名请求头。"""
    timestamp = str(int(time.time()) if ts is None else ts)
    sig = compute_webhook_signature(secret, timestamp, body)
    return {
        "Content-Type": "application/json",
        "X-OBC-Timestamp": timestamp,
        "X-OBC-Signature": sig,
    }


def _envelope(event_type: str, payload: dict) -> dict:
    return {
        "v": "1.0",
        "id": f"msg_{event_type}_{int(time.time() * 1000)}",
        "ts": int(time.time() * 1000),
        "type": event_type,
        "payload": payload,
    }


def test_webhook_rejects_missing_or_expired_signature() -> None:
    """未签名或时间戳过期的 Webhook 请求必须被 401 拦截。"""
    client, settings = _make_test_client()
    raw = json.dumps({"device_id": "phone-1"}).encode("utf-8")

    # 1. 无签名
    resp_missing = client.post("/api/v1/trigger/call", content=raw)
    assert resp_missing.status_code == 401

    # 2. 过期 10 分钟的重放请求
    expired_headers = _sign_headers(settings.webhook_secret, raw, ts=int(time.time()) - 600)
    resp_expired = client.post("/api/v1/trigger/call", content=raw, headers=expired_headers)
    assert resp_expired.status_code == 401


def test_ws_rejects_invalid_device_token() -> None:
    """非法设备令牌连接 WebSocket 时应收到 auth.error 并被服务端关闭。"""
    client, _ = _make_test_client()
    with client.websocket_connect("/ws/v1/device") as ws:
        ws.send_json(
            _envelope(
                "auth.hello",
                {"device_id": "phone-bad", "token": "wrong-token"},
            )
        )
        reply = ws.receive_json()
        assert reply["type"] == "auth.error"


def test_p0_full_call_lifecycle_and_audio_stream() -> None:
    """验证 P0 完整闭环：上线 -> 心跳 -> Webhook 呼入 -> 接听收到音频分片 -> 挂断复位。"""
    client, settings = _make_test_client()

    with client.websocket_connect("/ws/v1/device") as ws:
        # 1. 设备握手鉴权
        ws.send_json(
            _envelope(
                "auth.hello",
                {
                    "device_id": "oneplus-ace3",
                    "token": "device-token-alpha",
                    "device_name": "一加 Ace 3",
                    "capabilities": ["call_ui", "ws_audio", "shortcut_wakeup"],
                },
            )
        )
        auth_ok = ws.receive_json()
        assert auth_ok["type"] == "auth.ok"
        assert auth_ok["payload"]["device_id"] == "oneplus-ace3"

        # 2. 心跳验证
        ws.send_json(_envelope("sys.ping", {}))
        pong = ws.receive_json()
        assert pong["type"] == "sys.pong"

        # 3. 模拟上游 Muse 定时任务调用 Webhook 发起呼叫
        trigger_body = json.dumps(
            {
                "device_id": "oneplus-ace3",
                "caller_name": "念念",
                "mode": "alarm_wakeup",
                "greeting_text": "早安，测试来电已接通！",
            }
        ).encode("utf-8")
        headers = _sign_headers(settings.webhook_secret, trigger_body)
        resp = client.post("/api/v1/trigger/call", content=trigger_body, headers=headers)
        assert resp.status_code == 202
        call_id = resp.json()["call_id"]

        # 4. 重复呼叫同一占线设备必须返回 409 Conflict
        resp_busy = client.post("/api/v1/trigger/call", content=trigger_body, headers=headers)
        assert resp_busy.status_code == 409

        # 5. 手机端收到 call.invite
        invite = ws.receive_json()
        assert invite["type"] == "call.invite"
        assert invite["payload"]["call_id"] == call_id
        assert invite["payload"]["mode"] == "alarm_wakeup"

        # 6. 手机端点击接听，服务端流式推送 P0 测试音频分片
        ws.send_json(_envelope("call.accept", {"call_id": call_id}))
        chunks_received = 0
        total_pcm_bytes = 0
        while True:
            msg = ws.receive_json()
            if msg["type"] == "audio.chunk":
                chunks_received += 1
                raw_pcm = base64.b64decode(msg["payload"]["data_b64"])
                total_pcm_bytes += len(raw_pcm)
            elif msg["type"] == "audio.done":
                assert msg["payload"]["total_chunks"] == chunks_received
                break
            else:
                raise AssertionError(f"收到非预期事件：{msg}")

        assert chunks_received >= 5
        assert total_pcm_bytes > 10000

        # 7. 手机端挂断，状态机应干净复位，允许立刻发起下一通呼叫
        ws.send_json(_envelope("call.end", {"call_id": call_id, "reason": "user_hangup"}))
        # 通过心跳确保服务端已处理完前一条 call.end
        ws.send_json(_envelope("sys.ping", {}))
        assert ws.receive_json()["type"] == "sys.pong"

        # 8. 测试快捷键反向唤醒（wakeup.trigger）能直接拉起新会话
        ws.send_json(_envelope("wakeup.trigger", {"source": "shortcut", "want_call": True}))
        reverse_invite = ws.receive_json()
        assert reverse_invite["type"] == "call.invite"
        assert reverse_invite["payload"]["call_id"] != call_id
