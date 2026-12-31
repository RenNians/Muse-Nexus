"""面向 Meta Muse 自定义 Connector 与通用 AI Agent 的 MCP 主动拨号端点。

提供标准 Streamable HTTP JSON-RPC 2.0 MCP 接口（POST /mcp），使用 Bearer Token 鉴权。
在 Muse 的 Settings -> Connectors 中添加自定义连接器后，Muse 即可：
1. 调用 list_online_devices 查询当前在线的安卓设备与离线待呼队列；
2. 调用 ring_user_phone 主动向用户手机发起全屏响铃语音来电（离线自动排队补拨，闹钟模式未接自动重呼）；
3. 调用 get_recent_calls 查询近期通话记录、接听状态与完整对话字幕。
"""

from __future__ import annotations

import hmac
import json
from typing import Any

from fastapi import APIRouter, HTTPException, Request, Response, status

from app.config import Settings
from app.protocol.models import CallMode
from app.signaling.manager import DeviceBusyError, DeviceOfflineError, SignalingManager

router = APIRouter()

_MCP_PROTOCOL_VERSION = "2024-11-05"

_MCP_TOOLS: list[dict[str, Any]] = [
    {
        "name": "list_online_devices",
        "description": "List Android devices currently connected to RingAgent and any queued offline calls.",
        "inputSchema": {
            "type": "object",
            "properties": {},
            "additionalProperties": False,
        },
    },
    {
        "name": "ring_user_phone",
        "description": (
            "Place a full-screen ringing AI voice call to the user's Android phone via RingAgent. "
            "If the phone is temporarily offline and queue_if_offline is true, the call is queued and rings automatically upon reconnect. "
            "In alarm_wakeup mode, missed or rejected calls retry automatically until answered."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "device_id": {
                    "type": "string",
                    "description": "Target device ID (optional if one device is online or when queueing for next reconnecting device).",
                },
                "caller_name": {
                    "type": "string",
                    "description": "Caller display name shown on the full-screen incoming call UI.",
                    "default": "念念",
                },
                "greeting_text": {
                    "type": "string",
                    "description": "Opening sentence spoken immediately after the user answers the call.",
                },
                "mode": {
                    "type": "string",
                    "enum": ["normal", "alarm_wakeup", "urgent"],
                    "description": "Call ringing mode: normal, alarm_wakeup (auto-retries if missed), or urgent.",
                    "default": "normal",
                },
                "persona_prompt": {
                    "type": "string",
                    "description": "Optional per-call persona or context instructions for the voice session.",
                },
                "memory_summary": {
                    "type": "string",
                    "description": "Optional brief context summary for why this call is being placed.",
                },
                "timeout_sec": {
                    "type": "integer",
                    "minimum": 10,
                    "maximum": 120,
                    "default": 45,
                },
                "queue_if_offline": {
                    "type": "boolean",
                    "description": "If true, queue the call when the phone is temporarily offline and auto-ring on reconnect.",
                    "default": True,
                },
            },
            "required": ["greeting_text"],
            "additionalProperties": False,
        },
    },
    {
        "name": "get_recent_calls",
        "description": "Retrieve recent RingAgent voice call history including outcome (answered/missed/rejected), duration, and full conversation transcripts.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "limit": {
                    "type": "integer",
                    "minimum": 1,
                    "maximum": 50,
                    "default": 5,
                    "description": "Maximum number of recent calls to return (newest first).",
                },
                "device_id": {
                    "type": "string",
                    "description": "Optional device ID filter.",
                },
                "include_transcript": {
                    "type": "boolean",
                    "default": True,
                    "description": "Whether to include full user/assistant conversation transcripts.",
                },
            },
            "additionalProperties": False,
        },
    },
    {
        "name": "send_file_to_phone",
        "description": (
            "Send a file or image to the user's Android phone via RingAgent Dynamic Island. "
            "Small files within the user's configured size/Wi-Fi cap download automatically; "
            "oversized or cellular files show a confirmation card on the phone's Dynamic Island."
        ),
        "inputSchema": {
            "type": "object",
            "properties": {
                "device_id": {
                    "type": "string",
                    "description": "Target device ID (optional if only one device is online).",
                },
                "file_name": {
                    "type": "string",
                    "description": "Filename with extension, e.g. summary.pdf or card.png.",
                },
                "url": {
                    "type": "string",
                    "description": "Direct HTTPS/HTTP download URL for the file.",
                },
                "content_base64": {
                    "type": "string",
                    "description": "Optional inline Base64 content for small files/images when no URL is hosted.",
                },
                "mime_type": {
                    "type": "string",
                    "description": "MIME type such as image/png, application/pdf, or text/plain.",
                    "default": "application/octet-stream",
                },
                "size_bytes": {
                    "type": "integer",
                    "minimum": 0,
                    "description": "Optional file size in bytes (used for phone auto-download cap check).",
                    "default": 0,
                },
                "caption": {
                    "type": "string",
                    "description": "Short note displayed on the phone's Dynamic Island.",
                },
            },
            "required": ["file_name"],
            "additionalProperties": False,
        },
    },
]


