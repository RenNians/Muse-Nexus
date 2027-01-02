# Nexus · Muse-Nexus

[简体中文](README.md) · [English](README.en.md)

[![License: AGPL-3.0-only](https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg)](LICENSE)
[![Status: beta](https://img.shields.io/badge/status-beta-orange.svg)](https://github.com/RenNians/Muse-Nexus/releases)
[![Platform: Android 9+](https://img.shields.io/badge/platform-Android%209%2B-3ddc84.svg)](https://developer.android.com/guide/topics/manifest/uses-sdk-element)

Nexus is an open-source Android companion for Meta Muse. It uses the official **Muse Gadget SDK** to let cloud Muse call the phone, send voice messages, surface reminders and use a small set of phone tools. Conversations, memory and reasoning stay in the cloud; the device handles permissions, UI and local capabilities. No self-hosted relay is required.

> The latest public pre-release is **v0.8.3-beta**. APIs, UI details and data formats may change during beta.

## Features

- **Official SDK v0.5.1 & on-demand cloud wake**: official SDK token, BLE pairing, Noise XX encrypted transport, real-time voice & H.264 video calls, multi-state 3D dynamic avatar sync, native voice bubbles and sound effects; observable on-demand VM wake controller breaks the `UNREACHABLE` + expired-token 401 deadlock via official token refresh and clearly distinguishes waking, `Retry-After` cooldown, revoked credentials, and local network/proxy issues.
- **Chat & reading experience**: authoritative timeline merge/dedup, block & inline Markdown rendering (tables, `<details>`, task lists, safe external links), official option & image cards, fullscreen image zoom/save, in-place retry or edit-and-resend for failed messages, and real `MuseTurn` status indicators.
- **Voice, video & widgets**: native voice reply controls (pause, resume, seek, 0.75×–2×) with clearly labelled transcripts; H.264 real-time video calls with in-call camera/gallery photo capture; 4×2 and 2×2 Android home-screen companion widgets.
- **Inbound file bubbles & modular Dynamic Island**: unified ledger for `nexus.send_file` and official encrypted attachments with persistent per-file bubbles and system open; zero-screen-read accessibility cutout overlay with floating-window fallback, auto-expanded file completion, subtle wake alerts, and live Kill Switch.
- **24 phone tools & privacy authorization center**: unified `nexus.*` catalog with protocol-level filtering and execution-layer gating, including 7 opt-in **experimental controlled phone control** tools (hot-switchable Accessibility / Shizuku ADB / Root engines, persistent Root shell & hybrid fast Accessibility reads/screenshots, automatic `after_ui` snapshots with `visible_text_summary`, safe 1–5 step `nexus.ui_sequence` batching, cropped/compact screenshots, empty-by-default app whitelist, Fail-Closed `FLAG_SECURE` & payment/lockscreen blacklist, 3-tier confirmation, Dynamic Island/call coexistence with red Kill Switch, and 100-entry audit log). See the [tool manual](docs/muse-tools.md) (Chinese).
- **Onboarding, notifications & on-device speech**: 5-step first-run onboarding with guided voiceprint prompts, quality scoring, and self-test; dedicated 3-tab notification forwarding center with local sensitive-content filtering; local Silero VAD, CAM++ speaker verification, and safe-compiled sherpa-onnx offline keyword spotting.
- **Transparency**: Settings → About Nexus shows the version, licenses, privacy notice and a user-initiated GitHub release check.

## Download and updates

Releases live only at [GitHub Releases](https://github.com/RenNians/Muse-Nexus/releases).

The app uses the **manual-check design**: tapping “Check for updates” sends one read-only request to the GitHub Releases API. If a newer allowed release exists, Nexus shows its version and notes and opens the download page only after confirmation. It does **not** poll in the background, download APKs silently, or install packages automatically. Beta builds may receive newer betas or stable releases; stable builds never receive beta releases.

The current beta APK uses the maintainer's existing local upgrade signature so earlier installs can update in place without losing data. This is not a claim of a production signing identity; final signing details will be stated in release notes.

## Build from source

Requirements: JDK 17+ (JDK 21 verified), Android SDK Platform 35 with matching Build Tools, and Python 3.9+ for model retrieval.

```bash
git clone https://github.com/RenNians/Muse-Nexus.git
cd Muse-Nexus
python scripts/fetch_third_party_assets.py --check
python scripts/fetch_third_party_assets.py
cd android
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

- `android/app/libs/sherpa-onnx.aar` is committed and pinned to the official **sherpa-onnx v1.12.21 CPU** release. Version, URL and SHA-256 are recorded in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
- Large third-party model weights are not stored in Git. The fetcher retrieves the pinned URLs in [`third_party/assets.lock.json`](third_party/assets.lock.json) and verifies size and SHA-256 before installing them under `android/app/src/main/assets/models/`. It never executes downloaded content.
- The project-maintained Hanzi mapping in `android/app/src/main/assets/kws_zh/hanzi_tokens.tsv` is part of the source tree and is not part of the upstream archive.
- Debug APK: `android/app/build/outputs/apk/debug/app-debug.apk`. Release: `./gradlew :app:assembleRelease` (unsigned). Release packaging targets ARM devices (`arm64-v8a`, `armeabi-v7a`).
- Some Windows installations with non-ASCII paths hit a Gradle test-worker classloading problem. The assertions are not failing; run the suite in CI/WSL. See [CONTRIBUTING.md](CONTRIBUTING.md).
- Supply your own official SDK credentials inside the app. Never commit tokens, `local.properties`, keystores or personal chat data.

## Repository layout

`android/app` contains the app, chat presentation, About/update UI, notifications, tools and bundled assets. `core-media`, `feature-call`, `feature-wakeup` and `feature-root` are Android feature modules. `docs/` holds architecture and notices; `scripts/` holds reproducible asset retrieval and build helpers; `third_party/` pins third-party models and full license texts; `.github/` holds CI/CD and community templates.

## Privacy and security

Nexus operates no backend and collects no telemetry. Chats, tokens, preferences and media stay on the device by default. Sensitive notifications are filtered locally before any forwarding. A manual update check contacts `api.github.com` directly and sends no device identifier, phone number, chat content or voiceprint. Read [Privacy Notice](PRIVACY.md) (English section included). Report vulnerabilities privately as described in [SECURITY.md](SECURITY.md); never post secrets, logs or private chat databases in an issue.

## License and commercial use

```text
Copyright (C) 2027 RenNian <yuniananmax@Gmail.com>
SPDX-License-Identifier: AGPL-3.0-only
```

Original source, documentation, tests and artwork are licensed under **AGPL-3.0-only**; see [LICENSE](LICENSE). If you need to ship a closed-source derivative or cannot meet AGPL source-offer obligations, a separate written commercial license is available from the copyright owner; see [COMMERCIAL-LICENSE.md](COMMERCIAL-LICENSE.md). That notice is not an automatic exception. Contributions are accepted under [CLA.md](CLA.md). Third-party software, binaries, models and trademarks remain under their own terms; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and the [third-party audit](docs/third-party-and-licensing.md).

## Contributing

Read [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md), [docs/architecture.md](docs/architecture.md) and [AGENTS.md](AGENTS.md). Reproducible bugs, tests, documentation and device-verified pull requests are welcome. Please do not disclose security reports publicly.

## Brand and compatibility

The user-facing app name is **Nexus**, the repository is **Muse-Nexus**, and tool IDs use `nexus.*`. The Android application ID and `dev.ringagent.*` package names are compatibility identifiers retained so existing installs keep pairing, chat and preference data; they are not a separate public brand. SDK and model names are factual attribution only and do not imply endorsement.
