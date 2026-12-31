"""流式对话大脑（LLM）适配器与按标点实时切句器。

支持所有 OpenAI 兼容的 /chat/completions 流式接口（阿里云百炼 Qwen、DeepSeek、本地 Ollama/vLLM）。
通过流式按标点切句，AI 刚吐出第一句话就能立刻送进 TTS 合成播放，大幅压低首句响应延迟。
"""

from __future__ import annotations

import json
from abc import ABC, abstractmethod
from collections.abc import AsyncIterator

import httpx

# 触发立即送入 TTS 合成的句末标点集合
_SENTENCE_ENDINGS = set("。！？；!?;…\n")


async def split_sentences_stream(
    token_stream: AsyncIterator[str],
    *,
    min_chars: int = 6,
) -> AsyncIterator[str]:
    """将流式吐出的零碎 token 实时聚合成自然完整的短句。"""
    buf = ""
    async for piece in token_stream:
        if not piece:
            continue
        buf += piece
        while True:
            cut_idx = -1
            for idx, ch in enumerate(buf):
                if ch in _SENTENCE_ENDINGS and idx + 1 >= min_chars:
                    cut_idx = idx + 1
                    break
            if cut_idx == -1:
                break
            sentence = buf[:cut_idx].strip()
            buf = buf[cut_idx:]
            if sentence:
                yield sentence

    tail = buf.strip()
    if tail:
        yield tail


class BaseLLM(ABC):
    """对话大脑统一抽象基类。"""

    @abstractmethod
    async def stream_reply(self, messages: list[dict[str, str]]) -> AsyncIterator[str]:
        """根据多轮对话上下文流式产出回复文本片段。"""
        yield  # pragma: no cover


class MockLLM(BaseLLM):
    """无 API Key 时的本地免 Key 通道测试回复器（仅用于语音链路自检）。"""

    async def stream_reply(self, messages: list[dict[str, str]]) -> AsyncIterator[str]:
        last_user = ""
        for msg in reversed(messages):
            if msg.get("role") == "user":
                last_user = msg.get("content", "")
                break
        yield f"通道测试模式已收到：{last_user}。"
        yield "当前未连接云端主控大脑，仅验证收音与播报链路正常。"


class UnconfiguredBrainLLM(BaseLLM):
    """防替身兜底大脑：当主脑模式指向 muse_link 但桥接未就绪时，明确提示而非静默切换裸模型。"""

    def __init__(self, reason: str = "尚未配置云端主控大脑桥接地址（MUSE_BRIDGE_URL）") -> None:
        self._reason = reason

    async def stream_reply(self, messages: list[dict[str, str]]) -> AsyncIterator[str]:
        _ = messages
        yield f"语音通道已连通，但当前未连上云端主控大脑：{self._reason}。为防止被其他模型替代回复，请先完成主脑桥接配置。"


class OpenAICompatibleLLM(BaseLLM):
    """通用 OpenAI 兼容流式 LLM 适配器（默认适配阿里云百炼 Qwen，可无缝切 DeepSeek/本地模型）。"""

    def __init__(self, *, base_url: str, api_key: str, model: str, timeout_sec: float = 30.0) -> None:
        self._endpoint = base_url.rstrip("/") + "/chat/completions"
        self._api_key = api_key
        self._model = model
        self._timeout_sec = timeout_sec

    async def stream_reply(self, messages: list[dict[str, str]]) -> AsyncIterator[str]:
        headers = {
            "Authorization": f"Bearer {self._api_key}",
            "Content-Type": "application/json",
        }
        body = {
            "model": self._model,
            "messages": messages,
            "stream": True,
            "temperature": 0.7,
        }

        async with httpx.AsyncClient(timeout=self._timeout_sec) as client:
            async with client.stream("POST", self._endpoint, headers=headers, json=body) as resp:
                resp.raise_for_status()
                async for line in resp.aiter_lines():
                    if not line or not line.startswith("data:"):
                        continue
                    data_str = line[5:].strip()
                    if data_str == "[DONE]":
                        break
                    try:
                        chunk = json.loads(data_str)
                        delta = chunk["choices"][0]["delta"]
                        content = delta.get("content")
                        if content:
                            yield str(content)
                    except (KeyError, IndexError, ValueError):
                        continue
