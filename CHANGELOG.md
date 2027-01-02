# 更新日志 / Changelog

本项目遵循语义化版本；预发布阶段仍可能调整内部接口。日期为 Asia/Shanghai。

## [0.8.3-beta] - 2027-01-03

基于 `v0.8.2-beta` 真机实测反馈的操控灵动岛实时响应提速与步数上限灵活化版本：彻底消除写动作落手后灵动岛滞留 1 秒以上不更新的“慢半拍”手感，同时支持单轮步数上限自由切换（20 / 40 / 80 步或直接关闭上限）、新指令自动清零与灵动岛一键清零。沿用同一升级签名，可直接覆盖安装并保留全部数据。

### 新增 / Added

- **单轮连续步数上限可配置、可关闭与智能自动重置**：
  - 在「设置 → 实验性手机操控」新增「单轮连续步数上限」选择卡片，支持 **20 步（推荐）/ 40 步 / 80 步 / 关闭上限（无步数熔断）** 随时切换，关闭上限后硬黑名单、锁屏阻断、高危资金确认与灵动岛急停依然全程不可绕过；
  - 步数自动重置更贴合日常操作习惯：用户每次在聊天页发出新文字/语音/图片指令或点击灵动岛「一键帮扫 / 高清递图」时自动清零本轮计数，无动作静置自动清零时间由 5 分钟缩短至 **90 秒**；
  - 灵动岛展开控制台与 6B 设置页均新增轻量 **「重置 / 清零」** 快捷按钮，关闭上限时自动切换为「已执行 N 步 · 无上限」清晰展示。

### 优化 / Improved

- **灵动岛状态更新全面提速（落手毫秒级翻状态，彻底告别慢半拍）**：
  - 写动作（点击、滑动、输入、按键与连招）在底层引擎落手成功的毫秒瞬间即立刻将灵动岛状态翻转为「读新页」（`AFTER_UI_READING`），若 `after_ui` 触发本地 PP-OCRv5 补盲再即时切至「扫屏」（`OCR_SCANNING`），不再卡在「点击」干等 1 秒后的页面稳定与 OCR 结束；
  - 按文字/ID 定位目标的前置查找同步提前点亮「读屏」状态，动作收尾退场时长进一步压缩至 **只读 0.8 秒 / 写入 1.0 秒**；
  - 缩短灵动岛紧凑胶囊文字切帧动画（55ms / 35ms）并提高弹簧刚度，对齐操控待命态与执行态胶囊宽度（108dp vs 128dp），显著减少连续操控期间的视觉拉扯与拖尾。

### 验证 / Verification

- 仓库开源门禁（`python scripts/check_repository.py --tag v0.8.3-beta`）、第三方离线模型校验（`python scripts/fetch_third_party_assets.py --check`）、`:app:lintDebug` 与 `:app:assembleRelease` 全部通过（0 编译错误，0 Lint 错误）。
- 全量 JVM 单元测试 **45 个测试类 / 288 项用例**全部通过，覆盖关闭步数上限（`maxStepsPerSession = 0`）放行与边界规范化、灵动岛步数重置与无上限状态同步及既有全部安全与 OCR 回归用例。
- 灵动岛真机瞬切手感与无上限/自动清零实操体验待升级本预发布包后在手机上实测复核。

完整许可证见 [LICENSE](LICENSE)，隐私见 [PRIVACY.md](PRIVACY.md)，第三方组件见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## English summary — 0.8.3-beta (public pre-release)

Follow-up polish release addressing `v0.8.2-beta` real-device feedback on Dynamic Island update latency and phone-control step limits. Improved: (1) Real-time Dynamic Island transitions now flip immediately to "读新页" (`AFTER_UI_READING`) the millisecond a tap/swipe/input/key lands and immediately to "扫屏" (`OCR_SCANNING`) if post-action `after_ui` triggers local PP-OCRv5, instead of lingering on "点击" throughout settle + OCR; tightened auto-dismiss to 0.8s (read) / 1.0s (write), accelerated cross-fade/spring animations (55ms/35ms, stiffness 980), and harmonized standby vs active compact pill widths (108dp vs 128dp); (2) Configurable & disableable per-session write step limit (`20 / 40 / 80 / Unlimited`) in settings (hard blacklists, lockscreen, high-risk confirmation, and emergency stop remain strictly enforced), automatic step counter reset on every new user chat message/voice/image/Quick Scan or after 90s idle (down from 5 minutes), plus one-tap "Reset" chips in both the Dynamic Island console and settings. Verified with 45 test classes / 288 JVM unit tests, lint, release build, and repository gates; reuses the existing upgrade signing chain.

## [0.8.2-beta] - 2027-01-03

面向半残无障碍应用与纯视觉/自绘界面的受控操控体验跃迁版本：新增手机端侧离线中文 OCR 补盲（PP-OCRv5 Mobile 按需下载 + 三道保险空间盲区融合）、自适应满血清晰度截图（<=68 KiB 安全顶格 + 空树自动坐标网格 + 语义半屏放大）、纯 64 位（`arm64-v8a`）打包，并全面焕新操控模式灵动岛（告别无脑全红与 `*/20`、引入动作版本号防串台与 1.5s/2.5s 紧致退场、新增「一键帮扫」与「高清递图」）。沿用同一升级签名，可直接覆盖安装并保留全部数据。

### 新增 / Added

