"""P1 轨道 B 级联双工语音引擎适配器（PipelineVoiceAdapter）。

串联 Silero/Energy VAD -> CAM++ 声纹核验（防旁人打断与误识别）-> ASR -> 流式 LLM（按标点切句）-> 流式 TTS，
实现完整的双向实时对话、多轮记忆维护与精准说话打断（barge-in）。
"""

from __future__ import annotations

import asyncio
import time
from collections.abc import AsyncIterator, Awaitable, Callable

from app.adapters.voice.base import AudioFrame, VoiceEngineAdapter
from app.adapters.voice.pipeline.asr import BaseASR, DashScopeASR, MockASR, OpenAICompatibleASR
from app.adapters.voice.pipeline.llm import (
    BaseLLM,
    MockLLM,
    OpenAICompatibleLLM,
    UnconfiguredBrainLLM,
    split_sentences_stream,
)
from app.adapters.voice.pipeline.muse_llm import MuseLinkLLM
from app.adapters.voice.pipeline.speaker import (
    BaseSpeakerVerifier,
    SherpaSpeakerVerifier,
    VoiceprintEnrollmentController,
)
from app.adapters.voice.pipeline.tts import BaseTTS, DashScopeTTS, MockToneTTS, OpenAICompatibleTTS
from app.adapters.voice.pipeline.vad import BaseVAD, EnergyVAD, SileroSherpaVAD, compute_pcm16_rms
from app.config import Settings

AudioChunkCallback = Callable[[AudioFrame], Awaitable[None]]
TranscriptCallback = Callable[[str, str], Awaitable[None]]
InterruptCallback = Callable[[str], Awaitable[None]]