def _verify_mcp_bearer(request: Request, settings: Settings) -> None:
    """校验 MCP 请求的 Bearer Token，使用常量时间比较防止时序侧信道泄露。"""
    expected = settings.mcp_bearer_token.strip()
    if not expected:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="MCP 端点未配置 MCP_BEARER_TOKEN",
        )
    auth_header = request.headers.get("Authorization", "")
    prefix = "Bearer "
    if not auth_header.startswith(prefix):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="缺少 Bearer Token 鉴权头",
        )
    token = auth_header[len(prefix) :].strip()
    if not hmac.compare_digest(token, expected):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="无效的 MCP Bearer Token",
        )


def _jsonrpc_ok(req_id: Any, result: dict[str, Any]) -> dict[str, Any]:
    return {"jsonrpc": "2.0", "id": req_id, "result": result}


def _jsonrpc_error(req_id: Any, code: int, message: str) -> dict[str, Any]:
    return {"jsonrpc": "2.0", "id": req_id, "error": {"code": code, "message": message}}


def _tool_text_result(payload: dict[str, Any], *, is_error: bool = False) -> dict[str, Any]:
    return {
        "content": [{"type": "text", "text": json.dumps(payload, ensure_ascii=False)}],
        "isError": is_error,
    }


@router.post("/mcp", tags=["mcp"])
async def handle_mcp_request(request: Request) -> Response:
    """处理 Muse 自定义 Connector 或任意 MCP 客户端发来的 JSON-RPC 2.0 请求。"""
    settings: Settings = request.app.state.settings
    _verify_mcp_bearer(request, settings)

    try:
        body = await request.json()
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="无效的 JSON 请求体") from exc

    if not isinstance(body, dict) or body.get("jsonrpc") != "2.0":
        return Response(
            content=json.dumps(_jsonrpc_error(None, -32600, "Invalid Request"), ensure_ascii=False),
            media_type="application/json",
            status_code=status.HTTP_400_BAD_REQUEST,
        )

    req_id = body.get("id")
    method = str(body.get("method", ""))
    params = body.get("params") if isinstance(body.get("params"), dict) else {}

    if method == "notifications/initialized" or req_id is None:
        return Response(status_code=status.HTTP_202_ACCEPTED)

    if method == "ping":
        payload = _jsonrpc_ok(req_id, {})
    elif method == "initialize":
        payload = _jsonrpc_ok(
            req_id,
            {
                "protocolVersion": _MCP_PROTOCOL_VERSION,
                "capabilities": {"tools": {}},
                "serverInfo": {"name": "ringagent-mcp", "version": "0.5.0"},
            },
        )
    elif method == "tools/list":
        payload = _jsonrpc_ok(req_id, {"tools": _MCP_TOOLS})
    elif method == "tools/call":
        manager: SignalingManager = request.app.state.signaling_manager
        tool_name = str(params.get("name", ""))
        arguments = params.get("arguments") if isinstance(params.get("arguments"), dict) else {}
        tool_result = await _execute_mcp_tool(manager, tool_name, arguments)
        payload = _jsonrpc_ok(req_id, tool_result)
    else:
        payload = _jsonrpc_error(req_id, -32601, f"Method not found: {method}")

    return Response(
        content=json.dumps(payload, ensure_ascii=False),
        media_type="application/json",
        status_code=status.HTTP_200_OK,
    )