- **手机端侧离线中文 OCR 补盲（PP-OCRv5 Mobile · ONNX Runtime ARM64 原生加速，App 内按需下载）**：
  - 安装包不预置权重，在「设置 → 实验性手机操控」新增离线 OCR 管理卡片，支持一键下载 RapidOCR 官方 `v3.10.0` PP-OCRv5 Mobile ONNX 双模型（共约 20.5 MB，ModelScope 国内高速主源 + HuggingFace 镜像自动回退、强制字节数与 SHA-256 校验、随时取消与一键删除）；
  - 文本检测后处理（DBNet BFS 连通域 + 自适应行高阅读序排序）与 PP-OCRv5 内嵌 18,383 字 CTC 解码全部采用纯 Kotlin 零 OpenCV 依赖实现，空闲 120 秒自动卸载会话回收内存；
  - **三道保险空间盲区检测 + 原生/OCR 坐标去重融合**：除全屏可读字过少外，专门识别“顶栏底栏有原生控件但中间 10%–90% 主内容区缺字”与“占屏 >= 35% 无字大容器”的半残无障碍页面，仅把原生漏检文字按坐标去重融合为标准 `ref` 编号（标注 `src="ocr"`）并补入 `visible_text_summary`，同步继承密码框重叠与验证码敏感词强制脱敏及 `FLAG_SECURE` 硬拦截；
  - `nexus.ui_inspect` 新增可选参数 `ocr="auto" | "force" | "off"`，写动作附带的 `after_ui` 同步享受自动补盲，应用白名单内每个已放行应用均支持单独一键固定「总是 OCR 补盲」。
- **工具内截图满血清晰度、自动坐标标尺网格与语义半屏放大（`nexus.ui_screenshot`）**：
  - 取消默认 `440px / 36 KiB` 过度压缩：无障碍控件稀疏（`< 8` 项）或局部裁剪时自动拉满至官方 SDK 96 KiB 工具上限内的安全顶格（宽 `720px`、`<= 68 KiB`）；
  - 当页面未能画出任何 SoM 编号框时自动叠加柔和的 `0.1–0.9` 全局归一化坐标网格（裁剪区同样精确标示整屏坐标）；
  - 新增 `region` 语义分区预设（`full` / `top` / `middle` / `bottom` / `top_half` / `bottom_half`，相邻分区留有防裁断重叠带）与 `grid_overlay` 显式开关。
- **操控模式灵动岛全面焕新 + 严格防串台 +「一键帮扫 / 高清递图」**：
  - 统一待命与执行视觉：常态切换为柔和青蓝微光，仅高危确认亮琥珀橙、真正急停/异常才亮红；紧凑胶囊不再暴露生硬的步数分式，直接显示清晰动作阶段短词（`读屏` / `扫屏` / `点击` / `滑动` / `输入` / `连招`），步数收进展开台细进度条；
  - 引入单调递增动作序号 `actionSeq` 防状态串台：新动作抢占立即取消旧退场倒计时并丢弃过期回调，写动作后置 `after_ui` 不再误将界面刷回「读取」；退场节奏收敛为只读 1.5 秒、写入 2.5 秒平滑回落待命控制台；
  - 展开便携控制台新增引擎徽章、可点切的 OCR 状态药丸、最近 3 步动作微时间线，以及两颗协同快捷键：**「一键帮扫」**（自动藏岛 65ms 防自拍 → 本地无障碍+OCR 融合 → 秒发结构化文字清单给云端 Muse）与**「高清递图」**（经官方 2 MB 聊天图片通道递送 1080p 清晰图，合法突破 96 KiB 工具帧上限；两者均严格过白名单、黑名单、锁屏与 `FLAG_SECURE` 隐私防线）。

### 变更 / Changed

- **纯 64 位原生打包（`arm64-v8a`）**：移除不再主流的 32 位 `armeabi-v7a` 与模拟器原生库，同时接入微软开源 `onnxruntime-android:1.32.0`（MIT 许可）并更新 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

### 验证 / Verification

- 仓库开源门禁（`python scripts/check_repository.py --tag v0.8.2-beta`）、第三方离线模型校验（`python scripts/fetch_third_party_assets.py --check`）、`:app:lintDebug` 与 `:app:assembleRelease` 全部通过（0 编译错误，0 Lint 错误）。
- 全量 JVM 单元测试扩充至 **45 个测试类 / 288 项用例**全部通过，覆盖三道保险半残页空间盲区检测、原生/OCR 去重融合与密码/验证码强制脱敏、DBNet BFS 与 PP-OCRv5 CTC 解码、自适应清晰度/语义分区/坐标网格策略、一键帮扫脱敏摘要、灵动岛 `actionSeq` 防串台及 24 项工具四处一致性。
- 已对 ModelScope `v3.10.0` 真实 PP-OCRv5 ONNX 模型完成字节数、SHA-256 与中文合成界面图端到端识别核验；真机内按需下载速度、移动端 CPU 推理耗时、社交/自绘应用实操与灵动岛藏岛手感待安装本预发布包后在真机实测复核。

完整许可证见 [LICENSE](LICENSE)，隐私见 [PRIVACY.md](PRIVACY.md)，第三方组件见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## English summary — 0.8.2-beta (public pre-release)

