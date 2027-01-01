# SPDX-License-Identifier: GPL-3.0-or-later
"""Offline fixtures: build libpcm.so beside engine.py, then discover with unittest."""

import ctypes
import gzip
import hashlib
import io
import json
import os
from pathlib import Path
import queue
import struct
import tempfile
import threading
import unittest
from unittest.mock import Mock, patch
import urllib.request

import engine


class _Response(io.BytesIO):
    status = 200


class DownloadTest(unittest.TestCase):
    def setUp(self):
        self.temp = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.enterContext(patch.dict(os.environ, {"XDG_DATA_HOME": str(self.temp)}))
        self.files = {name: b"fixture for " + name.encode() for name in (
            "vad.onnx", "para.tpar", "shared.tzf", "other.tzf")}
        self.archives = {name: gzip.compress(data) for name, data in self.files.items()}
        entries = {code: {"model": pack, "label": code} for code, pack in (
            ("en", "shared.tzf"), ("uk", "shared.tzf"), ("fr", "other.tzf"))}
        catalog = {
            "revision": "fixture",
            "base_url": "https://example.invalid/models/",
            "shared": {"vad": "vad.onnx", "para": "para.tpar"},
            "files": {name: {"bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}
                      for name, data in self.archives.items()},
            "languages": entries,
        }
        self.enterContext(patch.object(engine, "_CATALOG", catalog))
        self.enterContext(patch.object(engine, "LANGUAGES", dict.fromkeys(entries)))
        self.requests = []

        def fetch(request, timeout):
            self.assertEqual(request.get_header("Accept-encoding"), "identity")
            self.assertEqual(timeout, 45)
            name = request.full_url.rsplit("/", 1)[-1].removesuffix(".gz")
            self.requests.append(name)
            return _Response(self.archives[name])

        self.enterContext(patch.object(urllib.request, "urlopen", side_effect=fetch))

    def test_checked_download_reuses_shared_models_and_repairs(self):
        self.assertFalse(engine.installed("en"))
        progress = []
        engine.download("en", progress.append)
        self.assertEqual(progress, sorted(set(progress)))
        self.assertEqual((progress[0], progress[-1]), (0, 100))
        self.assertTrue(all(type(n) is int for n in progress))
        self.assertTrue(engine.installed("en"))
        self.assertTrue(engine.installed("uk"))
        self.assertFalse(engine.installed("fr"))
        self.assertFalse(engine.installed("not-a-language"))
        self.assertEqual(self.requests, ["vad.onnx", "para.tpar", "shared.tzf"])
        root = engine._model_root()
        for name in self.requests:
            self.assertEqual((root / name).read_bytes(), self.files[name])

        engine.download("fr", lambda _: None)
        self.assertEqual(self.requests[3:], ["other.tzf"])
        damaged = root / "shared.tzf"
        stamp = damaged.stat()
        damaged.write_bytes(b"0" * stamp.st_size)
        os.utime(damaged, ns=(stamp.st_atime_ns, stamp.st_mtime_ns))
        self.assertFalse(engine._verified(damaged))
        engine.download("uk", lambda _: None)
        self.assertEqual(self.requests[4:], ["shared.tzf"])
        self.assertEqual(damaged.read_bytes(), self.files["shared.tzf"])

    def test_rejects_short_oversize_and_same_size_wrong_checksum(self):
        name = "vad.onnx"
        original = self.archives[name]
        for archive, reason in (
            (original[:-1], "incomplete"),
            (original + b"x", "unexpected download size"),
            (b"x" + original[1:], "checksum mismatch"),
        ):
            with self.subTest(reason=reason):
                self.archives[name] = archive
                progress = []
                with self.assertRaisesRegex(OSError, reason):
                    engine.download("en", progress.append)
                self.assertFalse(engine.installed("en"))
                self.assertNotIn(100, progress)
                self.assertEqual({p.name for p in engine._model_root().iterdir()}, {".install.lock"})


def _words(kind, *words):
    return json.dumps([{
        "type": kind, "words": [
            {"text": word, "join": join} for word, join in words
        ]
    }]).encode()


def _partial(open_words, tail_words):
    def words(items):
        return [{"text": text, "join": join} for text, join in items]
    return json.dumps([{"type": "partial", "open": words(open_words), "tail": words(tail_words)}]).encode()


class TranscriptTest(unittest.TestCase):
    def test_opt_in_preview_keeps_guesses_out_of_final_text(self):
        off = engine._Transcript()
        on = engine._Transcript(captions=True)
        for transcript in (off, on):
            transcript.accept(_words("commit", ("Hello", False)))
            transcript.accept(_partial([(",", True)], [("世界", False)]))
        self.assertEqual(off.preview(), "")
        self.assertEqual(on.preview(), "Hello, 世界")
        self.assertEqual(str(on), "Hello")
        on.accept(_partial([], []))
        self.assertEqual(on.preview(), "Hello")
        on.accept(_partial([], [("guess", False)]))
        on.accept(_words("commit", ("!", True)))
        self.assertEqual(on.preview(), "Hello!")
        on.accept(_words("replace", ("Final paragraph.", False)))
        self.assertEqual(on.preview(), "Final paragraph.")
        self.assertEqual(str(on), "Final paragraph.")

    def test_preview_is_bounded_without_truncating_final_text(self):
        combined = "我" * 500
        guess = "a" * 300
        on = engine._Transcript(captions=True)
        on.accept(_words("commit", (combined, False)))
        self.assertEqual(on.preview(), combined[-engine._CAPTION_CHARS:])
        on.accept(_partial([], [(guess, False)]))
        self.assertEqual(on.preview(), guess[-engine._CAPTION_CHARS:])
        self.assertEqual(str(on), combined)


class NativeTest(unittest.TestCase):
    def test_pcm_exact_stats_and_round_trip_for_every_int16(self):
        pcm = engine._PCM()
        peak = ctypes.c_int()
        # Include embedded NULs, both endpoints, and a final short frame.
        seen = 0
        for lower in range(-32768, 32768, engine._FRAME_BYTES // 2):
            samples = range(lower, min(lower + engine._FRAME_BYTES // 2, 32768))
            block = struct.pack(f"<{len(samples)}h", *samples)
            output = (ctypes.c_float * len(samples))()
            self.assertEqual(pcm.stats(block, len(samples), ctypes.byref(peak)),
                             sum(s * s for s in samples))
            self.assertEqual(peak.value, max(map(abs, samples)))
            pcm.to_float(block, len(samples), output)
            self.assertEqual(list(output), [s / 32768.0 for s in samples])
            seen += len(samples)
        self.assertEqual(seen, 65536)

    def test_transcript_replace_join_and_whitespace(self):
        transcript = engine._Transcript()
        transcript.accept(b'[{"type":"partial","open":[],"tail":[]}]')
        transcript.accept(_words("commit", ("discard", False)))
        transcript.accept(_words("replace", ("Hello", False), (",", True),
                                 ("世界", False), ("！", True), ("\n\n", True)))
        transcript.accept(_words("commit", ("Next", False), ("", False), ("line", False)))
        self.assertEqual(str(transcript), "Hello, 世界！\n\nNext line")

    def test_exact_language_utf8_and_float_pcm_through_abi(self):
        pcm = engine._PCM()
        lib = Mock()
        lib.tinyasr_load_file.return_value = 31
        lib.tinyasr_session_new.return_value = 32
        pushes = []
        lib.tinyasr_session_push.side_effect = lambda handle, data, length: pushes.append(
            (handle, list(data[:length]), length, ctypes.addressof(data)))
        with patch.object(engine.C, "CDLL", return_value=lib), patch.object(
            engine, "_verified", return_value=True
        ):
            native = engine._TinyASR(pcm)
            native.start("no-Bokmål", threading.Event())
            native.push(struct.pack("<3h", -32768, 0, 16384))
            native.end()
            native.start("no-Nynorsk", threading.Event())
            native.push(b"\xff\x7f")
            for invalid in (b"\xff", b"\x00" * (engine._FRAME_BYTES + 2)):
                with self.assertRaisesRegex(ValueError, "Invalid PCM frame"):
                    native.push(invalid)
            native.close()
        self.assertEqual(lib.tinyasr_session_new.call_args_list[0].args[1], "no-Bokmål".encode())
        self.assertEqual(lib.tinyasr_session_new.call_args_list[1].args[1], b"no-Nynorsk")
        self.assertEqual(lib.tinyasr_load_file.call_count, 1)
        self.assertIs(lib.tinyasr_session_new.restype, ctypes.c_void_p)
        self.assertIs(lib.tinyasr_session_push.restype, ctypes.c_char_p)
        self.assertEqual([item[:3] for item in pushes],
                         [(32, [-1.0, 0.0, 0.5], 3), (32, [32767 / 32768], 1)])
        self.assertEqual(pushes[0][3], pushes[1][3])
        self.assertEqual(lib.tinyasr_session_free.call_count, 2)
        lib.tinyasr_free.assert_called_once_with(31)


class _PipeMic:
    def __init__(self):
        read, self.write = os.pipe()
        self.stdout = os.fdopen(read, "rb", buffering=0)
        self.closed = threading.Event()
        self._lock = threading.Lock()

    def terminate(self):
        with self._lock:
            if not self.closed.is_set():
                os.close(self.write)
                self.closed.set()

    def wait(self, timeout=None):
        return 0

    def send(self, data):
        os.write(self.write, data)


class _FakeNative:
    def __init__(self):
        self.starts = []
        self.finishes = []
        self.audio = []
        self.closed = threading.Event()
        self.entered = threading.Event()
        self.release = threading.Event()
        self.release.set()

    def start(self, code, aborted):
        self.starts.append(code)

    def push(self, samples):
        self.audio.append((self.starts[-1], samples))
        self.entered.set()
        if not self.release.wait(3):
            raise RuntimeError("fixture timed out")
        return _words("commit", ("pre-format", False))

    def finish(self):
        self.finishes.append(self.starts[-1])
        return _words("replace", (self.starts[-1], False))

    def end(self):
        pass

    def close(self):
        self.closed.set()


class RecorderTest(unittest.TestCase):
    def setUp(self):
        self.mic, self.native = _PipeMic(), _FakeNative()
        self.addCleanup(self.mic.terminate)
        self.addCleanup(self.mic.stdout.close)
        self.enterContext(patch.object(engine, "_TinyASR", return_value=self.native))
        self.popen = self.enterContext(patch.object(engine.subprocess, "Popen", return_value=self.mic))
        self.levels, self.terminal = queue.Queue(), queue.Queue()
        self.stopped = threading.Event()
        stopped = self.stopped

        class ObservedRecorder(engine.Recorder):
            started = False

            def start(self):
                super().start()
                self.started = True

            def _run(self):
                try:
                    super()._run()
                finally:
                    stopped.set()

        self.recorder_type = ObservedRecorder
        self.recorder = self.make_recorder()
        self.addCleanup(self._stop)

    def make_recorder(self, **kwargs):
        return self.recorder_type(
            "en", lambda level: self.levels.put((threading.get_ident(), level)),
            lambda text, reason: self.terminal.put((threading.get_ident(), reason, text)),
            lambda error: self.terminal.put((threading.get_ident(), "error", error)),
            **kwargs)

    def _stop(self):
        self.recorder.cancel()
        self.native.release.set()
        if self.recorder.started:
            self.assertTrue(self.stopped.wait(3))

    def test_switch_uses_capture_order_and_preserves_finalized_segments(self):
        main = threading.get_ident()
        self.native.release.clear()
        first_read = threading.Event()
        read = os.read

        def observe_read(fd, size):
            block = read(fd, size)
            first_read.set()
            return block

        self.enterContext(patch.object(engine.os, "read", side_effect=observe_read))
        self.recorder.start()
        self.mic.send(b"\xff")
        self.assertTrue(first_read.wait(3))
        self.assertTrue(self.levels.empty())
        self.mic.send(b"\x7f")
        worker, level = self.levels.get(timeout=3)
        self.assertNotEqual(worker, main)
        self.assertEqual(level, 1.0)
        self.assertTrue(self.native.entered.wait(3))

        self.recorder.switch("ja-Kana")
        self.mic.send(struct.pack("<2h", -1000, 1000))
        _, level = self.levels.get(timeout=3)
        self.assertAlmostEqual(level, 1000 / 4500)
        self.assertTrue(self.terminal.empty())
        self.recorder.finish()
        self.assertTrue(self.mic.closed.wait(3))
        self.native.release.set()

        worker, kind, text = self.terminal.get(timeout=3)
        self.assertNotEqual(worker, main)
        self.assertEqual((kind, text), ("manual", "en ja-Kana"))
        self.assertEqual(self.native.audio, [("en", b"\xff\x7f"),
                                            ("ja-Kana", struct.pack("<2h", -1000, 1000))])
        self.assertEqual(self.native.finishes, ["en", "ja-Kana"])
        self.assertTrue(self.native.closed.is_set())
        cmd = self.popen.call_args.args[0]
        self.assertEqual(cmd[:5], ["parec", "--raw", "--rate=16000", "--channels=1", "--format=s16le"])

    def test_cancel_overrides_pending_finish_and_releases_mic_during_native_call(self):
        self.native.release.clear()
        self.recorder.start()
        self.mic.send(b"\x00\x01")
        self.assertTrue(self.native.entered.wait(3))
        self.recorder.finish()
        self.recorder.cancel()
        self.assertTrue(self.mic.closed.wait(3))
        self.assertFalse(self.native.closed.is_set())
        self.native.release.set()
        self.assertTrue(self.stopped.wait(3))
        self.assertTrue(self.terminal.empty())
        self.assertTrue(self.native.closed.is_set())
        self.assertEqual(self.native.finishes, [])

    def test_unexpected_eof_is_error_and_not_done(self):
        self.recorder.start()
        self.mic.terminate()
        _, kind, message = self.terminal.get(timeout=3)
        self.assertEqual(kind, "error")
        self.assertIn("ended unexpectedly", message)

    def test_finish_without_audio_wakes_both_workers(self):
        opened = threading.Event()

        def open_mic(*args, **kwargs):
            opened.set()
            return self.mic

        self.popen.side_effect = open_mic
        self.recorder.start()
        self.assertTrue(opened.wait(3))
        self.recorder.finish()
        self.assertEqual(self.terminal.get(timeout=3)[1:], ("manual", ""))
        self.assertTrue(self.mic.closed.is_set())
        self.assertIsNone(self.recorder._wake)
        self.assertEqual(self.native.starts, [])

    def test_finish_keeps_audio_already_read_by_capture(self):
        pcm = engine._PCM()
        stats = pcm.stats
        reading, release = threading.Event(), threading.Event()

        def delayed_stats(*args):
            reading.set()
            if not release.wait(3):
                raise RuntimeError("fixture timed out")
            return stats(*args)

        pcm.stats = delayed_stats
        self.enterContext(patch.object(engine, "_PCM", return_value=pcm))
        self.recorder.start()
        self.mic.send(b"\x01\x02")
        try:
            self.assertTrue(reading.wait(3))
            self.recorder.finish()
        finally:
            release.set()
        self.assertEqual(self.terminal.get(timeout=3)[1:], ("manual", "en"))
        self.assertEqual(self.native.audio, [("en", b"\x01\x02")])

    def test_restart_waits_for_mic_reap_but_not_cancelled_inference(self):
        second_mic = _PipeMic()
        self.addCleanup(second_mic.stdout.close)
        self.addCleanup(second_mic.terminate)
        second_native = _FakeNative()
        second_capture, second_opened, wait_entered, reaped = (threading.Event() for _ in range(4))
        outcome = queue.Queue()

        class RestartedRecorder(engine.Recorder):
            def _capture(self, pcm):
                second_capture.set()
                super()._capture(pcm)

        def wait_for_reap(timeout=None):
            wait_entered.set()
            if not reaped.wait(3):
                raise RuntimeError("fixture timed out")
            return 0

        def open_second(*args, **kwargs):
            second_opened.set()
            return second_mic

        self.mic.wait = wait_for_reap
        self.native.release.clear()
        self.recorder.start()
        self.mic.send(b"\x01\x02")
        self.assertTrue(self.native.entered.wait(3))
        self.recorder.cancel()
        self.assertTrue(wait_entered.wait(3))
        second = RestartedRecorder("en", lambda _: None, lambda *result: outcome.put(result), outcome.put)
        try:
            self.popen.side_effect = open_second
            engine._TinyASR.return_value = second_native
            second.start()
            self.assertTrue(second_capture.wait(3))
            self.assertFalse(second_opened.wait(0.05))
            reaped.set()
            self.assertTrue(second_opened.wait(3))
            second_mic.send(b"\x03\x04")
            self.assertTrue(second_native.entered.wait(3))
            self.assertFalse(self.native.closed.is_set())
            second.finish()
            self.assertEqual(outcome.get(timeout=3), ("en", "manual"))
            self.assertEqual(second_native.audio, [("en", b"\x03\x04")])
        finally:
            reaped.set()
            second.cancel()
            self.assertTrue(second._capture_done.wait(3))

    def test_rotation_uses_inclusive_power_and_peak_limits(self):
        self.enterContext(patch.object(engine, "_ROTATE_SAMPLES", 1))
        self.enterContext(patch.object(engine, "_PAUSE_SAMPLES", 16))
        self.recorder.start()
        blocks = [
            struct.pack("<16h", 651, *([0] * 15)),  # Low power, above peak limit
            struct.pack("<16h", *([201] * 16)),     # Low peak, above power limit
            struct.pack("<16h", 650, *([0] * 15)),  # At peak limit
            struct.pack("<16h", *([200] * 16)),     # At power limit
            b"\x01\x02",
        ]
        for block in blocks:
            self.mic.send(block)
            self.levels.get(timeout=3)
        self.recorder.finish()
        self.assertEqual(self.terminal.get(timeout=3)[1:], ("manual", "en en en"))
        self.assertEqual(self.native.starts, ["en"] * 3)
        self.assertEqual(self.native.audio, [("en", block) for block in blocks])

    def test_queue_overload_stops_capture_and_recovers_only_contiguous_audio(self):
        self.enterContext(patch.object(engine, "_QUEUE_FRAMES", 1))
        overloaded = threading.Event()
        self.recorder = self.make_recorder(overload=overloaded.set)
        self.native.release.clear()
        self.recorder.start()
        self.mic.send(b"\x00\x01")
        self.assertTrue(self.native.entered.wait(3))
        self.mic.send(b"\x00\x01" * engine._FRAME_BYTES)
        self.assertTrue(self.mic.closed.wait(3))
        self.assertTrue(overloaded.is_set())
        self.assertTrue(self.terminal.empty())
        self.native.release.set()
        self.assertEqual(self.terminal.get(timeout=3)[1:], ("overload", "en"))
        self.assertEqual(self.native.audio, [("en", b"\x00\x01"),
                                            ("en", b"\x00\x01" * (engine._FRAME_BYTES // 2))])
        self.assertEqual(self.native.finishes, ["en"])

    def test_limit_clears_caption_immediately_and_drains(self):
        self.recorder = self.make_recorder(captions=True)

        def push(block):
            if block == b"\x00\x01":
                return _partial([], [("guess", False)])
            return wait_in_push(block)

        wait_in_push = self.native.push
        self.native.push = push
        self.native.release.clear()
        self.recorder.start()
        self.mic.send(b"\x00\x01")
        self.levels.get(timeout=3)
        self.mic.send(b"\x00\x02")
        self.assertTrue(self.native.entered.wait(3))
        self.assertEqual(self.recorder.caption(), "guess")
        self.recorder.finish("limit")
        self.assertEqual(self.recorder.caption(), "")
        self.assertTrue(self.mic.closed.wait(3))
        self.native.release.set()
        self.assertEqual(self.terminal.get(timeout=3)[1:], ("limit", "en"))
        self.assertEqual(self.native.finishes, ["en"])


if __name__ == "__main__":
    unittest.main()
