"""Muse 深度集成自动化测试：验证 /mcp 主动拨号端点与 MuseLinkLLM 桥接解析。"""

from __future__ import annotations

import json
import time

from fastapi.testclient import TestClient

from app.adapters.voice.pipeline.adapter import PipelineVoiceAdapter
from app.adapters.voice.pipeline.llm import UnconfiguredBrainLLM
from app.adapters.voice.pipeline.muse_llm import MuseLinkLLM, extract_muse_reply_text
from app.config import Settings
from app.main import create_app


def _make_settings(**overrides) -> Settings:
    base = dict(
        webhook_secret="muse-test-webhook",
        device_tokens="muse-device-token",
        mcp_bearer_token="muse-mcp-secret-token",
        voice_adapter="pipeline",
        vad_provider="energy",
        voiceprint_enabled=False,
        call_history_path="",
        dashscope_api_key="",
        asr_api_key="",
        llm_api_key="",
        tts_api_key="",
    )
    base.update(overrides)
    return Settings(**base)


def test_mcp_rejects_unauthorized_requests() -> None:
    """验证 /mcp 端点严格拦截缺少或错误的 Bearer Token。"""
    client = TestClient(create_app(settings=_make_settings()))
    body = {"jsonrpc": "2.0", "id": 1, "method": "ping"}

    assert client.post("/mcp", json=body).status_code == 401
    assert (
        client.post("/mcp", json=body, headers={"Authorization": "Bearer wrong-token"}).status_code
        == 401
    )


def test_mcp_initialize_list_and_ring_user_phone() -> None:
    """验证 Muse 通过 /mcp 发现工具、查询在线设备并自动向唯一在线手机发起来电。"""
    settings = _make_settings()
    client = TestClient(create_app(settings=settings))
    headers = {"Authorization": f"Bearer {settings.mcp_bearer_token}"}

    # 1) initialize 与 tools/list 握手
    init_resp = client.post(
        "/mcp",
        headers=headers,
        json={"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {}},
    )
    assert init_resp.status_code == 200
    assert init_resp.json()["result"]["serverInfo"]["name"] == "ringagent-mcp"

    list_resp = client.post(
        "/mcp",
        headers=headers,
        json={"jsonrpc": "2.0", "id": 2, "method": "tools/list"},
    )
    assert list_resp.status_code == 200
    tool_names = {t["name"] for t in list_resp.json()["result"]["tools"]}
    assert tool_names == {
        "list_online_devices",
        "ring_user_phone",
        "get_recent_calls",
        "send_file_to_phone",
    }

    # 2) 模拟一加手机上线后，Muse 无需指定 device_id 即可自动拨通唯一在线设备
    with client.websocket_connect("/ws/v1/device") as ws:
        ws.send_json(
            {
                "v": "1.0",
                "id": "m_auth_1",
                "ts": int(time.time() * 1000),
                "type": "auth.hello",
                "payload": {"device_id": "oneplus-ace3", "token": "muse-device-token"},
            }
        )
        assert ws.receive_json()["type"] == "auth.ok"

        dev_resp = client.post(
            "/mcp",
            headers=headers,
            json={
                "jsonrpc": "2.0",
                "id": 3,
                "method": "tools/call",
                "params": {"name": "list_online_devices", "arguments": {}},
            },
        )
        assert dev_resp.status_code == 200
        dev_data = json.loads(dev_resp.json()["result"]["content"][0]["text"])
        assert dev_data["online_count"] == 1
        assert dev_data["devices"][0]["device_id"] == "oneplus-ace3"

        ring_resp = client.post(
            "/mcp",
            headers=headers,
            json={
                "jsonrpc": "2.0",
                "id": 4,
                "method": "tools/call",
                "params": {
                    "name": "ring_user_phone",
                    "arguments": {
                        "caller_name": "念念",
                        "greeting_text": "懒虫该起床啦！",
                        "mode": "alarm_wakeup",
                    },
                },
            },
        )
        assert ring_resp.status_code == 200
        ring_result = ring_resp.json()["result"]
        assert ring_result["isError"] is False
        ring_data = json.loads(ring_result["content"][0]["text"])
        assert ring_data["status"] == "ringing"
        assert ring_data["device_id"] == "oneplus-ace3"

        invite = ws.receive_json()
        assert invite["type"] == "call.invite"
        assert invite["payload"]["caller_name"] == "念念"
        assert invite["payload"]["mode"] == "alarm_wakeup"

        # 3) 验证 send_file_to_phone 工具能下发 file.offer 到手机灵动岛
        file_resp = client.post(
            "/mcp",
            headers=headers,
            json={
                "jsonrpc": "2.0",
                "id": 5,
                "method": "tools/call",
                "params": {
                    "name": "send_file_to_phone",
                    "arguments": {
                        "file_name": "newyear.png",
                        "url": "https://example.com/newyear.png",
                        "mime_type": "image/png",
                        "size_bytes": 524288,
                        "caption": "跨年贺图",
                    },
                },
            },
        )
        assert file_resp.status_code == 200
        file_result = file_resp.json()["result"]
        assert file_result["isError"] is False
        file_data = json.loads(file_result["content"][0]["text"])
        assert file_data["status"] == "offered_to_phone"
        assert file_data["file_name"] == "newyear.png"

        offer = ws.receive_json()
        assert offer["type"] == "file.offer"
        assert offer["payload"]["file_name"] == "newyear.png"
        assert offer["payload"]["size_bytes"] == 524288


def test_muse_link_llm_selection_and_reply_parsing() -> None:
    """验证 llm_provider=muse_link 时自动装配 MuseLinkLLM 并能解析多种 Muse 响应结构。"""
    settings = _make_settings(
        llm_provider="muse_link",
        muse_link_mode="cli",
        muse_cli_command="musegadget chat",
        muse_chat_id="main-chat-001",
    )
    adapter = PipelineVoiceAdapter(settings=settings)
    assert isinstance(adapter._llm, MuseLinkLLM)

    mcp_payload = {
        "jsonrpc": "2.0",
        "id": 1,
        "result": {
            "content": [{"type": "text", "text": "我在呢，今天日程我都帮你记好啦！"}],
            "isError": False,
        },
    }
    assert extract_muse_reply_text(mcp_payload) == "我在呢，今天日程我都帮你记好啦！"
    assert extract_muse_reply_text({"reply": "直接返回的文本"}) == "直接返回的文本"
    assert extract_muse_reply_text({"result": {"isError": True, "content": [{"text": "err"}]}}) == ""


def test_muse_link_never_silently_falls_back_to_openai_llm() -> None:
    """防夺舍红线测试：配置为 muse_link 但未填桥接地址时，即使存在百炼 Key 也严禁静默降级为裸模型。"""
    settings = _make_settings(
        llm_provider="muse_link",
        muse_bridge_url="",
        muse_cli_command="",
        dashscope_api_key="sk-fake-key-should-not-hijack",
        llm_base_url="https://dashscope.aliyuncs.com/compatible-mode/v1",
        llm_model="qwen-plus",
    )
    adapter = PipelineVoiceAdapter(settings=settings)
    assert isinstance(adapter._llm, UnconfiguredBrainLLM)