Major phone-control clarity, offline OCR fallback, and Dynamic Island console upgrade for accessibility-unfriendly and partial-accessibility apps. Added: (1) On-device offline Chinese/English OCR fallback powered by PP-OCRv5 Mobile ONNX (RapidOCR `v3.10.0`, ~20.5 MB) downloaded on demand inside settings with ModelScope primary + HuggingFace fallback mirrors, mandatory byte-length and SHA-256 verification, zero-OpenCV pure-Kotlin DBNet BFS + CTC decoding, 120s idle session unload, 3-insurance spatial blind-spot detection (sparse total text, empty 10%–90% main content zone, or >=35% empty container), native/OCR coordinate deduplication with password/OTP redaction and `FLAG_SECURE` enforcement, `nexus.ui_inspect(ocr=auto|force|off)`, and per-app whitelist forced-OCR toggles; (2) Adaptive HD screenshots for `nexus.ui_screenshot` scaling up to 720px / <=68 KiB (within the official SDK 96 KiB tool-response cap) whenever UI trees are sparse or cropped, automatic 0.1–0.9 normalized coordinate grid overlay when SoM boxes are empty, and semantic `region` presets (`full`/`top`/`middle`/`bottom`/`top_half`/`bottom_half`); (3) Redesigned unified Phone Control Dynamic Island with calm sky-blue active styling, monotonic `actionSeq` anti-stale state protection, crisp 1.5s read / 2.5s write auto-dismiss, recent 3-step micro-timeline, inline OCR mode pill, and user-initiated "One-Tap Quick Scan" and "HD Image Share" (auto-hiding the island during capture and routing 1080p HD screenshots through the official 2 MiB chat image channel under full whitelist/blacklist/`FLAG_SECURE` enforcement). Switched native packaging to `arm64-v8a` only with `onnxruntime-android:1.32.0` (MIT). Verified with 45 test classes / 288 JVM unit tests, lint, release build, and repository gates; reuses the existing upgrade signing chain.

## [0.8.1-beta] - 2027-01-03

基于 `v0.8.0-beta` 真机实测反馈的快速根因热修与受控操控整链路提速版本：彻底解决自定义中英混写唤醒词连发误触、Root 截屏缓存权限拒绝、社交类深层应用控件树为空三大问题，并新增受控连续动作打包（`nexus.ui_sequence`）、可见文字摘要（`visible_text_summary`）与局部裁剪/轻量截屏。沿用同一升级签名，可直接覆盖安装并保留全部数据。

### 新增 / Added

- **新增受控连续动作打包工具 `nexus.ui_sequence`（原生工具增至 24 项，默认关闭）**：
  - 支持一次下发 1–5 步基础导航动作（`tap` / `swipe` / `key` / `wait`），手机端连贯执行并大幅削减多轮云端思考往返耗时；
  - 严禁将 `input` 或 `screenshot` 混入批处理；每一步执行前独立复验应用白名单、硬黑名单、锁屏与急停状态，遇到需人工确认的高危动作或页面变化立刻原地熔断暂停并返回停在哪一步与最新 `after_ui`。
- **界面快照新增 `visible_text_summary` 可见文字摘要**：`nexus.ui_inspect` 与所有写动作附带的 `after_ui` 均自动携带去重且已脱敏的关键可见文字短清单（绝不含密码/验证码原文），云端模型多数场景无需截屏即可迅速判断当前页面状态。
- **`nexus.ui_screenshot` 支持局部裁剪（`crop`）与默认轻量快速档（`compact`）**：
  - 默认启用轻量档（宽 <= 440px、JPEG <= 36 KiB）加速传图与视觉解码，需要细小文字清晰度时可传 `compact=false` 切回高清档（<= 64 KiB）；
  - 可选传 `crop`（像素或 0..1 归一化坐标）仅截取关注区域，SoM 编号框自动重映射到裁剪区内；
  - 当选用 Root/Shizuku 引擎且同时连接受控无障碍服务（Android 11+）时，自动优先走无障碍零 PNG 硬件缓冲截屏（`FLAG_SECURE` 命中直接阻断，临时限流平滑回落主引擎）。

### 修复 / Fixed

- **根治离线自定义唤醒词（如「你好Muse」）持续误触发语音通话**：
  - `WakeWordKeywordCompiler` 内置常见受控品牌/唤醒词近音展开（`Muse` → `谬斯` `m iù s ī`、`Nexus` → `奈克瑟斯`、`Hey` → `嘿`、`Hi` → `嗨`，并校正「缪斯」音素），同时禁止静默丢弃未识别英文词导致短语退化成 2 字「你好」；最低有效音节门槛提升至 3 音节；
  - `OfflineWakeWordController` 上调稳健灵敏度（`keywordsThreshold` `0.25` → `0.50`、`keywordsScore` `1.5` → `1.0`），新增 PCM 人声能量门限（RMS Gate）与连续静音自动重置流，补齐通话结束/触发后 3.5 秒冷却期及语音气泡外放（`ChatVoicePlayer`）回声抑制，彻底切断连发死循环。
- **根治 Root 截屏报错 `open failed: EACCES (Permission denied)`**：`RootControlBridge.captureScreenPng` 改为先由 App 自身进程预创建严格 `0600` 的私有缓存文件（保留本 App UID 属主与 `app_data_file` SELinux 上下文），再由 Root Shell 通过原地重定向写入（并保留 `chown <appUid> && chmod 600` 兜底），同时清理历史残留临时文件，兼顾零全局暴露与 App 稳定可读。
- **根治微信等深层自定义视图应用控件树为空（`elements: []`）**：
  - `RootControlBridge` 与 `ShizukuPhoneControlUserService` 改回默认执行完整 `uiautomator dump`（避免 `--compressed` 丢弃 `importantForAccessibility=no` 的关键交互按钮），严格校验输出必须真正包含 `<node`（拒绝空 `<hierarchy/>`），并增加 Root 侧 `su 2000` Shell UID 降级路径；
  - `phone_control_accessibility_config.xml` 补齐 `flagIncludeNotImportantViews`，`PhoneControlAccessibilityService` 提升遍历深度至 64、将 600 节点配额仅用于有语义/交互/跨包节点，并新增多窗口同包补采与分屏黑名单前置扫描；审计日志同步展示每次动作后的页面元素数量与读屏加速来源。

