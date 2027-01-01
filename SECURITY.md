# 安全策略 / Security Policy

[简体中文](#简体中文) · [English](#english)

## 简体中文

### 支持的版本

维护者只为最新的公开预发布或正式版提供安全修复；旧 Beta 可能不再收到补丁。版本信息以 [GitHub Releases](https://github.com/RenNians/Muse-Nexus/releases) 为准。

### 私下报告漏洞

请不要在公开 Issue、讨论、截图或聊天群中披露尚未修复的漏洞、利用代码或真实用户数据。请发送邮件至 **RenNian <yuniananmax@Gmail.com>**，主题 `[Nexus Security]`，尽量包含：

- 受影响的 Nexus 版本、Android 版本与机型或模拟器环境；
- 问题类型与影响（例如令牌暴露、本地文件访问、消息伪造、通知隐私绕过）；
- 最小复现步骤或概念性验证，必要日志须脱敏；
- 是否已在你的设备上实际验证，以及你希望的披露时间。

不要在首封邮件附带你的官方 Token、验证码、签名密钥、个人聊天数据库或他人的隐私数据。维护者会确认收件、评估影响并协调修复与披露。请给维护者合理的修复窗口，不向第三方出售或利用漏洞。

### 范围与资产

本项目欢迎善意安全研究；测试应限于你拥有或获准使用的设备、账号和仓库副本。请勿对 Meta Muse 官方服务、GitHub 或其他第三方进行拒绝服务、数据抓取、账号接管或违反其条款的测试。第三方 SDK 的漏洞请同时告知相应上游。

### 已采取的基础措施

- 官方 API 与更新检查使用 HTTPS；应用禁止明文流量；更新链接只允许官方仓库 Releases 路径。
- 更新检查只读公开 GitHub API，不上传设备标识，不自动安装 APK。
- 仓库 CI 执行单元测试、Lint、模型校验与密钥/构建产物检查；发行说明公布校验和。
- 这些措施不能替代独立安全审计；项目按 AGPL 原文不提供担保。

## English

**Supported versions.** Security fixes target the newest public pre-release/stable release listed at [GitHub Releases](https://github.com/RenNians/Muse-Nexus/releases).

**Reporting.** Email **RenNian <yuniananmax@Gmail.com>** with subject `[Nexus Security]`. Include affected version/device, impact, minimal reproduction or proof of concept, and whether it was verified. Redact credentials and personal data; do not attach real tokens, signing keys, chat databases or another person's data. Do not disclose the issue publicly before a fix is coordinated. Maintainers will acknowledge, triage and coordinate disclosure with good-faith reporters.

**Scope.** Act in good faith on devices, accounts and repository copies you own or are authorized to test. Do not attack Meta Muse services, GitHub or other third parties, perform denial of service, steal credentials or violate third-party terms. Report vulnerabilities in third-party SDKs upstream too.

**No warranty.** The project is provided under AGPL-3.0 without warranty. Repository hardening is not a substitute for an independent security audit.
