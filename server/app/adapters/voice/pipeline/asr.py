"""语音转文字（ASR）适配器插槽。

支持：
1. 阿里云百炼原生多模态语音识别接口（DashScopeASR，适配 qwen-audio-4-asr，直接传 Base64 WAV）；
2. 通用 OpenAI 兼容 /audio/transcriptions 接口（自建 Whisper 等）；
3. 无 API Key 时的本地联调兜底识别器（MockASR）。
"""

from __future__ import annotations

import base64
import io
import wave
from abc import ABC, abstractmethod
from typing import Any

import httpx


def pcm16_to_wav_bytes(pcm_bytes: bytes, sample_rate: int = 16_000, channels: int = 1) -> bytes:
    """将裸 16-bit PCM 字节流封装为标准内存 WAV 文件，供各类 ASR 接口直接上传。"""
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(channels)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        wf.writeframes(pcm_bytes)
    return buf.getvalue()


def extract_dashscope_asr_text(payload: dict[str, Any]) -> str:
    """兼容解析阿里云百炼 Qwen-Audio-ASR 响应（顶层直出或 output 包裹下的 text / sentence / sentences / choices）。"""
    if not isinstance(payload, dict):
        return ""

    containers: list[dict[str, Any]] = []
    output = payload.get("output")
    if isinstance(output, dict):
        containers.append(output)
    containers.append(payload)

    for container in containers:
        # 1) 顶层或 output 下的扁平 text 字段（qwen-audio-4-asr 实测直出）
        text = container.get("text")
        if isinstance(text, str) and text.strip():
            return text.strip()

        # 2) 单句 sentence.text
        sentence = container.get("sentence")
        if isinstance(sentence, dict) and isinstance(sentence.get("text"), str) and sentence["text"].strip():
            return sentence["text"].strip()

        # 3) 多句列表 sentences[].text
        sentences = container.get("sentences")
        if isinstance(sentences, list) and sentences:
            parts = [
                str(item.get("text", "")).strip()
                for item in sentences
                if isinstance(item, dict) and item.get("text")
            ]
            joined = "".join(parts).strip()
            if joined:
                return joined

        # 4) 多模态通用 choices 结构
        choices = container.get("choices")
        if isinstance(choices, list) and choices:
            message = choices[0].get("message", {})
            content = message.get("content")
            if isinstance(content, str) and content.strip():
                return content.strip()
            if isinstance(content, list):
                parts = [
                    str(item.get("text", "")).strip()
                    for item in content
                    if isinstance(item, dict) and item.get("text")
                ]
                joined = "".join(parts).strip()
                if joined:
                    return joined

    return ""


class BaseASR(ABC):
    """ASR 语音识别统一抽象基类。"""

    @abstractmethod
    async def transcribe(self, pcm_bytes: bytes, sample_rate: int = 16_000) -> str:
        """将一整句 16-bit PCM 语音识别为中文/多语种文本。"""


class MockASR(BaseASR):
    """无 API Key 时的本地联调兜底识别器。"""

    async def transcribe(self, pcm_bytes: bytes, sample_rate: int = 16_000) -> str:
        duration_sec = (len(pcm_bytes) / 2.0) / sample_rate
        return f"（免 Key 联调模式：已清晰收到你说的 {duration_sec:.1f} 秒语音）"


class DashScopeASR(BaseASR):
    """阿里云百炼原生多模态 ASR 适配器（适配 qwen-audio-4-asr）。

    使用内存 WAV + Base64 Data URI 直接提交，无需将录音上传到外部对象存储。
    """

    def __init__(
        self,
        *,
        endpoint_url: str,
        api_key: str,
        model: str = "qwen-audio-4-asr",
        timeout_sec: float = 20.0,
    ) -> None:
        self._endpoint_url = endpoint_url.strip()
        self._api_key = api_key
        self._model = model
        self._timeout_sec = timeout_sec

    async def transcribe(self, pcm_bytes: bytes, sample_rate: int = 16_000) -> str:
        wav_bytes = pcm16_to_wav_bytes(pcm_bytes, sample_rate=sample_rate)
        b64_wav = base64.b64encode(wav_bytes).decode("ascii")
        data_uri = f"data:audio/wav;base64,{b64_wav}"

        headers = {
            "Authorization": f"Bearer {self._api_key}",
            "Content-Type": "application/json",
            "X-DashScope-SSE": "disable",
        }
        body = {
            "model": self._model,
            "input": {
                "messages": [
                    {
                        "role": "user",
                        "content": [
                            {
                                "type": "input_audio",
                                "input_audio": {
                                    "data": data_uri,
                                },
                            }
                        ],
                    }
                ]
            },
            "parameters": {
                "format": "wav",
                "sample_rate": str(sample_rate),
                "acoustic_scene": "near_field",
            },
        }

        async with httpx.AsyncClient(timeout=self._timeout_sec) as client:
            resp = await client.post(self._endpoint_url, headers=headers, json=body)
            if resp.status_code == 400:
                print(f"[RingAgent][ASR忽略400] 短音频或无有效人声：{resp.text[:200]}")
                return ""
            resp.raise_for_status()
            payload = resp.json()
            text = extract_dashscope_asr_text(payload)
            if not text:
                print(f"[RingAgent][ASR原始响应] {str(payload)[:500]}")
            return text


class OpenAICompatibleASR(BaseASR):
    """通用 OpenAI 兼容 ASR 适配器（适配自建 Whisper 等标准服务）。"""

    def __init__(self, *, base_url: str, api_key: str, model: str, timeout_sec: float = 20.0) -> None:
        self._endpoint = base_url.rstrip("/") + "/audio/transcriptions"
        self._api_key = api_key
        self._model = model
        self._timeout_sec = timeout_sec

    async def transcribe(self, pcm_bytes: bytes, sample_rate: int = 16_000) -> str:
        wav_bytes = pcm16_to_wav_bytes(pcm_bytes, sample_rate=sample_rate)
        headers = {"Authorization": f"Bearer {self._api_key}"}
        files = {"file": ("utterance.wav", wav_bytes, "audio/wav")}
        data = {"model": self._model}

        async with httpx.AsyncClient(timeout=self._timeout_sec) as client:
            resp = await client.post(self._endpoint, headers=headers, data=data, files=files)
            resp.raise_for_status()
            payload = resp.json()
            return str(payload.get("text", "")).strip()