### 验证 / Verification

- 仓库开源门禁（`python scripts/check_repository.py --tag v0.8.1-beta`）、第三方离线模型校验（`python scripts/fetch_third_party_assets.py --check`）、`:app:lintDebug` 与 `:app:assembleRelease` 全部通过（0 编译错误，0 Lint 错误）。
- 全量 JVM 单元测试扩充至 **41 个测试类 / 273 项用例**全部通过，覆盖「你好Muse」4 音节展开与未知英文拒截断、PCM RMS 静音门限、空 `<hierarchy/>` 校验、`visible_text_summary` 脱敏、`nexus.ui_sequence` 5 步限制与安全拒入/拒截屏、局部裁剪 `crop` 解析及 24 项工具目录/手册/权限四处一致性。
- 真机「你好Muse」静默防误触、Root 截屏读写与微信朋友圈元素树/点赞/连续动作连跑待升级安装本预发布包后在手机上实测复核。

完整许可证见 [LICENSE](LICENSE)，隐私见 [PRIVACY.md](PRIVACY.md)，第三方组件见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## English summary — 0.8.1-beta (public pre-release)

Targeted hotfix and phone-control latency upgrade following `v0.8.0-beta` real-device testing. Fixes: (1) continuous false triggers on mixed Chinese/English custom wake words such as "你好Muse" by phonetically expanding known brand terms (`Muse`/`Nexus`/`Hey`/`Hi`) instead of silently truncating to 2-character prefixes, enforcing a 3-syllable minimum, adding a PCM RMS speech-energy gate with silence stream reset, tuning `sherpa-onnx` threshold/score (`0.50` / `1.0`), adding a 3.5s post-call/post-trigger cooldown, and suppressing `ChatVoicePlayer` echo; (2) Root screenshot `EACCES (Permission denied)` caused by root-owned `chmod 600` temp files by pre-creating app-owned `0600` cache files before in-place redirection (plus `chown` fallback and Android 11+ hybrid zero-PNG Accessibility screenshot acceleration); (3) empty UI element trees in deep custom-view apps by defaulting `uiautomator dump` to full uncompressed mode requiring `<node` tags with `su 2000` fallback, adding `flagIncludeNotImportantViews`, raising Accessibility traversal depth to 64 without burning node quota on empty layout wrappers, and adding multi-window same-package merging. Added: `visible_text_summary` on all UI snapshots, safe 1–5 step `nexus.ui_sequence` action batching (24 native tools total, per-step policy checks and immediate halt on confirmation/error), and `crop` + `compact` (<=36 KiB default) screenshot options. Verified with 41 test classes / 273 JVM unit tests, lint, release build, and repository gates; reuses the existing upgrade signing chain.

## [0.8.0-beta] - 2027-01-03

阶段七大版本预发布：全新 5 步新手引导与端侧声纹锁引导自测、Android 9–16 多设备/挖孔/前台服务全兼容、受控手机操控端到端提速与灵动岛/通话协同重构、核心大文件模块化拆包，以及独立安全隐私与交互审计的全面加固。沿用同一升级签名，可直接覆盖安装并保留全部本地数据。

### 新增 / Added

- **全新 5 步新手引导（Onboarding）与端侧声纹引导体验**：
  - 按首次安装用户动线重构为「欢迎说明 → 官方配对连接 → 离线唤醒词与端侧声纹锁 → 权限与灵动岛/小组件指引 → 工具边界与完成」5 步引导，每一步支持跳过与回看；桌面小组件采用系统标准添加指引，不强弹国产 ROM 易失效的固定弹窗；
  - 新增端侧声纹锁推荐朗读提示句库、声纹录入质量评分（过短/过轻/削波/一致性实时反馈）与引导页/设置页内一键「自测声纹」闭环验证，同时支持随时一键清空或重录。
- **受控手机操控端到端提速（6B 性能优化）**：
  - 新增 Root 常驻复用 Shell 通道（`PersistentRootShell`），消除单步重复拉起 `su` 进程开销；
  - 新增「混合加速读屏」能力：当选用 Root 或 Shizuku 引擎且同时开启独立受控无障碍服务时，自动优先用内存无障碍通道快速读取界面树（~20–50ms），写入动作仍严格走用户选定引擎；
  - 新增写操作自动附带 `after_ui` 最新界面快照、事件驱动页面稳定检测（`PhoneControlStabilizer`）、输入操作新增 `clear_first` / `submit` 参数、优先级截断（优先保留底部交互按钮并省略纯展示文本冗余字段以压缩 Token）以及无障碍后台线程直出 JPEG 的零 PNG 截屏管线。
- **灵动岛、实时通话与手机操控深度协同**：
  - 开启 6B 总开关后直接复用现有灵动岛待命胶囊自动亮起，支持在任意应用内一键启停、打开设置或触发红色急停；
  - 操控间隙收到云端 Muse 新消息时自动浮现 5 秒消息卡片（附带急停按钮，且绝不覆盖高危资金确认卡）；
  - 实时通话与受控操控支持无缝并存，来电/通话页面新增一键进入「操控模式」入口，并支持在通话卡片中联动操控状态。
- **Android 9–16 跨设备与前台服务策略兼容**：
  - 抽离纯 Kotlin `ForegroundServicePolicy` 与动态挖孔/折叠屏/横竖屏几何适配策略，按系统 API 级别动态裁剪前台服务类型（规避 Android 14+ 未授权 `MICROPHONE`/`MEDIA_PROJECTION` 声明崩溃与 Android 15/16 后台启动限制）。

