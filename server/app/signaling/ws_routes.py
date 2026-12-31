"""WebSocket 设备长连接信令路由。

完整处理设备握手鉴权、心跳保活、来电接听/拒接/挂断、快捷键与 KWS 反向唤醒，
同时支持 P0 单向测试语音流与 P1 轨道 B 双向实时语音对话（上行收音、实时字幕、插话打断）。
"""

from __future__ import annotations

import asyncio
import base64
from typing import Any

from fastapi import APIRouter, WebSocket, WebSocketDisconnect
from pydantic import ValidationError

from app.adapters.voice.base import AudioFrame, VoiceEngineAdapter
from app.adapters.voice.pipeline.adapter import PipelineCallSession, PipelineVoiceAdapter
from app.config import Settings
from app.gateway.security import verify_device_token
from app.protocol.models import (
    AudioChunkPayload,
    AudioDonePayload,
    AudioInterruptPayload,
    AuthHelloPayload,
    CallActionPayload,
    CallMode,
    CallTranscriptPayload,
    Envelope,
    EventType,
    WakeupTriggerPayload,
)
from app.signaling.manager import DeviceBusyError, SignalingManager
from app.signaling.state_machine import CallSession, CallState, InvalidCallTransitionError

router = APIRouter()

# 首次连接后等待 auth.hello 握手的最大秒数，防止未鉴权连接长时间占坑
AUTH_HANDSHAKE_TIMEOUT_SEC = 10.0


async def _send_envelope(ws: WebSocket, event_type: EventType, payload: dict[str, Any]) -> None:
    """按统一信封格式向客户端发送一条信令消息。"""
    env = Envelope(type=event_type, payload=payload)
    await ws.send_json(env.model_dump())


async def _stream_p0_audio(
    ws: WebSocket,
    session: CallSession,
    voice_adapter: VoiceEngineAdapter,
) -> None:
    """P0 单向音频测试流推流任务。"""
    seq = 0
    try:
        async for frame in voice_adapter.generate_greeting_stream(
            call_id=session.call_id,
            greeting_text=session.greeting_text,
            persona_prompt=session.persona_prompt,
            memory_summary=session.memory_summary,
        ):
            if session.state != CallState.ACTIVE:
                return
            chunk_payload = AudioChunkPayload(
                call_id=session.call_id,
                seq=seq,
                encoding="pcm_s16le" if frame.encoding == "pcm_s16le" else "opus",
                sample_rate=frame.sample_rate if frame.sample_rate in (16000, 24000, 48000) else 16000,
                channels=frame.channels if frame.channels in (1, 2) else 1,
                data_b64=base64.b64encode(frame.data).decode("ascii"),
            )
            await _send_envelope(ws, EventType.AUDIO_CHUNK, chunk_payload.model_dump())
            seq += 1

        if session.state != CallState.ACTIVE:
            return
        done_payload = AudioDonePayload(call_id=session.call_id, total_chunks=seq)
        await _send_envelope(ws, EventType.AUDIO_DONE, done_payload.model_dump())
    except asyncio.CancelledError:
        raise
    except Exception:
        return


