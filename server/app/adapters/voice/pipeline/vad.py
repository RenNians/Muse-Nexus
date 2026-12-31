"""语音活动检测器（支持纯 Python EnergyVAD 与 sherpa-onnx Silero Neural VAD）。

核心职责：
1. 实时识别上行 16kHz / 16-bit 单声道 PCM 音频中的人声起止；
2. 暴露当前正在说话的 PCM 缓冲（current_speech_pcm），供 CAM++ 声纹模块做实时防误打断门控；
3. 静音超过阈值时长后切出完整一句 PCM 音频交给声纹核验与 ASR。
"""

from __future__ import annotations

import array
from collections import deque
from dataclasses import dataclass
import math
from pathlib import Path
import struct
from typing import Protocol


@dataclass(frozen=True)
class VadResult:
    """单帧输入后的端点检测结果。"""

    is_speech: bool
    barge_in_triggered: bool = False
    completed_utterance: bytes | None = None
    speech_ms: float = 0.0


class BaseVAD(Protocol):
    """统一 VAD 协议，屏蔽 EnergyVAD 与 SileroSherpaVAD 差异。"""

    def reset(self) -> None: ...

    def current_speech_pcm(self) -> bytes: ...

    def feed(self, pcm_chunk: bytes, *, assistant_speaking: bool = False) -> VadResult: ...


def compute_pcm16_rms(pcm_bytes: bytes) -> float:
    """计算 16-bit 小端有符号 PCM 字节流的 RMS 能量值（0 ~ 32768）。"""
    sample_count = len(pcm_bytes) // 2
    if sample_count == 0:
        return 0.0
    samples = struct.unpack(f"<{sample_count}h", pcm_bytes[: sample_count * 2])
    mean_square = sum(s * s for s in samples) / sample_count
    return math.sqrt(mean_square)


def _float_samples_to_pcm16(samples: list[float]) -> bytes:
    """将 [-1.0, 1.0] 浮点音频采样转回 16-bit 小端 PCM 字节流。"""
    if not samples:
        return b""
    arr = array.array(
        "h",
        (max(-32768, min(32767, int(round(s * 32767.0)))) for s in samples),
    )
    return arr.tobytes()


class EnergyVAD:
    """零外部依赖的轻量能量 VAD（默认兜底与单元测试使用）。"""

    def __init__(
        self,
        *,
        sample_rate: int = 16_000,
        energy_threshold: int = 120,
        silence_ms: int = 700,
        barge_in_frames: int = 3,
        min_utterance_ms: int = 300,
        pre_roll_frames: int = 2,
    ) -> None:
        self._sample_rate = sample_rate
        self._energy_threshold = energy_threshold
        self._silence_ms = silence_ms
        self._barge_in_frames = barge_in_frames
        # 仅统计真实人声帧累计时长，排除预卷与句尾静音，避免 100ms 杂音/回声尖峰误触发切句
        self._min_speech_ms = float(min_utterance_ms)

        # 保留开口前 2 帧缓冲，避免句首轻声字被截断
        self._pre_roll: deque[bytes] = deque(maxlen=max(0, pre_roll_frames))
        self._buffer = bytearray()
        self._in_speech = False
        self._speech_ms = 0.0
        self._consecutive_speech_frames = 0
        self._silence_acc_ms = 0.0
        self._barge_in_sent = False

    def reset(self) -> None:
        """重置当前缓冲状态（用于通话结束或手动复位）。"""
        self._pre_roll.clear()
        self._buffer.clear()
        self._in_speech = False
        self._speech_ms = 0.0
        self._consecutive_speech_frames = 0
        self._silence_acc_ms = 0.0
        self._barge_in_sent = False

    def current_speech_pcm(self) -> bytes:
        """返回当前尚未切句的进行中人声缓冲，用于实时声纹核验。"""
        return bytes(self._buffer) if self._in_speech else b""

    def feed(self, pcm_chunk: bytes, *, assistant_speaking: bool = False) -> VadResult:
        """喂入一帧上行 PCM，返回是否触发打断以及是否切出完整一句。"""
        if not pcm_chunk:
            return VadResult(is_speech=False)

        frame_ms = (len(pcm_chunk) / 2.0) / self._sample_rate * 1000.0
        rms = compute_pcm16_rms(pcm_chunk)
        # AI 播报期间适当抬高人声门槛（2.5倍），过滤手机外放残余回声，同时允许用户正常开口打断
        active_threshold = self._energy_threshold * 2.5 if assistant_speaking else self._energy_threshold
        is_speech = rms >= active_threshold
        barge_in = False

        if is_speech:
            if not self._in_speech and self._pre_roll:
                for pre_chunk in self._pre_roll:
                    self._buffer.extend(pre_chunk)
                self._pre_roll.clear()
            self._consecutive_speech_frames += 1
            self._speech_ms += frame_ms
            self._silence_acc_ms = 0.0
            self._in_speech = True
            self._buffer.extend(pcm_chunk)

            # AI 正在说话且连续命中 N 帧人声，立刻触发打断（每段说话只触发一次）
            if assistant_speaking and not self._barge_in_sent and self._consecutive_speech_frames >= self._barge_in_frames:
                barge_in = True
                self._barge_in_sent = True
            return VadResult(is_speech=True, barge_in_triggered=barge_in, speech_ms=self._speech_ms)

        # 当前帧为静音
        self._consecutive_speech_frames = 0
        if not self._in_speech:
            self._pre_roll.append(pcm_chunk)
            return VadResult(is_speech=False)

        # 仍在句尾缓冲窗口内，保留尾音避免吞字
        self._buffer.extend(pcm_chunk)
        self._silence_acc_ms += frame_ms

        if self._silence_acc_ms >= self._silence_ms:
            utterance = bytes(self._buffer)
            speech_ms = self._speech_ms
            self.reset()
            if speech_ms >= self._min_speech_ms:
                return VadResult(is_speech=False, completed_utterance=utterance, speech_ms=speech_ms)

        return VadResult(is_speech=False, speech_ms=self._speech_ms)


