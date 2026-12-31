# 灵响 RingAgent

开源、模块化、**主脑透传（Brain-agnostic）**的 AI 主动来电与生活管家手机外设框架。

灵响 RingAgent **本身不是一个独立的 AI Agent**，而是为云端主控大脑（如 Meta Muse、OpenClaw、Dify、n8n 或自建 Agent）打造的一套「专属实时电话机 + 声纹耳朵 + 自定义音色嘴巴 + 手机生活管家工具箱」：

- **唯一主脑原则（杜绝替身夺舍）**：决策、长期记忆与人设永远归属用户的云端主脑。`LLM_PROVIDER=muse_link` 模式下若主脑桥接未配置，服务端会明确播报未连接提示，严禁静默回退到其他裸模型冒充主脑回复。
- **MCP + Webhook 双通道工具箱**：通过标准 Streamable HTTP MCP（`POST /mcp`）与 HMAC-SHA256 Webhook 将手机能力暴露给云端主脑——不仅支持主动全屏来电、闹钟未接重呼与离线补呼，还可按模块持续扩展设备状态、通知/短信转发、闹钟自动化及 Root 进阶能力。
- **手机端侧声纹锁 + 自定义音色语音链路**：安卓端内置本地 Silero VAD + 3D-Speaker CAM++ 声纹门控，在手机本地拦截旁人说话（省跨国带宽与延迟）；服务端支持自由替换 ASR、主脑桥接与自定义克隆音色 TTS。
- **无 Root 开箱可用 + 可选 Root 插件隔离**：核心来电、语音对话、本地声纹锁与快捷唤醒无需 Root；进阶系统能力隔离在可选 Root 插件中。
- **协议先行**：`protocol/v1` 作为前后端唯一真相源，带版本号与 JSON Schema 自动校验。

## 仓库结构

```text
├── protocol/        # 信令与 Webhook 协议 Schema（唯一真相源）
├── server/          # Python (FastAPI) 桥接中枢、MCP 工具网关与语音/主脑适配器
├── android/         # Android (Kotlin + Compose) 客户端（端侧声纹锁 + 全屏来电 + 模块化扩展）
├── scripts/         # Android 自动化构建与真机安装脚本
├── docs/            # 架构设计、开源调研与交接文档
└── docker-compose.yml
```

## 当前进展与路线图

- [x] Monorepo 仓库骨架、`protocol/v1` 协议规范与自动校验
- [x] Python 桥接服务端（HMAC 鉴权、Streamable HTTP `/mcp` 工具端点、呼叫状态机、离线补呼队列、闹钟防赖床重呼、通话历史与字幕落盘）
- [x] 严格防夺舍大脑路由（`muse_link` 桥接与 `UnconfiguredBrainLLM` 显式保护）
- [x] Android 客户端（锁屏亮屏全屏来电、听筒/免提/蓝牙/静音路由、Android 14–16 前台通话权限适配、手机端本地 Silero VAD + CAM++ 声纹锁）
- [ ] 云端主脑（Muse）双向实时桥接实测与付费 VPS 公网 HTTPS/WSS 部署
- [ ] 自定义克隆音色与弱网传输升级（Opus / LiveKit）
- [ ] 本地关键词唤醒（KWS）+ 快捷键/默认助手唤醒落地
- [ ] 生活管家设备能力 MCP 工具箱（手机状态、通知分级、闹钟/日程自动化与可选 Root 进阶能力）

## 快速启动服务端（本地开发）

```bash
cd server
copy config.example.env .env
pip install -e ".[dev]"
uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
```

运行自动化测试：

```bash
cd server
pytest -v
```
