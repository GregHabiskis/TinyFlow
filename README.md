# TinyFlow

**Free, open-source, 100% offline voice dictation for Android** — right alongside your existing keyboard.

[![Status: Beta](https://img.shields.io/badge/status-beta%20(v0.13.0%20%C2%B7%20build%2013)-blue)](https://github.com/apowaf/TinyFlow/releases)
[![Platform: Android 13+ ARM64](https://img.shields.io/badge/platform-Android%2013%2B%20(arm64--v8a)-green)](#download)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-lightgrey)](LICENSE)
[![Models: TinyASR Apache-2.0](https://img.shields.io/badge/ASR-TinyASR%20(Apache--2.0)-orange)](https://github.com/dkaraush/tinyasr)

Tools like **Wispr Flow** proved how effortless voice-first typing can feel — but they lock dictation behind paid subscriptions, accounts, and cloud servers. **TinyFlow** gives you that same fast, anywhere dictation completely **free, open source, and offline on your own device**.

> **Platform note:** TinyFlow is currently available for **Android (64-bit ARM, Android 13+)**. **PC support (Windows, macOS, Linux) is coming very soon.**

---

## Why TinyFlow?

- **Free & open source** — No subscriptions, no accounts, no usage limits, no cloud APIs.
- **100% on-device** — Speech recognition runs locally on your phone. Audio is never saved or uploaded.
- **Keep your keyboard** — Uses a lightweight floating bubble instead of forcing you to switch keyboards.
- **94 languages, dialects & scripts** — Backed by 37 compact (~30–39 MiB) offline packs you download once.
- **Fast & fluid gestures** — Hold to talk, tap or swipe-inward for hands-free mode, drag down to cancel, or drag to sleep for a 10-minute snooze (shake to wake).
- **Customizable** — Tune bubble colors, custom hex themes, independent opacities, size, side gap, edge snapping, haptics, and sound cues.

---

## Download

Grab the latest **Beta APK** from [**GitHub Releases**](https://github.com/apowaf/TinyFlow/releases).

### Quick Start

1. **Install the APK** on an `arm64-v8a` device running Android 13 or newer.
2. **Choose a language** — Open TinyFlow, tap **Change**, search from 94 options, and download your pack once for offline use.
3. **Grant permissions** — Allow microphone access and enable the **TinyFlow** accessibility service in Android Settings *(the accessibility shortcut isn't needed)*.
4. **Turn on bubble** — Focus any text field with your keyboard open and start dictating:
   - **Hold to talk:** Press and hold (~170 ms), speak, and release to insert. Drag down to **×** to discard, or slide inward toward the double arrow to lock into hands-free mode.
   - **Hands-free:** Tap the bubble once, speak, and tap **✓** to insert (or **×** to cancel).
   - **Move or snooze:** Drag immediately to reposition (auto-lifts above the keyboard on reopen), or drop on the bottom-center sleep icon to snooze for 10 minutes. Shake to resume.

> **Sideloading note:** Android 13+ may restrict accessibility services for sideloaded APKs. If the toggle is disabled in Accessibility Settings, open **App info → ⋮ (top right) → Allow restricted settings** first.

---

## Open-Source Models & Provenance

TinyFlow is built on top of open-source speech recognition software and publicly available model weights:

| Component | Source | Purpose | License |
| :--- | :--- | :--- | :--- |
| **TinyASR** | [dkaraush/tinyasr](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84) | Lightweight Rust INT4 Zipformer ASR engine with C API | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |
| **Language Packs (`.tzf`)** | [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) | 37 quantized multilingual acoustic/ASR model packs covering 94 options | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |
| **Silero VAD (`silero_vad.onnx`)** | Bundled in [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) | On-device voice activity detection | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |
| **TinyPar (`tinypar.tpar`)** | Bundled in [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) | Automatic punctuation, capitalization, and paragraph reflow | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |

- **Verified downloads:** No model weights are committed to this repository or bundled in the APK. Packs download on demand over HTTPS from the pinned Hugging Face revision and are verified against pinned byte sizes and SHA-256 checksums before decompression into private `noBackupFilesDir` storage.
- **No cloud inference:** Once a language pack is downloaded, dictation works completely offline with zero network calls.

---

## Privacy & Safety

- **Zero audio retention:** Audio is captured as 16 kHz mono PCM16 in memory only, streamed through a bounded queue to TinyASR, and immediately discarded. Touching the bubble pre-primes audio so early syllables aren't clipped; dragging discards that buffer before decoding.
- **Minimal accessibility scope:** The accessibility service checks window bounds, focused editor metadata, and the active input connection to position the bubble and insert text. It never requests view node trees or reads surrounding text, skips password and non-text fields, and cancels immediately if focus changes or the screen locks.
- **Fallback copy:** If a custom editor ignores `commitText`, the last transcript is kept in memory for up to 2 minutes under **Last dictation** on Main (cleared on the next dictation, dismissal, screen lock, or disconnect). Copying marks the clipboard entry as sensitive.

---

## Documentation & Contributing

- **Build & verification guide:** See [docs/BUILDING.md](docs/BUILDING.md) for prerequisites (JDK, Rust, `cargo-ndk`, Android SDK/NDK), building from source, and running JVM + on-device tests.
- **Contributing:** PRs are welcome! See [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request.

Quick build (Windows PowerShell):

```powershell
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

---

## License

- **TinyFlow** is free software licensed under the **GNU General Public License v3.0 or later (`GPL-3.0-or-later`)** — see [LICENSE](LICENSE).
- **TinyASR** and the **TelegramMessenger/TinyASR** models are licensed under the **Apache License 2.0** — see [app/src/main/assets/TinyASR-LICENSE.txt](app/src/main/assets/TinyASR-LICENSE.txt) (also included inside the APK).
- The **Gradle Wrapper** retains its upstream Apache-2.0 license.
