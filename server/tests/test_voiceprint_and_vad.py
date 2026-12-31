"""声纹锁与防旁人打断门控单元测试（无需下载 ONNX 模型即可离线验证核心逻辑）。"""

from __future__ import annotations

import asyncio
import math
import struct
import time

from fastapi.testclient import TestClient

from app.adapters.voice.base import AudioFrame
from app.adapters.voice.pipeline.adapter import PipelineCallSession, PipelineVoiceAdapter
from app.adapters.voice.pipeline.asr import BaseASR
from app.adapters.voice.pipeline.llm import BaseLLM
from app.adapters.voice.pipeline.speaker import (
    VoiceprintEnrollmentController,
    VoiceprintResult,
    compute_centroid,
    cosine_similarity,
    l2_normalize,
)
from app.adapters.voice.pipeline.tts import BaseTTS
from app.adapters.voice.pipeline.vad import EnergyVAD
from app.config import Settings
from app.main import create_app


def _make_tone_pcm(amplitude: int, duration_ms: int = 100, sample_rate: int = 16_000) -> bytes:
    samples = int(sample_rate * (duration_ms / 1000.0))
    buf = bytearray()
    for i in range(samples):
        val = int(amplitude * math.sin(2.0 * math.pi * 440.0 * (i / sample_rate)))
        buf.extend(struct.pack("<h", val))
    return bytes(buf)


class _StubSpeakerVerifier:
    """可控打分的测试声纹核验器。"""

    def __init__(self, *, score: float = 0.8, enrolled: bool = True) -> None:
        self.score = score
        self._enrolled_count = 3 if enrolled else 0
        self.verify_calls = 0
        self.enroll_calls = 0

    @property
    def is_ready(self) -> bool:
        return True

    @property
    def is_enrolled(self) -> bool:
        return self._enrolled_count > 0

    @property
    def enrolled_count(self) -> int:
        return self._enrolled_count

    def verify_pcm(self, pcm_bytes: bytes, *, threshold: float | None = None) -> VoiceprintResult:
        self.verify_calls += 1
        th = 0.55 if threshold is None else threshold
        return VoiceprintResult(
            is_owner=self.score >= th,
            score=self.score,
            threshold=th,
            enforced=True,
            reason="matched" if self.score >= th else "speaker_mismatch",
        )

    def enroll_pcm(self, pcm_bytes: bytes) -> int:
        self.enroll_calls += 1
        self._enrolled_count += 1
        return self._enrolled_count

    def clear_enrollment(self) -> None:
        self._enrolled_count = 0


class _SpyASR(BaseASR):
    def __init__(self) -> None:
        self.calls = 0

    async def transcribe(self, pcm_bytes: bytes, sample_rate: int = 16_000) -> str:
        self.calls += 1
        return "主人说的话"


class _StubLLM(BaseLLM):
    async def stream_reply(self, messages: list[dict[str, str]]):
        yield "收到啦。"


class _StubTTS(BaseTTS):
    async def synthesize_stream(self, text: str):
        yield AudioFrame(data=_make_tone_pcm(1000, 400), sample_rate=16_000, channels=1)


def test_voiceprint_vector_math() -> None:
    """验证声纹向量 L2 归一化、质心聚合与余弦相似度计算准确。"""
    v1 = l2_normalize([3.0, 4.0, 0.0])
    v2 = l2_normalize([3.0, 4.0, 0.1])
    other = l2_normalize([-4.0, 3.0, 0.0])

    centroid = compute_centroid([v1, v2])
    assert cosine_similarity(v1, centroid) > 0.99
    assert cosine_similarity(other, centroid) < 0.05


