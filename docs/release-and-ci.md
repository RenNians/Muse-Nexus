# 发布、持续集成与更新检查 / Release & CI/CD

## 1. 方案 A：GitHub Release 手动检查

Nexus 不运行自建更新服务器，不自动下载或安装 APK。`NexusUpdateChecker` 只读 `https://api.github.com/repos/RenNians/Muse-Nexus/releases?per_page=20`，限制响应 1 MiB、超时 8 秒、说明 6,000 字符，禁止重定向和明文。SemVer 规则：

- 只考虑非草稿 Release，标签可带 `v` 前缀，必须是 SemVer；只有 Release 标记 prerelease 或标签带预发布段时才按预发布处理。
- 稳定版忽略所有预发布；预发布版可看到更新的预发布或稳定版；当前已是最高可用版本则显示“已是最新可用版本”。
- Release 链接必须落在 `https://github.com/RenNians/Muse-Nexus/releases/`；显示新版本弹窗，只有用户点“前往 GitHub 下载”才交给浏览器。浏览器下载/安装由 Android 与用户确认，应用不申请安装包权限。
- GitHub 未认证 API 有速率限制；403/429、超时、离线、异常 JSON 都显示失败原因，不自动重试轰炸。更新检查只在用户点击时发生。

## 2. CI（每次 PR / main 推送）

`.github/workflows/ci.yml` 在 Ubuntu 执行，权限仅 `contents: read`、并发取消旧任务：

1. `verify`: 安装 Python、运行 `scripts/check_repository.py`（许可证/文档/锁文件/禁止跟踪构建产物与密钥/危险私档名称）。
2. `build-test`: JDK 21（Gradle toolchain 兼容 JDK 17 字节码）+ Python；全新拉取模型并校验；执行 `:app:testDebugUnitTest :app:lintDebug :app:assembleRelease`；上传测试报告、lint 报告和 release APK 为构建证据。测试使用真实 JVM `org.json` 实现，不使用 Android stub。
3. 任何一步失败即不通过；分支保护可要求 `verify` 与 `build-test` 两个必过检查。

Android 单元测试不模拟真机麦克风/蓝牙；发布前仍须在真实设备上验证更新弹窗、权限与聊天关键路径。

## 3. CD（版本标签）

`.github/workflows/release.yml` 只在 `v*.*.*` 标签（如 `v0.7.2-beta`）触发，或维护者手动确认该标签的 workflow_dispatch。流程先严格校验：标签去 `v` 必须等于 `android/app/build.gradle.kts` 的 `versionName`，`CHANGELOG.md` 必须有对应条目，带 `-` 的标签自动标记 prerelease，正式标签要求稳定 SemVer。未通过不发布。

发布签名：工作流从 GitHub Actions 加密 Secrets 读取 `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`，只在 runner 临时目录解码 `.jks`，Gradle 通过环境变量读取，不写进仓库、日志或构建产物以外位置。缺失或签名校验失败即中止。`v0.7.0-beta` 与沿用同一升级链的 `v0.7.1-beta` 使用维护者早期安装的升级签名；测试 debug 签名不应当作最终商业发行密钥，后续稳定版要建立专用 release key 的备份与轮换公告。

门禁通过后构建带签名的 release APK，用 Android Build Tools 的 `apksigner verify` 验证，生成 `SHA256SUMS.txt`，再用 `gh release create --prerelease` 发布 APK、校验和、许可证与第三方声明。Release、Tag 与源码一一对应。禁止 force-push/移动已发布 tag；如发布错误，撤回 release 并递增版本，不覆盖同一版本。

## 4. 维护者本地流程

```bash
python scripts/check_repository.py
python scripts/fetch_third_party_assets.py --check
cd android
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
```

本地私有签名可通过同名环境变量提供；不设置时 assembleRelease 输出 unsigned 包供检查，绝不误发布。`scripts/release_notes.py` 从 CHANGELOG 抽取当前版本用于核对。GitHub 密钥仅在项目 Settings → Secrets and variables → Actions 配置；贡献者/PR 永远拿不到。Dependabot 提议依赖升级，仍需审阅许可证与测试后才能合并。

## 5. 发布前人工清单

- [ ] CHANGELOG、版本号、说明中的下载签名与标签一致。
- [ ] CI 绿，测试数、Lint、APK 只含 ARM、哈希记录。
- [ ] 真机验证“设置 → 关于 Nexus”、AGPL/商业/第三方/隐私四个离线文档、手动更新最新与失败分支。
- [ ] 仓库无密钥、Token、授权码、聊天数据库、个人截图、签名文件与模型缓存；历史提交若曾泄露则轮换凭据。
- [ ] Release 页面公开可访问且标记 Pre-release；`NexusUpdateChecker` 实际从 GitHub 返回预期版本。

English summary: CI verifies repository hygiene, pinned assets, unit tests, lint and release build. Tag workflow enforces version/changelog, uses encrypted signing secrets and publishes signed APK with checksums and notices. Manual update checks are read-only GitHub API calls with bounded parsing and user-confirmed browser download only.
