# 第三方组件与开源合规审计 / Third-Party & Licensing Audit

审计基线：2027-01-01，目标版本 `v0.7.0-beta`。本报告说明“哪些东西在包里、凭什么能再分发、哪些仍需发布后持续复核”。它不是法律意见；有商业发布、专利或高风险用途时请自行取得专业意见。

## 1. 版权与许可证边界

- **原创作品**（源码、测试、脚本、文档、项目自制图标及 `hanzi_tokens.tsv`）：Copyright (C) 2027 RenNian，AGPL-3.0-only。根 `LICENSE` 使用 SPDX 官方文本；`NOTICE` 说明网络交互与来源义务。
- **商业授权**：闭源分发或无法满足 AGPL 的商用需另行与版权人签署书面商业许可；[COMMERCIAL-LICENSE.md](../COMMERCIAL-LICENSE.md) 只是邀约说明，不是自动例外，也不改变已获得 AGPL 授权的永久有效。
- **贡献授权**：[CLA.md](../CLA.md) 区分个人与实体贡献，保留署名，允许版权人将贡献用于 AGPL 与商业双轨。未签署 CLA 的社区 Patch 不并入正式分支；不能把“贡献给别人 AGPL 的仓库”误当成自动取得独立商业授权。
- **第三方商标与云服务**：Muse、Meta 为各自权利人商标；Nexus 不宣称官方出品或背书。官方 SDK 的 MIT 许可只覆盖其代码，不授予 Muse 云服务免费或无限使用权。

## 2. 运行时依赖与证据

完整随包声明在 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)，应用内“关于 Nexus → 第三方开源许可”读取同一内容（`assets/licenses/THIRD_PARTY_NOTICES.md`）。用 `cd android && ./gradlew :app:dependencies --configuration releaseRuntimeClasspath` 可重现解析版本。直接与主要传递依赖如下：

| 组件 | 解析/锁定方式 | 上游许可 | 合规处理 |
| --- | --- | --- | --- |
| `com.github.nuitsjp.muse-gadget-android:media-rtc`、`wakeword` `v0.5.0` | JitPack，仓库仅允许该 group | MIT，Copyright (c) 2026 Atsushi Nakamura | 附录保留 MIT 全文；升级前复核差分与 NOTICE |
| `sherpa-onnx.aar` 官方 v1.12.21 CPU 预编译 | `android/app/libs/`，Git 跟踪，SHA-256 见 Notices | Apache-2.0（k2-fsa/sherpa-onnx）；内含 ONNX Runtime MIT | 替换早期来源不明本地 AAR；发布包仅含 ARM 库 |
| AndroidX、Compose BOM `2024.10.01`、Lifecycle 等 | Google Maven | Apache-2.0 | 完整 AAR 许可不重打包全部文本，随上游许可证引用；发行时保留 Notices |
| Kotlin stdlib、kotlinx-coroutines `1.9.0` | Maven Central | Apache-2.0 | 同上 |
| OkHttp、Okio、Gson、Bouncy Castle 等 | 官方 SDK/传递依赖 | Apache-2.0 / Gson Apache-2.0 / BC MIT 风格 | 仅作为未修改库链接；升级由 Dependabot/人工审查 |
| JUnit `4.13.2`、`org.json:json:20231013` | 仅 `testImplementation` | EPL-1.0 / JSON License（JVM 测试实现） | 不进入 APK；只用于离线单元测试 |

**Gradle 插件**（Android Gradle Plugin、Kotlin/Compose 编译器插件）是构建工具，其二进制不重新以源码发布；构建元数据与插件版本以仓库 Gradle 文件为准。

## 3. 模型与二进制资产审计

模型权重不提交 Git。[`third_party/assets.lock.json`](../third_party/assets.lock.json) 锁定 URL、SHA-256、字节数及归档成员；`scripts/fetch_third_party_assets.py` 逐项校验，CI 每次重新拉取。`python scripts/fetch_third_party_assets.py --check` 验证本地 AAR/模型/TSV。