@router.websocket("/ws/v1/device")
async def device_websocket(ws: WebSocket) -> None:
    """Android / 测试客户端 WebSocket 长连接入口。"""
    await ws.accept()

    settings: Settings = ws.app.state.settings
    manager: SignalingManager = ws.app.state.signaling_manager
    voice_adapter: VoiceEngineAdapter = ws.app.state.voice_adapter

    device_id: str | None = None
    audio_task: asyncio.Task[None] | None = None
    pipeline_session: PipelineCallSession | None = None
    out_seq = 0

    async def cleanup_voice_runtime() -> None:
        nonlocal audio_task, pipeline_session
        if audio_task is not None and not audio_task.done():
            audio_task.cancel()
        audio_task = None
        if pipeline_session is not None:
            await pipeline_session.close()
            pipeline_session = None

    try:
        # 第 1 步：强制要求首条消息在超时内完成 auth.hello 鉴权
        try:
            raw_first = await asyncio.wait_for(ws.receive_json(), timeout=AUTH_HANDSHAKE_TIMEOUT_SEC)
            first_env = Envelope.model_validate(raw_first)
        except asyncio.TimeoutError:
            await _send_envelope(ws, EventType.AUTH_ERROR, {"reason": "握手超时，未收到 auth.hello"})
            await ws.close(code=4002, reason="Auth timeout")
            return
        except (ValidationError, ValueError):
            await _send_envelope(ws, EventType.AUTH_ERROR, {"reason": "首条握手消息格式非法"})
            await ws.close(code=4003, reason="Invalid handshake")
            return

        if first_env.type != EventType.AUTH_HELLO:
            await _send_envelope(ws, EventType.AUTH_ERROR, {"reason": "首条消息必须为 auth.hello"})
            await ws.close(code=4003, reason="Expected auth.hello")
            return

        try:
            hello = AuthHelloPayload.model_validate(first_env.payload)
        except ValidationError as exc:
            await _send_envelope(
                ws,
                EventType.AUTH_ERROR,
                {"reason": "auth.hello 负载校验失败", "details": exc.errors()},
            )
            await ws.close(code=4003, reason="Invalid auth payload")
            return

        if not verify_device_token(hello.token, settings.allowed_token_set()):
            await _send_envelope(ws, EventType.AUTH_ERROR, {"reason": "设备令牌无效"})
            await ws.close(code=4004, reason="Unauthorized device token")
            return

        device = await manager.register_device(ws, hello)
        device_id = device.device_id
        await _send_envelope(
            ws,
            EventType.AUTH_OK,
            {
                "device_id": device.device_id,
                "heartbeat_timeout_sec": settings.heartbeat_timeout_sec,
                "voice_adapter": voice_adapter.name,
            },
        )
        # 若设备离线期间有待补拨来电，鉴权成功后立刻自动补拨
        await manager.flush_pending_calls(device_id)

        # 第 2 步：进入长连接主事件循环
        while True:
            try:
                raw_msg = await ws.receive_json()
                env = Envelope.model_validate(raw_msg)
            except (ValueError, ValidationError):
                await _send_envelope(ws, EventType.SYS_ERROR, {"reason": "消息非合法 JSON 或不符合 v1 信封协议"})
                continue

            await manager.touch_heartbeat(device_id)

            if env.type == EventType.SYS_PING:
                await _send_envelope(ws, EventType.SYS_PONG, {"echo_id": env.id})

            elif env.type == EventType.CALL_ACCEPT:
                try:
                    action = CallActionPayload.model_validate(env.payload)
                    session = await manager.accept_call(device_id, action.call_id)
                except (ValidationError, KeyError, PermissionError, InvalidCallTransitionError) as exc:
                    await _send_envelope(ws, EventType.SYS_ERROR, {"reason": str(exc)})
                    continue

                await cleanup_voice_runtime()
                out_seq = 0

                if isinstance(voice_adapter, PipelineVoiceAdapter):
                    # P1 轨道 B：创建双工级联会话，接管上行收音、字幕与打断
                    async def _on_frame(frame: AudioFrame, active_session: CallSession = session) -> None:
                        nonlocal out_seq
                        if active_session.state != CallState.ACTIVE:
                            return
                        chunk = AudioChunkPayload(
                            call_id=active_session.call_id,
                            seq=out_seq,
                            encoding="pcm_s16le" if frame.encoding == "pcm_s16le" else "opus",
                            sample_rate=frame.sample_rate if frame.sample_rate in (16000, 24000, 48000) else 16000,
                            channels=frame.channels if frame.channels in (1, 2) else 1,
                            data_b64=base64.b64encode(frame.data).decode("ascii"),
                        )
                        out_seq += 1
                        await _send_envelope(ws, EventType.AUDIO_CHUNK, chunk.model_dump())

                    async def _on_transcript(role: str, text: str, active_session: CallSession = session) -> None:
                        if active_session.state != CallState.ACTIVE:
                            return
                        normalized_role = "user" if role == "user" else "assistant"
                        await manager.record_transcript(active_session.call_id, normalized_role, text)
                        payload = CallTranscriptPayload(
                            call_id=active_session.call_id,
                            role=normalized_role,
                            text=text,
                            is_final=True,
                        )
                        await _send_envelope(ws, EventType.CALL_TRANSCRIPT, payload.model_dump())

                    async def _on_interrupt(reason: str, active_session: CallSession = session) -> None:
                        if active_session.state != CallState.ACTIVE:
                            return
                        payload = AudioInterruptPayload(call_id=active_session.call_id, reason=reason)
                        await _send_envelope(ws, EventType.AUDIO_INTERRUPT, payload.model_dump())

                    pipeline_session = voice_adapter.create_session(
                        call_id=session.call_id,
                        persona_prompt=session.persona_prompt,
                        memory_summary=session.memory_summary,
                        on_audio_frame=_on_frame,
                        on_transcript=_on_transcript,
                        on_interrupt=_on_interrupt,
                    )
                    greeting = session.greeting_text or "喂，我在呢，有什么事直接说呀。"
                    await pipeline_session.speak_greeting(greeting)
                else:
                    audio_task = asyncio.create_task(_stream_p0_audio(ws, session, voice_adapter))

            elif env.type == EventType.AUDIO_UPLINK:
                # 接收手机麦克风采集的 16kHz PCM 分片，喂给当前活跃的 P1 级联会话
                try:
                    chunk = AudioChunkPayload.model_validate(env.payload)
                    if pipeline_session is not None and pipeline_session.call_id == chunk.call_id:
                        pcm_bytes = base64.b64decode(chunk.data_b64)
                        await pipeline_session.handle_uplink_pcm(pcm_bytes)
                except (ValidationError, ValueError) as exc:
                    await _send_envelope(ws, EventType.SYS_ERROR, {"reason": f"上行音频帧非法：{exc}"})

            elif env.type in (EventType.CALL_REJECT, EventType.CALL_END):
                try:
                    action = CallActionPayload.model_validate(env.payload)
                    await cleanup_voice_runtime()
                    default_reason = "user_rejected" if env.type == EventType.CALL_REJECT else "user_hangup"
                    await manager.end_call(
                        action.call_id,
                        reason=action.reason or default_reason,
                        device_id=device_id,
                        notify_device=False,
                    )
                except (ValidationError, KeyError, PermissionError, InvalidCallTransitionError) as exc:
                    await _send_envelope(ws, EventType.SYS_ERROR, {"reason": str(exc)})

            elif env.type == EventType.WAKEUP_TRIGGER:
                try:
                    wakeup = WakeupTriggerPayload.model_validate(env.payload)
                    if wakeup.want_call:
                        await manager.start_call(
                            device_id=device_id,
                            caller_name="灵响管家",
                            mode=CallMode.NORMAL,
                            greeting_text=f"我在听呢，刚才通过{wakeup.source}叫我啦，有什么事？",
                        )
                except (ValidationError, DeviceBusyError) as exc:
                    await _send_envelope(ws, EventType.SYS_ERROR, {"reason": str(exc)})

            else:
                await _send_envelope(
                    ws,
                    EventType.SYS_ERROR,
                    {"reason": f"客户端不允许主动发送事件类型：{env.type.value}"},
                )

    except WebSocketDisconnect:
        pass
    finally:
        await cleanup_voice_runtime()
        if device_id is not None:
            await manager.unregister_device(device_id, ws)
