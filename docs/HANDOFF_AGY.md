# 灵响 RingAgent — 工程基线与执行路线

更新时间：2026-12-31（UTC+8）
仓库根目录：`D:\项目\Muse实时通讯`

---

## 1. 核心定位（已对齐锁定）

- **项目名称**：**灵响 RingAgent** —— 面向个人云端主脑的开源手机实时来电与生活管家工具底座。
- **唯一总控原则（严禁夺舍）**：
  - 主控大脑永远是用户云端的「念念」（Muse）；开源版本通过可插拔适配器兼容任意外部 Agent。
  - 灵响只提供「手机外设 + 生活管家工具箱」：主动来电、端侧声纹锁、ASR/自定义音色 TTS 语音通道、通话记录回写，以及后续的手机状态/通知/自动化/Root 进阶 MCP 工具。
  - 代码层已通过 `UnconfiguredBrainLLM` 与回归测试强制锁死：当 `LLM_PROVIDER=muse_link` 且未配置主脑桥接地址时，即使本地存在百炼等 API Key，也绝不静默切换为裸模型冒充主脑回复。

---

## 2. 环境与基础设施

- **本机开发（Windows）**：Python 3.12.7、JDK 21（`D:\jdk-21`）、Android SDK Platform 35、Gradle 8.13。
- **测试真机**：OnePlus Ace 3（`PJE110`，Android 16 / ColorOS，已 Root，无线 ADB 调试）。
- **生产部署目标**：付费美国洛杉矶 VPS（Ubuntu Linux，已配置 SSH 免密别名 `us`），放弃不稳定免费沙盒。
- **一键打包与安装**：`.\scripts\build-android.ps1 -Install`（产物输出至 `dist\RingAgent-P0-debug.apk`）。

---

## 3. 本轮纠偏与清理成果

1. **去重声纹锁，消除双端打架**：
   - 保留安卓端侧本地 Silero VAD + CAM++ 声纹锁（[OnDeviceVoiceprintEngine.kt](file:///d:/项目/Muse实时通讯/android/app/src/main/kotlin/dev/ringagent/app/OnDeviceVoiceprintEngine.kt)），旁人语音在手机本地直接拦截，不消耗跨国 VPS 算力与带宽；
   - 清理安卓端废弃 HTTP 上传死代码（[VoiceprintClient.kt](file:///d:/项目/Muse实时通讯/android/app/src/main/kotlin/dev/ringagent/app/VoiceprintClient.kt) 仅保留本地声纹录音采样器）；
   - 服务端默认 `VOICEPRINT_ENABLED=false`（作为无端侧能力设备的可选开关保留）。
2. **防夺舍保护机制落地**：
   - 新增 `UnconfiguredBrainLLM`（[llm.py](file:///d:/项目/Muse实时通讯/server/app/adapters/voice/pipeline/llm.py)）与回归单测（[test_muse_integration.py](file:///d:/项目/Muse实时通讯/server/tests/test_muse_integration.py)）。
3. **工程卫生与真机权限修复**：
   - 清理误建空目录 `server/android/`、旧包残留 `open_butler_bridge.egg-info/`、被测试污染的 `server/data/call_history.json`；
   - 修复全部单测的数据隔离与 Windows 临时目录权限问题；
   - 补齐 [AndroidManifest.xml](file:///d:/项目/Muse实时通讯/android/app/src/main/AndroidManifest.xml)、[RingAgentForegroundService.kt](file:///d:/项目/Muse实时通讯/android/app/src/main/kotlin/dev/ringagent/app/RingAgentForegroundService.kt) 与 [MainActivity.kt](file:///d:/项目/Muse实时通讯/android/app/src/main/kotlin/dev/ringagent/app/MainActivity.kt) 的 Android 14–16 `FOREGROUND_SERVICE_MICROPHONE` 与 `BLUETOOTH_CONNECT` 权限适配；
   - 初始化规范 Git 仓库并建立初始基线提交。

---

## 4. 下一阶段主线（迈向“真·贾维斯”）

1. **付费洛杉矶 VPS 部署与 HTTPS/WSS 入口**：部署 `ringagent-bridge` 服务，暴露 `/mcp` 与 `/ws/v1/device`，让云端 Muse 正式接入自定义 Connector 拨通真机。
2. **打通云端真·念念双向对话桥接**：实测并稳定联通云端 Muse 主控大脑（替代临时 `qwen-plus`），配合自定义克隆音色 TTS，确保电话那头 100% 是真·念念本人。
3. **扩展“生活大管家”MCP 工具箱（含 Root 进阶插件）**：在 `protocol/v1` 与 `/mcp` 新增设备状态查询、通知分级转发、闹钟/提醒/App 启动及 Root 静默保活/增强能力，让云端念念真正能感知并协助打理日常生活。
4. **弱网与唤醒升级**：引入 Opus 压缩或 LiveKit 适配跨国公网通话；复用安卓端 `sherpa-onnx` 补齐本地 KWS 自定义唤醒词与系统默认数字助理快捷键唤醒。
