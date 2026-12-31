"""基于 sherpa-onnx（3D-Speaker CAM++）的本地声纹核验与主人声音录入模块。

核心能力：
1. 提取 16kHz 单声道 PCM 语音的 L2 归一化声纹向量（CAM++ 中文 16k 模型）；
2. 将主人声纹样本与质心向量持久化为本地 JSON（不依赖二进制 pickle）；
3. 在通话中提供低延迟（CPU ~20ms）的声纹比对，拦截旁人打断与旁人误识别；
4. 支持在通话中直接开启“声纹录入模式”，通过手机真实麦克风链路采集 3 句样本。
"""

from __future__ import annotations

import array
import json
import math
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Protocol
import wave


@dataclass(frozen=True)
class VoiceprintResult:
    """单次声纹核验结果。"""

    is_owner: bool
    score: float
    threshold: float
    enforced: bool = True
    reason: str = ""


class BaseSpeakerVerifier(Protocol):
    """声纹核验器抽象协议（便于生产接入 sherpa-onnx 与测试注入 Mock）。"""

    @property
    def is_ready(self) -> bool: ...

    @property
    def is_enrolled(self) -> bool: ...

    @property
    def enrolled_count(self) -> int: ...

    def verify_pcm(self, pcm_bytes: bytes, *, threshold: float | None = None) -> VoiceprintResult: ...

    def enroll_pcm(self, pcm_bytes: bytes) -> int: ...

    def clear_enrollment(self) -> None: ...


def pcm16_to_float_samples(pcm_bytes: bytes) -> list[float]:
    """将 16-bit 小端有符号 PCM 字节流转为 [-1.0, 1.0] 浮点采样列表。"""
    sample_count = len(pcm_bytes) // 2
    if sample_count == 0:
        return []
    arr = array.array("h")
    arr.frombytes(pcm_bytes[: sample_count * 2])
    return [s / 32768.0 for s in arr]


def l2_normalize(vec: list[float]) -> list[float]:
    """对向量执行 L2 归一化。"""
    norm = math.sqrt(sum(v * v for v in vec))
    if norm <= 1e-12:
        return [0.0 for _ in vec]
    return [v / norm for v in vec]


def cosine_similarity(vec_a: list[float], vec_b: list[float]) -> float:
    """计算两个同维向量的余弦相似度（范围 -1.0 ~ 1.0）。"""
    if not vec_a or len(vec_a) != len(vec_b):
        return 0.0
    norm_a = math.sqrt(sum(a * a for a in vec_a))
    norm_b = math.sqrt(sum(b * b for b in vec_b))
    if norm_a <= 1e-12 or norm_b <= 1e-12:
        return 0.0
    dot = sum(a * b for a, b in zip(vec_a, vec_b))
    return dot / (norm_a * norm_b)


def compute_centroid(embeddings: list[list[float]]) -> list[float]:
    """计算多条声纹向量的归一化质心向量。"""
    if not embeddings:
        return []
    dim = len(embeddings[0])
    acc = [0.0] * dim
    for emb in embeddings:
        if len(emb) != dim:
            continue
        for i, val in enumerate(emb):
            acc[i] += val
    return l2_normalize(acc)


def read_wav_pcm16_16k(wav_path: Path) -> bytes:
    """读取 16kHz / 16-bit 单声道 WAV 文件并返回纯 PCM 字节流。"""
    with wave.open(str(wav_path), "rb") as wf:
        channels = wf.getnchannels()
        sampwidth = wf.getsampwidth()
        sample_rate = wf.getframerate()
        if channels != 1 or sampwidth != 2 or sample_rate != 16_000:
            raise ValueError(
                f"WAV 格式需为 16kHz / 16-bit / 单声道，当前为 {sample_rate}Hz / {sampwidth * 8}bit / {channels}ch"
            )
        return wf.readframes(wf.getnframes())