async def _execute_mcp_tool(
    manager: SignalingManager,
    tool_name: str,
    arguments: dict[str, Any],
) -> dict[str, Any]:
    """执行 MCP 工具调用并封装为标准 content 块。"""
    if tool_name == "list_online_devices":
        devices = await manager.list_devices()
        pending = await manager.list_pending_calls()
        return _tool_text_result(
            {
                "online_count": len(devices),
                "devices": devices,
                "pending_offline_calls": pending,
            }
        )

    if tool_name == "get_recent_calls":
        limit = max(1, min(50, int(arguments.get("limit", 5))))
        device_id = str(arguments.get("device_id", "")).strip() or None
        include_transcript = bool(arguments.get("include_transcript", True))
        calls = await manager.list_call_history(
            limit=limit,
            device_id=device_id,
            include_transcript=include_transcript,
        )
        pending = await manager.list_pending_calls(device_id=device_id)
        return _tool_text_result(
            {
                "count": len(calls),
                "calls": calls,
                "pending_offline_calls": pending,
            }
        )

    if tool_name == "ring_user_phone":
        greeting_text = str(arguments.get("greeting_text", "")).strip()
        if not greeting_text:
            return _tool_text_result({"error": "greeting_text is required"}, is_error=True)

        queue_if_offline = bool(arguments.get("queue_if_offline", True))
        device_id = str(arguments.get("device_id", "")).strip()
        if not device_id:
            devices = await manager.list_devices()
            if len(devices) == 1:
                device_id = str(devices[0]["device_id"])
            elif len(devices) == 0:
                if not queue_if_offline:
                    return _tool_text_result({"error": "No online Android device available"}, is_error=True)
                device_id = "*"
            else:
                ids = [str(d["device_id"]) for d in devices]
                return _tool_text_result(
                    {"error": "Multiple devices online; please specify device_id", "devices": ids},
                    is_error=True,
                )

        raw_mode = str(arguments.get("mode", "normal"))
        mode = CallMode.ALARM_WAKEUP if raw_mode in ("alarm_wakeup", "urgent") else CallMode.NORMAL

        timeout_sec = max(10, min(120, int(arguments.get("timeout_sec", 45))))

        try:
            session, queued = await manager.dispatch_or_queue_call(
                device_id=device_id,
                caller_name=str(arguments.get("caller_name", "念念")).strip() or "念念",
                mode=mode,
                greeting_text=greeting_text,
                persona_prompt=(
                    str(arguments["persona_prompt"]).strip()
                    if arguments.get("persona_prompt")
                    else None
                ),
                memory_summary=(
                    str(arguments["memory_summary"]).strip()
                    if arguments.get("memory_summary")
                    else None
                ),
                timeout_sec=timeout_sec,
                queue_if_offline=queue_if_offline,
            )
        except (DeviceOfflineError, DeviceBusyError) as exc:
            return _tool_text_result({"error": str(exc)}, is_error=True)

        if queued is not None:
            return _tool_text_result(
                {
                    "status": "queued_offline",
                    "queue_id": queued.queue_id,
                    "device_id": queued.device_id,
                    "mode": mode.value,
                    "expires_in_sec": max(0, int(queued.expires_at - queued.enqueued_at)),
                }
            )

        assert session is not None
        return _tool_text_result(
            {
                "status": "ringing",
                "call_id": session.call_id,
                "device_id": session.device_id,
                "mode": mode.value,
            }
        )

    if tool_name == "send_file_to_phone":
        file_name = str(arguments.get("file_name", "")).strip()
        url = str(arguments.get("url", "")).strip() or None
        content_b64 = str(arguments.get("content_base64", "")).strip() or None
        if not file_name:
            return _tool_text_result({"error": "file_name is required"}, is_error=True)
        if not url and not content_b64:
            return _tool_text_result({"error": "Either url or content_base64 is required"}, is_error=True)
        if url and not (url.startswith("https://") or url.startswith("http://")):
            return _tool_text_result({"error": "url must start with https:// or http://"}, is_error=True)

        device_id = str(arguments.get("device_id", "")).strip()
        if not device_id:
            devices = await manager.list_devices()
            if len(devices) == 1:
                device_id = str(devices[0]["device_id"])
            elif len(devices) == 0:
                return _tool_text_result({"error": "No online Android device available"}, is_error=True)
            else:
                ids = [str(d["device_id"]) for d in devices]
                return _tool_text_result(
                    {"error": "Multiple devices online; please specify device_id", "devices": ids},
                    is_error=True,
                )

        size_bytes = int(arguments.get("size_bytes", 0) or 0)
        if size_bytes <= 0 and content_b64:
            size_bytes = (len(content_b64) * 3) // 4

        try:
            offer = await manager.send_file_offer(
                device_id=device_id,
                file_name=file_name,
                url=url,
                content_b64=content_b64,
                mime_type=str(arguments.get("mime_type", "application/octet-stream")).strip() or "application/octet-stream",
                size_bytes=size_bytes,
                caption=str(arguments.get("caption", "")).strip() or None,
            )
        except DeviceOfflineError as exc:
            return _tool_text_result({"error": str(exc)}, is_error=True)

        return _tool_text_result(
            {
                "status": "offered_to_phone",
                "transfer_id": offer.transfer_id,
                "device_id": device_id,
                "file_name": offer.file_name,
                "size_bytes": offer.size_bytes,
            }
        )

    return _tool_text_result({"error": f"Unknown tool: {tool_name}"}, is_error=True)