class PipelineCallSession:
    """单通电话的双向级联会话状态机（支持声纹门控打断、通话录入声纹与多轮记忆）。"""

    def __init__(
        self,
        *,
        call_id: str,
        vad: BaseVAD,
        asr: BaseASR,
        llm: BaseLLM,
        tts: BaseTTS,
        system_prompt: str,
        on_audio_frame: AudioChunkCallback,
        on_transcript: TranscriptCallback,
        on_interrupt: InterruptCallback,
        speaker_verifier: BaseSpeakerVerifier | None = None,
        enrollment_controller: VoiceprintEnrollmentController | None = None,
        voiceprint_threshold: float = 0.55,
        voiceprint_barge_in_threshold: float = 0.50,
        voiceprint_barge_in_min_ms: int = 500,
    ) -> None:
        self.call_id = call_id
        self._vad = vad
        self._asr = asr
        self._llm = llm
        self._tts = tts
        self._on_audio_frame = on_audio_frame
        self._on_transcript = on_transcript
        self._on_interrupt = on_interrupt
        self._speaker_verifier = speaker_verifier
        self._enrollment_controller = enrollment_controller
        self._voiceprint_threshold = voiceprint_threshold
        self._voiceprint_barge_in_threshold = voiceprint_barge_in_threshold
        self._voiceprint_barge_in_min_ms = float(voiceprint_barge_in_min_ms)

        self._messages: list[dict[str, str]] = [{"role": "system", "content": system_prompt}]
        self._reply_task: asyncio.Task[None] | None = None
        self._generation = 0
        self._playback_until = 0.0
        self._closed = False
        self._uplink_count = 0
        self._uplink_peak_rms = 0.0
        self._barge_in_verified = False
        self._last_vp_check_ms = -1000.0

    @property
    def is_assistant_speaking(self) -> bool:
        return (self._reply_task is not None and not self._reply_task.done()) or (
            time.monotonic() < self._playback_until
        )

    @property
    def _is_enrolling(self) -> bool:
        return (
            self._enrollment_controller is not None
            and self._enrollment_controller.active
            and self._speaker_verifier is not None
            and self._speaker_verifier.is_ready
        )

    @property
    def _is_voiceprint_active(self) -> bool:
        return (
            not self._is_enrolling
            and self._speaker_verifier is not None
            and self._speaker_verifier.is_ready
            and self._speaker_verifier.is_enrolled
        )

    async def _emit_audio_frame(self, frame: AudioFrame, generation: int) -> bool:
        """校验代次后按实时播放节奏限速下发音频帧，避免手机缓冲溢出丢帧导致电音或断续。"""
        if self._closed or generation != self._generation:
            return False

        # 维持 250~350ms 的平滑抖动缓冲：既保证首字零延迟秒播，又防止突发灌包撑爆手机队列
        lead = self._playback_until - time.monotonic()
        if lead > 0.35:
            await asyncio.sleep(lead - 0.25)
            if self._closed or generation != self._generation:
                return False

        frame_sec = (len(frame.data) / (2.0 * max(1, frame.channels))) / max(1, frame.sample_rate)
        now = time.monotonic()
        self._playback_until = max(now, self._playback_until) + frame_sec
        await self._on_audio_frame(frame)
        return True

    async def speak_greeting(self, greeting_text: str) -> None:
        """接通瞬间先播报一句开场白（同样支持被用户开口打断）。"""
        if not greeting_text or self._closed:
            return
        self._messages.append({"role": "assistant", "content": greeting_text})
        self._generation += 1
        gen = self._generation
        self._reply_task = asyncio.create_task(self._speak_single_sentence(greeting_text, gen))

    async def _speak_system_feedback(self, text: str) -> None:
        """播报系统提示音（如声纹录入进度），不写入正常对话记忆。"""
        if not text or self._closed:
            return
        need_flush = self.is_assistant_speaking
        await self.cancel_current_reply(reason="system_feedback", notify=need_flush)
        self._generation += 1
        gen = self._generation
        self._reply_task = asyncio.create_task(self._speak_single_sentence(text, gen))

    async def handle_uplink_pcm(self, pcm_bytes: bytes) -> None:
        """接收手机麦克风上行 PCM 分片，驱动 VAD 与声纹门控决定打断或切句回复。"""
        if self._closed:
            return

        rms = compute_pcm16_rms(pcm_bytes)
        self._uplink_count += 1
        if rms > self._uplink_peak_rms:
            self._uplink_peak_rms = rms
        if self._uplink_count % 20 == 0:
            print(
                f"[RingAgent][收音] call={self.call_id} 已收到 {self._uplink_count} 帧，"
                f"近期峰值音量 RMS={self._uplink_peak_rms:.0f}"
            )
            self._uplink_peak_rms = 0.0

        speaking_now = self.is_assistant_speaking
        result = self._vad.feed(pcm_bytes, assistant_speaking=speaking_now)

        # 1) 实时打断门控：启用声纹锁时必须先验明是主人才允许打断 AI，旁人说话绝不打断
        if self._is_voiceprint_active:
            if speaking_now and result.is_speech:
                if (
                    not self._barge_in_verified
                    and result.speech_ms >= self._voiceprint_barge_in_min_ms
                    and (result.speech_ms - self._last_vp_check_ms) >= 300.0
                ):
                    self._last_vp_check_ms = result.speech_ms
                    speech_pcm = self._vad.current_speech_pcm()
                    if speech_pcm and self._speaker_verifier is not None:
                        vp = await asyncio.to_thread(
                            self._speaker_verifier.verify_pcm,
                            speech_pcm,
                            threshold=self._voiceprint_barge_in_threshold,
                        )
                        if vp.is_owner:
                            self._barge_in_verified = True
                            print(
                                f"[RingAgent][打断] call={self.call_id} 声纹验证通过 "
                                f"(score={vp.score:.2f} >= {vp.threshold:.2f})，立即停止 AI 播报"
                            )
                            await self.cancel_current_reply(reason="user_barge_in", notify=True)
                        else:
                            print(
                                f"[RingAgent][声纹门控] call={self.call_id} AI 播报期间检测到非主人声音 "
                                f"(score={vp.score:.2f} < {vp.threshold:.2f})，保持播报不打断"
                            )
            elif not result.is_speech and result.speech_ms == 0.0:
                self._barge_in_verified = False
                self._last_vp_check_ms = -1000.0
        elif result.barge_in_triggered:
            print(f"[RingAgent][打断] call={self.call_id} 检测到用户插话，立即停止 AI 播报")
            await self.cancel_current_reply(reason="user_barge_in", notify=True)

        # 2) 整句切出处理：录入模式 -> 采样本；声纹锁模式 -> 整句声纹核验；常规模式 -> 直通 ASR
        if result.completed_utterance is not None:
            self._barge_in_verified = False
            self._last_vp_check_ms = -1000.0
            utterance = result.completed_utterance
            dur_sec = (len(utterance) / 2.0) / 16000.0

            if self._is_enrolling:
                await self._handle_enrollment_utterance(utterance, dur_sec)
                return

            if self._is_voiceprint_active and self._speaker_verifier is not None:
                vp = await asyncio.to_thread(
                    self._speaker_verifier.verify_pcm,
                    utterance,
                    threshold=self._voiceprint_threshold,
                )
                if not vp.is_owner:
                    print(
                        f"[RingAgent][声纹拦截] call={self.call_id} 整句 ({dur_sec:.1f}s) 非主人声音 "
                        f"(score={vp.score:.2f} < {vp.threshold:.2f})，已丢弃不送 ASR"
                    )
                    return
                print(
                    f"[RingAgent][声纹通过] call={self.call_id} 主人声音确认 "
                    f"(score={vp.score:.2f} >= {vp.threshold:.2f})，送入 ASR ({dur_sec:.1f}s)..."
                )
            else:
                print(f"[RingAgent][切句] call={self.call_id} 收到一整句语音 ({dur_sec:.1f}s)，送入 ASR...")

            need_flush = self.is_assistant_speaking
            await self.cancel_current_reply(reason="new_utterance", notify=need_flush)
            self._generation += 1
            gen = self._generation
            self._reply_task = asyncio.create_task(self._process_utterance(utterance, gen))

    async def _handle_enrollment_utterance(self, utterance: bytes, dur_sec: float) -> None:
        """通话声纹录入模式：用手机真实麦克风录入主人声纹并通过语音即时反馈进度。"""
        if self._speaker_verifier is None or self._enrollment_controller is None:
            return
        if dur_sec < 0.7:
            print(f"[RingAgent][声纹录入] 片段过短 ({dur_sec:.1f}s)，提示用户多说几个字")
            await self._speak_system_feedback("这句话稍微有点短，请再多说几个字哦。")
            return
        try:
            total_stored = await asyncio.to_thread(self._speaker_verifier.enroll_pcm, utterance)
        except Exception as exc:
            print(f"[RingAgent][声纹录入] 提取失败：{exc}")
            await self._speak_system_feedback("刚才这句没录清楚，麻烦再说一遍吧。")
            return

        captured, target, completed = self._enrollment_controller.record_success()
        print(
            f"[RingAgent][声纹录入] 已录入第 {captured}/{target} 句（库内累计 {total_stored} 条样本）"
        )
        if completed:
            await self._speak_system_feedback(
                f"搞定啦！{target} 句声纹都录入完成了，声纹锁现在立即生效，以后旁边人说话都不会打断我啦。"
            )
        else:
            await self._speak_system_feedback(f"已录入第 {captured} 句，共 {target} 句，请再随便说一句。")

    async def cancel_current_reply(self, *, reason: str = "user_barge_in", notify: bool = True) -> None:
        """立刻打断当前正在进行的 LLM/TTS 推流，并通知手机清空播放缓冲。"""
        self._generation += 1
        self._playback_until = 0.0
        task = self._reply_task
        self._reply_task = None
        if task is not None and not task.done():
            task.cancel()
            try:
                await task
            except asyncio.CancelledError:
                pass
        if notify and not self._closed:
            await self._on_interrupt(reason)

    async def close(self) -> None:
        """挂断时彻底停止推理与推流，释放内存。"""
        self._closed = True
        await self.cancel_current_reply(reason="call_ended", notify=False)
        self._vad.reset()

    async def _speak_single_sentence(self, text: str, generation: int) -> None:
        try:
            await self._on_transcript("assistant", text)
            async for frame in self._tts.synthesize_stream(text):
                if not await self._emit_audio_frame(frame, generation):
                    return
        except asyncio.CancelledError:
            raise

    async def _process_utterance(self, utterance_pcm: bytes, generation: int) -> None:
        """单轮完整对话流水线：ASR 识别 -> 流式 LLM 切句 -> 流式 TTS 播报。"""
        try:
            user_text = (await self._asr.transcribe(utterance_pcm)).strip()
            print(f"[RingAgent][ASR] 识别结果：{user_text!r}")
            if not user_text or self._closed or generation != self._generation:
                return

            await self._on_transcript("user", user_text)
            self._messages.append({"role": "user", "content": user_text})
            if len(self._messages) > 17:
                self._messages = [self._messages[0], *self._messages[-16:]]

            full_reply_parts: list[str] = []
            async for sentence in split_sentences_stream(self._llm.stream_reply(self._messages)):
                if self._closed or generation != self._generation:
                    return
                print(f"[RingAgent][LLM] 产出回复句：{sentence}")
                full_reply_parts.append(sentence)
                await self._on_transcript("assistant", sentence)
                async for frame in self._tts.synthesize_stream(sentence):
                    if not await self._emit_audio_frame(frame, generation):
                        return

            if full_reply_parts and generation == self._generation:
                self._messages.append({"role": "assistant", "content": "".join(full_reply_parts)})
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            print(f"[RingAgent][异常] 语音流水线执行失败：{exc!r}")
            if not self._closed and generation == self._generation:
                await self._on_transcript("assistant", f"[语音流水线提示] {exc}")


