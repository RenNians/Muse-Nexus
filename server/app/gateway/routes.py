"""HTTP 触发网关与管理查询路由。

提供给上游 AI Agent（Muse 定时任务、Dify、OpenClaw 等）通过标准 HTTP 接口
主动触发来电、查询在线设备以及远程挂断通话。
"""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, HTTPException, Request, status
from pydantic import ValidationError

from app.config import Settings
from app.gateway.security import verify_webhook_signature
from app.protocol.models import WebhookTriggerCallRequest
from app.signaling.manager import DeviceBusyError, DeviceOfflineError, SignalingManager

router = APIRouter()


def _get_manager(request: Request) -> SignalingManager:
    return request.app.state.signaling_manager


def _get_settings(request: Request) -> Settings:
    return request.app.state.settings


def _verify_request_hmac(request: Request, raw_body: bytes) -> None:
    """统一校验 Webhook 请求的 HMAC 签名，不通过直接抛出 401。"""
    settings = _get_settings(request)
    ok, reason = verify_webhook_signature(
        secret=settings.webhook_secret,
        timestamp_header=request.headers.get("X-OBC-Timestamp"),
        signature_header=request.headers.get("X-OBC-Signature"),
        raw_body=raw_body,
        max_skew_sec=settings.webhook_max_skew_sec,
    )
    if not ok:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail=reason)


@router.get("/health", tags=["system"])
async def health_check(request: Request) -> dict[str, Any]:
    """健康检查端点，供 Docker / Cloudflare Tunnel / 监控探活使用。"""
    settings = _get_settings(request)
    manager = _get_manager(request)
    devices = await manager.list_devices()
    return {
        "status": "ok",
        "service": settings.app_name,
        "voice_adapter": settings.voice_adapter,
        "online_devices": len(devices),
    }


@router.get("/api/v1/devices", tags=["gateway"])
async def list_online_devices(request: Request) -> dict[str, Any]:
    """查询当前在线的客户端设备列表（仅返回脱敏状态，不含令牌）。"""
    _verify_request_hmac(request, b"")
    manager = _get_manager(request)
    devices = await manager.list_devices()
    return {"devices": devices}


@router.post("/api/v1/trigger/call", status_code=status.HTTP_202_ACCEPTED, tags=["gateway"])
async def trigger_call(request: Request) -> dict[str, Any]:
    """上游大脑触发向指定手机发起主动来电。"""
    raw_body = await request.body()
    _verify_request_hmac(request, raw_body)

    try:
        payload = WebhookTriggerCallRequest.model_validate_json(raw_body)
    except ValidationError as exc:
        raise HTTPException(
            status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
            detail=exc.errors(),
        ) from exc

    manager = _get_manager(request)
    try:
        session, queued = await manager.dispatch_or_queue_call(
            device_id=payload.device_id,
            caller_name=payload.caller_name,
            mode=payload.mode,
            caller_avatar=payload.caller_avatar,
            greeting_text=payload.greeting_text,
            persona_prompt=payload.persona_prompt,
            memory_summary=payload.memory_summary,
            timeout_sec=payload.timeout_sec,
            queue_if_offline=payload.queue_if_offline,
        )
    except DeviceOfflineError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc
    except DeviceBusyError as exc:
        raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=str(exc)) from exc

    if queued is not None:
        return {
            "status": "queued_offline",
            "queue_id": queued.queue_id,
            "device_id": queued.device_id,
        }

    assert session is not None
    return {
        "call_id": session.call_id,
        "device_id": session.device_id,
        "state": session.state.value,
    }


@router.get("/api/v1/calls/history", tags=["gateway"])
async def list_call_history(
    request: Request,
    limit: int = 10,
    device_id: str | None = None,
    include_transcript: bool = True,
) -> dict[str, Any]:
    """查询近期通话记录、接听结果、字幕与离线待呼队列。"""
    _verify_request_hmac(request, b"")
    manager = _get_manager(request)
    calls = await manager.list_call_history(
        limit=limit,
        device_id=device_id,
        include_transcript=include_transcript,
    )
    pending = await manager.list_pending_calls(device_id=device_id)
    return {"calls": calls, "pending_offline_calls": pending}


@router.post("/api/v1/calls/{call_id}/end", tags=["gateway"])
async def remote_end_call(call_id: str, request: Request) -> dict[str, Any]:
    """由上游或管理端主动挂断指定通话。"""
    raw_body = await request.body()
    _verify_request_hmac(request, raw_body)

    manager = _get_manager(request)
    try:
        session = await manager.end_call(call_id, reason="remote_ended", notify_device=True)
    except KeyError as exc:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=str(exc)) from exc

    return {
        "call_id": session.call_id,
        "state": session.state.value,
        "end_reason": session.end_reason,
    }
