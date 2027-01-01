# TinyFlow for desktop

These experimental Linux and Windows ports track [TinyFlow v0.14.0 beta
(Build 14)](https://github.com/apowaf/TinyFlow/releases/tag/v0.14.0-beta).
Use the Control Center to enable live captions (off by default) and choose
a recording limit: 5 minutes by default, 15 minutes, 30 minutes or Unlimited.
Switching languages keeps the earlier speech and does not restart the timer.

Captions are a preview. The recognizer may revise them before you finish.
At the recording limit, the microphone stops without inserting anything.
Confirm to use the final text or discard it. Neither port saves a transcript
history.

| Linux (GTK) | Windows (Win32 under Wine) |
| --- | --- |
| ![Linux Control Center with English and Bengali](linux/control-center.png) | ![Windows Control Center with English active](windows/control-center.png) |

## Build from source

Both ports build on Linux. They use Android's pinned TinyASR revision and
language catalog without requiring the Android SDK. If `build/tinyasr`
doesn't already exist, run this from the repository root:

```sh
git init -q build/tinyasr
git -C build/tinyasr sparse-checkout set src include
git -C build/tinyasr fetch --depth=1 --filter=blob:none \
  https://github.com/dkaraush/tinyasr.git c2e03f26442ab2e4b9e14c3919a85eede2f86d84
git -C build/tinyasr checkout --detach FETCH_HEAD
python3 desktop/linux/generate_catalog.py --check
```

- [Linux](linux/README.md): `desktop/linux/build.sh` produces the AppImage.
- [Windows](windows/README.md): `desktop/windows/build.sh` produces one
  installer. To prepare its offline files without the Linux GUI, run the
  following from the repository root before building. This downloads and
  verifies the English pack and shared files in the user's local model cache.

```sh
(cd desktop/linux && python3 -B -c 'import engine; engine.download("en", print)')
```

Both ports use a user-triggered shortcut, not Android's text-field detection.
Keep the intended field focused. Neither port can reliably distinguish password
fields or browser tabs inside the same native control. Do not dictate secrets.
Neither app automatically copies text to the clipboard; if insertion fails,
you can choose to copy the result yourself.