class PipelineVoiceAdapter(VoiceEngineAdapter):
    """根据 Settings 自动装配 Silero VAD、CAM++ 声纹锁与语音流水线的轨道 B 适配器。"""

    def __init__(
        self,
        settings: Settings,
        *,
        asr: BaseASR | None = None,
        llm: BaseLLM | None = None,
        tts: BaseTTS | None = None,
        speaker_verifier: BaseSpeakerVerifier | None = None,
    ) -> None:
        self._settings = settings
        self._asr = asr or self._build_asr(settings)
        self._llm = llm or self._build_llm(settings)
        self._tts = tts or self._build_tts(settings)
        self._enrollment_controller = VoiceprintEnrollmentController()
        self._speaker_verifier = speaker_verifier if speaker_verifier is not None else self._build_speaker_verifier(settings)
        self._silero_available, self._vad_mode_desc = self._probe_vad_mode(settings)

        has_key = bool(
            (settings.dashscope_api_key or settings.llm_api_key or settings.asr_api_key or settings.tts_api_key).strip()
        )
        vp_status = self._describe_voiceprint_status()
        print(
            f"[RingAgent][启动] ASR={type(self._asr).__name__} | "
            f"LLM={type(self._llm).__name__} | "
            f"TTS={type(self._tts).__name__} | "
            f"VAD={self._vad_mode_desc} | "
            f"声纹锁={vp_status} | "
            f"KEY={'已配置' if has_key else '未配置'}"
        )

    @property
    def name(self) -> str:
        return "pipeline"

    @property
    def speaker_verifier(self) -> BaseSpeakerVerifier | None:
        return self._speaker_verifier

    @property
    def enrollment_controller(self) -> VoiceprintEnrollmentController:
        return self._enrollment_controller

    def _describe_voiceprint_status(self) -> str:
        if not self._settings.voiceprint_enabled:
            return "已关闭"
        if self._speaker_verifier is None or not self._speaker_verifier.is_ready:
            err = getattr(self._speaker_verifier, "load_error", "模型未就绪")
            return f"未就绪({err})"
        if self._speaker_verifier.is_enrolled:
            return f"已生效(已录入 {self._speaker_verifier.enrolled_count} 句，阈值={self._settings.voiceprint_threshold})"
        return "模型已就绪(待录入主人声纹)"

    @staticmethod
    def _probe_vad_mode(settings: Settings) -> tuple[bool, str]:
        if settings.vad_provider == "energy":
            return False, f"EnergyVAD(阈值={settings.vad_energy_threshold})"
        model_path = settings.resolve_server_path(settings.silero_vad_model_path)
        if not model_path.is_file():
            return False, f"EnergyVAD(降级: 未找到 {model_path.name})"
        try:
            import sherpa_onnx  # noqa: F401
        except ImportError:
            return False, "EnergyVAD(降级: 未安装 sherpa-onnx)"
        return True, f"SileroSherpaVAD(阈值={settings.vad_silero_threshold})"

    @staticmethod
    def _build_speaker_verifier(settings: Settings) -> BaseSpeakerVerifier | None:
        if not settings.voiceprint_enabled:
            return None
        model_path = settings.resolve_server_path(settings.voiceprint_model_path)
        profile_path = settings.resolve_server_path(settings.voiceprint_profile_path)
        return SherpaSpeakerVerifier(
            model_path=model_path,
            profile_path=profile_path,
            default_threshold=settings.voiceprint_threshold,
        )

    @staticmethod
    def _build_asr(settings: Settings) -> BaseASR:
        api_key = (settings.asr_api_key or settings.dashscope_api_key or settings.llm_api_key).strip()
        if settings.asr_provider == "dashscope" and api_key and settings.dashscope_asr_url.strip():
            return DashScopeASR(
                endpoint_url=settings.dashscope_asr_url.strip(),
                api_key=api_key,
                model=settings.asr_model,
            )
        base_url = (settings.asr_base_url or settings.llm_base_url).strip()
        if settings.asr_provider == "openai_compat" and api_key and base_url:
            return OpenAICompatibleASR(base_url=base_url, api_key=api_key, model=settings.asr_model)
        return MockASR()

    @staticmethod
    def _build_llm(settings: Settings) -> BaseLLM:
        if settings.llm_provider == "muse_link":
            has_muse_target = bool(
                settings.muse_bridge_url.strip()
                or (settings.muse_link_mode == "cli" and settings.muse_cli_command.strip())
            )
            if has_muse_target:
                return MuseLinkLLM(
                    mode=settings.muse_link_mode,
                    bridge_url=settings.muse_bridge_url,
                    bearer_token=settings.muse_bridge_token,
                    chat_id=settings.muse_chat_id,
                    tool_name=settings.muse_tool_name,
                    cli_command=settings.muse_cli_command,
                )
            # 严格防夺舍：指定了 muse_link 但未配置桥接地址时，禁止静默降级为外部裸模型
            return UnconfiguredBrainLLM()
        api_key = (settings.llm_api_key or settings.dashscope_api_key).strip()
        base_url = settings.llm_base_url.strip()
        if settings.llm_provider == "openai_compat" and api_key and base_url:
            return OpenAICompatibleLLM(base_url=base_url, api_key=api_key, model=settings.llm_model)
        return MockLLM()

    @staticmethod
    def _build_tts(settings: Settings) -> BaseTTS:
        api_key = (settings.tts_api_key or settings.dashscope_api_key or settings.llm_api_key).strip()
        if settings.tts_provider == "dashscope" and api_key:
            return DashScopeTTS(
                api_key=api_key,
                model=settings.tts_model,
                voice=settings.tts_voice,
                ws_url=settings.dashscope_ws_url,
            )
        base_url = (settings.tts_base_url or settings.llm_base_url).strip()
        if settings.tts_provider == "openai_compat" and api_key and base_url:
            return OpenAICompatibleTTS(
                base_url=base_url,
                api_key=api_key,
                model=settings.tts_model,
                voice=settings.tts_voice,
            )
        return MockToneTTS()

    def _build_vad(self) -> BaseVAD:
        if self._silero_available:
            try:
                return SileroSherpaVAD(
                    model_path=self._settings.resolve_server_path(self._settings.silero_vad_model_path),
                    threshold=self._settings.vad_silero_threshold,
                    silence_ms=self._settings.vad_silence_ms,
                    barge_in_frames=self._settings.vad_barge_in_frames,
                )
            except Exception as exc:
                print(f"[RingAgent][VAD] 初始化 SileroSherpaVAD 失败，自动降级 EnergyVAD：{exc}")
        return EnergyVAD(
            energy_threshold=self._settings.vad_energy_threshold,
            silence_ms=self._settings.vad_silence_ms,
            barge_in_frames=self._settings.vad_barge_in_frames,
        )

    def create_session(
        self,
        *,
        call_id: str,
        persona_prompt: str | None,
        memory_summary: str | None,
        on_audio_frame: AudioChunkCallback,
        on_transcript: TranscriptCallback,
        on_interrupt: InterruptCallback,
    ) -> PipelineCallSession:
        """为每通新接听的电话创建独立的级联双工会话实例。"""
        base_prompt = (persona_prompt or self._settings.default_persona_prompt).strip()
        if memory_summary:
            base_prompt = f"{base_prompt}\n\n【近期记忆摘要】\n{memory_summary.strip()}"

        return PipelineCallSession(
            call_id=call_id,
            vad=self._build_vad(),
            asr=self._asr,
            llm=self._llm,
            tts=self._tts,
            system_prompt=base_prompt,
            on_audio_frame=on_audio_frame,
            on_transcript=on_transcript,
            on_interrupt=on_interrupt,
            speaker_verifier=self._speaker_verifier,
            enrollment_controller=self._enrollment_controller,
            voiceprint_threshold=self._settings.voiceprint_threshold,
            voiceprint_barge_in_threshold=self._settings.voiceprint_barge_in_threshold,
            voiceprint_barge_in_min_ms=self._settings.voiceprint_barge_in_min_ms,
        )

    async def generate_greeting_stream(
        self,
        *,
        call_id: str,
        greeting_text: str | None = None,
        persona_prompt: str | None = None,
        memory_summary: str | None = None,
    ) -> AsyncIterator[AudioFrame]:
        text = greeting_text or "喂，我在呢，有什么事直接说呀。"
        async for frame in self._tts.synthesize_stream(text):
            yield frame
