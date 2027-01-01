# Nexus 隐私说明 / Privacy Notice

生效日期：2027-01-01 · 适用版本：v0.7.0-beta 及后续同架构版本

## 简体中文

### 1. 谁处理你的数据

Nexus（仓库名 Muse-Nexus）是开源的 Android 客户端，由 RenNian 维护。项目不运营账号系统、后端服务器、广告网络或统计分析服务。维护者不会通过 Nexus 收集你的聊天、声纹或设备信息。使用手机上的 Meta Muse 官方连接时，消息、语音、记忆和账号数据由相应的官方服务处理，适用其自身条款与隐私政策；Nexus 不为这些第三方服务作隐私承诺。

### 2. 保存在手机上的数据

- 官方连接的 Token、会话信息、偏好设置、同步的聊天记录与图片缓存，保存在 Android 应用私有目录中；系统备份已关闭。
- 选中的待发送图片先复制或压缩到应用私有缓存；在你点击发送前不会上传。发送成功或移除后按应用逻辑清理；卸载或清除应用数据会删除本地副本。
- 声纹特征、离线唤醒设置、通知转发选择及亲密度/专注状态仅在本机处理。Nexus 不上传声纹，也没有自建云端推理。
- 应用不会把语音持续上传到自建服务器；仅在官方语音通话状态下按系统麦克风指示采集并发送至已配对的官方会话。

### 3. 何时数据会离开设备

- **官方 Muse 功能**：你发送文字、语音、图片，或使用通话、提醒、手机工具时，必要数据会通过官方 SDK/HTTPS/WSS 发送给 Meta Muse 官方服务及已绑定的会话。工具调用的执行结果可能回传给云端 Muse，以便它继续回答。
- **通知转发（默认关闭）**：只有你逐应用、逐通知渠道启用后，所选通知才可能交给已配置的 Muse 会话。验证码、支付、银行等敏感正文先在本机过滤，不因过滤而上传；已放行的正文仍属于你主动授权转发的内容，请谨慎选择应用。
- **检查更新**：仅当你点击“检查更新”时，应用直连 GitHub 的公开 Releases API；请求包含通用 User-Agent（含版本号）与 GitHub API 固定请求头，不上传账号、广告 ID、手机号、设备指纹或聊天内容。该请求会让 GitHub 按其政策看到常规网络信息（如 IP）。发现新版本后只打开浏览器，由你决定下载；应用不自动安装。
- **打开外部链接**：由你的浏览器访问 GitHub；适用浏览器与 GitHub 的隐私政策。

### 4. 权限与第三方组件

麦克风、蓝牙、通知、通知使用权、悬浮窗/全屏通知、闹钟、网络等权限均为对应功能所需，可在系统设置撤回；撤回后相关功能不可用但不会绕过系统限制。应用查询可启动应用仅用于“打开应用”工具及通知转发选择。第三方 SDK、模型及库见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)，其处理规则以各自上游为准。

### 5. 保留、删除与安全

我们不在服务器保留你的数据。你可随时在应用或 Android 设置中清除数据/卸载应用，或撤销授权、删除官方会话与图片。设备丢失或系统被攻破时的安全取决于系统锁屏与官方连接安全；项目不承诺绝对安全，详见 [SECURITY.md](SECURITY.md)。项目不面向 13 岁以下儿童，也不用于医疗、法律或紧急安全用途。

### 6. 变更与联系

重大变更会随源码与发行说明更新本文件。隐私问题请发邮件至 **RenNian <yuniananmax@Gmail.com>**（主题 `[Nexus Privacy]`），不要在公开 Issue 附上私人数据。

## English

**Who processes data.** Nexus (repository Muse-Nexus) is an open-source Android client maintained by RenNian. The project runs no accounts, backend, advertising or analytics. The maintainer does not collect your chats, voiceprints or device data through Nexus. When you use Meta Muse's official connection, messages, voice, memory and account data are processed by those official services under their own terms and privacy policies.

**Stored on your phone.** Official connection tokens, sessions, preferences, synced chats and image caches live in Android app-private storage; Android backup is disabled. Pictures you select are copied or compressed into private pending storage and are not uploaded until you press Send. Voiceprints, offline wake-word settings, notification forwarding choices and focus states are processed on-device; Nexus does not upload voiceprints or run a custom inference backend. The microphone is used only for enabled voice features, including official push-to-talk calls.

**When data leaves the device.** Official messages, voice, pictures, calls, reminders and phone-tool requests/results travel through the official SDK/HTTPS/WSS to Meta Muse's official services and your bound session. Notification forwarding is **off by default** and opt-in per app and channel; verification codes, payment and banking secrets are filtered locally first, but allowed notifications are forwarded to your configured Muse session at your direction. A manual update check directly contacts GitHub's public Releases API and sends a generic User-Agent containing the app version, fixed API headers and ordinary network metadata such as your IP; it sends no account, device identifier, phone number, chat content or voiceprint. Nexus never silently downloads or installs an APK; it opens GitHub in your browser after you confirm. External links are handled by your browser and GitHub under their policies.

**Permissions and third parties.** Microphone, Bluetooth, notifications, notification-listener access, overlay/full-screen, alarm and network permissions serve corresponding features and can be revoked in Android settings; features stop working without them. Package visibility is used only for choosing apps in notification forwarding and the open-app tool. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for third-party components and their own privacy practices.

**Retention, deletion and security.** The maintainer keeps no server-side copies of your data. Clear app data/uninstall, revoke permissions or delete official sessions at any time. Local security also depends on your device lock and the official connection; no system is absolutely secure. Nexus is not directed to children under 13 and is not a medical, legal or emergency service.

**Changes and contact.** Material changes are published with the source and release notes. Privacy questions: **RenNian <yuniananmax@Gmail.com>**, subject `[Nexus Privacy]`. Never post private data in a public issue.
