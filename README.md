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
├── android/         # Android (Kotlin + Compose) 客户端
│   ├── app/             # 主壳工程（Liquid Glass UI、全局灵动岛、文件限额传输、通知白名单转发、端侧声纹锁）
│   ├── core-protocol/   # 协议强类型实体
│   ├── core-network/    # WebSocket 长连接与心跳重连
│   ├── core-media/      # 音频路由与 PCM 采集播放
│   ├── feature-call/    # iOS Liquid Glass 锁屏全屏来电与通话控制界面
│   ├── feature-wakeup/  # 可插拔唤醒契约（磁贴 / 默认助理 / 离线 KWS）
│   └── feature-root/    # 可选 Root 满血守护模块（与无 Root 核心物理隔离）
├── scripts/         # Android 自动化构建与 Linux 服务端一键部署脚本
├── docs/            # 架构设计、路线图与调研文档
└── docker-compose.yml
```

## 当前进展（BETA 0.1）

- [x] Monorepo 仓库骨架、`protocol/v1` 协议规范与自动校验
- [x] Python 桥接服务端（HMAC 鉴权、Streamable HTTP `/mcp` 工具端点、呼叫状态机、离线补呼队列、闹钟防赖床重呼、文件推送、通话历史与字幕落盘）
- [x] 严格防夺舍大脑路由（`muse_link` 桥接与 `UnconfiguredBrainLLM` 显式保护）
- [x] Meta 官方 Muse Gadget SDK 原生集成（BLE 一次性配对、Noise XX 加密常驻通道、双向 Opus 实时语音与实时字幕同步）
- [x] iOS Liquid Glass 液态玻璃界面重做 + 全局顶部灵动岛悬浮胶囊（空闲彻底卸载隐身，通话切后台自动收起为实时波形胶囊）
- [x] 灵动岛文件与图片限额传输（可配自动下载上限与仅 Wi-Fi 开关，超限弹卡手动确认）
- [x] 短信与 App 通知白名单转发（本地端侧死拦支付/登录 OTP 验证码，放行快递取件码）+ 原生生活管家技能（电量网络状态、灵动岛提醒、系统闹钟、启动应用、剪贴板写入）
- [x] 下拉控制中心「呼叫念念」磁贴、默认数字助理快捷键唤醒、离线 `"Hey Muse"` 语音门卫
- [x] 独立 `feature-root` 可选模块（一键 ColorOS 满血守护 + 强力叫醒防静音）
- [ ] 自定义克隆音色直连（CosyVoice / Fish Speech）与弱网 LiveKit 传输扩展
- [ ] 更多上游大脑原生适配器（OpenClaw / Dify / n8n）与插件生态文档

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
