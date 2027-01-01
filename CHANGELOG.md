# 更新日志 / Changelog

本项目遵循语义化版本；预发布阶段仍可能调整内部接口。日期为 Asia/Shanghai。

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
