# Nexus · Muse-Nexus

[简体中文](README.md) · [English](README.en.md)

[![License: AGPL-3.0-only](https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg)](LICENSE)
[![Status: beta](https://img.shields.io/badge/status-beta-orange.svg)](https://github.com/RenNians/Muse-Nexus/releases)
[![Platform: Android 9+](https://img.shields.io/badge/platform-Android%209%2B-3ddc84.svg)](https://developer.android.com/guide/topics/manifest/uses-sdk-element)

Nexus 是一个开源的 Android 手机伴侣：通过官方 **Muse Gadget SDK** 把手机连接到云端 Muse，让 Muse 可以打电话、发语音、提醒日程和管理手机状态。对话、记忆与推理留在云端，设备端只负责授权、交互和本地能力，不需要自建服务器。

> 当前最新公开预发布为 **v0.8.3-beta**。Beta 可能调整接口、界面或数据格式，升级前请阅读对应 Release Notes。

## 功能

- **官方直连与云端按需唤醒**：集成官方 Muse Gadget SDK `v0.5.1`（SDK Token、BLE 配对、Noise XX 加密通道、实时语音/H.264 视频通话、多状态 3D 动态形象、官方原声语音气泡与短音效）；新增可观测云端休眠唤醒控制器，自动续期凭据打破「休眠 + Token 过期」10 分钟死锁，明确区分苏醒中、排队冷却、凭据失效与本地网络/代理故障。
- **聊天与阅读体验**：权威时间合并排序与重复气泡去重、块级/行内 Markdown 渲染（表格、折叠块、任务列表与安全外链）、官方选项/图片卡片、全屏看图缩放保存到相册、失败消息原地重发或编辑后重发、按官方回执与 `MuseTurn` 展示真实中文生成阶段。
- **语音与实时视频**：官方原声回复语音支持暂停、续播、拖动与 0.75×–2× 倍速（文字稿单独标注）；支持官方实时语音通话、H.264 实时视频通话及通话内拍照/选图发送，端侧声纹锁与回声防护均在本机运行。
- **入站文件与灵动岛**：打通 `nexus.send_file` 与官方加密文件附件，支持每文件独立持久气泡、断点重试与系统打开；模块化灵动岛支持零读屏无障碍挖孔融合（不遮挡通知栏）与悬浮窗自动降级，提供通话字幕、文件汇总、云端苏醒轻提示与操控急停。
- **图片先选后发与桌面小组件**：系统相册多选（最多 9 张），发送前留在输入栏上方可配文或移除；提供 4×2 宽卡与 2×2 方卡两套桌面伴侣小组件，展示同步形象并一键拉起对话或音视频通话。
- **24 项手机工具与隐私授权中心**：统一 `nexus.*` 工具目录、权限分级与协议层动态过滤（默认低风险少量开启，其余按需手动授权），包含 7 项默认关闭的**实验性受控手机操控**工具（支持无障碍 / Shizuku ADB / Root 三引擎自由切换、Root 常驻通道与混合加速读屏/截屏、`after_ui` 与可见文字摘要、`nexus.ui_sequence` 安全连续动作、局部裁剪与轻量截屏、默认空白应用白名单、Fail-Closed 安全窗口与支付/锁屏不可绕过硬黑名单、三级确认、灵动岛/通话协同与红色一键急停、审计日志）；见[工具手册](docs/muse-tools.md)。
- **生活与通知**：独立三标签通知转发中心（规则与分类 / 应用管理 / 转发记录），本地先拦截验证码、银行等敏感内容与 Android 15/16 系统隐藏敏感通知，常规转发不再刷屏动态页。
- **新手引导与端侧语音**：5 步式首次使用引导（含离线唤醒词、推荐朗读句、质量评分与一键端侧声纹自测）；Silero VAD、CAM++ 声纹比对、sherpa-onnx 离线中文唤醒词（含安全词表编译器与原子落盘），均在手机本地推理。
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

欢迎提交可复现的 Bug、测试、文档、可访问性改进与经过真机验证的 Pull Request。先读 [CONTRIBUTING.md](CONTRIBUTING.md)、[行为准则](CODE_OF_CONDUCT.md)、[架构说明](docs/architecture.md) 与 [工程开发规范](AGENTS.md)。安全问题不要公开披露。

## 品牌与兼容性

- 用户可见应用名为 **Nexus**，仓库名为 **Muse-Nexus**，工具命名空间为 `nexus.*`。
- Android 应用 ID 与 Kotlin 包名 `dev.ringagent.*` 作为兼容标识保留，以便旧版本覆盖安装并保留配对、聊天与偏好数据，不代表对外品牌或独立商业产品。
- 图标由项目提供并随源代码按 AGPL-3.0-only 发布；第三方 SDK 与模型名称仅用于事实性归属说明，不表示其作者对本项目的认可或背书。
