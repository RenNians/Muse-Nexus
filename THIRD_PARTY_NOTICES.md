# Nexus 第三方组件与许可声明 / Third-Party Notices

本文件随 Nexus 原创源码及发行包提供。Nexus 原创部分的许可写在 [LICENSE](LICENSE) 与 [NOTICE](NOTICE) 中；下列第三方组件不被 Nexus 重新授权，其版权与许可仍归各自权利人。许可证全文见本文件附录及 [`third_party/licenses/`](third_party/licenses/)。

This file accompanies original Nexus source and binary distributions. Original Nexus work is licensed under [LICENSE](LICENSE) and [NOTICE](NOTICE). The components below are not relicensed by Nexus and remain under their respective copyrights and licenses. Full texts appear in the appendices and [`third_party/licenses/`](third_party/licenses/).

## 1. 随 APK 运行或打包的软件 / Software used by the app

| 组件 / Component | 用途 / Purpose | 版本与来源 / Version and source | 声明许可 / Declared license |
| --- | --- | --- | --- |
| AndroidX / Jetpack Compose / Material | Android UI、生命周期、媒体与权限支持 | Google Maven 解析的实际版本，以 Gradle 依赖锁定/报告为准 | Apache-2.0 |
| Kotlin、kotlinx.coroutines | Kotlin 运行时与异步任务 | JetBrains / Maven Central | Apache-2.0 |
| OkHttp、Okio | 网络栈（包括官方 SDK 的传递依赖） | Square / Maven Central | Apache-2.0 |
| Gson | JSON（官方 SDK 的传递依赖） | Google / Maven Central | Apache-2.0 |
| Bouncy Castle | 加密算法（官方 SDK 的传递依赖） | Legion of the Bouncy Castle / Maven Central | MIT 风格 Bouncy Castle Licence |
| Muse Gadget Android SDK `media-rtc`、`wakeword` | 官方配对、加密连接、语音与唤醒 | `com.github.nuitsjp.muse-gadget-android:v0.5.1`，GitHub `nuitsjp/muse-gadget-android` | MIT，Copyright (c) 2026 Atsushi Nakamura |
| Shizuku API & Provider | 可选免 Root ADB 操控引擎（UserService Binder 通道） | `dev.rikka.shizuku:api:13.1.5`、`dev.rikka.shizuku:provider:13.1.5`，Maven Central / GitHub `RikkaApps/Shizuku-API` | MIT，Copyright (c) RikkaApps |
| sherpa-onnx Android 预编译库 | 端侧 VAD、声纹与自定义唤醒推理 | 官方发布 `v1.12.21` 的 `sherpa-onnx-static-link-onnxruntime-1.12.21.aar`；本地文件 `android/app/libs/sherpa-onnx.aar`，SHA-256 `8b2b8403eac82ed2804cbf8baeaa3883f45e119d9c9e756fb9fe5e8d5365059d` | Apache-2.0（上游 `k2-fsa/sherpa-onnx`） |
| ONNX Runtime（sherpa 内含） | 官方 sherpa AAR 内含的语音模型推理运行时 | 随 sherpa-onnx v1.12.21 官方产物分发 | MIT（Microsoft Corporation） |
| ONNX Runtime Android | 端侧离线 PP-OCRv5 屏幕文字补盲原生加速推理引擎（仅 `arm64-v8a`） | `com.microsoft.onnxruntime:onnxruntime-android:1.32.0`，Maven Central | MIT（Microsoft Corporation） |

说明：本项目已用 `k2-fsa/sherpa-onnx` 官方 GitHub Release 的 CPU 预编译 AAR 替换开发期间来源不明的本地构建；公开仓库中的 AAR 可通过上面的版本、URL 与哈希核对，不包含本地实验版的 RKNN 私有库。Gradle 还会解析 Compose、AndroidX、Bouncy Castle 等传递依赖，完整运行时列表应以对应提交 `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` 的输出为准；这些库的许可文本与版权声明随其上游制品或仓库提供。

