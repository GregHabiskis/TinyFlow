# SPDX-License-Identifier: GPL-3.0-or-later
"""Test the worker's settings and recovery flow without GTK, a tray or a compositor."""

import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

import main


class WorkerTest(unittest.TestCase):
    def setUp(self):
        self.worker = main.TinyFlow.__new__(main.TinyFlow)
        self.worker._ui = Mock()
        self.worker.recorder = self.recorder = Mock()
        self.worker.session = 2
        self.worker.target = 42
        self.worker.pending = None
        self.worker.limit_timer = 10
        self.worker.caption_timer = 11
        self.worker.processing = self.worker.downloading = False
        self.worker.idle_timer = None
        self.enterContext(patch.object(main, "GLib"))
        self.insert = self.enterContext(patch.object(main, "insert", return_value=True))

    def test_timeout_stops_and_drains_then_requires_explicit_keep(self):
        worker = self.worker
        self.assertFalse(worker.timeout(2))
        self.recorder.finish.assert_called_once_with("limit")
        main.GLib.source_remove.assert_called_once_with(11)
        worker.ui.processing.assert_called_once()
        worker.toggle()
        worker.done("finished text", "limit")
        worker.toggle()
        worker.ui.offer_keep.assert_called_once_with("limit")
        self.assertFalse(worker.idle())
        self.insert.assert_not_called()
        worker.keep()
        self.insert.assert_called_once_with("finished text", 42)
        self.assertIsNone(worker.pending)

    def test_overload_discard_and_stale_timeout_cannot_insert(self):
        worker = self.worker
        self.assertFalse(worker.timeout(1))
        self.recorder.finish.assert_not_called()
        worker.begin_processing()
        worker.done("partial result", "overload")
        worker.ui.offer_keep.assert_called_once_with("overload")
        worker.cancel()
        worker.keep()
        self.insert.assert_not_called()
        worker.ui.hide_bubble.assert_called_once()

    def test_keep_uses_original_target_and_preserves_manual_copy_fallback(self):
        worker = self.worker
        self.insert.return_value = False
        worker.done("partial result", "overload")
        worker.keep()
        self.insert.assert_called_once_with("partial result", 42)
        worker.ui.recover.assert_called_once_with("partial result")

    def test_manual_finish_still_inserts_without_a_prompt(self):
        worker = self.worker
        worker.toggle()
        self.recorder.finish.assert_called_once_with()
        worker.done("normal result", "manual")
        self.insert.assert_called_once_with("normal result", 42)
        worker.ui.offer_keep.assert_not_called()

    def test_unlimited_and_captions_off_schedule_no_timers(self):
        worker = self.worker
        worker.recorder = None
        worker.limit_minutes = 0
        worker.captions = False
        worker.current, worker.selected = "en", ["en"]
        factory = self.enterContext(patch.object(main.engine, "Recorder"))
        self.enterContext(patch.object(main, "focused_window", return_value=42))
        worker.toggle()
        self.assertFalse(factory.call_args.kwargs["captions"])
        main.GLib.timeout_add.assert_not_called()

    def test_settings_round_trip_and_defaults(self):
        self.assertEqual(main.recording_preferences({}), (False, 5))
        self.assertEqual(main.recording_preferences({"captions": "yes", "limitMinutes": False}), (False, 5))
        self.assertEqual(main.recording_preferences({"captions": True, "limitMinutes": 30}), (True, 30))
        worker = self.worker
        worker.current, worker.selected, worker.shortcut = "en", ["en"], "Alt + Space"
        directory = Path(self.enterContext(tempfile.TemporaryDirectory()))
        path = directory / "config" / "settings.json"
        self.enterContext(patch.object(main, "SETTINGS", path))
        self.enterContext(patch.object(main, "AUTOSTART", directory / "autostart.desktop"))
        worker.captions, worker.limit_minutes = False, 5
        worker.set_captions(True)
        worker.set_limit(0)
        saved = json.loads(path.read_text())
        self.assertEqual(main.recording_preferences(saved), (True, 0))
        self.assertEqual(saved["languages"], ["en"])