### 优化 / Changed

- **大文件克制模块化拆包**：拆分设置页、聊天页与核心控制器中职责耦合的模块（通用组件、媒体气泡、文件卡片、输入栏、通话音频桥接、设备指令构建、纯策略路由器与响应组装器），提升可读性与 JVM 单测覆盖率。
- **6B 权限状态实时刷新**：修复授权无障碍或 Shizuku 后设置页状态不立即更新的问题，接入生命周期 `ON_RESUME`、无障碍服务连接流与 Shizuku 授权回调实时同步。

### 安全与隐私加固 / Security

- **Android 11+ 安全窗口（`FLAG_SECURE`）Fail-Closed 拦截**：Root 与 Shizuku 截屏前同时校验 `dumpsys window displays` 与 `dumpsys window windows`，无法确认焦点窗或同屏存在任意可见 `SECURE` 覆盖窗（如安全键盘、分屏银行/支付窗）时一律拒绝截屏。
- **锁屏物理边界与跨窗口防泄密**：锁屏状态下禁止通过来电页或灵动岛解除急停/开启操控，并在锁屏来电页隐藏操控入口；UI 树构建强制过滤 `com.android.systemui` 顶部横幅通知与分屏另一侧无关窗口，并拦截同屏可见黑名单应用。
- **防确认后界面偷换（TOCTOU）与防盲写**：高危操作经用户确认后二次复核配置、锁屏与权威前台页面；截屏前后双重策略校验；移除无目标时盲写首个可编辑框的危险回退，并在无障碍原生输入前校验敏感字段；引导页与设置页 SDK Token 输入框改为默认密文掩码并支持显隐切换。

### 修复 / Fixed

- **灵动岛交互与防裁切修复**：横屏或小屏设备下展开卡片中间内容区支持平滑滚动，防止底部确认、急停与挂断按钮被裁切；修复急停状态下通话卡片操控按钮状态反转；修复拖拽手势被音量/步骤刷新打断；回到前台或结束操控时立即清空后台消息摘要防止残留；修复隐藏过渡动画期间阻滞后续通知的问题。
- **引导子页返回重置与声纹录音状态冲突**：提升引导步骤记忆状态，从第 5 步跳转工具权限页返回不再重置回第 1 步；声纹录入与自测拆分为独立工作状态，切页或退入后台时自动中止录音。
- **Root/Shizuku 管道超时可靠性修复**：修复 Shizuku 子进程超时死代码并改用独立守护线程读取；Root 常驻 Shell 改用会话级一次性读线程，防止超时残留子进程卡死后续重建会话，冷启动自动清理过期临时文件。

### 验证 / Verification

- 仓库开源门禁（`python scripts/check_repository.py --tag v0.8.0-beta`）、第三方离线模型校验（`python scripts/fetch_third_party_assets.py --check`）、`:app:lintDebug` 与 `:app:assembleRelease` 全部通过（0 编译错误，0 Lint 错误）。
- 全量 JVM 单元测试扩充至 **40 个测试类 / 266 项用例**全部通过，覆盖 6B 引擎路由、稳定检测、响应组装、跨窗口过滤与分屏黑名单、`FLAG_SECURE` Fail-Closed、端侧声纹质量策略、前台服务分级策略及灵动岛状态机与多挖孔几何适配。
- 受控手机操控提速实测耗时、真机 Android 11+ 银行/支付页面 `FLAG_SECURE` Fail-Closed 拦截、横屏/小屏灵动岛滚动、通话中切换操控模式及真人声纹录入自测待在真实设备安装本预发布包后进一步实测复核。

### 已知限制 / Known limitations

- 受控手机操控仍为实验性功能（默认关闭），混合加速读屏需同时开启独立受控无障碍服务；不同厂商 ROM 对后台保活、无障碍手势及输入法的限制仍存在差异，遇到兼容问题请附机型、Android 版本与审计日志反馈。
- 本版本为 ARM 预发布（Android 9 / API 28+）；云端 VM 休眠唤醒与服务可用性仍受官方服务端策略约束。

完整许可证见 [LICENSE](LICENSE)，隐私见 [PRIVACY.md](PRIVACY.md)，第三方组件见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## English summary — 0.8.0-beta (public pre-release)

Stage 7 milestone pre-release delivering a redesigned 5-step onboarding flow with guided on-device voiceprint prompts, quality scoring, and self-test verification; Android 9–16 multi-device, cutout, and foreground-service compatibility (`ForegroundServicePolicy`); major end-to-end speedups for experimental controlled phone control (persistent Root shell, hybrid fast Accessibility UI reading when paired with Root/Shizuku, automatic `after_ui` snapshots, event-driven UI stabilization, `clear_first`/`submit` input options, interactive-first UI tree truncation, zero-PNG JPEG screenshots); Dynamic Island & active-call coexistence with automatic standby pill activation, live permission refresh, and in-call control mode entry; restrained modularization of large UI and controller files; and comprehensive security & UX audit hardening (Android 11+ Fail-Closed `FLAG_SECURE` detection, lockscreen boundaries, cross-window notification & split-screen blacklist filtering, post-confirmation TOCTOU re-verification, masked SDK token fields, scrollable compact/landscape island cards, and non-blocking gesture/transition fixes). Verified with 40 test classes / 266 JVM unit tests, lint, release build, and repository gates; reuses the existing upgrade signing chain for in-place updates without wiping data.

## [0.7.4-beta] - 2027-01-02