Note: the app now uses the official CPU prebuilt artifact from the `k2-fsa/sherpa-onnx` GitHub Release instead of an untraceable local build. The public AAR is identified by the version, URL and hash above and does not carry the RKNN proprietary library from the earlier experiment. Transitive dependency versions are resolved by Gradle; their own notices travel with their upstream artifacts.

## 2. 随包分发的模型与项目数据 / Bundled models and project data

| 材料 / Material | 下载或维护来源 / Source | 本地 SHA-256 | 许可与说明 / License and notes |
| --- | --- | --- | --- |
| `silero_vad.onnx` | sherpa-onnx Release `asr-models/silero_vad.onnx`，清单见 [`third_party/assets.lock.json`](third_party/assets.lock.json) | `9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6` | 上游 Silero VAD 项目为 MIT，Copyright (c) 2020-present Silero Team |
| `3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx` | sherpa-onnx Release `speaker-recongition-models/`（上游 URL 拼写），锁定于同一清单 | `e6af4d4c444f3dab01d991bb9b7d5af98eb979e329f6c8880a19d5553561ed25` | 3D-Speaker / CAM++ 上游仓库声明 Apache-2.0；模型由 `modelscope/3D-Speaker` 研究项目公开并随 sherpa 发布，不改变任何训练数据或第三方素材的原有条款 |
| WenetSpeech Zipformer KWS 3.3M（`encoder.int8.onnx`、`decoder.onnx`、`joiner.int8.onnx`、`tokens.txt`） | sherpa-onnx Release `kws-models/sherpa-onnx-kws-zipformer-wenetspeech-3.3M-2024-01-01.tar.bz2`；归档及成员哈希锁定于同一清单 | 见资产锁文件 | 上游模型目录/ModelScope 模型卡声明 Apache-2.0；WenetSpeech 数据集本身另有独立使用条款，不因软件许可而改变；使用或再分发模型前请按你的法域与用途复核 |
| `assets/kws_zh/hanzi_tokens.tsv` | Nexus 项目自维护的汉字到拼音/token 映射；**不来自官方 KWS 模型归档** | `7125091ff9f21934156e1326ef8360fc4f2e460071d1b97f655805dcb5239781` | 作为 Nexus 原创数据按 AGPL-3.0-only 提供；不宣称得到上游背书 |
| PP-OCRv5 Mobile ONNX（`ch_PP-OCRv5_det_mobile.onnx`、`ch_PP-OCRv5_rec_mobile.onnx`，**不随 APK 打包，仅用户在设置页按需下载**） | RapidOCR 官方 `v3.10.0` ModelScope 仓库及 HuggingFace 镜像（清单固化于 `OcrModelManifest.kt`） | Det `4d97c44a20d30a81aad087d6a396b08f786c4635742afc391f6621f5c6ae78ae`；Rec `5825fc7ebf84ae7a412be049820b4d86d77620f204a041697b0494669b1742c5` | PaddleOCR / RapidOCR 上游声明 Apache-2.0；下载落盘前强制校验字节长度与 SHA-256，支持随时删除 |

第三方模型仅用于运行端侧语音功能，不授予 Nexus 或任何第三方商标、专利或其他未明确授予的权利。模型输出与适用法下的责任由使用者自行评估。

## 3. 构建工具 / Build-time tools

JDK、Android SDK、Gradle、Android Gradle Plugin 与 Kotlin 编译器用于构建，不随原创源代码重新分发；若某个发行包内含其运行库（例如 Kotlin 标准库），以第 1 节及该制品的上游声明为准。

## 附录 A：Apache License 2.0 / Appendix A

以下为 Apache Software Foundation 发布的 Apache License 2.0 原文，适用于上表声明为 Apache-2.0 的组件。各组件版权归其各自贡献者所有。

