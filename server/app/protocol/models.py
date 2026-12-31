"""与 protocol/v1/*.schema.json 一一对应的强类型协议模型。

所有通过 WebSocket 或 HTTP Webhook 进出的消息均在此完成字段与类型校验，
避免非法数据进入状态机或下游适配器。
"""

from __future__ import annotations

import time
import uuid
from enum import StrEnum
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field


PROTOCOL_VERSION = "1.0"


class EventType(StrEnum):
    """信令协议 v1 支持的全部事件类型。"""

    AUTH_HELLO = "auth.hello"
    AUTH_OK = "auth.ok"
    AUTH_ERROR = "auth.error"
    SYS_PING = "sys.ping"
    SYS_PONG = "sys.pong"
    SYS_ERROR = "sys.error"
    CALL_INVITE = "call.invite"
    CALL_ACCEPT = "call.accept"
    CALL_REJECT = "call.reject"
    CALL_END = "call.end"
    AUDIO_CHUNK = "audio.chunk"
    AUDIO_DONE = "audio.done"
    AUDIO_UPLINK = "audio.uplink"
    AUDIO_INTERRUPT = "audio.interrupt"
    CALL_TRANSCRIPT = "call.transcript"
    WAKEUP_TRIGGER = "wakeup.trigger"
    FILE_OFFER = "file.offer"


class CallMode(StrEnum):
    """来电提醒强度模式。"""

    NORMAL = "normal"
    ALARM_WAKEUP = "alarm_wakeup"


class Envelope(BaseModel):
    """WebSocket 双向通信统一消息信封。"""

    model_config = ConfigDict(extra="forbid")

    v: Literal["1.0"] = PROTOCOL_VERSION
    id: str = Field(default_factory=lambda: f"msg_{uuid.uuid4().hex[:12]}")
    ts: int = Field(default_factory=lambda: int(time.time() * 1000))
    type: EventType
    payload: dict[str, Any] = Field(default_factory=dict)


class AuthHelloPayload(BaseModel):
    """设备首次连入 WebSocket 时提交的握手与能力声明。"""

    model_config = ConfigDict(extra="forbid")

    device_id: str = Field(min_length=1, max_length=64)
    token: str = Field(min_length=1)
    device_name: str = Field(default="Android Device", max_length=64)
    platform: Literal["android", "ios", "desktop", "test"] = "android"
    capabilities: list[
        Literal["call_ui", "ws_audio", "livekit", "kws_local", "shortcut_wakeup", "root_ext"]
    ] = Field(default_factory=lambda: ["call_ui", "ws_audio"])


class CallInvitePayload(BaseModel):
    """服务端下发给手机的主动来电邀请。"""

    model_config = ConfigDict(extra="forbid")

    call_id: str = Field(min_length=1)
    caller_name: str = Field(min_length=1, max_length=64)
    caller_avatar: str | None = None
    mode: CallMode = CallMode.NORMAL
    greeting_text: str | None = None
    timeout_sec: int = Field(default=45, ge=5, le=120)


class CallActionPayload(BaseModel):
    """接听、拒接、挂断等通话状态变更负载。"""

    model_config = ConfigDict(extra="forbid")

    call_id: str = Field(min_length=1)
    reason: str | None = Field(default=None, max_length=200)


class AudioChunkPayload(BaseModel):
    """P0 阶段通过 WebSocket 传输的音频分片。"""

    model_config = ConfigDict(extra="forbid")

    call_id: str = Field(min_length=1)
    seq: int = Field(ge=0)
    encoding: Literal["pcm_s16le", "opus"] = "pcm_s16le"
    sample_rate: Literal[16000, 24000, 48000] = 16000
    channels: Literal[1, 2] = 1
    data_b64: str = Field(min_length=1)


class AudioDonePayload(BaseModel):
    """音频播报结束通知。"""

    model_config = ConfigDict(extra="forbid")

    call_id: str = Field(min_length=1)
    total_chunks: int = Field(ge=0)


class AudioInterruptPayload(BaseModel):
    """用户插话打断时下发给手机的立即停播指令。"""

    model_config = ConfigDict(extra="forbid")

    call_id: str = Field(min_length=1)
    reason: str = Field(default="user_barge_in")


class CallTranscriptPayload(BaseModel):
    """通话实时字幕事件（用于手机界面展示与调试追踪）。"""

    model_config = ConfigDict(extra="forbid")

    call_id: str = Field(min_length=1)
    role: Literal["user", "assistant"]
    text: str
    is_final: bool = True


class WakeupTriggerPayload(BaseModel):
    """手机端通过快捷键或本地 KWS 关键词门卫触发的反向唤醒事件。"""

    model_config = ConfigDict(extra="forbid")

    source: Literal["shortcut", "kws", "manual_button"]
    keyword: str | None = Field(default=None, max_length=32)
    want_call: bool = True


class FileOfferPayload(BaseModel):
    """服务端下发给手机灵动岛的文件/图片传输邀请。"""

    model_config = ConfigDict(extra="forbid")

    transfer_id: str = Field(min_length=1, max_length=64)
    file_name: str = Field(min_length=1, max_length=255)
    mime_type: str = Field(default="application/octet-stream", max_length=128)
    size_bytes: int = Field(default=0, ge=0)
    url: str | None = None
    content_b64: str | None = None
    caption: str | None = Field(default=None, max_length=300)
    sender_name: str = Field(default="念念", max_length=64)


class WebhookTriggerCallRequest(BaseModel):
    """上游 AI Agent（Muse / Dify / OpenClaw）触发来电的 HTTP 请求体。"""

    model_config = ConfigDict(extra="forbid")

    device_id: str = Field(min_length=1, max_length=64)
    caller_name: str = Field(default="AI 管家", min_length=1, max_length=64)
    caller_avatar: str | None = None
    mode: CallMode = CallMode.NORMAL
    greeting_text: str | None = None
    persona_prompt: str | None = None
    memory_summary: str | None = None
    timeout_sec: int = Field(default=45, ge=5, le=120)
    queue_if_offline: bool = Field(default=False, description="设备离线时是否进入待补拨队列")
