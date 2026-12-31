"""P1 轨道 B 级联双工语音流水线自动化测试（VAD、流式切句、上行收音与打断）。"""

from __future__ import annotations

import asyncio
import base64
import json
import math
import struct
import time

from fastapi.testclient import TestClient

from app.adapters.voice.pipeline.asr import extract_dashscope_asr_text
from app.adapters.voice.pipeline.llm import split_sentences_stream
from app.adapters.voice.pipeline.vad import EnergyVAD
from app.config import Settings
from app.gateway.security import compute_webhook_signature
from app.main import create_app


def _make_tone_pcm(amplitude: int, duration_ms: int = 100, sample_rate: int = 16_000) -> bytes:
    """生成指定振幅与时长的 16kHz 单声道 PCM 帧（用于模拟人声或静音）。"""
    samples = int(sample_rate * (duration_ms / 1000.0))
    buf = bytearray()
    for i in range(samples):
        val = int(amplitude * math.sin(2.0 * math.pi * 440.0 * (i / sample_rate)))
        buf.extend(struct.pack("<h", val))
    return bytes(buf)


def test_energy_vad_barge_in_and_utterance_segmentation() -> None:
    """验证 VAD 能准确识别连续人声触发打断，并在静音 700ms 后切出完整一句。"""
    vad = EnergyVAD(energy_threshold=500, silence_ms=300, barge_in_frames=2, min_utterance_ms=200)
    loud = _make_tone_pcm(amplitude=4000, duration_ms=100)
    quiet = _make_tone_pcm(amplitude=0, duration_ms=100)

    r1 = vad.feed(loud, assistant_speaking=True)
    assert r1.is_speech and not r1.barge_in_triggered

    r2 = vad.feed(loud, assistant_speaking=True)
    assert r2.is_speech and r2.barge_in_triggered

    # 额外 1 帧说话后，喂入 3 帧 100ms 静音应切出完整一句
    vad.feed(loud, assistant_speaking=False)
    assert vad.feed(quiet).completed_utterance is None
    assert vad.feed(quiet).completed_utterance is None
    done = vad.feed(quiet)
    assert done.completed_utterance is not None
    assert len(done.completed_utterance) > 6000


def test_sentence_splitter_streams_chinese_clauses() -> None:
    """验证流式按标点切句器能在第一句结束时立刻产出，无需等待全文结束。"""
    async def _fake_tokens():
        for tok in ["你好", "呀，今", "天天气", "真不错！", "要出门", "散步吗？"]:
            yield tok

    async def _collect() -> list[str]:
        return [s async for s in split_sentences_stream(_fake_tokens(), min_chars=4)]

    sentences = asyncio.run(_collect())
    assert sentences == ["你好呀，今天天气真不错！", "要出门散步吗？"]


