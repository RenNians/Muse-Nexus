"""FastAPI 应用装配入口。

采用工厂函数 create_app() 组装依赖，方便生产运行与 pytest 单元测试各自注入独立配置。
"""

from __future__ import annotations

from fastapi import FastAPI

from app.adapters.voice.base import VoiceEngineAdapter
from app.adapters.voice.mock_p0 import MockP0VoiceAdapter
from app.adapters.voice.pipeline.adapter import PipelineVoiceAdapter
from app.config import Settings, get_settings
from app.gateway.mcp_routes import router as mcp_router
from app.gateway.routes import router as gateway_router
from app.gateway.voiceprint_routes import router as voiceprint_router
from app.signaling.history import CallHistoryStore
from app.signaling.manager import SignalingManager
from app.signaling.ws_routes import router as ws_router


def _build_voice_adapter(settings: Settings) -> VoiceEngineAdapter:
    """根据配置构建当前语音引擎适配器（支持 mock_p0 与 P1 轨道 B pipeline）。"""
    if settings.voice_adapter == "mock_p0":
        return MockP0VoiceAdapter(wav_path=settings.p0_test_wav_path)
    if settings.voice_adapter == "pipeline":
        return PipelineVoiceAdapter(settings=settings)
    raise ValueError(f"暂不支持的语音适配器：{settings.voice_adapter}")


def create_app(
    settings: Settings | None = None,
    voice_adapter: VoiceEngineAdapter | None = None,
) -> FastAPI:
    """创建并装配完整的桥接服务 FastAPI 实例。"""
    resolved_settings = settings or get_settings()
    resolved_voice = voice_adapter or _build_voice_adapter(resolved_settings)
    history_path = (
        resolved_settings.resolve_server_path(resolved_settings.call_history_path)
        if resolved_settings.call_history_path.strip()
        else None
    )
    history_store = CallHistoryStore(storage_path=history_path)

    app = FastAPI(
        title=resolved_settings.app_name,
        version="0.5.0-p2",
        description="灵响 RingAgent：开源 AI 主动来电与生活管家实时通讯桥接服务",
        docs_url="/docs" if resolved_settings.enable_api_docs else None,
        redoc_url="/redoc" if resolved_settings.enable_api_docs else None,
        openapi_url="/openapi.json" if resolved_settings.enable_api_docs else None,
    )

    weak_keys: list[str] = []
    if "change-me" in resolved_settings.webhook_secret:
        weak_keys.append("WEBHOOK_SECRET")
    if "change-me" in resolved_settings.mcp_bearer_token:
        weak_keys.append("MCP_BEARER_TOKEN")
    if "dev-device-token" in resolved_settings.device_tokens:
        weak_keys.append("DEVICE_TOKENS")
    if weak_keys:
        print(f"[RingAgent][安全提醒] 检测到默认弱密钥未修改：{', '.join(weak_keys)}，公网暴露前务必替换为强随机值！")

    app.state.settings = resolved_settings
    app.state.signaling_manager = SignalingManager(
        history_store=history_store,
        offline_queue_ttl_sec=resolved_settings.offline_queue_ttl_sec,
        alarm_max_retries=resolved_settings.alarm_max_retries,
        alarm_retry_delay_sec=resolved_settings.alarm_retry_delay_sec,
    )
    app.state.voice_adapter = resolved_voice

    app.include_router(gateway_router)
    app.include_router(mcp_router)
    app.include_router(voiceprint_router)
    app.include_router(ws_router)
    return app


app = create_app()
