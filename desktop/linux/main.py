#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Short-lived GTK and recognition worker; the native tray owns the session."""
import json
import os
from pathlib import Path
import signal
import socket
import subprocess
import threading

from gi.repository import Gio, GLib, GLibUnix

import engine

HERE = Path(__file__).resolve().parent
CONFIG = Path(GLib.get_user_config_dir())
SETTINGS = CONFIG / "tinyflow" / "settings.json"
AUTOSTART = CONFIG / "autostart" / "org.tinyflow.Linux.desktop"
RECORDING_LIMITS = {5: "5 minutes", 15: "15 minutes", 30: "30 minutes", 0: "Unlimited"}


def recording_preferences(prefs):
    limit = prefs.get("limitMinutes")
    return prefs.get("captions") is True, (
        limit if type(limit) is int and limit in RECORDING_LIMITS else 5)


def write_file(path, data):
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(data, encoding="utf-8")
    tmp.replace(path)


def register_startup(enabled):
    if not enabled:
        AUTOSTART.unlink(missing_ok=True)
        return
    # Never store the transient /tmp/.mount_* path of a running AppImage.
    executable = os.environ.get("APPIMAGE") or str(HERE.parents[2] / "AppRun")
    if "\n" in executable or "\r" in executable:
        raise ValueError("Invalid application path")
    escaped = "".join("\\" + c if c in '\\"`$' else c for c in executable)
    escaped = escaped.replace("\\", "\\\\").replace("%", "%%")
    write_file(AUTOSTART, "[Desktop Entry]\nType=Application\nName=TinyFlow\n"
               f'Exec="{escaped}" --tray\nTerminal=false\n')


def focused_window():
    """Compare only compositor window IDs. Never retain window titles."""
    if not os.environ.get("NIRI_SOCKET"):
        return None
    try:
        with socket.socket(socket.AF_UNIX) as conn:
            conn.settimeout(.3)
            conn.connect(os.environ["NIRI_SOCKET"])
            conn.sendall(b'"FocusedWindow"\n')
            with conn.makefile("rb") as stream:
                return json.loads(stream.readline())["Ok"]["FocusedWindow"]["id"]
    except (OSError, KeyError, ValueError, TypeError):
        return None


def insert(text, target):
    # No transcript in argv, clipboard history or files. Do not send Enter/Tab
    # into a terminal, or send anything when the original window lost focus.
    if target is None or target != focused_window():
        return False
    safe = " ".join(text.split())
    try:
        subprocess.run(["wtype", "-"], input=safe.encode(), check=True,
                       timeout=10, stderr=subprocess.DEVNULL)
        return True
    except (OSError, subprocess.SubprocessError):
        return False