def test_p1_duplex_pipeline_uplink_transcript_and_reply() -> None:
    """验证 P1 免 Key 兜底全双工链路：接听开场白 -> 手机上传人声+静音 -> 收到字幕与回复音频。"""
    settings = Settings(
        webhook_secret="p1-test-secret",
        device_tokens="p1-device-token",
        voice_adapter="pipeline",
        vad_provider="energy",
        voiceprint_enabled=False,
        call_history_path="",
        dashscope_api_key="",
        asr_api_key="",
        llm_api_key="",
        tts_api_key="",
        vad_energy_threshold=500,
        vad_silence_ms=300,
        vad_barge_in_frames=2,
    )
    app = create_app(settings=settings)
    client = TestClient(app)

    def _env(event_type: str, payload: dict) -> dict:
        return {
            "v": "1.0",
            "id": f"m_{event_type}_{int(time.time() * 1000)}",
            "ts": int(time.time() * 1000),
            "type": event_type,
            "payload": payload,
        }

    with client.websocket_connect("/ws/v1/device") as ws:
        ws.send_json(_env("auth.hello", {"device_id": "ace3", "token": "p1-device-token"}))
        assert ws.receive_json()["type"] == "auth.ok"

        body = json.dumps({"device_id": "ace3", "caller_name": "念念", "greeting_text": "你好呀"}).encode("utf-8")
        ts = str(int(time.time()))
        headers = {
            "Content-Type": "application/json",
            "X-OBC-Timestamp": ts,
            "X-OBC-Signature": compute_webhook_signature(settings.webhook_secret, ts, body),
        }
        resp = client.post("/api/v1/trigger/call", content=body, headers=headers)
        assert resp.status_code == 202
        call_id = resp.json()["call_id"]

        assert ws.receive_json()["type"] == "call.invite"
        ws.send_json(_env("call.accept", {"call_id": call_id}))

        # 消费开场白字幕与音频分片
        first_msg = ws.receive_json()
        assert first_msg["type"] == "call.transcript"
        assert first_msg["payload"]["role"] == "assistant"

        # 模拟用户说话 300ms + 静音 400ms，触发 VAD 切句 -> MockASR -> MockLLM -> MockToneTTS
        loud_b64 = base64.b64encode(_make_tone_pcm(4000, 100)).decode("ascii")
        quiet_b64 = base64.b64encode(_make_tone_pcm(0, 100)).decode("ascii")
        for seq in range(3):
            ws.send_json(
                _env(
                    "audio.uplink",
                    {
                        "call_id": call_id,
                        "seq": seq,
                        "encoding": "pcm_s16le",
                        "sample_rate": 16000,
                        "channels": 1,
                        "data_b64": loud_b64,
                    },
                )
            )
        for seq in range(3, 7):
            ws.send_json(
                _env(
                    "audio.uplink",
                    {
                        "call_id": call_id,
                        "seq": seq,
                        "encoding": "pcm_s16le",
                        "sample_rate": 16000,
                        "channels": 1,
                        "data_b64": quiet_b64,
                    },
                )
            )

        # 验证能收到用户转写字幕、AI 回复字幕以及回复音频分片
        seen_user_transcript = False
        seen_assistant_reply = False
        seen_reply_audio = False
        for _ in range(40):
            msg = ws.receive_json()
            if msg["type"] == "call.transcript" and msg["payload"]["role"] == "user":
                seen_user_transcript = True
            elif msg["type"] == "call.transcript" and msg["payload"]["role"] == "assistant" and seen_user_transcript:
                seen_assistant_reply = True
            elif msg["type"] == "audio.chunk" and seen_assistant_reply:
                seen_reply_audio = True
                break

        assert seen_user_transcript
        assert seen_assistant_reply
        assert seen_reply_audio

        ws.send_json(_env("call.end", {"call_id": call_id}))


def test_extract_dashscope_asr_text() -> None:
    """验证百炼多模态 ASR 响应解析同时兼容列表 content 与字符串 content。"""
    list_payload = {
        "output": {
            "choices": [
                {
                    "message": {
                        "role": "assistant",
                        "content": [{"text": "今天天气"}, {"text": "怎么样？"}],
                    }
                }
            ]
        }
    }
    assert extract_dashscope_asr_text(list_payload) == "今天天气怎么样？"

    str_payload = {
        "output": {
            "choices": [{"message": {"role": "assistant", "content": "  你好念念  "}}]
        }
    }
    assert extract_dashscope_asr_text(str_payload) == "你好念念"

    assert extract_dashscope_asr_text({"output": {"text": "兜底文本"}}) == "兜底文本"
    assert (
        extract_dashscope_asr_text(
            {
                "output": {
                    "sentences": [
                        {"sentence_id": 1, "text": "你好，"},
                        {"sentence_id": 2, "text": "你是什么AI？"},
                    ]
                }
            }
        )
        == "你好，你是什么AI？"
    )
    assert (
        extract_dashscope_asr_text(
            {
                "sentence": {"sentence_id": 1, "text": "你是什么 AI 啊？"},
                "text": "你是什么 AI 啊？",
                "request_id": "req-123",
            }
        )
        == "你是什么 AI 啊？"
    )
    assert extract_dashscope_asr_text({}) == ""
