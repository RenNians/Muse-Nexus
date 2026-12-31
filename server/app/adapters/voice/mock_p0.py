"""P0 阶段内置测试语音适配器（无需任何付费 API Key）。

工作方式：
- 若配置了有效的本地 16kHz 单声道 WAV 文件路径（P0_TEST_WAV_PATH），则直接读取并分片下发；
- 否则动态合成一段柔和的三音阶提示音（16kHz / 16-bit / 单声道 PCM），确保零外部依赖即可验收手机接听出声。
"""

from __future__ import annotations

import asyncio
import math
import struct
import wave
from collections.abc import AsyncIterator
from pathlib import Path

from app.adapters.voice.base import AudioFrame, VoiceEngineAdapter


class MockP0VoiceAdapter(VoiceEngineAdapter):
    """零依赖 P0 链路验收语音适配器。"""

    def __init__(self, wav_path: str = "", chunk_bytes: int = 3200) -> None:
        # 16000Hz * 2字节(16-bit) * 0.1秒 = 3200字节/片，每片正好 100ms 音频
        self._wav_path = wav_path.strip()
        self._chunk_bytes = chunk_bytes

    @property
    def name(self) -> str:
        return "mock_p0"

    def _load_or_synthesize_pcm(self) -> bytes:
        """优先读取用户提供的本地测试 WAV，否则合成一段约 0.9 秒的三音阶柔和提示音。"""
        if self._wav_path:
            path = Path(self._wav_path)
            if path.is_file():
                with wave.open(str(path), "rb") as wf:
                    if wf.getnchannels() == 1 and wf.getsampwidth() == 2 and wf.getframerate() == 16000:
                        return wf.readframes(wf.getnframes())

        # 动态合成 C5 -> E5 -> G5 三个柔和正弦波音符，带淡入淡出避免爆音
        sample_rate = 16000
        notes = [523.25, 659.25, 783.99]
        note_duration = 0.3
        samples_per_note = int(sample_rate * note_duration)
        fade_samples = int(sample_rate * 0.02)

        buf = bytearray()
        for freq in notes:
            for i in range(samples_per_note):
                envelope = 1.0
                if i < fade_samples:
                    envelope = i / fade_samples
                elif i > samples_per_note - fade_samples:
                    envelope = (samples_per_note - i) / fade_samples
                val = int(12000 * envelope * math.sin(2.0 * math.pi * freq * (i / sample_rate)))
                buf.extend(struct.pack("<h", val))
        return bytes(buf)

    async def generate_greeting_stream(
        self,
        *,
        call_id: str,
        greeting_text: str | None = None,
        persona_prompt: str | None = None,
        memory_summary: str | None = None,
    ) -> AsyncIterator[AudioFrame]:
        """将 PCM 音频切分为 100ms 帧流式产出。"""
        pcm_data = self._load_or_synthesize_pcm()
        for offset in range(0, len(pcm_data), self._chunk_bytes):
            chunk = pcm_data[offset : offset + self._chunk_bytes]
            yield AudioFrame(
                data=chunk,
                encoding="pcm_s16le",
                sample_rate=16000,
                channels=1,
            )
            # 轻量让出事件循环，避免单次大音频阻塞心跳或挂断信令
            await asyncio.sleep(0)
