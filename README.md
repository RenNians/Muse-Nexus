# Nexus · Muse-Nexus

[简体中文](README.md) · [English](README.en.md)

[![License: AGPL-3.0-only](https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg)](LICENSE)
[![Status: beta](https://img.shields.io/badge/status-beta-orange.svg)](https://github.com/RenNians/Muse-Nexus/releases)
[![Platform: Android 9+](https://img.shields.io/badge/platform-Android%209%2B-3ddc84.svg)](https://developer.android.com/guide/topics/manifest/uses-sdk-element)

Nexus 是一个开源的 Android 手机伴侣：通过官方 **Muse Gadget SDK** 把手机连接到云端 Muse，让 Muse 可以打电话、发语音、提醒日程和管理手机状态。对话、记忆与推理留在云端，设备端只负责授权、交互和本地能力，不需要自建服务器。

> 当前公开预发布为 **v0.7.1-beta**。Beta 可能调整接口、界面或数据格式；升级前请阅读对应 Release Notes。

## 功能

- **官方直连**：官方 SDK Token、BLE 配对、加密通道、实时语音与官方原声语音气泡。
- **聊天体验**：流式文本、官方选项卡片、官方图片卡片、消息时间线、失败重试、草稿恢复和未读状态；按官方回执与 `MuseTurn` 状态展示思考、回复、工具执行或后台任务，不靠本地计时假装云端还在工作。
- **语音控制**：Muse 的官方回复语音支持暂停、续播、拖动进度与 0.75×–2× 倍速；随回复返回的文字稿单独标注为“语音文字稿”，不冒充本机语音识别。实时语音通话仍是独立通道。
- **图片先选后发**：系统相册多选，待发缩略图留在输入框上方；可配文、单独移除或清空，确认发送前不上传。发送时压缩至官方附件限制并逐张回显。
- **手机工具**：来电、语音气泡、手机状态、灵动岛提醒、系统闹钟、打开应用、写入剪贴板、向手机发送文件，共 8 个 `nexus.*` 原生工具；见[工具手册](docs/muse-tools.md)。
- **生活与通知**：按应用与通知渠道授权转发，本地先过滤验证码、银行等敏感正文；专注与灵动岛提示可由用户逐项控制。
- **端侧语音**：Silero VAD、CAM++ 声纹比对、sherpa-onnx 离线唤醒词，均在手机本地推理。
- **开源透明**：应用内“设置 → 关于 Nexus”可查看版本、许可证、隐私说明并手动检查 GitHub 更新。

## 下载与更新

- 安装包与更新日志只在 [GitHub Releases](https://github.com/RenNians/Muse-Nexus/releases) 发布。
- 应用内采用**方案 A**：用户点击“检查更新”后只读查询 GitHub Releases API；发现新版本时展示版本号和更新说明，由用户选择是否用浏览器打开下载页。**不后台轮询、不静默下载、不自动安装未知来源 APK。**
- Beta 用户可看到更新的 Beta 或正式版；正式版用户不会被推送 Beta。
- 当前 Beta APK 使用维护者本地现有升级签名以兼容旧版覆盖安装与数据迁移。它不代表最终生产签名；正式版签名与密钥保管将在发布说明中单独标明。

## 从源码构建

### 环境

- JDK 17 或更新版本（已验证 JDK 21）
- Android SDK Platform 35 与匹配的 Build Tools
- Python 3.9+（仅用于下载/校验第三方模型）

### 获取代码与模型

```bash
git clone https://github.com/RenNians/Muse-Nexus.git
cd Muse-Nexus
python scripts/fetch_third_party_assets.py --check
python scripts/fetch_third_party_assets.py
```

- `android/app/libs/sherpa-onnx.aar` 是随源码仓库提供的官方 `sherpa-onnx v1.12.21` CPU 预编译制品，版本与 SHA-256 见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- 约 28 MiB 的 CAM++、0.6 MiB 的 Silero VAD 与约 31 MiB 的 KWS 模型归档不提交进 Git，由脚本按 [`third_party/assets.lock.json`](third_party/assets.lock.json) 的官方地址下载并校验大小与 SHA-256。脚本不会执行下载内容。
- 项目自维护的汉字映射 `android/app/src/main/assets/kws_zh/hanzi_tokens.tsv` 随源码提交。

### 构建命令

```powershell
cd android
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
```

- Debug APK：`android/app/build/outputs/apk/debug/app-debug.apk`。Windows 也可以运行根目录的 `build-android.bat`，其输出名为 `Nexus-debug.apk`。
- Release APK（未签名）：`.\gradlew.bat :app:assembleRelease`。
- Release 包只包含 `arm64-v8a` 与 `armeabi-v7a` 原生库；模拟器可使用 Debug 或自行构建 x86 变体。请勿把个人签名密钥或 `local.properties` 提交到仓库。
- 个别 Windows 中文路径环境可能让 Gradle 测试 worker 无法加载类；这不是断言失败，请用 CI 或 WSL 复现测试，或参考 [CONTRIBUTING.md](CONTRIBUTING.md)。

首次启动需要在 App 内完成官方 SDK 授权与配对；Nexus 项目不提供、不代管也不提交任何官方 Token。

## 项目结构

```text
.
├── android/
│   ├── app/                 # 主应用：聊天、About、更新检查、通知、工具与模型资产
│   ├── core-media/          # 音频采集与路由
│   ├── feature-call/        # 来电与通话界面
│   ├── feature-wakeup/      # 唤醒入口
│   └── feature-root/        # 可选 Root 增强
├── docs/                    # 架构、路线、工具手册、第三方与隐私说明
├── scripts/                 # 构建与可校验的模型下载脚本
├── third_party/             # 第三方资产锁定清单与许可证原文
├── .github/                 # CI/CD、Issue/PR 模板与依赖更新配置
├── LICENSE                  # AGPL-3.0-only
├── NOTICE                   # 版权与双许可入口
├── COMMERCIAL-LICENSE.md    # 商业授权说明（非自动授权）
└── CLA.md                   # 贡献者许可协议
```

## 隐私与安全

- Nexus 不运营后端，不收集遥测；聊天、Token、偏好和媒体默认保存在本机。
- 通知转发默认关闭；验证码、支付、银行等敏感通知先在本机脱敏/拦截，不交给模型或上传。
- “检查更新”只在用户主动操作时直接访问 `api.github.com`，不上传设备号、手机号、聊天或声纹。详见[隐私说明](PRIVACY.md)。
- 请勿在 Issue、日志或截图中公开 SDK Token、授权码、手机号、聊天私档或声纹。漏洞请按 [SECURITY.md](SECURITY.md) 私下报告。

## 许可证与商业使用

```text
Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
SPDX-License-Identifier: AGPL-3.0-only
```

- 原创代码、文档、测试与原创资产以 **AGPL-3.0-only** 开源，许可证全文见 [LICENSE](LICENSE)。
- 如果你需要闭源分发修改版、把修改版嵌入不公开源码的商业产品，或无法履行 AGPL 的源码提供等义务，请联系版权所有者取得**单独书面商业授权**；见 [COMMERCIAL-LICENSE.md](COMMERCIAL-LICENSE.md)。本说明不是自动豁免。
- 提交贡献前请阅读 [CLA.md](CLA.md)。贡献者保留版权，同时授予项目所有者将贡献用于 AGPL 与另行商业授权的许可。
- 第三方 SDK、依赖、模型与商标不归本项目所有，清单与许可原文见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 及 [第三方审计说明](docs/third-party-and-licensing.md)。

## 参与贡献

欢迎提交可复现的 Bug、测试、文档、可访问性改进与经过真机验证的 Pull Request。先读 [CONTRIBUTING.md](CONTRIBUTING.md)、[行为准则](CODE_OF_CONDUCT.md)、[架构说明](docs/architecture.md)；安全问题不要公开披露。

## 品牌与兼容性

- 用户可见应用名为 **Nexus**，仓库名为 **Muse-Nexus**，工具命名空间为 `nexus.*`。
- Android 应用 ID 与 Kotlin 包名 `dev.ringagent.*` 作为兼容标识保留，以便旧版本覆盖安装并保留配对、聊天与偏好数据，不代表对外品牌或独立商业产品。
- 图标由项目提供并随源代码按 AGPL-3.0-only 发布；第三方 SDK 与模型名称仅用于事实性归属说明，不表示其作者对本项目的认可或背书。