class SherpaSpeakerVerifier:
    """基于 sherpa-onnx 3D-Speaker CAM++ 的本地声纹核验器。"""

    def __init__(
        self,
        *,
        model_path: Path,
        profile_path: Path,
        default_threshold: float = 0.55,
        sample_rate: int = 16_000,
        num_threads: int = 2,
        max_samples: int = 10,
    ) -> None:
        self._model_path = model_path
        self._profile_path = profile_path
        self._default_threshold = default_threshold
        self._sample_rate = sample_rate
        self._max_samples = max_samples
        self._extractor = None
        self._load_error = ""
        self._embeddings: list[list[float]] = []
        self._centroid: list[float] = []

        self._load_model(num_threads=num_threads)
        self._load_profile()

    def _load_model(self, *, num_threads: int) -> None:
        if not self._model_path.is_file():
            self._load_error = f"未找到声纹模型文件：{self._model_path}"
            return
        try:
            import sherpa_onnx  # type: ignore[import-not-found]
        except ImportError:
            self._load_error = "未安装 sherpa-onnx，无法启用声纹核验"
            return

        config = sherpa_onnx.SpeakerEmbeddingExtractorConfig(
            model=str(self._model_path),
            num_threads=num_threads,
            debug=False,
            provider="cpu",
        )
        if not config.validate():
            self._load_error = f"声纹模型配置无效：{self._model_path}"
            return
        self._extractor = sherpa_onnx.SpeakerEmbeddingExtractor(config)

    def _load_profile(self) -> None:
        if not self._profile_path.is_file():
            return
        try:
            data = json.loads(self._profile_path.read_text(encoding="utf-8"))
            raw_embeddings = data.get("embeddings", [])
            if isinstance(raw_embeddings, list) and raw_embeddings:
                self._embeddings = [l2_normalize([float(x) for x in emb]) for emb in raw_embeddings if emb]
                self._centroid = compute_centroid(self._embeddings)
        except Exception as exc:
            print(f"[RingAgent][声纹] 读取已保存声纹文件失败，已忽略：{exc}")
            self._embeddings = []
            self._centroid = []

    def _save_profile(self) -> None:
        self._profile_path.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "version": 1,
            "model": self._model_path.name,
            "updated_at": datetime.now(timezone.utc).isoformat(),
            "sample_count": len(self._embeddings),
            "embeddings": self._embeddings,
            "centroid": self._centroid,
        }
        tmp_path = self._profile_path.with_suffix(".tmp")
        tmp_path.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
        tmp_path.replace(self._profile_path)

    @property
    def is_ready(self) -> bool:
        return self._extractor is not None

    @property
    def load_error(self) -> str:
        return self._load_error

    @property
    def is_enrolled(self) -> bool:
        return len(self._centroid) > 0

    @property
    def enrolled_count(self) -> int:
        return len(self._embeddings)

    @property
    def profile_path(self) -> Path:
        return self._profile_path

    def extract_embedding(self, pcm_bytes: bytes) -> list[float]:
        """从 16kHz PCM16 语音中提取 L2 归一化声纹向量。"""
        if self._extractor is None:
            raise RuntimeError(self._load_error or "声纹模型尚未加载")
        samples = pcm16_to_float_samples(pcm_bytes)
        if len(samples) < int(self._sample_rate * 0.35):
            raise ValueError("音频片段过短（不足 0.35 秒），无法稳定提取声纹")

        stream = self._extractor.create_stream()
        stream.accept_waveform(sample_rate=self._sample_rate, waveform=samples)
        stream.input_finished()
        if not self._extractor.is_ready(stream):
            raise ValueError("音频有效语音帧不足，无法提取声纹")

        raw = self._extractor.compute(stream)
        return l2_normalize([float(x) for x in raw])

    def enroll_pcm(self, pcm_bytes: bytes) -> int:
        """录入一段主人语音并持久化更新声纹库，返回当前累计样本数。"""
        emb = self.extract_embedding(pcm_bytes)
        self._embeddings.append(emb)
        if len(self._embeddings) > self._max_samples:
            self._embeddings = self._embeddings[-self._max_samples :]
        self._centroid = compute_centroid(self._embeddings)
        self._save_profile()
        return len(self._embeddings)

    def clear_enrollment(self) -> None:
        """清空本地保存的主人声纹数据。"""
        self._embeddings = []
        self._centroid = []
        if self._profile_path.is_file():
            self._profile_path.unlink()

    def verify_pcm(self, pcm_bytes: bytes, *, threshold: float | None = None) -> VoiceprintResult:
        """比对输入语音是否为主人声纹。"""
        active_threshold = self._default_threshold if threshold is None else threshold
        if not self.is_ready:
            return VoiceprintResult(
                is_owner=True,
                score=1.0,
                threshold=active_threshold,
                enforced=False,
                reason="model_not_ready",
            )
        if not self.is_enrolled:
            return VoiceprintResult(
                is_owner=True,
                score=1.0,
                threshold=active_threshold,
                enforced=False,
                reason="not_enrolled",
            )
        try:
            emb = self.extract_embedding(pcm_bytes)
        except ValueError as exc:
            return VoiceprintResult(
                is_owner=False,
                score=0.0,
                threshold=active_threshold,
                enforced=True,
                reason=str(exc),
            )

        # 同时计算与质心的相似度，以及与各条样本的最高相似度（兼容不同语调/音量）
        centroid_score = cosine_similarity(emb, self._centroid)
        best_sample_score = max(cosine_similarity(emb, ref) for ref in self._embeddings)
        score = max(centroid_score, best_sample_score * 0.96)
        is_owner = score >= active_threshold
        return VoiceprintResult(
            is_owner=is_owner,
            score=score,
            threshold=active_threshold,
            enforced=True,
            reason="matched" if is_owner else "speaker_mismatch",
        )


class VoiceprintEnrollmentController:
    """管理“通话中直接录入主人声纹”的会话状态控制器。"""

    def __init__(self) -> None:
        self._active = False
        self._target_samples = 3
        self._captured_samples = 0

    @property
    def active(self) -> bool:
        return self._active

    @property
    def target_samples(self) -> int:
        return self._target_samples

    @property
    def captured_samples(self) -> int:
        return self._captured_samples

    def start(self, *, target_samples: int = 3) -> None:
        """开启通话声纹录入模式。"""
        self._active = True
        self._target_samples = max(1, min(10, target_samples))
        self._captured_samples = 0

    def stop(self) -> None:
        """手动结束声纹录入模式。"""
        self._active = False

    def record_success(self) -> tuple[int, int, bool]:
        """记录成功录入 1 句，返回 (已录入数, 目标数, 是否已完成)。"""
        self._captured_samples += 1
        completed = self._captured_samples >= self._target_samples
        if completed:
            self._active = False
        return self._captured_samples, self._target_samples, completed

    def snapshot(self) -> dict[str, int | bool]:
        """返回当前录入状态快照，供 HTTP 状态接口查询。"""
        return {
            "active": self._active,
            "captured_samples": self._captured_samples,
            "target_samples": self._target_samples,
        }