针对 `v0.7.3-beta` 真机实测中云端休眠误报「配对凭据已失效」的快速根因热修版本；沿用同一升级签名，可直接覆盖安装保留全部数据。

### 修复 / Fixed

- **彻底消除云端休眠误报「需重配对」**：云端诊断与唤醒控制器改为先调用官方 `GET /fetch_vms` 交叉验证当前 `accessToken` 健康度并读取原生 `vm_state == SUSPENDED` 状态；只要 `/fetch_vms` 返回 `200`，即证实本地配对凭据完全正常，后续 `POST /vm/wake` 若因服务端设备权限策略返回 `401/403`，不再误判为凭据失效，而是准确切为「已休眠 / 待唤醒」引导态（顶栏琥珀色标签，不再红灯告警）。
- **新增「去官方 Muse App 唤醒」一键入口**：处于休眠待唤醒状态时，连接页提供一键拉起官方 Muse App（未安装时平滑降级至 `https://muse.ai`）按钮，同时后台保持官方加密通道重连，唤醒后自动恢复在线。
- **连接页新增脱敏诊断状态码链**：离线状态下在「设置 → 连接与配对」展示一行脱敏 HTTP 状态码轨迹（例如 `vms=200(SUSPENDED) → wake=401`），不含任何 Token、账号或私密正文，便于免电脑快速确认真实服务端返回。

### 验证 / Verification

- 扩充 `MuseVmWakePolicyTest` 覆盖 `/fetch_vms = 200` 后 `wake = 401/403` 零误报、2 分钟自动静默与 5 秒手动复查边界；全量 JVM 单元测试（33 个测试类 / 235 项用例）、仓库开源门禁、`lintDebug` 与 `assembleRelease` 全部通过。
- `v0.7.3-beta` 阶段 6B 实验性受控手机操控已获真机实测通过；本热修的休眠诊断状态码链与官方 App 一键跳转待升级真机后实测复核。

完整许可证见 [LICENSE](LICENSE)，隐私见 [PRIVACY.md](PRIVACY.md)，第三方组件见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## English summary — 0.7.4-beta (public pre-release)

Hotfix pre-release following `v0.7.3-beta`. Fixes false-positive "pairing credentials expired / re-pair required" alerts when the cloud Muse VM is suspended and the backend refuses device-token `POST /vm/wake` calls (HTTP 401/403): the wake controller now probes `GET /fetch_vms` first to verify token health and read the native `SUSPENDED` VM state, transitions to a clear amber sleeping state with a one-tap "Open official Muse App to wake" button (falling back to `https://muse.ai`), and surfaces a redacted HTTP status trace (`vms=200(SUSPENDED) → wake=401`) on the connection settings card. Reuses the same upgrade signing chain for in-place updates without wiping data.

## [0.7.3-beta] - 2027-01-02

面向广大 Android 用户的重大功能与体验预发布：全面升级官方 Muse Gadget SDK `v0.5.1`，补齐多状态 3D 动态形象、实时视频通话、桌面双尺寸小组件、工具隐私授权中心、模块化零读屏灵动岛、独立入站文件气泡、实验性受控手机操控（无障碍 / Shizuku ADB / Root 三引擎）及云端休眠按需唤醒与 401 死锁根治。沿用同一升级签名，支持从 `v0.7.0-beta` / `v0.7.1-beta` 直接覆盖安装且保留本地数据。

### 新增 / Added

- **可观测云端休眠按需唤醒（根治 401 锁死 10 分钟死锁）**：
  - 仅调用官方 SDK `v0.5.1` 公开接口 `MuseApi.wakeVm(...)` 与并发安全的 `GadgetStateStore.refresh(pairing)`；当「云端休眠 + 本地 accessToken 过期」并发触发 401 时，自动刷新凭据并补发唤醒，彻底打破官方 `WakeGate` 静默锁死 10–12.5 分钟的死循环；
  - 支持断连 `UNREACHABLE` 自动诊断唤醒、离线发消息顺手唤醒并等待云端就绪自动送出、连接设置页「唤醒并重连」一键触发；严格遵守 30 秒节流与服务端 `Retry-After` 冷却倒计时，在 15–40 秒冷启动窗口内温和压缩超长退避（不粗暴打断正常握手）；
  - 清晰区分「云端苏醒中」「排队冷却倒计时」「配对凭据失效」「实例不可用（403/404）」与「无法连通官方服务器（本地网络或代理异常）」，同步联动聊天顶栏微胶囊、动态形象苏醒动画与灵动岛 3 秒轻提示。
- **实验性受控手机操控（默认关闭，三引擎热切换）**：
  - 支持 **无障碍（独立隔离服务，零影响灵动岛零读屏权限） / Shizuku（免 Root ADB） / Root（严格命令白名单，无通用 Shell）** 三引擎随时热切换；
  - 完整安全围栏：首次开启风险弹窗确认、默认空白应用白名单、不可绕过的支付/银行/验证码/锁屏/安全设置硬黑名单、低/中/高三级操作确认策略（支持 10 分钟会话免确认）、低 Token `ref` UI 树与可选 SoM 截图（≤ 64 KiB）、灵动岛实时状态条与红色一键急停（Kill Switch）、0.6 秒点击/滑动可视化轨迹反馈与 100 条本地操作审计日志。
- **官方 SDK v0.5.1 全套伴侣体验**：
  - **多状态 3D 动态形象（v2）**：同步官方全套状态短片（待机/苏醒/工作/创作/协作/里程碑）并跟随云端状态实时切换；聊天居中悬浮动态顶栏支持点击进入全屏 3D 舞台预览与所见即所得尺寸/顶距/缩放微调；
  - **实时视频通话与通话内拍图发图**：接入 `RealtimeVideoCall` 硬件 H.264 渲染，支持通话内拍照或从相册选图确认发送；
  - **官方短音效与桌面双尺寸小组件**：接入 `sound.play`（含 220ms 唤醒回声防护），新增 4×2 宽卡与 2×2 方卡自适应桌面伴侣小组件与一键固定。
