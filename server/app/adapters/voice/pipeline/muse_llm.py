"""Meta Muse 大脑桥接适配器（MuseLinkLLM）。

将手机通话中经 ASR 转写出的文本转发给已配对的云端 Muse Agent（通过 Muse Gadget Link
本地桥接 / muse-mcp HTTP 接口，或 Linux 端 musegadget CLI），并将 Muse 的真实回复
流式送入后续切句器与自定义音色 TTS，从而同时获得：
1. Muse 完整的长期记忆、人设灵魂与工具能力；
2. 灵响 RingAgent 本地的自定义克隆音色（如流萤/三玖）与全双工打断体验。
"""

from __future__ import annotations

import asyncio
import json
import shlex
from collections.abc import AsyncIterator
from typing import Any

import httpx

from app.adapters.voice.pipeline.llm import BaseLLM


def extract_muse_reply_text(payload: Any) -> str:
    """兼容解析 MCP JSON-RPC 2.0 响应或通用 Muse Link HTTP 桥接响应中的纯文本回复。"""
    if not isinstance(payload, dict):
        return ""

    # 1) 标准 MCP JSON-RPC 2.0: {"jsonrpc": "2.0", "id": 1, "result": {"content": [{"type": "text", "text": "..."}]}}
    result = payload.get("result")
    if isinstance(result, dict):
        if result.get("isError"):
            return ""
        content = result.get("content")
        if isinstance(content, list):
            parts = [
                str(item.get("text", "")).strip()
                for item in content
                if isinstance(item, dict) and item.get("text")
            ]
            joined = "\n".join(parts).strip()
            if joined:
                return joined
        for key in ("reply", "text", "message", "output"):
            val = result.get(key)
            if isinstance(val, str) and val.strip():
                return val.strip()

    # 2) 轻量 HTTP 桥接直出 JSON: {"reply": "..."} 或 {"text": "..."}
    for key in ("reply", "text", "message", "content"):
        val = payload.get(key)
        if isinstance(val, str) and val.strip():
            return val.strip()

    return ""


class MuseLinkLLM(BaseLLM):
    """通过 Muse Gadget Link / muse-mcp 桥接或 CLI 对接真实 Muse 大脑的 LLM 适配器。"""

    def __init__(
        self,
        *,
        mode: str = "mcp_http",
        bridge_url: str = "",
        bearer_token: str = "",
        chat_id: str = "",
        tool_name: str = "muse_chat_ask",
        cli_command: str = "",
        voice_hint: str = "（当前正在实时语音通话，请用自然简洁的口语回复，控制在1到3句话内，不要输出Markdown符号）",
        timeout_sec: float = 45.0,
    ) -> None:
        self._mode = mode.strip().lower()
        self._bridge_url = bridge_url.strip()
        self._bearer_token = bearer_token.strip()
        self._chat_id = chat_id.strip()
        self._tool_name = tool_name.strip() or "muse_chat_ask"
        self._cli_command = cli_command.strip()
        self._voice_hint = voice_hint.strip()
        self._timeout_sec = timeout_sec

    def _build_user_prompt(self, messages: list[dict[str, str]]) -> str:
        """提取最新一轮用户说话内容，并按需附加语音通话口语化提示。"""
        last_user = ""
        for msg in reversed(messages):
            if msg.get("role") == "user" and msg.get("content"):
                last_user = msg["content"].strip()
                break
        if not last_user:
            return ""
        if self._voice_hint:
            return f"{self._voice_hint}\n{last_user}"
        return last_user

    async def stream_reply(self, messages: list[dict[str, str]]) -> AsyncIterator[str]:
        prompt_text = self._build_user_prompt(messages)
        if not prompt_text:
            return

        if self._mode == "cli" and self._cli_command:
            async for piece in self._stream_via_cli(prompt_text):
                yield piece
            return

        if not self._bridge_url:
            raise RuntimeError("未配置 MUSE_BRIDGE_URL，无法连接 Muse Link 桥接服务")

        reply_text = await self._ask_via_http(prompt_text)
        if reply_text:
            yield reply_text

    async def _ask_via_http(self, prompt_text: str) -> str:
        """调用 muse-mcp (JSON-RPC 2.0) 或通用 Muse Link HTTP 桥接端点获取回复。"""
        headers: dict[str, str] = {"Content-Type": "application/json"}
        if self._bearer_token:
            headers["Authorization"] = f"Bearer {self._bearer_token}"

        if self._mode == "http_json":
            body: dict[str, Any] = {"text": prompt_text, "chat": self._chat_id, "session_id": self._chat_id}
        else:
            # 默认使用标准 MCP JSON-RPC 2.0 tools/call（兼容 niclydon/muse-mcp 的 muse_chat_ask）
            arguments: dict[str, Any] = {"text": prompt_text}
            if self._chat_id:
                arguments["chat"] = self._chat_id
            body = {
                "jsonrpc": "2.0",
                "id": 1,
                "method": "tools/call",
                "params": {
                    "name": self._tool_name,
                    "arguments": arguments,
                },
            }

        async with httpx.AsyncClient(timeout=self._timeout_sec) as client:
            resp = await client.post(self._bridge_url, headers=headers, json=body)
            resp.raise_for_status()
            payload = resp.json()
            if isinstance(payload, dict) and payload.get("error"):
                raise RuntimeError(f"Muse 桥接返回错误：{payload['error']}")
            return extract_muse_reply_text(payload)

    async def _stream_via_cli(self, prompt_text: str) -> AsyncIterator[str]:
        """在 Linux 主机直接调用已配对的 musegadget CLI 子进程流式读取回复。"""
        argv = shlex.split(self._cli_command)
        argv.append(prompt_text)
        proc = await asyncio.create_subprocess_exec(
            *argv,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
        )
        assert proc.stdout is not None
        try:
            while True:
                line = await asyncio.wait_for(proc.stdout.readline(), timeout=self._timeout_sec)
                if not line:
                    break
                text = line.decode("utf-8", errors="ignore").strip()
                if not text:
                    continue
                # 兼容 JSON 行输出或纯文本流输出
                if text.startswith("{") and text.endswith("}"):
                    try:
                        parsed = json.loads(text)
                        extracted = extract_muse_reply_text(parsed)
                        if extracted:
                            yield extracted
                            continue
                    except ValueError:
                        pass
                yield text
        finally:
            if proc.returncode is None:
                proc.terminate()
                await proc.wait()
