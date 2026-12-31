# 架构设计概览

## 分层边界

1. **上游触发层（Upstream）**：任何具备 HTTP 请求能力的 AI Agent（Muse 定时任务、Dify、OpenClaw、n8n 或自定义脚本），通过带 HMAC-SHA256 签名的标准 Webhook 触发呼叫或下发事件。
2. **桥接中枢层（Server）**：Python FastAPI 服务，负责设备长连接管理、呼叫有限状态机、安全验签、人格与记忆注入，以及通过适配器模式对接语音引擎与传输层。
3. **客户端层（Android）**：按功能分包的 Kotlin 客户端，核心功能不依赖 Root，高权限增强能力隔离在 `feature-root` 可选模块中。

## 核心可扩展插槽

- `server/app/adapters/voice/`：实现 `VoiceEngineAdapter`，可接入端到端实时语音（Gemini Live、Qwen Realtime 等）或级联流水线（ASR + LLM + 自定义克隆音色 TTS）。
- `server/app/adapters/transport/`：实现 `TransportAdapter`，P0 默认使用 WebSocket 音频分片，P1 可平滑切换至 LiveKit 或原生 WebRTC。
- `server/app/adapters/upstream/`：实现 `UpstreamAdapter`，将通话纪要与用户唤醒指令回传给不同的上游 Agent。
