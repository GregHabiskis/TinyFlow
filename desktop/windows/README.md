# TinyFlow for Windows

Offline dictation for Windows 10 (version 1607 or later) and Windows 11,
x64. This port uses Rust, native Windows controls and TinyASR. **One file
installs the app and the English speech model: `TinyFlow-Setup.exe`.**
No Python, .NET, separate model download or administrator account is
required for English.

## Dictate

1. Run `TinyFlow-Setup.exe`. Setup installs for your Windows account.
   This build is unsigned. Verify its origin and checksum before running it.
2. Open TinyFlow from Start or click its notification-area icon. Check the
   shortcut shown in the Control Center. The default is **Alt+Space**,
   which replaces the usual Windows system-menu shortcut while registered.
   TinyFlow tries **Alt+Shift+Space** if another app owns the default.
3. Focus a text field, press the shortcut and wait for the waveform. Speak,
   then press the shortcut again or click the check mark to insert. Click
   the cross to discard. Closing the Control Center leaves the tray running.
4. Add another language in the Control Center. Click the two-letter code
   during recording to change languages without discarding earlier speech.

Windows must allow microphone access for desktop apps. TinyFlow uses the
default input device. If neither shortcut is available, the tray menu can
start and finish recording, but you may need to copy the result manually.

## Privacy and files

Recognition runs locally. The app does not write audio or transcript history.
Additional packs may require HTTPS downloads from the pinned TinyASR catalog.
TinyFlow checks the download size and SHA-256 before extraction and verifies
models before recognition. English, Russian and Ukrainian share the bundled
model.

Automatic insertion uses Windows Unicode keyboard input, not the clipboard.
Keep the same field focused. TinyFlow checks the foreground window, process
and focused control, but these may be shared across browser tabs. If the
destination changes or typing fails, copying is offered explicitly. Some
apps, including elevated windows, may block or ignore simulated input.

Setup enables tray startup at sign-in. Turn this off in the Control Center.
To remove TinyFlow, quit it from the tray, then uninstall in Windows Settings.
Uninstall removes the program, bundled models, shortcut and startup entry.
Preferences and optional downloads remain in `%LOCALAPPDATA%\TinyFlow`.

## Build from Linux

Keep `../linux/catalog.json`, `../../LICENSE` and the
`../../build/tinyasr` checkout at the revision in `NOTICE.txt`. Use Rust
with the `x86_64-pc-windows-gnu` target, MinGW-w64 GCC and windres, Python 3,
and NSIS 3 with the AMD64 Unicode target. Set `TINYFLOW_MODELS` to the
directory containing the three uncompressed files in `english.json` or use
the Linux port's installed English pack. Run `./build.sh`. It checks the
model hashes and creates `TinyFlow-Setup.exe`.

After building, set `WINEPREFIX` to a disposable Wine prefix and run
`./test-wine.sh /path/to/speech.pcm` with an English speech fixture
(16 kHz mono signed PCM16 little-endian, no WAV header). Both scripts use
Rust's bundled LLD to avoid a Windows thread-local storage startup fault
seen with GNU ld 2.40. Wine tests do not replace testing a real Windows
microphone and the target apps you dictate into.

For the Linux port's measured memory use and test conditions see the
[Linux performance results](../linux/README.md#10-mib-at-idle-including-swap).
Those figures are not Windows benchmarks.