| 资产 | 来源与版本 | 许可结论 | 风险/边界 |
| --- | --- | --- | --- |
| `silero_vad.onnx` 643,854 B | sherpa-onnx `asr-models/silero_vad.onnx` | Silero VAD 上游 MIT；允许商业使用 | 固定哈希；上游模型导出格式变化须更新锁文件并复核 |
| `3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx` 28,281,139 B | sherpa-onnx speaker release，URL 保留上游目录拼写 `speaker-recongition-models` | 3D-Speaker/CAM++ 上游 Apache-2.0 | 模型卡与软件仓库是不同声明层次；不要声称项目拥有模型权重 |
| KWS Zipformer WenetSpeech 3.3M（encoder/decoder/joiner/tokens，约 5.7 MB） | sherpa-onnx `kws-models/...2024-01-01.tar.bz2`，32,654,866 B | 上游模型卡/发布声明 Apache-2.0 | **发布前重点复核项**：上游 AGENTS/数据说明可能比许可证更严格；WenetSpeech 数据集条款独立于模型代码/权重许可。v0.7.0-beta 以上游仓库在对应提交公开的 Apache-2.0 声明为再分发依据；商用/高价值发布前由发布者按地区复核 |
| `hanzi_tokens.tsv` 231,510 B | 本项目维护的汉字→拼音/token 映射，共 20,915 行 | 项目原创数据按 AGPL-3.0-only | 不属于官方归档；上游类似映射的许可证**未继承**，只做语言学事实映射，不含第三方代码/注释 |
| 应用图标/壁纸等品牌资产 | 项目维护者确认：最终图标及其图标包由官方 Muse 生成；其余为项目历史资产 | 项目自有发布资产，应用图标按 AGPL-3.0-only 随项目发布；不涉及外部图库素材 | 发行包所用最终图标为环形丝带变体；AI 生成不自动排除与第三方标识近似的可能，维护者应保留原始生成/导出记录；壁纸若替换为他人角色图须另获许可 |

### 已执行的审计动作

1. 发现原 AAR 无来源记录：官方 Release 重新下载并核对大小/哈希，替换且保留构建目录备份（不入库）。从官方归档提取信息确认包含标准 ONNX Runtime，不包含旧实验 RKNN 私有库。
2. 通过 GitHub license API/仓库 LICENSE 与模型归档 README 核对 SDK MIT、Silero MIT、sherpa/3D-Speaker Apache-2.0。
3. 将模型权重、缓存和签名材料排除 Git；自制 TSV 从忽略目录移入可跟踪源码资产，并保留上游归档成员哈希。
4. CI 使用锁定脚本全新下载，防止供应链替换；发布流程对 APK 生成 SHA-256 并验证签名。

## 4. 仍需持续跟踪

- 上游 WenetSpeech KWS 资产声明在其后版本可能修订；若收紧或删除许可，应切回 Apache-2.0 明确的自训模型或自建 KWS，而不是继续分发有疑义权重。
- AGPL 第 13 条网络交互：本客户端的移动端使用通常不向第三方提供修改版；若有人把修改版作为网络服务运营，必须向用户提供对应源码。源码公开仓库不替代运营商自己的义务。
- 第三方 SDK 会解析传递依赖；升级版本、引入闭源库、更改实际打包 ABI/模型前，PR 必须更新 Notices 与锁文件。CI 只验证已知成分，不能自动证明法律结论。

English summary: original work is AGPL-3.0-only with separate paid commercial licensing and a CLA; third-party libraries, SDKs, models and ONNX runtime keep their own licenses. The official sherpa-onnx v1.12.21 AAR replaces an unverifiable local binary. Models are pinned by URL/size/SHA-256 and fetched in CI. WenetSpeech dataset terms and evolving upstream model cards warrant renewed review before high-risk or commercial redistribution; this report is engineering diligence, not legal advice.
