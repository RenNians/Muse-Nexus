"""音频/媒体传输层抽象接口（TransportAdapter）。

P0 默认走 WebSocket 音频分片；P1 接入 LiveKit 或原生 WebRTC 时，
仅需实现本接口并在配置中切换，无需修改呼叫状态机与上游网关。
"""

from __future__ import annotations

from abc import ABC, abstractmethod
from typing import Any


class TransportAdapter(ABC):
    """媒体传输通道抽象基类。"""

    @property
    @abstractmethod
    def name(self) -> str:
        """传输方式标识（如 ws_audio / livekit / webrtc）。"""

    @abstractmethod
    async def prepare_session(self, call_id: str, device_id: str) -> dict[str, Any]:
        """为指定通话准备传输连接参数（如 LiveKit 房间令牌或 WS 确认参数）。"""