def test_bystander_neither_interrupts_nor_triggers_asr() -> None:
    """验证旁人说话（声纹不匹配）时，既不打断正在播报的 AI，也不把语音送入 ASR。"""
    async def _run() -> None:
        verifier = _StubSpeakerVerifier(score=0.21, enrolled=True)
        asr = _SpyASR()
        interrupts: list[str] = []

        async def _on_audio(_frame: AudioFrame) -> None:
            return None

        async def _on_transcript(_role: str, _text: str) -> None:
            return None

        async def _on_interrupt(reason: str) -> None:
            interrupts.append(reason)

        session = PipelineCallSession(
            call_id="call_vp_bystander",
            vad=EnergyVAD(energy_threshold=400, silence_ms=300, barge_in_frames=2, min_utterance_ms=200),
            asr=asr,
            llm=_StubLLM(),
            tts=_StubTTS(),
            system_prompt="你是灵响",
            on_audio_frame=_on_audio,
            on_transcript=_on_transcript,
            on_interrupt=_on_interrupt,
            speaker_verifier=verifier,
            voiceprint_threshold=0.55,
            voiceprint_barge_in_threshold=0.50,
            voiceprint_barge_in_min_ms=500,
        )
        # 模拟 AI 正在播报中
        session._playback_until = time.monotonic() + 5.0

        loud = _make_tone_pcm(amplitude=4000, duration_ms=100)
        quiet = _make_tone_pcm(amplitude=0, duration_ms=100)
        for _ in range(6):
            await session.handle_uplink_pcm(loud)
        for _ in range(4):
            await session.handle_uplink_pcm(quiet)

        await asyncio.sleep(0.05)
        assert interrupts == []
        assert asr.calls == 0
        assert verifier.verify_calls >= 2
        await session.close()

    asyncio.run(_run())


def test_owner_voice_interrupts_ai_and_reaches_asr() -> None:
    """验证主人说话（声纹达标）时，超过 500ms 立即打断 AI 播报，并在说完后正常送入 ASR。"""
    async def _run() -> None:
        verifier = _StubSpeakerVerifier(score=0.82, enrolled=True)
        asr = _SpyASR()
        interrupts: list[str] = []

        async def _on_audio(_frame: AudioFrame) -> None:
            return None

        async def _on_transcript(_role: str, _text: str) -> None:
            return None

        async def _on_interrupt(reason: str) -> None:
            interrupts.append(reason)

        session = PipelineCallSession(
            call_id="call_vp_owner",
            vad=EnergyVAD(energy_threshold=400, silence_ms=300, barge_in_frames=2, min_utterance_ms=200),
            asr=asr,
            llm=_StubLLM(),
            tts=_StubTTS(),
            system_prompt="你是灵响",
            on_audio_frame=_on_audio,
            on_transcript=_on_transcript,
            on_interrupt=_on_interrupt,
            speaker_verifier=verifier,
            voiceprint_threshold=0.55,
            voiceprint_barge_in_threshold=0.50,
            voiceprint_barge_in_min_ms=500,
        )
        session._playback_until = time.monotonic() + 5.0

        loud = _make_tone_pcm(amplitude=4000, duration_ms=100)
        quiet = _make_tone_pcm(amplitude=0, duration_ms=100)
        for _ in range(6):
            await session.handle_uplink_pcm(loud)
        assert interrupts == ["user_barge_in"]

        for _ in range(4):
            await session.handle_uplink_pcm(quiet)
        await asyncio.sleep(0.05)
        assert asr.calls == 1
        await session.close()

    asyncio.run(_run())


