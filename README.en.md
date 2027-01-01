# Nexus · Muse-Nexus

[简体中文](README.md) · [English](README.en.md)

[![License: AGPL-3.0-only](https://img.shields.io/badge/license-AGPL--3.0--only-blue.svg)](LICENSE)
[![Status: beta](https://img.shields.io/badge/status-beta-orange.svg)](https://github.com/RenNians/Muse-Nexus/releases)
[![Platform: Android 9+](https://img.shields.io/badge/platform-Android%209%2B-3ddc84.svg)](https://developer.android.com/guide/topics/manifest/uses-sdk-element)

Nexus is an open-source Android companion for Meta Muse. It uses the official **Muse Gadget SDK** to let cloud Muse call the phone, send voice messages, surface reminders and use a small set of phone tools. Conversations, memory and reasoning stay in the cloud; the device handles permissions, UI and local capabilities. No self-hosted relay is required.

> **v0.7.1-beta** is the current public pre-release. APIs, UI details and data formats may change during beta.

## Features

- **Official connection**: official SDK token, BLE pairing, encrypted transport, real-time voice and native voice bubbles.
- **Chat timeline**: streaming text, official option widgets, official image cards, message status/retry, draft recovery and unread state. Thinking, replying, tool activity and background tasks follow official receipts and `MuseTurn` state instead of a local pretend-thinking timer.
- **Voice controls**: official Muse reply audio can be paused, resumed, scrubbed and played at 0.75×–2×. Text returned with a voice reply is labelled as a transcript, not on-device speech recognition. Real-time voice calls remain a separate channel.
- **Stage images before sending**: pick multiple photos in the system picker; selected thumbnails stay above the composer where you can add a caption, remove one, or send with the text. Nothing is uploaded before you press Send. Oversized images are compressed locally to the official attachment limit.
- **Eight phone tools** in the `nexus.*` namespace: ring, send voice bubble, status, dynamic-island alert, system alarm, open app, clipboard, and file delivery to the phone. See the [tool manual](docs/muse-tools.md) (Chinese).
- **Notifications and focus**: forwarding is opt-in per app and channel; verification codes and financial secrets are filtered on-device first.
- **On-device speech**: Silero VAD, CAM++ speaker verification and sherpa-onnx keyword spotting run locally.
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

Read [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) and [docs/architecture.md](docs/architecture.md). Reproducible bugs, tests, documentation and device-verified pull requests are welcome. Please do not disclose security reports publicly.

## Brand and compatibility

The user-facing app name is **Nexus**, the repository is **Muse-Nexus**, and tool IDs use `nexus.*`. The Android application ID and `dev.ringagent.*` package names are compatibility identifiers retained so existing installs keep pairing, chat and preference data; they are not a separate public brand. SDK and model names are factual attribution only and do not imply endorsement.
