# TinyFlow for desktop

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