```text
Apache License
                           Version 2.0, January 2004
                        http://www.apache.org/licenses/

   TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

   1. Definitions.

      "License" shall mean the terms and conditions for use, reproduction,
      and distribution as defined by Sections 1 through 9 of this document.

      "Licensor" shall mean the copyright owner or entity authorized by
      the copyright owner that is granting the License.

      "Legal Entity" shall mean the union of the acting entity and all
      other entities that control, are controlled by, or are under common
      control with that entity. For the purposes of this definition,
      "control" means (i) the power, direct or indirect, to cause the
      direction or management of such entity, whether by contract or
      otherwise, or (ii) ownership of fifty percent (50%) or more of the
      outstanding shares, or (iii) beneficial ownership of such entity.

      "You" (or "Your") shall mean an individual or Legal Entity
      exercising permissions granted by this License.

      "Source" form shall mean the preferred form for making modifications,
      including but not limited to software source code, documentation
      source, and configuration files.

      "Object" form shall mean any form resulting from mechanical
      transformation or translation of a Source form, including but
      not limited to compiled object code, generated documentation,
      and conversions to other media types.

      "Work" shall mean the work of authorship, whether in Source or
      Object form, made available under the License, as indicated by a
      copyright notice that is included in or attached to the work
      (an example is provided in the Appendix below).

      "Derivative Works" shall mean any work, whether in Source or Object
      form, that is based on (or derived from) the Work and for which the
      editorial revisions, annotations, elaborations, or other modifications
      represent, as a whole, an original work of authorship. For the purposes
      of this License, Derivative Works shall not include works that remain
      separable from, or merely link (or bind by name) to the interfaces of,
      the Work and Derivative Works thereof.

      "Contribution" shall mean any work of authorship, including
      the original version of the Work and any modifications or additions
      to that Work or Derivative Works thereof, that is intentionally
      submitted to Licensor for inclusion in the Work by the copyright owner
      or by an individual or Legal Entity authorized to submit on behalf of
      the copyright owner. For the purposes of this definition, "submitted"
      means any form of electronic, verbal, or written communication sent
      to the Licensor or its representatives, including but not limited to
      communication on electronic mailing lists, source code control systems,
      and issue tracking systems that are managed by, or on behalf of, the
      Licensor for the purpose of discussing and improving the Work, but
      excluding communication that is conspicuously marked or otherwise
      designated in writing by the copyright owner as "Not a Contribution."

      "Contributor" shall mean Licensor and any individual or Legal Entity
      on behalf of whom a Contribution has been received by Licensor and
      subsequently incorporated within the Work.

   2. Grant of Copyright License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      copyright license to reproduce, prepare Derivative Works of,
      publicly display, publicly perform, sublicense, and distribute the
      Work and such Derivative Works in Source or Object form.

   3. Grant of Patent License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      (except as stated in this section) patent license to make, have made,
      use, offer to sell, sell, import, and otherwise transfer the Work,
      where such license applies only to those patent claims licensable
      by such Contributor that are necessarily infringed by their
      Contribution(s) alone or by combination of their Contribution(s)
      with the Work to which such Contribution(s) was submitted. If You
      institute patent litigation against any entity (including a
      cross-claim or counterclaim in a lawsuit) alleging that the Work
      or a Contribution incorporated within the Work constitutes direct
      or contributory patent infringement, then any patent licenses
      granted to You under this License for that Work shall terminate
      as of the date such litigation is filed.

   4. Redistribution. You may reproduce and distribute copies of the
      Work or Derivative Works thereof in any medium, with or without
      modifications, and in Source or Object form, provided that You
      meet the following conditions:

      (a) You must give any other recipients of the Work or
          Derivative Works a copy of this License; and

      (b) You must cause any modified files to carry prominent notices
          stating that You changed the files; and

      (c) You must retain, in the Source form of any Derivative Works
          that You distribute, all copyright, patent, trademark, and
          attribution notices from the Source form of the Work,
          excluding those notices that do not pertain to any part of
          the Derivative Works; and

      (d) If the Work includes a "NOTICE" text file as part of its
          distribution, then any Derivative Works that You distribute must
          include a readable copy of the attribution notices contained
          within such NOTICE file, excluding those notices that do not
          pertain to any part of the Derivative Works, in at least one
          of the following places: within a NOTICE text file distributed
          as part of the Derivative Works; within the Source form or
          documentation, if provided along with the Derivative Works; or,
          within a display generated by the Derivative Works, if and
          wherever such third-party notices normally appear. The contents
          of the NOTICE file are for informational purposes only and
          do not modify the License. You may add Your own attribution
          notices within Derivative Works that You distribute, alongside
          or as an addendum to the NOTICE text from the Work, provided
          that such additional attribution notices cannot be construed
          as modifying the License.

      You may add Your own copyright statement to Your modifications and
      may provide additional or different license terms and conditions
      for use, reproduction, or distribution of Your modifications, or
      for any such Derivative Works as a whole, provided Your use,
      reproduction, and distribution of the Work otherwise complies with
      the conditions stated in this License.

   5. Submission of Contributions. Unless You explicitly state otherwise,
      any Contribution intentionally submitted for inclusion in the Work
      by You to the Licensor shall be under the terms and conditions of
      this License, without any additional terms or conditions.
      Notwithstanding the above, nothing herein shall supersede or modify
      the terms of any separate license agreement you may have executed
      with Licensor regarding such Contributions.

   6. Trademarks. This License does not grant permission to use the trade
      names, trademarks, service marks, or product names of the Licensor,
      except as required for reasonable and customary use in describing the
      origin of the Work and reproducing the content of the NOTICE file.

   7. Disclaimer of Warranty. Unless required by applicable law or
      agreed to in writing, Licensor provides the Work (and each
      Contributor provides its Contributions) on an "AS IS" BASIS,
      WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or
      implied, including, without limitation, any warranties or conditions
      of TITLE, NON-INFRINGEMENT, MERCHANTABILITY, or FITNESS FOR A
      PARTICULAR PURPOSE. You are solely responsible for determining the
      appropriateness of using or redistributing the Work and assume any
      risks associated with Your exercise of permissions under this License.

   8. Limitation of Liability. In no event and under no legal theory,
      whether in tort (including negligence), contract, or otherwise,
      unless required by applicable law (such as deliberate and grossly
      negligent acts) or agreed to in writing, shall any Contributor be
      liable to You for damages, including any direct, indirect, special,
      incidental, or consequential damages of any character arising as a
      result of this License or out of the use or inability to use the
      Work (including but not limited to damages for loss of goodwill,
      work stoppage, computer failure or malfunction, or any and all
      other commercial damages or losses), even if such Contributor
      has been advised of the possibility of such damages.

   9. Accepting Warranty or Additional Liability. While redistributing
      the Work or Derivative Works thereof, You may choose to offer,
      and charge a fee for, acceptance of support, warranty, indemnity,
      or other liability obligations and/or rights consistent with this
      License. However, in accepting such obligations, You may act only
      on Your own behalf and on Your sole responsibility, not on behalf
      of any other Contributor, and only if You agree to indemnify,
      defend, and hold each Contributor harmless for any liability
      incurred by, or claims asserted against, such Contributor by reason
      of your accepting any such warranty or additional liability.

   END OF TERMS AND CONDITIONS

   APPENDIX: How to apply the Apache License to your work.

      To apply the Apache License to your work, attach the following
      boilerplate notice, with the fields enclosed by brackets "[]"
      replaced with your own identifying information. (Don't include
      the brackets!)  The text should be enclosed in the appropriate
      comment syntax for the file format. We also recommend that a
      file or class name and description of purpose be included on the
      same "printed page" as the copyright notice for easier
      identification within third-party archives.

   Copyright [yyyy] [name of copyright owner]

   Licensed under the Apache License, Version 2.0 (the "License");
   you may not use this file except in compliance with the License.
   You may obtain a copy of the License at

       http://www.apache.org/licenses/LICENSE-2.0

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.
```

## 附录 B：Muse Gadget Android SDK / Appendix B

```text
MIT License

Copyright (c) 2026 Atsushi Nakamura

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## 附录 C：Silero VAD / Appendix C

```text
MIT License

Copyright (c) 2020-present Silero Team

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## 附录 D：ONNX Runtime / Appendix D

```text
MIT License

Copyright (c) Microsoft Corporation. All rights reserved.

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

其他 MIT 风格/传递组件请以相应制品 LICENSE/NOTICE 为准；若发现遗漏，请通过仓库 Issue 联系补充。