class TinyFlow:
    def __init__(self):
        self.idle_timer = None
        self.channel = socket.socket(fileno=3)
        self.channel.set_inheritable(False)
        self.recorder = None
        self.processing = False
        self.pending = None
        self.target = None
        self.limit_timer = self.caption_timer = None
        self.session = 0
        self.downloading = False

        self.loop = GLib.MainLoop()
        self._ui = None
        self.bus = Gio.bus_get_sync(Gio.BusType.SESSION)
        self.bus.signal_subscribe(
            None, "org.freedesktop.ScreenSaver", "ActiveChanged", None, None,
            Gio.DBusSignalFlags.NONE, lambda *args: self.cancel() if args[5].unpack()[0] else None)
        try:
            self.system = Gio.bus_get_sync(Gio.BusType.SYSTEM)
            self.system.signal_subscribe("org.freedesktop.login1",
                "org.freedesktop.login1.Session", "Lock", None, None,
                Gio.DBusSignalFlags.NONE, lambda *_: self.cancel())
            self.system.signal_subscribe("org.freedesktop.login1",
                "org.freedesktop.login1.Manager", "PrepareForSleep", None, None,
                Gio.DBusSignalFlags.NONE, lambda *args: self.cancel() if args[5].unpack()[0] else None)
        except GLib.Error:
            pass
        try:
            prefs = json.loads(SETTINGS.read_text())
            if not isinstance(prefs, dict):
                prefs = {}
        except (OSError, ValueError):
            prefs = {}
        self.shortcut = prefs.get("shortcut") or "Alt + Space"
        languages = prefs.get("languages")
        self.selected = [c for c in (languages if isinstance(languages, list) else []) if isinstance(c, str)
                         and c in engine.LANGUAGES and engine.installed(c)]
        self.current = prefs.get("current")
        if self.current not in self.selected:
            self.current = self.selected[0] if self.selected else ""
        self.start_enabled = prefs.get("autostart", True)
        self.captions, self.limit_minutes = recording_preferences(prefs)
        for sig in (signal.SIGTERM, signal.SIGINT):
            GLibUnix.signal_add(GLib.PRIORITY_DEFAULT, sig, self.loop.quit)
        GLibUnix.fd_add_full(GLib.PRIORITY_DEFAULT, self.channel.fileno(),
            GLib.IOCondition.IN | GLib.IOCondition.HUP | GLib.IOCondition.ERR, self.receive)

    @property
    def ui(self):
        if self._ui is None:
            from ui import UI
            self._ui = UI(self.toggle, self.cancel, self.switch, self.download,
                          self.select, self.autostart, lambda: self.reply(b"Q"),
                          self.remove, self.check_idle, self.set_captions,
                          self.set_limit, self.keep, RECORDING_LIMITS)
            self._ui.set_shortcut(self.shortcut)
            self.sync_ui(AUTOSTART.is_file())
        return self._ui

    def reply(self, message):
        try:
            self.channel.sendall(message)
        except OSError:
            self.loop.quit()

    def receive(self, *_):
        try:
            commands = self.channel.recv(64)
        except OSError:
            commands = b""
        if not commands:
            self.loop.quit()
            return False
        for command in commands:
            if command == ord('T'):
                self.toggle()
            elif command == ord('S'):
                self.ui.present()
            elif command == ord('B'):
                self.autostart(self.start_enabled)
            self.reply(b"A")
        self.check_idle()
        return True

    def idle(self):
        return not (self.downloading or self.recorder or self.pending or (self._ui and self._ui.visible()))

    def check_idle(self, *_):
        if self.idle_timer is not None:
            GLib.source_remove(self.idle_timer)
            self.idle_timer = None
        if self.idle():
            # Allow a quick consecutive dictation without another cold launch.
            self.idle_timer = GLib.timeout_add(1500, self.release)

    def release(self):
        self.idle_timer = None
        if self.idle():
            self.reply(b"I")
        return False

    def sync_ui(self, enabled):
        self._ui.update(engine.LANGUAGES, self.selected, self.current, enabled,
                        self.captions, self.limit_minutes)

    def save(self):
        enabled = AUTOSTART.is_file()
        if self._ui:
            self.sync_ui(enabled)
        try:
            write_file(SETTINGS, json.dumps(dict(languages=self.selected,
                current=self.current, autostart=enabled, shortcut=self.shortcut,
                captions=self.captions, limitMinutes=self.limit_minutes)))
        except OSError:
            self.ui.message("Could not save settings.")

    def set_captions(self, enabled):
        self.captions = enabled
        self.save()

    def set_limit(self, minutes):
        self.limit_minutes = minutes
        self.save()

    def autostart(self, enabled):
        try:
            register_startup(enabled)
        except (OSError, ValueError):
            self.ui.message("Could not update login settings.")
        self.save()

    def download(self, code):
        if self.downloading:
            return
        self.downloading = True
        self.ui.message("")
        self.ui.progress(code, 0)

        def worker():
            try:
                engine.download(code, lambda p: GLib.idle_add(self.ui.progress, code, p))
            except Exception as exc:
                GLib.idle_add(complete, str(exc) or "Download failed.")
            else:
                GLib.idle_add(complete, None)

        def complete(error):
            self.downloading = False
            self.ui.progress(code, None)
            self.check_idle()
            if error:
                self.ui.message(error)
                return
            self.select(code)

        threading.Thread(target=worker, daemon=True).start()

    def select(self, code):
        if self.processing:
            return
        if code not in self.selected:
            self.selected = [c for c in self.selected if engine.short_code(c) != engine.short_code(code)]
            self.selected.append(code)
        self.current = code
        if self.recorder:
            self.recorder.switch(code)
            self.pill()
        self.save()

    def remove(self, code):
        if self.recorder or self.pending is not None:
            self.ui.message("Finish dictation before removing a language.")
            return
        self.selected.remove(code)
        if self.current == code:
            self.current = self.selected[0] if self.selected else ""
        self.save()

    def switch(self):
        if self.recorder and not self.processing and len(self.selected) > 1:
            self.select(self.selected[(self.selected.index(self.current) + 1) % len(self.selected)])

    def pill(self):
        self.ui.record(engine.short_code(self.current), len(self.selected) > 1)

    def toggle(self):
        if self.processing:
            return
        if self.recorder:
            self.recorder.finish()
            self.begin_processing()
            return
        if not self.current:
            self.ui.present()
            self.ui.message("Add a language before recording.")
            return
        self.target = focused_window()
        self.session += 1
        token = self.session

        def dispatch(fn, args):
            if token == self.session:
                fn(*args)

        def on_main(fn):
            return lambda *args: GLib.idle_add(dispatch, fn, args)

        try:
            # Begin buffering before GTK theme, font and window initialization.
            # GTK callbacks run only after the pill is ready on this main loop.
            self.recorder = engine.Recorder(self.current, on_main(lambda v: self.ui.level(v)),
                                             on_main(self.done), on_main(self.fail),
                                             captions=self.captions,
                                             overload=on_main(self.begin_processing))
            self.recorder.start()
            if self.limit_minutes:
                self.limit_timer = GLib.timeout_add(self.limit_minutes * 60_000, self.timeout, token)
            if self.captions:
                self.caption_timer = GLib.timeout_add(80, self.refresh_caption, token)
            self.pill()
        except Exception as exc:
            self.fail(str(exc))

    def timeout(self, token):
        if token == self.session:
            self.limit_timer = None
            if self.recorder is not None and not self.processing:
                self.recorder.finish("limit")
                self.begin_processing()
        return False

    def refresh_caption(self, token):
        if token != self.session:
            return False
        self.ui.caption(self.recorder.caption())
        return True

    def clear_timers(self):
        for source in (self.limit_timer, self.caption_timer):
            if source is not None:
                GLib.source_remove(source)
        self.limit_timer = self.caption_timer = None

    def begin_processing(self):
        if self.recorder is not None and not self.processing:
            self.processing = True
            self.clear_timers()
            self.ui.processing()

    def reset(self):
        self.session += 1
        self.clear_timers()
        self.processing = False
        self.recorder = None
        self.pending = self.target = None
        if self._ui:
            self.ui.hide_bubble()
        self.check_idle()

    def cancel(self):
        recorder = self.recorder
        self.reset()
        if recorder:
            recorder.cancel()

    def fail(self, error):
        self.cancel()
        self.ui.message(str(error))
        self.ui.present()

    def done(self, text, reason):
        if reason != "manual" and text.strip():
            self.begin_processing()
            self.recorder = None
            self.pending = text
            self.ui.offer_keep(reason)
            return
        target = self.target
        self.reset()
        if reason == "manual" and text.strip() and not insert(text, target):
            self.ui.recover(text)

    def keep(self):
        if self.pending is None:
            return
        text, target = self.pending, self.target
        self.reset()
        if not insert(text, target):
            self.ui.recover(text)


if __name__ == "__main__":
    os.umask(0o077)
    GLib.set_application_name("TinyFlow")
    GLib.set_prgname("org.tinyflow.Linux")
    worker = TinyFlow()
    try:
        worker.loop.run()
    finally:
        worker.cancel()