class SileroSherpaVAD:
    """基于 sherpa-onnx 的 Silero Neural VAD 实时端点检测器。

    相比纯能量阈值：
    - 能准确区分轻声人声与环境白噪/键盘声/风声，收音与切句更稳；
    - 内部自动按 Silero 要求的 512 采样窗口（32ms）切块推理，兼容任意上行帧长。
    """

    def __init__(
        self,
        *,
        model_path: Path,
        sample_rate: int = 16_000,
        threshold: float = 0.5,
        silence_ms: int = 700,
        min_speech_ms: int = 250,
        max_speech_sec: float = 20.0,
        barge_in_frames: int = 3,
        pre_roll_frames: int = 2,
    ) -> None:
        if not model_path.is_file():
            raise FileNotFoundError(f"未找到 Silero VAD 模型文件：{model_path}")

        import sherpa_onnx  # type: ignore[import-not-found]

        self._sample_rate = sample_rate
        self._barge_in_frames = barge_in_frames
        self._window_size = 512

        silero_cfg = sherpa_onnx.SileroVadModelConfig(
            model=str(model_path),
            threshold=threshold,
            min_silence_duration=max(0.2, silence_ms / 1000.0),
            min_speech_duration=max(0.1, min_speech_ms / 1000.0),
            max_speech_duration=max_speech_sec,
            window_size=self._window_size,
        )
        vad_cfg = sherpa_onnx.VadModelConfig(
            silero_vad=silero_cfg,
            sample_rate=sample_rate,
            num_threads=1,
            provider="cpu",
            debug=False,
        )
        self._vad = sherpa_onnx.VoiceActivityDetector(vad_cfg, buffer_size_in_seconds=30.0)

        self._float_residual: list[float] = []
        self._pre_roll: deque[bytes] = deque(maxlen=max(0, pre_roll_frames))
        self._active_speech_pcm = bytearray()
        self._in_speech = False
        self._speech_ms = 0.0
        self._consecutive_speech_frames = 0
        self._barge_in_sent = False

    def reset(self) -> None:
        """重置 Silero VAD 内部状态与本地缓冲。"""
        self._vad.reset()
        self._float_residual.clear()
        self._pre_roll.clear()
        self._active_speech_pcm.clear()
        self._in_speech = False
        self._speech_ms = 0.0
        self._consecutive_speech_frames = 0
        self._barge_in_sent = False

    def current_speech_pcm(self) -> bytes:
        """返回当前正在说话的 PCM16 缓冲，供 AI 播报期间做实时声纹打断校验。"""
        return bytes(self._active_speech_pcm) if self._active_speech_pcm else b""

    def feed(self, pcm_chunk: bytes, *, assistant_speaking: bool = False) -> VadResult:
        """喂入一帧上行 PCM，驱动 Silero Neural VAD 推理并输出打断或完整句。"""
        if not pcm_chunk:
            return VadResult(is_speech=False)

        sample_count = len(pcm_chunk) // 2
        if sample_count == 0:
            return VadResult(is_speech=False)

        frame_ms = (sample_count / float(self._sample_rate)) * 1000.0
        arr = array.array("h")
        arr.frombytes(pcm_chunk[: sample_count * 2])
        self._float_residual.extend(s / 32768.0 for s in arr)

        speech_seen_in_chunk = False
        while len(self._float_residual) >= self._window_size:
            window = self._float_residual[: self._window_size]
            del self._float_residual[: self._window_size]
            self._vad.accept_waveform(window)
            if self._vad.is_speech_detected():
                speech_seen_in_chunk = True

        # 收集 Silero 已判停的完整人声段（极少数情况一次吐出多段则拼接）
        completed_parts: list[bytes] = []
        while not self._vad.empty():
            segment = self._vad.front
            samples = list(segment.samples)
            self._vad.pop()
            if samples:
                completed_parts.append(_float_samples_to_pcm16(samples))

        if completed_parts:
            utterance = b"".join(completed_parts)
            utterance_ms = (len(utterance) / 2.0) / self._sample_rate * 1000.0
            self._active_speech_pcm.clear()
            self._in_speech = False
            self._speech_ms = 0.0
            self._consecutive_speech_frames = 0
            self._barge_in_sent = False
            return VadResult(
                is_speech=False,
                barge_in_triggered=False,
                completed_utterance=utterance,
                speech_ms=utterance_ms,
            )

        is_speech = speech_seen_in_chunk or self._vad.is_speech_detected()
        barge_in = False

        if is_speech:
            if not self._in_speech and self._pre_roll:
                for pre_chunk in self._pre_roll:
                    self._active_speech_pcm.extend(pre_chunk)
                self._pre_roll.clear()
            self._in_speech = True
            self._consecutive_speech_frames += 1
            self._speech_ms += frame_ms
            self._active_speech_pcm.extend(pcm_chunk)

            if assistant_speaking and not self._barge_in_sent and self._consecutive_speech_frames >= self._barge_in_frames:
                barge_in = True
                self._barge_in_sent = True
            return VadResult(is_speech=True, barge_in_triggered=barge_in, speech_ms=self._speech_ms)

        self._consecutive_speech_frames = 0
        if not self._in_speech:
            self._pre_roll.append(pcm_chunk)
        else:
            # 仍在 Silero 句尾静音判停窗口内，保留尾音
            self._active_speech_pcm.extend(pcm_chunk)

        return VadResult(is_speech=False, speech_ms=self._speech_ms)
