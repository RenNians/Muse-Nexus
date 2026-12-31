"""本地声纹锁管理与“通话中一键录入”HTTP 路由。

供本机终端或管理端查询声纹模型状态、开启/关闭手机通话声纹录入模式或清空声纹库。
"""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, HTTPException, Query, Request, status

from app.adapters.voice.pipeline.adapter import PipelineVoiceAdapter

router = APIRouter(prefix="/api/v1/voiceprint", tags=["voiceprint"])


def _get_pipeline_adapter(request: Request) -> PipelineVoiceAdapter:
    adapter = getattr(request.app.state, "voice_adapter", None)
    if not isinstance(adapter, PipelineVoiceAdapter):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="当前未启用 pipeline 语音适配器，无法操作声纹锁",
        )
    return adapter


@router.get("/status")
async def voiceprint_status(request: Request) -> dict[str, Any]:
    """查询 Silero VAD 与 3D-Speaker CAM++ 声纹锁的实时就绪与录入状态。"""
    adapter = _get_pipeline_adapter(request)
    verifier = adapter.speaker_verifier
    return {
        "voiceprint_ready": bool(verifier is not None and verifier.is_ready),
        "voiceprint_enrolled": bool(verifier is not None and verifier.is_enrolled),
        "enrolled_count": verifier.enrolled_count if verifier is not None else 0,
        "load_error": getattr(verifier, "load_error", "") if verifier is not None else "声纹锁未启用",
        "enrollment_mode": adapter.enrollment_controller.snapshot(),
    }


@router.post("/enroll/start")
async def start_voiceprint_enrollment(
    request: Request,
    samples: int = Query(default=3, ge=1, le=10, description="需要采集的主人语音句数"),
    reset: bool = Query(default=True, description="是否在重新录入前清空旧声纹样本"),
) -> dict[str, Any]:
    """开启通话声纹录入模式：接下来在手机通话中说 N 句话即可完成主人声纹采集。"""
    adapter = _get_pipeline_adapter(request)
    verifier = adapter.speaker_verifier
    if verifier is None or not verifier.is_ready:
        reason = getattr(verifier, "load_error", "声纹模型未就绪") if verifier is not None else "声纹锁未启用"
        raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail=reason)

    if reset:
        verifier.clear_enrollment()
    adapter.enrollment_controller.start(target_samples=samples)
    return {
        "status": "enrolling",
        "message": f"已开启声纹录入模式，请对着手机正常说 {samples} 句话（每句 1 秒以上）。",
        "enrollment_mode": adapter.enrollment_controller.snapshot(),
    }


@router.post("/enroll/pcm")
async def enroll_voiceprint_pcm(
    request: Request,
    reset: bool = Query(default=False, description="是否在本次录入前清空旧声纹样本"),
) -> dict[str, Any]:
    """直接接收安卓 App 录制的 16kHz / 16-bit / 单声道原始 PCM 音频并录入主人声纹。"""
    import asyncio

    adapter = _get_pipeline_adapter(request)
    verifier = adapter.speaker_verifier
    if verifier is None or not verifier.is_ready:
        reason = getattr(verifier, "load_error", "声纹模型未就绪") if verifier is not None else "声纹锁未启用"
        raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail=reason)

    raw_pcm = await request.body()
    dur_sec = (len(raw_pcm) / 2.0) / 16_000.0
    if dur_sec < 0.6:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"录音过短（{dur_sec:.1f}s），请至少说满 1 秒以上再停止。",
        )

    if reset:
        verifier.clear_enrollment()

    try:
        enrolled_count = await asyncio.to_thread(verifier.enroll_pcm, raw_pcm)
    except ValueError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

    return {
        "status": "enrolled",
        "enrolled_count": enrolled_count,
        "duration_sec": round(dur_sec, 2),
    }


@router.post("/enroll/stop")
async def stop_voiceprint_enrollment(request: Request) -> dict[str, Any]:
    """手动关闭声纹录入模式，恢复正常对话。"""
    adapter = _get_pipeline_adapter(request)
    adapter.enrollment_controller.stop()
    return {
        "status": "stopped",
        "enrollment_mode": adapter.enrollment_controller.snapshot(),
    }


@router.delete("")
async def clear_voiceprint(request: Request) -> dict[str, Any]:
    """清空已保存的主人声纹数据。"""
    adapter = _get_pipeline_adapter(request)
    adapter.enrollment_controller.stop()
    if adapter.speaker_verifier is not None:
        adapter.speaker_verifier.clear_enrollment()
    return {"status": "cleared", "enrolled_count": 0}
