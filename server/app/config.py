"""服务端全局配置加载模块。

所有敏感信息（如 Webhook 密钥、设备令牌、大模型 API Key）均通过环境变量或 .env 注入，
禁止在源码中硬编码生产密钥。
"""

from functools import lru_cache
from pathlib import Path
from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict

_SERVER_ENV_FILE = Path(__file__).resolve().parent.parent / ".env"


class Settings(BaseSettings):
    """基于 Pydantic 的强类型服务配置。"""

    model_config = SettingsConfigDict(
        env_file=_SERVER_ENV_FILE,
        env_file_encoding="utf-8",
        extra="ignore",
    )

    app_name: str = Field(default="RingAgent Bridge", description="服务显示名称")
    app_host: str = Field(default="127.0.0.1", description="监听地址（公网部署默认仅监听本机回环，经由反向代理或 Cloudflare Tunnel 暴露）")
    app_port: int = Field(default=8000, ge=1, le=65535, description="监听端口")
    enable_api_docs: bool = Field(
        default=False,
        description="是否开启 /docs 与 /openapi.json（公网生产环境默认关闭以缩小攻击面）",
    )

    webhook_secret: str = Field(
        default="dev-webhook-secret-change-me",
        description="上游 Webhook HMAC-SHA256 验签密钥",
    )
    webhook_max_skew_sec: int = Field(
        default=300,
        ge=10,
        le=3600,
        description="Webhook 时间戳防重放最大允许偏移（秒）",
    )
    device_tokens: str = Field(
        default="dev-device-token-001",
        description="允许接入的设备令牌列表（逗号分隔）",
    )
    mcp_bearer_token: str = Field(
        default="dev-mcp-token-change-me",
        description="供 Muse 自定义 Connector 调用 /mcp 主动拨号端点的 Bearer 鉴权令牌",
    )
    heartbeat_timeout_sec: int = Field(
        default=60,
        ge=10,
        le=600,
        description="WebSocket 心跳超时判定时长（秒）",
    )

    # 语音引擎总开关：mock_p0（单向测试音）或 pipeline（P1 轨道 B 级联双工对话）
    voice_adapter: str = Field(
        default="pipeline",
        description="当前启用的语音引擎适配器名称（mock_p0 / pipeline）",
    )
    p0_test_wav_path: str = Field(
        default="",
        description="P0 阶段可选的本地 16kHz 单声道测试 WAV 文件路径",
    )

    # ---------- P1 轨道 B：级联流水线配置（默认面向国内 Qwen / 阿里云百炼生态） ----------
    default_persona_prompt: str = Field(
        default="你是灵响 AI 贴身生活管家，说话自然简洁、口语化，像真人在通电话，每次回复控制在 1 到 3 句以内。",
        description="默认语音对话人设提示词",
    )

    # 阿里云百炼统一密钥（只需填这一个，ASR / LLM / TTS 可自动共用）
    dashscope_api_key: str = Field(default="", description="阿里云百炼 API Key（环境变量 DASHSCOPE_API_KEY）")
    dashscope_ws_url: str = Field(default="", description="百炼语音 WebSocket 推理端点（可选，留空用 SDK 默认）")

    # 1) LLM 大脑配置（支持 openai_compat 裸模型直连，或 muse_link 对接真实云端 Muse 大脑）
    llm_provider: str = Field(
        default="openai_compat",
        description="对话大脑提供者（openai_compat / muse_link）",
    )
    llm_base_url: str = Field(
        default="",
        description="OpenAI 兼容接口基地址（百炼北京区填 compatible-mode/v1 端点，留空走免 Key 兜底）",
    )
    llm_api_key: str = Field(default="", description="LLM API Key（留空时自动复用 DASHSCOPE_API_KEY）")
    llm_model: str = Field(default="qwen-plus", description="对话模型名称（如 qwen-plus / qwen-turbo / deepseek-chat）")
    muse_link_mode: str = Field(
        default="mcp_http",
        description="Muse Link 桥接模式（mcp_http 兼容 muse-mcp / http_json / cli）",
    )
    muse_bridge_url: str = Field(default="", description="Muse Link / muse-mcp 桥接服务地址")
    muse_bridge_token: str = Field(default="", description="Muse 桥接服务 Bearer Token（可选）")
    muse_chat_id: str = Field(default="", description="目标 Muse 对话窗口 ID 或名称（留空走桥接默认会话）")
    muse_tool_name: str = Field(default="muse_chat_ask", description="MCP 模式下调用的 Muse 问答工具名")
    muse_cli_command: str = Field(default="", description="CLI 模式下的 musegadget 调用命令前缀（Linux 可选）")

    # 2) ASR 语音转文字配置（默认对接阿里云百炼原生 qwen-audio-4-asr，也支持 OpenAI 兼容或免 Key 兜底）
    asr_provider: str = Field(default="dashscope", description="ASR 提供者（dashscope / openai_compat / mock）")
    dashscope_asr_url: str = Field(default="", description="百炼多模态 ASR 推理端点完整地址")
    asr_base_url: str = Field(default="", description="OpenAI 兼容 ASR 基地址（仅 asr_provider=openai_compat 使用）")
    asr_api_key: str = Field(default="", description="ASR API Key（留空时自动复用 DASHSCOPE_API_KEY）")
    asr_model: str = Field(default="qwen-audio-4-asr", description="ASR 模型名称")

    # 3) TTS 语音合成与自定义克隆音色配置（默认对接百炼 Qwen-Audio-4-TTS，也支持本地 CosyVoice/Fish Speech）
    tts_provider: str = Field(default="dashscope", description="TTS 提供者（dashscope / openai_compat / mock）")
    tts_base_url: str = Field(default="", description="OpenAI 兼容 TTS 基地址（仅 tts_provider=openai_compat 时使用）")
    tts_api_key: str = Field(default="", description="TTS API Key（留空时自动复用 DASHSCOPE_API_KEY）")
    tts_model: str = Field(default="qwen-audio-4-tts", description="TTS 模型名称")
    tts_voice: str = Field(default="longanhuan_v4", description="音色 ID（填自定义克隆音色 ID 即切换为流萤/三玖等声线）")

    # 4) VAD 端点检测参数（默认优先 sherpa-onnx Silero Neural VAD，缺模型时自动降级 EnergyVAD）
    vad_provider: str = Field(
        default="auto",
        description="VAD 引擎选择（auto 自动优先 silero / silero / energy）",
    )
    silero_vad_model_path: str = Field(
        default="models/silero_vad.onnx",
        description="Silero VAD ONNX 模型路径（相对 server/ 目录或绝对路径）",
    )
    vad_silero_threshold: float = Field(
        default=0.5,
        ge=0.1,
        le=0.95,
        description="Silero VAD 人声置信度阈值（越高越严格，推荐 0.45 ~ 0.60）",
    )
    vad_energy_threshold: int = Field(default=120, ge=20, le=10000, description="EnergyVAD 兜底人声能量阈值（16-bit PCM RMS）")
    vad_silence_ms: int = Field(default=700, ge=200, le=3000, description="说完话后的静音判停时长（毫秒）")
    vad_barge_in_frames: int = Field(default=3, ge=1, le=20, description="未启用声纹锁时，连续多少帧人声触发打断 AI 播报")

    # 5) 服务端 3D-Speaker CAM++ 声纹锁配置（默认关闭，推荐由手机本地端侧声纹锁直接拦截，避免双端重复计算叠加延迟）
    voiceprint_enabled: bool = Field(
        default=False,
        description="是否在服务端二次启用 CAM++ 声纹核验（手机端已启用本地声纹锁时保持 False，避免双端重复门控）",
    )
    voiceprint_model_path: str = Field(
        default="models/3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx",
        description="3D-Speaker CAM++ 中文 16k 声纹模型路径（相对 server/ 目录或绝对路径）",
    )
    voiceprint_profile_path: str = Field(
        default="data/owner_voiceprint.json",
        description="主人声纹向量本地保存路径（JSON）",
    )
    voiceprint_threshold: float = Field(
        default=0.55,
        ge=0.2,
        le=0.95,
        description="整句声纹核验余弦相似度阈值（低于该值直接丢弃不送 ASR）",
    )
    voiceprint_barge_in_threshold: float = Field(
        default=0.50,
        ge=0.2,
        le=0.95,
        description="AI 播报期间的实时打断声纹阈值（略宽于整句阈值，保证主人插话灵敏）",
    )
    voiceprint_barge_in_min_ms: int = Field(
        default=500,
        ge=350,
        le=2000,
        description="AI 播报期间积累多少毫秒人声后执行首次声纹打断校验",
    )

    # 6) P2 可靠来电引擎配置（离线补呼队列、闹钟未接重呼与通话记录持久化）
    call_history_path: str = Field(
        default="data/call_history.json",
        description="通话记录与字幕本地 JSON 持久化路径（留空则为纯内存模式）",
    )
    offline_queue_ttl_sec: int = Field(
        default=300,
        ge=30,
        le=3600,
        description="离线待呼队列有效期（秒），设备在此时间内重连将自动补拨",
    )
    alarm_max_retries: int = Field(
        default=3,
        ge=0,
        le=10,
        description="alarm_wakeup 模式未接听时的最大自动重呼次数",
    )
    alarm_retry_delay_sec: float = Field(
        default=30.0,
        ge=0.02,
        le=600.0,
        description="alarm_wakeup 模式每次未接后等待多少秒再重呼",
    )

    def resolve_server_path(self, raw_path: str) -> Path:
        """将相对路径统一解析为相对于 server/ 根目录的绝对路径。"""
        p = Path(raw_path)
        if p.is_absolute():
            return p
        return _SERVER_ENV_FILE.parent / p

    def allowed_token_set(self) -> set[str]:
        """解析逗号分隔的设备令牌字符串，返回去空后的有效集合。"""
        return {token.strip() for token in self.device_tokens.split(",") if token.strip()}


@lru_cache
def get_settings() -> Settings:
    """获取缓存后的全局配置实例。"""
    return Settings()
