"""语音合成（TTS）与自定义克隆音色适配器插槽。

支持：
1. 任意 OpenAI 兼容 /audio/speech 接口（阿里云百炼 CosyVoice 兼容代理、本地 Fish Speech / CosyVoice / GPT-SoVITS），
   直接请求 wav 或 pcm 16kHz 输出，无需系统安装 ffmpeg；
2. 无 API Key 时的内置柔和提示音兜底（MockToneTTS），确保零外部依赖即可跑通端到端测试。
"""

from __future__ import annotations

import asyncio
import io
import math
import struct
import wave
from abc import ABC, abstractmethod
from collections.abc import AsyncIterator

import httpx

from app.adapters.voice.base import AudioFrame


class BaseTTS(ABC):
    """TTS 语音合成统一抽象基类。"""

    @abstractmethod
    async def synthesize_stream(self, text: str) -> AsyncIterator[AudioFrame]:
        """将单句文本合成为 16kHz / 16-bit / 单声道 PCM 音频帧流。"""
        yield  # pragma: no cover


class MockToneTTS(BaseTTS):
    """无 API Key 时的本地免依赖提示音合成器（按句长生成柔和双音提示）。"""

    def __init__(self, chunk_bytes: int = 3200) -> None:
        self._chunk_bytes = chunk_bytes

    async def synthesize_stream(self, text: str) -> AsyncIterator[AudioFrame]:
        sample_rate = 16_000
        notes = [587.33, 880.0] if len(text) % 2 == 0 else [523.25, 659.25]
        samples_per_note = int(sample_rate * 0.18)
        fade = int(sample_rate * 0.015)

        buf = bytearray()
        for freq in notes:
            for i in range(samples_per_note):
                env = 1.0
                if i < fade:
                    env = i / fade
                elif i > samples_per_note - fade:
                    env = (samples_per_note - i) / fade
                val = int(10000 * env * math.sin(2.0 * math.pi * freq * (i / sample_rate)))
                buf.extend(struct.pack("<h", val))

        raw = bytes(buf)
        for offset in range(0, len(raw), self._chunk_bytes):
            yield AudioFrame(data=raw[offset : offset + self._chunk_bytes], sample_rate=16_000, channels=1)
            await asyncio.sleep(0)


class OpenAICompatibleTTS(BaseTTS):
    """通用 OpenAI 兼容 TTS 适配器（支持自定义克隆音色 ID：流萤/三玖等）。"""

    def __init__(
        self,
        *,
        base_url: str,
        api_key: str,
        model: str,
        voice: str,
        chunk_bytes: int = 3200,
        timeout_sec: float = 30.0,
    ) -> None:
        self._endpoint = base_url.rstrip("/") + "/audio/speech"
        self._api_key = api_key
        self._model = model
        self._voice = voice
        self._chunk_bytes = chunk_bytes
        self._timeout_sec = timeout_sec

    async def synthesize_stream(self, text: str) -> AsyncIterator[AudioFrame]:
        headers = {
            "Authorization": f"Bearer {self._api_key}",
            "Content-Type": "application/json",
        }
        body = {
            "model": self._model,
            "input": text,
            "voice": self._voice,
            "response_format": "wav",
            "sample_rate": 16000,
        }

        async with httpx.AsyncClient(timeout=self._timeout_sec) as client:
            resp = await client.post(self._endpoint, headers=headers, json=body)
            resp.raise_for_status()
            raw_bytes = resp.content

        # 若返回标准 WAV 头则剥离头部并读取采样率，否则按 16kHz 裸 PCM 处理
        sample_rate = 16_000
        channels = 1
        pcm_data = raw_bytes
        if raw_bytes[:4] == b"RIFF":
            with wave.open(io.BytesIO(raw_bytes), "rb") as wf:
                sample_rate = wf.getframerate()
                channels = wf.getnchannels()
                pcm_data = wf.readframes(wf.getnframes())

        for offset in range(0, len(pcm_data), self._chunk_bytes):
            yield AudioFrame(
                data=pcm_data[offset : offset + self._chunk_bytes],
                encoding="pcm_s16le",
                sample_rate=sample_rate if sample_rate in (16000, 24000, 48000) else 16000,
                channels=channels if channels in (1, 2) else 1,
            )
            await asyncio.sleep(0)


class DashScopeTTS(BaseTTS):
    """阿里云百炼原生语音合成适配器（适配 Qwen-Audio-4-TTS 及声音复刻音色）。

    直接向百炼请求 16kHz / 16-bit / 单声道 PCM 输出，省去 MP3 解码与 ffmpeg 依赖。
    """

    def __init__(
        self,
        *,
        api_key: str,
        model: str = "qwen-audio-4-tts",
        voice: str = "longanhuan_v4",
        ws_url: str = "",
        chunk_bytes: int = 3200,
    ) -> None:
        self._api_key = api_key
        self._model = model
        self._voice = voice
        self._ws_url = ws_url.strip()
        self._chunk_bytes = chunk_bytes

    def _synthesize_sync(self, text: str) -> bytes:
        import dashscope
        from dashscope.audio.tts_v2 import AudioFormat, SpeechSynthesizer

        dashscope.api_key = self._api_key
        if self._ws_url:
            dashscope.base_websocket_api_url = self._ws_url

        synthesizer = SpeechSynthesizer(
            model=self._model,
            voice=self._voice,
            format=AudioFormat.PCM_16000HZ_MONO_16BIT,
        )
        audio = synthesizer.call(text)
        return bytes(audio) if audio else b""

    async def synthesize_stream(self, text: str) -> AsyncIterator[AudioFrame]:
        # 在线程池中调用同步 SDK，避免阻塞 FastAPI 主事件循环与心跳响应
        pcm_data = await asyncio.to_thread(self._synthesize_sync, text)
        for offset in range(0, len(pcm_data), self._chunk_bytes):
            yield AudioFrame(
                data=pcm_data[offset : offset + self._chunk_bytes],
                encoding="pcm_s16le",
                sample_rate=16_000,
                channels=1,
            )
            await asyncio.sleep(0)

