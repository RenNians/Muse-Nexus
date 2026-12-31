"""上游大脑适配器抽象接口（UpstreamAdapter）。

用于将手机端的唤醒事件、通话纪要与待办回写至外部 AI 平台
（如 Muse、OpenClaw、Dify、n8n 或自定义 Agent）。
"""

from __future__ import annotations

from abc import ABC, abstractmethod
from typing import Any


class UpstreamAdapter(ABC):
    """上游 AI 平台回传抽象基类。"""

    @property
    @abstractmethod
    def name(self) -> str:
        """上游平台标识（如 muse / openclaw / dify / webhook）。"""

    @abstractmethod
    async def notify_event(self, event_type: str, payload: dict[str, Any]) -> None:
        """向上游大脑推送结构化事件（如通话纪要、设备唤醒请求）。"""
