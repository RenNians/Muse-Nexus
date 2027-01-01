# 参与贡献 / Contributing to Nexus

感谢你愿意让 Nexus 更可靠。本文为精简双语指南；提交贡献即表示你同意 [CLA.md](CLA.md) 与 [行为准则](CODE_OF_CONDUCT.md)。 / Thank you for improving Nexus. By contributing you agree to [CLA.md](CLA.md) and the [Code of Conduct](CODE_OF_CONDUCT.md).

## 开始之前 / Before you start

- 使用中文或英文提交 Issue 均可；Bug 请提供 Nexus 版本、Android 版本与机型、复现步骤、预期/实际结果，以及去掉私人信息后的日志。功能提案请先描述真实使用场景与边界，避免只给实现名词。
- 只提交你有权贡献的原创内容。引用第三方代码、模型或素材前先读 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)，并在 PR 标明来源、版本与许可证。
- 不要在 Issue、截图、日志、测试夹具或提交里写入真实 Token、授权码、手机号、聊天数据库、声纹或他人隐私。安全漏洞走 [SECURITY.md](SECURITY.md)。

## 开发流程 / Development workflow

1. 从 `main` 创建短生命周期分支，一个 PR 聚焦一个问题；避免顺手重构无关模块。
2. 第一次构建先运行 `python scripts/fetch_third_party_assets.py --check`，缺失时运行不带 `--check` 的同一脚本。模型目录不入库；不要提交 `android/local.properties`、`.cache/`、`dist/`、APK、AAB、签名密钥或 `android/**/build/`。
3. 关键逻辑写清晰的中文注释。Kotlin 代码沿用现有结构与命名；新增或修改的原创文件加 SPDX 与版权行。不要破坏 UTF-8 编码与既有换行风格。
4. 涉及聊天/存储/同步的行为修改必须新增纯逻辑测试，并在 PR 写明真机或实际日志证据；未验证项目须明确标为“未验证”。
5. 不要以删除断言、跳过失败测试或硬编码期望值来换绿。修复 Bug 应解释根因及防回归措施。

## 本地检查 / Local checks

```bash
python scripts/fetch_third_party_assets.py --check
cd android
./gradlew :app:compileDebugKotlin :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

测试依赖 JVM 上的 `org.json:json` 实现，Android 打包使用系统自带实现，不把测试用 JVM 包打进 APK。部分 Windows 中文路径会让 Gradle worker 报 `ClassNotFoundException`；CI 在 Ubuntu 运行测试。本地可换 WSL/ASCII 路径，或先用 Gradle 导出单元测试 classpath 再用 `java -cp ... org.junit.runner.JUnitCore` 直接运行；回执中如实注明方式，不能把 initializationError 说成通过。

发布由维护者执行：版本号、`CHANGELOG.md` 与标签一致，预发布标签如 `v0.7.0-beta` 必须以 `-` 结尾表示稳定版之外的预发布。CI/CD 说明见 [docs/release-and-ci.md](docs/release-and-ci.md)。

## Pull Request 清单 / PR checklist

- [ ] 我已阅读并同意 [CLA.md](CLA.md)，且有权提交本贡献（包括雇主授权）。
- [ ] 描述根因、改动范围、用户可见变化与取舍；关联 Issue（如有）。
- [ ] 标明新文件、第三方代码/素材/模型的来源和许可证，并同步必要声明。
- [ ] 已实际编译、运行相关测试；回执包含命令、通过数量、失败项与未验证项。
- [ ] 截图/日志已脱敏；无密钥、Token、个人聊天内容或用户数据。
- [ ] 文档（README、工具手册、隐私或发布说明）与行为一致。

维护者会基于正确性、可维护性、隐私影响与范围克制审查。可以拒绝不安全、来源不明或不遵守行为准则的贡献。

---

**English quick guide.** Open a focused issue or pull request with reproduction steps, actual results and redacted evidence. Only contribute material you are entitled to license; disclose third-party provenance and licenses. Check the CLA box to accept [CLA.md](CLA.md). Fetch pinned models with the script above, never commit APKs, signing keys, tokens, personal data or generated model weights. Explain root cause, tests run and anything left unverified. Do not weaken tests to make CI pass. Security reports go through [SECURITY.md](SECURITY.md), not public issues. Release tags and `versionName` follow `CHANGELOG.md`; workflow details are in [docs/release-and-ci.md](docs/release-and-ci.md).