- **23 项原生工具统一隐私授权中心**：协议层动态过滤、设备指令提示词同步隐藏与执行层二次硬拦截三层一致；常规 17 项工具默认 5 开 12 关、实验性 6 项手机操控默认关闭；新增震动、倒计时、手电筒、媒体控制、音量、日历草稿、公网 HTTPS 外链、通用 `geo:` 导航；手机状态扩展至 13 项逐项授权。
- **聊天阅读、入站文件总账本与模块化灵动岛**：
  - 纯 Kotlin 块级/行内 Markdown AST 渲染引擎（滚表、`<details>` 折叠块、任务列表、安全外链）、全屏边到边看图缩放与一键保存到 `相册/Pictures/Nexus`、失败消息原地「重新发送 / 编辑后发送」；
  - 打通 `nexus.send_file` 与官方加密文件附件，每文件独立持久气泡（进度、取消/重试/重新下载、保存路径标注、系统快捷打开）；
  - 灵动岛模块化重构与跨机型挖孔几何适配，支持零读屏 `TYPE_ACCESSIBILITY_OVERLAY` 挖孔融合（高于状态栏且不遮挡通知栏下拉）与普通悬浮窗自动降级。
- **通知转发中心重构与动态解耦**：独立三标签设置页（规则与分类 / 应用管理 / 转发记录），支持群组汇总解析、Android 15/16 隐藏敏感通知拦截、7 类分拣与 50 条内存环形记录，常规转发不再刷屏动态页。

### 修复 / Fixed

- **根治离线中文唤醒词开屏必闪退**：新增 `WakeWordKeywordCompiler` 纯 Kotlin 安全词表编译器与临时文件原子落盘，拦截含空格或越界音素的自定义中文唤醒词，避免 `sherpa-onnx` 原生解析直接 `exit(-1)` 强杀进程。
- **修复聊天消息排序错乱与重复气泡**：统一按权威时间合并排序并去重 `assistant-msg-` 与重连历史差异，修复通话内发图重复气泡问题；气泡右下角常驻精确 `HH:mm` 与投递态。
- **修复握手阶段误判在线闪跳**：`ServiceEvent.Connecting` 不再提前写入 `connectedVmId`，消除离线重连期间顶栏绿灯与重连按钮闪跳。
- **生成状态中文化与官方原声语音修复**：通用英文活动文案映射为自然中文，带官方音频附件的回复直走原声不再误调旧 `streamTts`，清理重复通用占位标题。

### 验证 / Verification

- 全量 JVM 单元测试（33 个测试类 / 234 项用例）通过，仓库开源门禁（`scripts/check_repository.py`）、`:app:lintDebug` 与 `:app:assembleRelease` 全部通过。
- B1、阶段一至阶段六 A、离线唤醒词热修及阶段 6B 基础界面/灵动岛急停均已在真实 Android 16 设备通过保留数据覆盖安装实测；本版本新合入的「云端休眠按需唤醒与 401 死锁修复」以及「受控手机操控端到端长流程真机交互」已通过纯逻辑单测与编译/Lint 校验，真机联网长流程待下载安装后进一步实测反馈。

### 已知限制 / Known limitations

- 受控手机操控属于实验性能力（默认关闭），不同厂商 ROM 对无障碍手势、输入法注入或 Shizuku 后台保活的策略存在差异，遇到兼容问题请附机型、系统版本与审计日志反馈。
- 本版本为 ARM 预发布（Android 9 / API 28+）；云端 VM 冷启动实际耗时取决于官方云端资源调度（通常约 15–40 秒）。

完整许可证见 [LICENSE](LICENSE)，隐私见 [PRIVACY.md](PRIVACY.md)，第三方组件见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## English summary — 0.7.3-beta (public pre-release)

Major feature and reliability pre-release upgrading to official Muse Gadget SDK `v0.5.1`. Highlights: observable on-demand cloud VM wake controller (resolves the hibernation + expired-token 401 deadlock via official `MuseApi.wakeVm` and `GadgetStateStore.refresh`, respects `Retry-After`, and surfaces clear status across chat header, avatar animation, connection settings, and Dynamic Island); opt-in experimental controlled phone control with hot-switchable Accessibility / Shizuku ADB / Root engines, empty-by-default whitelist, unbypassable payment/lockscreen blacklist, 3-tier confirmations, red Kill Switch, and audit log; multi-state 3D dynamic avatars, H.264 real-time video calls with in-call photo sending, 4×2 & 2×2 home-screen widgets, 23-tool privacy authorization center, Markdown AST renderer, persistent per-file inbound bubbles, modular zero-screen-read cutout Dynamic Island, 3-tab notification forwarding center, chat timeline ordering/dedup fixes, and a safe keyword compiler fixing the sherpa-onnx startup crash. Reuses the existing upgrade signing chain for in-place updates without clearing data.

## [0.7.1-beta] - 2027-01-01

在 v0.7.0-beta 之后补强真实回复状态、官方语音控制与发布文档；沿用同一升级签名，可直接覆盖安装，不需要清除数据。

### 新增 / Added

