# SPDX-License-Identifier: GPL-3.0-or-later
"""Run the real native tray against a fake worker in a private D-Bus session."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


class LauncherTest(unittest.TestCase):
    def test_idle_race(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            (root / "tinyflow").mkdir()
            (root / "tinyflow/settings.json").write_text("{}")
            (root / "main.py").write_text("""
import socket
s = socket.socket(fileno=3)
if s.recv(1) != b'S':
    raise SystemExit(1)
# Wait for a hotkey to be in flight when the first idle reply arrives.
if s.recv(1) != b'T':
    raise SystemExit(1)
with open('events', 'w') as output:
    s.sendall(b'AI')
    print('pending', file=output, flush=True)
    assert s.recv(1) == b'T'
    s.sendall(b'AAI')
    assert s.recv(1) == b''
    print('released', file=output)
""")
            flags = subprocess.check_output(["pkg-config", "--cflags", "--libs", "gio-2.0"],
                                            text=True).split()
            subprocess.run(["cc", "launcher.c", "tray.c", "-o", str(root / "tray"), *flags],
                           cwd=Path(__file__).parent, check=True)
            subprocess.run(["dbus-run-session", "--", "bash", "-ec", """
                mkfifo events
                exec 9<>events
                ./tray --tray & pid=$!
                trap 'kill "$pid" 2>/dev/null || true' EXIT
                gdbus wait --session --timeout 4 org.tinyflow.Linux
                dbus() { gdbus call -e -d org.tinyflow.Linux "$@" >/dev/null; }
                dbus -o /StatusNotifierItem -m org.kde.StatusNotifierItem.Activate 0 0
                ./tray --toggle
                read -t 4 result <&9
                test "$result" = pending
                ./tray --toggle
                read -t 4 result <&9
                test "$result" = released
                dbus -o /org/tinyflow/Linux -m org.gtk.Actions.Activate quit '[]' '{}'
                wait "$pid"
            """], env={**os.environ, "TINYFLOW_DIR": td, "XDG_CONFIG_HOME": td},
                           cwd=root, timeout=10, check=True)
