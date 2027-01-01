<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/hero-dark.png">
  <source media="(prefers-color-scheme: light)" srcset="docs/images/hero-light.png">
  <img alt="TinyFlow — Free, open-source, 100% offline voice dictation for Android" src="docs/images/hero-dark.png" width="100%">
</picture>

<br>

**Offline voice dictation for Android, Windows and Linux.**

Speak in 94 languages, dialects and scripts. TinyFlow recognizes speech and adds punctuation on your device. No account or subscription is required.

<br>

[![Latest release](https://img.shields.io/badge/release-v0.15.0%20%C2%B7%20build%2015-dafa87?style=for-the-badge&labelColor=1a1b19)](https://github.com/apowaf/TinyFlow/releases)
[![Android 9+ ARM64](https://img.shields.io/badge/Android%209%2B-arm64--v8a-23664d?style=for-the-badge&labelColor=1a1b19)](#download)
[![94 Languages](https://img.shields.io/badge/Languages-94%20Offline-2353ac?style=for-the-badge&labelColor=1a1b19)](#open-source-models--provenance)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/License-GPL--3.0--or--later-4a4c45?style=for-the-badge&labelColor=1a1b19)](LICENSE)
[![ASR: TinyASR Apache-2.0](https://img.shields.io/badge/ASR-TinyASR%20Apache--2.0-7349ba?style=for-the-badge&labelColor=1a1b19)](https://github.com/dkaraush/tinyasr)

<p>
  <a href="#download">Downloads</a> •
  <a href="#demo">Demo</a> •
  <a href="#screenshots">Screenshots</a> •
  <a href="#why-tinyflow">Why TinyFlow</a> •
  <a href="#gestures--controls">Gestures</a> •
  <a href="#privacy--safety">Privacy</a> •
  <a href="#build-from-source">Build</a>
</p>

</div>

**[Android](https://github.com/apowaf/TinyFlow/releases/download/v0.15.0/TinyFlow.apk) · [Android Lite](https://github.com/apowaf/TinyFlow/releases/download/v0.15.0/TinyFlow-Lite.apk) · [Windows](https://github.com/apowaf/TinyFlow/releases/download/v0.15.0/TinyFlow-Setup.exe) · [Linux](https://github.com/apowaf/TinyFlow/releases/download/v0.15.0/TinyFlow-x86_64.AppImage)**

---

## Demo

https://github.com/user-attachments/assets/3bf062fe-7236-42db-8ebb-fc59befc4739

<p align="center">
  <sub>
    <strong>30-second overview</strong> — live Airplane Mode dictation floating above your keyboard (<code>Silero VAD → TinyASR INT4 → TinyPar</code>), one-handed gestures (hands-free lock, drag to cancel, snooze &amp; shake), 94 offline languages, and live appearance customization.
  </sub>
</p>

---

## Screenshots

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/images/screen-bubble.png" alt="TinyFlow floating dictation overlay above your existing Android keyboard" width="100%" />
      <br />
      <strong>Dictate Anywhere</strong>
      <br />
      <sub>Floating controls right above your own keyboard</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/images/screen-main.png" alt="TinyFlow Main screen with floating bubble toggle and offline language status" width="100%" />
      <br />
      <strong>Clean Control Center</strong>
      <br />
      <sub>One-tap toggle, offline badge &amp; live test pad</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/images/screen-appearance.png" alt="TinyFlow Appearance customization with live preview, custom hex colors, opacity and size sliders" width="100%" />
      <br />
      <strong>Make It Yours</strong>
      <br />
      <sub>Custom hex colors, opacity, size &amp; side gap</sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/images/screen-languages.png" alt="TinyFlow 94 offline languages picker with compact model packs" width="100%" />
      <br />
      <strong>94 Languages</strong>
      <br />
      <sub>Compact ~30–39 MiB packs downloaded once</sub>
    </td>
  </tr>
</table>

---

## Why TinyFlow?

Tools like **Wispr Flow** proved how effortless voice-first typing can feel — but they lock dictation behind paid subscriptions, accounts, and cloud servers. **TinyFlow** brings that same fast, anywhere dictation completely **free, open source, and offline on your own device**.

| | **TinyFlow** | **Cloud Dictation Apps** |
| :--- | :--- | :--- |
| **Price & Account** | Free forever, no account required | Paid monthly subscription + sign-in |
| **Processing** | 100% on-device (TinyASR + Silero VAD + TinyPar) | Audio streamed to remote cloud servers |
| **Works Offline** | Yes — airplane mode & zero-signal friendly | No — requires active internet |
| **Your Keyboard** | Keep Gboard, HeliBoard, SwiftKey, or anything else | Often forces a separate keyboard |
| **Languages** | 94 languages, dialects & scripts (37 compact packs) | Varies by plan / cloud availability |
| **Source & License** | Open source (`GPL-3.0-or-later`) | Closed-source proprietary |

### Highlights

- **Desktop shortcuts** — Start dictation in a text field on Windows or Niri. The floating controls show optional live captions and let you switch languages.
- **Offline language detection on Android** — Pick the installed languages TinyFlow should listen for and download TinyLID once.
- **Keep your keyboard** — Use the keyboard mic or Quick Settings to bring up floating controls when you need them.
- **Automatic punctuation & formatting** — On-device voice activity detection (`Silero VAD`) and punctuation/capitalization (`TinyPar`) produce clean text ready to send.
- **Persistent bubble (TinyFlow only)** — Hold to talk, tap or slide inward for hands-free mode, drag down to cancel, or snooze for 10 minutes with shake-to-wake.
- **Deeply customizable** — Tune idle & recording colors independently (presets or any hex code), background opacity, bubble size, side gap, edge snapping, haptics, and sound cues.
- **HeliBoard mic button** — Enable *TinyFlow Voice Input* in Android's keyboard settings and keep HeliBoard as your default. Its microphone opens TinyFlow's floating bubble. Confirm to insert at the cursor and return to HeliBoard.
- **Quick Settings** — Add the TinyFlow tile and tap it to dictate with the same floating bubble. Confirm to copy the transcript, or cancel to leave the clipboard unchanged.

---

## Download

[TinyFlow v0.15.0 · Build 15](https://github.com/apowaf/TinyFlow/releases/tag/v0.15.0) includes four downloads. The release notes list the SHA-256 checksums.

| Download | Requirements | Getting started |
| --- | --- | --- |
| [TinyFlow.apk](https://github.com/apowaf/TinyFlow/releases/download/v0.15.0/TinyFlow.apk) | Android 9+ ARM64 | Use the keyboard mic or Quick Settings. Android 13+ also supports the persistent bubble. |
| [TinyFlow-Lite.apk](https://github.com/apowaf/TinyFlow/releases/download/v0.15.0/TinyFlow-Lite.apk) | Android 9+ ARM64 | Use the keyboard mic or Quick Settings without an accessibility service. |
| [TinyFlow-Setup.exe](https://github.com/apowaf/TinyFlow/releases/download/v0.15.0/TinyFlow-Setup.exe) | Windows 10 (1607+) or 11, x64 | [Install for your account](desktop/windows/README.md). English is included. The installer is unsigned. |
| [TinyFlow-x86_64.AppImage](https://github.com/apowaf/TinyFlow/releases/download/v0.15.0/TinyFlow-x86_64.AppImage) | Linux x86-64 with Niri on Wayland | [Make it executable and configure a shortcut](desktop/linux/README.md#getting-started). |

### Which Android build should I use?

On **Android 9–12L**, choose Lite unless you already use the full app. Both Android builds offer the keyboard mic, Quick Settings and floating recording controls. The always-available bubble needs Android 13’s accessibility input API, so it stays disabled on older phones. On Android 9, background apps can read the clipboard. Use the keyboard mic for private text.

Both **TinyFlow** (`org.tinyflow`) and **TinyFlow Lite** (`org.tinyflow.lite`) are available for download. **TinyFlow** is intended for users who want the optional persistent bubble. **TinyFlow Lite** is intended for users who prefer on-demand dictation without accessibility access or persistent bubble services.

Because the two builds use different Android package IDs, they can technically be installed side by side without conflicts. However, installing **only one build at a time** is recommended—having both installed is unnecessary and can create duplicate keyboard microphone and Quick Settings tile entries.

If you previously installed the **Smaller** build (`org.tinyflow`), you will need to install **TinyFlow Lite** (`org.tinyflow.lite`) as a separate app. Settings and downloaded language models will not automatically transfer from `org.tinyflow`.

| Feature | TinyFlow (`TinyFlow.apk`) | TinyFlow Lite (`TinyFlow-Lite.apk`) |
| :--- | :---: | :---: |
| Android package ID | `org.tinyflow` | `org.tinyflow.lite` |
| Offline speech recognition | Yes | Yes |
| HeliBoard microphone | Yes | Yes |
| Quick Settings tile | Yes | Yes |
| On-demand floating controls | Yes | Yes |
| Offline language detection | Yes | Yes |
| Mid-recording language switching | Yes | Yes |
| Configurable recording duration | Yes | Yes |
| Unlimited recording option | Yes | Yes |
| Try dictation without accessibility | Yes | Yes |
| Transcript recovery | Yes | Yes |
| Persistent floating bubble | Optional (Android 13+) | No |
| Hold-to-record | Yes (Android 13+) | No |
| Snooze and shake-to-wake | Yes (Android 13+) | No |
| Accessibility service | Yes (Android 13+) | No |
| Microphone foreground service | Yes (Android 13+) | No |
| Notification permission | Optional (Android 13+) | No |
| External speech recognition requests | No | No |

### Android quick start

1. **Install the APK** on an `arm64-v8a` device running **Android 9 or newer**.
2. **Choose a language** — Open the app, tap **Change**, search from 94 options, and download your pack once for offline use (~30–39 MiB).
3. **Allow microphone access.** Use the keyboard shortcut or Quick Settings tile without enabling accessibility.
4. **Optional persistent bubble (TinyFlow on Android 13+)** — Enable the TinyFlow accessibility service and turn on the bubble to show it automatically over eligible text fields.

Select each language you want to use with **Change**. The two-letter switch becomes available when at least two selected languages are installed. Downloading a shared model does not automatically add its other languages.

For **Auto-detect language**, open **Change**, choose at least two distinct installed languages and download TinyLID once. Detection runs offline. If you switch languages manually during the first minute, TinyFlow reprocesses the recording in the chosen language. After that, the switch applies to new speech.

If you fold or unfold your phone while recording with the persistent bubble, TinyFlow tries to keep the recording active. If the editor session, window or display changes, open TinyFlow within two minutes of finishing to copy the transcript and paste it in the intended field.

Turn on **Appearance → Live captions** in either build to preview speech above the recording controls. Dimmed words are guesses and can change. Captions are off by default and disappear when you stop or cancel.

Keyboard mic and Quick Settings recordings default to **5 minutes**. Under **Recording limit** on Main you can also choose **15 minutes**, **30 minutes** or **Unlimited**. Switching languages does not reset the timer. When a limit is reached, microphone capture stops and TinyFlow finishes processing the audio already captured, then displays **Recording limit reached** so you can confirm or discard the transcript. Nothing is automatically inserted or copied.

If the phone cannot keep up, recording stops and **Keep partial text?** lets you accept or discard the portion it decoded. If the keyboard reports that insertion failed, **Copy instead?** offers to copy that text. Nothing is copied by that prompt until you confirm.

---

## Desktop builds

| Platform | Build | Getting started |
| :--- | :--- | :--- |
| Linux x86-64, Niri / Wayland | `TinyFlow-x86_64.AppImage` | [Linux guide](desktop/linux/README.md) |
| Windows 10/11 x64 | `TinyFlow-Setup.exe` with English included | [Windows guide](desktop/windows/README.md) |

Press **Alt+Space** on Windows or your configured shortcut on Niri. Wait for the recording controls, speak, then press the shortcut again to insert the transcript. The floating controls let you
cancel or switch languages mid-sentence.

In the Control Center, turn on live captions to preview words while you speak, or change the
five-minute recording limit to 15 minutes, 30 minutes or Unlimited. At the
limit, recording stops and you decide whether to keep or discard the text.
See [desktop build instructions](desktop/README.md) for both ports.

**Linux memory use:** In an earlier paired speech test, TinyFlow returned to **8.4 MiB**
of proportional RAM after dictation, down from **128.2 MiB** before optimization.
In a separate idle snapshot, TinyFlow used **10.03 MiB** of proportional RAM
plus swap versus **510.35 MiB** for Hex. Uptime and usage differed, and most
of Hex's memory was swapped out. [Measurements and trade-offs](desktop/linux/README.md#10-mib-at-idle-including-swap)
apply to Linux only.

## Gestures & Controls

In either Android build, tap **✓** to insert text from the keyboard mic or copy it from Quick Settings. Tap **×** to discard. The gestures below apply to **TinyFlow**'s optional persistent bubble.

| Goal | Gesture |
| :--- | :--- |
| **Hold to talk** | Press and hold (~170 ms), speak, and release to insert text at the cursor |
| **Hands-free mode** | Tap the bubble once — or slide inward toward the double arrow during a hold until you feel a tick — then tap **✓** to insert or **×** to discard |
| **Cancel while holding** | Drag down to the red **×** target and release when it snaps in |
| **Reposition bubble** | Drag right away to move anywhere on screen (auto-lifts above the keyboard on reopen and remembers its spot) |
| **10-minute snooze** | Drop the idle bubble onto the bottom-center sleep icon — **shake your phone** or tap **Resume now** in the app to wake it early |

---

## Privacy & Safety

All platforms use the microphone for dictation and need internet access to download additional models. On desktop, keep the intended field focused. A browser tab or password field can share a window with another field. **TinyFlow Lite** does not monitor which text fields are focused through Android accessibility. Neither Android build accepts speech recognition requests from other apps.

Keyboard dictation inserts the transcript as-is without reading text around the cursor. Quick Settings copies confirmed text to the system clipboard; marking it sensitive hides previews on supported systems but does not make it private storage.

- **Audio stays in memory.** Android auto-detection can replay up to a minute of audio when you change languages. TinyFlow releases the buffer when the recording ends or the replay window expires.
- **Limited Android accessibility access.** The persistent bubble uses window bounds and editor metadata. It skips password and non-text fields and never reads the surrounding text. A screen lock cancels dictation. If a fold changes the editor session, TinyFlow offers manual recovery.
- **Fallback copy** — If a custom editor ignores `commitText`, the last transcript is kept in memory for up to 2 minutes under **Last dictation** on Main (cleared on the next dictation, dismissal, screen lock, or disconnect). Copying marks the clipboard entry as sensitive.

---

## Open-Source Models & Provenance

TinyFlow is built on top of open-source speech recognition software and publicly available model weights:

| Component | Source | Purpose | License |
| :--- | :--- | :--- | :--- |
| **TinyASR** | [dkaraush/tinyasr](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84) | Lightweight Rust INT4 Zipformer ASR engine with C API | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |
| **Language Packs (`.tzf`)** | [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) | 37 quantized multilingual acoustic/ASR model packs covering 94 options | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |
| **TinyLID** | [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) | Optional offline language detection on Android | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |
| **Silero VAD (`silero_vad.onnx`)** | Bundled in [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) | On-device voice activity detection | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |
| **TinyPar (`tinypar.tpar`)** | Bundled in [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) | Automatic punctuation, capitalization, and paragraph reflow | [Apache-2.0](app/src/main/assets/TinyASR-LICENSE.txt) |

- **Verified downloads:** Packs download on demand over HTTPS from the pinned Hugging Face revision. TinyFlow checks the archive size and SHA-256 before decompression, then stores a checksum of the installed file to detect later damage. If an older pack has no installed checksum, **Repair older language files** downloads verified replacements without deleting the current files first.
- **No cloud inference:** Once a language pack is downloaded, dictation works completely offline with zero network calls.

---

## Build from Source

For Windows and Linux, follow the [desktop build guide](desktop/README.md#build-from-source).

For Android, see [docs/BUILDING.md](docs/BUILDING.md) for full prerequisites (JDK 17+, Rust, `cargo-ndk 4.1.2`, Android SDK 36 / NDK `28.2.13676358`), architecture overview, and JVM + on-device instrumentation tests.

```powershell
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

## Contributors

Thank you to [@asami-me](https://github.com/asami-me) for keeping dictation active on [foldable phones](https://github.com/apowaf/TinyFlow/pull/10) and adding [offline language detection](https://github.com/apowaf/TinyFlow/pull/11). Thank you to [@GregHabiskis](https://github.com/GregHabiskis) for bringing TinyFlow to [Windows and Linux](https://github.com/apowaf/TinyFlow/pull/12) and extending [Android support back to Android 9](https://github.com/apowaf/TinyFlow/pull/14).

### Contributing

Pull requests and bug reports are welcome — please read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a PR.

<details>
<summary><strong>Updating README screenshots from a real device</strong></summary>

Use [`tools/frame_screenshots.py`](tools/frame_screenshots.py) (requires `pillow`) to wrap raw Android captures into matching device frames:

```powershell
# Frame a folder of raw phone screenshots into docs/images/
python tools/frame_screenshots.py path/to/raw_screenshots/ --out docs/images

# Or capture directly from a connected Android phone via ADB
python tools/frame_screenshots.py --adb docs/images/screen-main.png
```

</details>

---

## License

- **TinyFlow** is free software licensed under the **GNU General Public License v3.0 or later (`GPL-3.0-or-later`)** — see [LICENSE](LICENSE).
- **TinyASR** and the **TelegramMessenger/TinyASR** models are licensed under the **Apache License 2.0** — see [app/src/main/assets/TinyASR-LICENSE.txt](app/src/main/assets/TinyASR-LICENSE.txt) (also included inside the APK).
- The **Gradle Wrapper** retains its upstream Apache-2.0 license.