- **真实生成阶段**：聊天页订阅官方回执与 `MuseTurn`，展示正在思考、正在回复、工具/后台任务活动等状态；只绑定本机当前会话的有效回执，不把账号内其他任务误认成当前回复，也不用本地计时器伪造“思考中”。
- **Muse 回复语音增强**：官方 TTS 音频支持暂停/续播、拖动进度与 0.75×、1×、1.25×、1.5×、2× 倍速；与官方入站音频共用单实例播放器。随回复返回的文字稿单独标注为“语音文字稿”，不是本机语音识别，也不改变官方实时通话和声纹锁链路。
- **开源与更新信息保持一致**：README、架构、路线图、发布说明和更新日志同步记录 v0.7.1-beta；说明官方语音、端侧声学前端与文字稿各自边界。

### 验证 / Verification

- 新增 `MuseTurnActivityTrackerTest` 等 JVM 回归；本机全量 100 项单测通过，Debug Kotlin 与发布包编译通过。
- 当前构建机没有可用的真机连接或可用麦克风环境；真实 TTS 音质、蓝牙/扬声器播放、滑动手势以及不同网络抖动下的官方状态事件仍需在手机上复核。未验证的部分不作为已验收结论。

### 已知限制 / Known limitations

- 回复状态的细粒度活动由官方事件决定；事件暂缺时仅做有限兜底，不会无限显示“思考中”。
- 语音播放控制依赖 Android 媒体能力；不同厂商对倍速与音频焦点的处理可能有差异，遇到问题请附机型与系统版本反馈。

完整许可证见 [LICENSE](LICENSE)，隐私见 [PRIVACY.md](PRIVACY.md)，第三方组件见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## English summary — 0.7.1-beta (public pre-release)

Follow-up pre-release to v0.7.0-beta with official-receipt and `MuseTurn`-driven reply status, single-player controls for official Muse reply audio (pause, resume, seek and 0.75×–2× speed), and clearly labelled official reply transcripts that are not on-device speech recognition. Reuses the same upgrade signing chain, so existing v0.7.0-beta installs can update in place; no data wipe is required. JVM unit tests and compilation pass, while real-device TTS playback, gestures and network-jitter status behavior remain to be verified on hardware.

---

## [0.7.0-beta] - 2027-01-01

首个以 **Nexus / Muse-Nexus** 品牌公开的 Beta，基于官方 Muse Gadget SDK，零自建中转。

### 新增 / Added

- 应用正式更名为 **Nexus**，仓库更名 **Muse-Nexus**，手机工具命名空间更新为 `nexus.*`；聊天、工具手册及设置保持中性开源文案。
- 官方助手图片卡与选项卡展示：解析官方 `delta.presentation` 图片、`widgets` 选项和流式占位标记；图片经官方 `/fs/raw/` 流式下载到应用私有目录，支持用户重试与下载失败状态。
- 官方历史中**用户发送的图片**也能展示：识别并读取已认证的 `sandbox://` 媒体引用，不再把附件路径当普通文字气泡。
- 多图待发送托盘：系统照片选择器支持多选（最多 9 张）；选中后先留在输入框上方，可随文字一起发送、逐张点叉移除；发送前不进入聊天记录或上传。超限图先在本机压缩并适配官方限制，有明确错误提示。
- App 内“关于 Nexus”：离线查看 AGPL-3.0、商业授权说明、第三方开源许可与隐私说明；显示版本与版权。
- 可选的 GitHub Release 手动检查更新（方案 A）：发现新版本弹出说明，用户确认后打开浏览器；不后台轮询、不自动下载/安装。
- 第三方模型清单与校验脚本、中英双语文档与社区治理、CI/CD 发布流水线。

### 修复与可靠性 / Fixed

- 修复官方入站图片超过 1 MiB 时触发 `ResponseSizeException` 的问题，改用有界流式读取（单图上限 32 MiB）。
- 修复图片多选返回时把已选预览误当发送按钮、导致提前发送消息的交互问题；点击缩略图不再误触发发送。
- 修复 Android 12+ `PendingIntent` 可变标志、通知转发系统渠道读取、消息失败态重试、时间线重复时间标签等此前 Beta 问题。
- 第三方 sherpa-onnx 预编译库改为官方 v1.12.21 CPU 产物锁定 SHA-256；发行包过滤 x86 模拟器库，仅保留 ARM。
- 禁用明文网络流量；完善权限与发布包密钥门禁。

### 已知限制 / Known limitations

- 官方聊天附件上限由官方决定：图片会先本机压缩，只支持官方接受的图片类型；普通文件发送不是官方聊天能力。
- 更新检查是用户主动查询，不提供静默增量升级或强制升级；从 GitHub 下载后由系统安装确认。
- 当前为 ARM Beta、最低 Android 9（API 28）；端侧离线唤醒效果取决于设备与模型，不保证所有机型等价。
- 本版本是预发布，可能包含未知问题；请先备份重要设置，不建议用于紧急安全用途。

完整许可证见 [LICENSE](LICENSE)，隐私见 [PRIVACY.md](PRIVACY.md)，第三方组件见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## English summary — 0.7.0-beta (public pre-release)

First public Beta as **Nexus / Muse-Nexus**, still powered directly by the official Muse Gadget SDK with no self-hosted relay. Highlights: official assistant image cards and option widgets, rendering of images the user sent in official history, a multi-image composer tray that stages up to nine photos and lets you caption, remove or send them without premature upload, an About screen with offline legal/privacy notices, optional bounded GitHub Release checks with user-confirmed browser download only, reproducible third-party asset fetching, official pinned sherpa-onnx CPU runtime, bilingual community docs and CI/CD. Known limits: pre-release quality, ARM-only APK, Android 9+, manual update flow and official-cloud attachment constraints.
