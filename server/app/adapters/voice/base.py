"""统一语音引擎抽象接口（VoiceEngineAdapter）。

本接口同时兼容两类实现，方便开源用户按成本与音色需求自由切换：
1. 轨道 A（端到端实时语音 S2S）：Gemini Live / Qwen Realtime / 豆包实时语音等；
2. 轨道 B（级联流水线 Pipeline）：ASR + 任意 LLM + 支持自定义克隆音色的流式 TTS（CosyVoice / Fish Speech 等）。
"""

from __future__ import annotations

from abc import ABC, abstractmethod
from collections.abc import AsyncIterator
from dataclasses import dataclass


@dataclass(frozen=True)
class AudioFrame:
    """单帧待下发的音频数据。"""

    data: bytes
    encoding: str = "pcm_s16le"
    sample_rate: int = 16000
    channels: int = 1


class VoiceEngineAdapter(ABC):
    """所有语音引擎适配器必须实现的统一基类。"""

    @property
    @abstractmethod
    def name(self) -> str:
        """适配器唯一名称（用于配置选择与日志标识）。"""

    @abstractmethod
    async def generate_greeting_stream(
        self,
        *,
        call_id: str,
        greeting_text: str | None = None,
        persona_prompt: str | None = None,
        memory_summary: str | None = None,
    ) -> AsyncIterator[AudioFrame]:
        """生成开场播报音频流（P0 验证链路使用，P1 扩展为全双工双向会话）。"""
        yield  # pragma: no cover