def test_phone_call_enrollment_mode_and_http_routes() -> None:
    """验证通过 HTTP 接口开启通话录入模式后，连续说 2 句自动录入并关闭录入模式。"""
    verifier = _StubSpeakerVerifier(score=0.85, enrolled=False)
    settings = Settings(
        voice_adapter="pipeline",
        vad_provider="energy",
        voiceprint_enabled=True,
        call_history_path="",
        dashscope_api_key="",
        asr_api_key="",
        llm_api_key="",
        tts_api_key="",
    )
    adapter = PipelineVoiceAdapter(
        settings=settings,
        asr=_SpyASR(),
        llm=_StubLLM(),
        tts=_StubTTS(),
        speaker_verifier=verifier,
    )
    app = create_app(settings=settings, voice_adapter=adapter)
    client = TestClient(app)

    # 公网安全红线：未携带鉴权凭据必须被 401 拦截
    assert client.get("/api/v1/voiceprint/status").status_code == 401
    assert client.delete("/api/v1/voiceprint").status_code == 401

    auth_headers = {"X-Device-Token": settings.device_tokens}
    st = client.get("/api/v1/voiceprint/status", headers=auth_headers)
    assert st.status_code == 200
    assert st.json()["voiceprint_ready"] is True
    assert st.json()["voiceprint_enrolled"] is False

    start_resp = client.post("/api/v1/voiceprint/enroll/start?samples=2&reset=true", headers=auth_headers)
    assert start_resp.status_code == 200
    assert adapter.enrollment_controller.active is True

    async def _speak_two_sentences() -> list[tuple[str, str]]:
        transcripts: list[tuple[str, str]] = []

        async def _on_audio(_frame: AudioFrame) -> None:
            return None

        async def _on_transcript(role: str, text: str) -> None:
            transcripts.append((role, text))

        async def _on_interrupt(_reason: str) -> None:
            return None

        session = adapter.create_session(
            call_id="call_enroll",
            persona_prompt=None,
            memory_summary=None,
            on_audio_frame=_on_audio,
            on_transcript=_on_transcript,
            on_interrupt=_on_interrupt,
        )
        # 替换为一个更快的测试用 VAD
        session._vad = EnergyVAD(energy_threshold=400, silence_ms=300, barge_in_frames=2, min_utterance_ms=200)
        loud = _make_tone_pcm(amplitude=4000, duration_ms=100)
        quiet = _make_tone_pcm(amplitude=0, duration_ms=100)

        for _sentence in range(2):
            for _ in range(9):  # 0.9s，大于 0.7s 最短录入要求
                await session.handle_uplink_pcm(loud)
            for _ in range(4):
                await session.handle_uplink_pcm(quiet)
            await asyncio.sleep(0.05)

        await session.close()
        return transcripts

    transcripts = asyncio.run(_speak_two_sentences())
    assert verifier.enroll_calls == 2
    assert verifier.is_enrolled is True
    assert adapter.enrollment_controller.active is False
    assert any("声纹锁现在立即生效" in text for _role, text in transcripts)


def test_voiceprint_pcm_upload_endpoint() -> None:
    """验证安卓 App 通过 POST /api/v1/voiceprint/enroll/pcm 直传 PCM 录入与清空闭环。"""
    verifier = _StubSpeakerVerifier(score=0.85, enrolled=False)
    settings = Settings(
        voice_adapter="pipeline",
        vad_provider="energy",
        voiceprint_enabled=True,
        call_history_path="",
        dashscope_api_key="",
        asr_api_key="",
        llm_api_key="",
        tts_api_key="",
    )
    adapter = PipelineVoiceAdapter(
        settings=settings,
        asr=_SpyASR(),
        llm=_StubLLM(),
        tts=_StubTTS(),
        speaker_verifier=verifier,
    )
    app = create_app(settings=settings, voice_adapter=adapter)
    client = TestClient(app)
    auth_headers = {"Authorization": f"Bearer {settings.mcp_bearer_token}"}

    # 过短音频应返回 400
    too_short = _make_tone_pcm(amplitude=3000, duration_ms=300)
    bad = client.post(
        "/api/v1/voiceprint/enroll/pcm",
        content=too_short,
        headers={**auth_headers, "Content-Type": "application/octet-stream"},
    )
    assert bad.status_code == 400

    # 正常 1.2s PCM 应成功录入
    valid_pcm = _make_tone_pcm(amplitude=3000, duration_ms=1200)
    ok = client.post(
        "/api/v1/voiceprint/enroll/pcm",
        content=valid_pcm,
        headers={**auth_headers, "Content-Type": "application/octet-stream"},
    )
    assert ok.status_code == 200
    assert ok.json()["enrolled_count"] == 1

    # 清空接口应归零
    cleared = client.delete("/api/v1/voiceprint", headers=auth_headers)
    assert cleared.status_code == 200
    assert verifier.enrolled_count == 0
