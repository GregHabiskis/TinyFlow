# SPDX-License-Identifier: GPL-3.0-or-later
"""Offline TinyFlow model management and streaming dictation for Linux."""

from collections import deque
import ctypes as C
import hashlib
import json
import math
import os
from pathlib import Path
import select
import stat
import subprocess
import threading


_HERE = Path(__file__).resolve().parent
_CATALOG = json.loads((_HERE / "catalog.json").read_text(encoding="utf-8"))
LANGUAGES = {code: entry["label"] for code, entry in _CATALOG["languages"].items()}

_RATE = 16_000
_FRAME_BYTES = _RATE // 20 * 2
_QUEUE_FRAMES = 200
_ROTATE_SAMPLES = 60 * _RATE
_PAUSE_SAMPLES = 900 * _RATE // 1000
_CAPTION_CHARS = 240
_BLOCK = 64 * 1024
_MIC = threading.Lock()


def short_code(code):
    """Return the two-letter indicator used by the Android app."""
    return code[:2].upper()


def _model_root():
    data = Path(os.environ.get("XDG_DATA_HOME", ""))
    if not data.is_absolute():
        data = Path.home() / ".local" / "share"
    return data / "tinyflow" / "models" / _CATALOG["revision"]


def _parts(code):
    shared = _CATALOG["shared"]
    return shared["vad"], shared["para"], _CATALOG["languages"][code]["model"]


def _marker(file):
    return file.with_name(file.name + ".json")


def _stored_digest(file):
    """Cheap installation status check. Full hashing is done off the UI thread."""
    try:
        record = json.loads(_marker(file).read_text(encoding="utf-8"))
        info = file.stat()
        if (
            stat.S_ISREG(info.st_mode)
            and record["archive_sha256"] == _CATALOG["files"][file.name]["sha256"]
            and info.st_size == record["size"] > 0
            and info.st_mtime_ns == record["mtime_ns"]
        ):
            digest = record["sha256"]
            if len(digest) == 64 and all(c in "0123456789abcdef" for c in digest):
                return digest
    except (OSError, ValueError, KeyError, TypeError):
        pass
    return None


def installed(code):
    """Return whether the selected language and shared files are installed."""
    if code not in LANGUAGES:
        return False
    root = _model_root()
    return all(_stored_digest(root / part) for part in _parts(code))


def _verified(file):
    expected = _stored_digest(file)
    if not expected:
        return False
    digest = hashlib.sha256()
    try:
        with file.open("rb") as source:
            for block in iter(lambda: source.read(_BLOCK), b""):
                digest.update(block)
    except OSError:
        return False
    return digest.hexdigest() == expected


def _install_part(root, name, received):
    import gzip
    import tempfile
    from urllib.request import Request, urlopen

    spec = _CATALOG["files"][name]
    url = _CATALOG["base_url"] + name + ".gz"
    request = Request(url, headers={"Accept-Encoding": "identity"})
    with tempfile.TemporaryDirectory(prefix=".download-", dir=root) as staging:
        stage = Path(staging)
        archive, output, marker = stage / "archive", stage / "model", stage / "metadata"
        digest = hashlib.sha256()
        count = 0
        with urlopen(request, timeout=45) as source, archive.open("wb") as target:
            if source.status != 200:
                raise OSError(f"{name}: model HTTP {source.status}")
            while True:
                block = source.read(_BLOCK)
                if not block:
                    break
                count += len(block)
                if count > spec["bytes"]:
                    raise OSError(f"{name}: unexpected download size")
                digest.update(block)
                target.write(block)
                received(count)
        if count != spec["bytes"]:
            raise OSError(f"{name}: incomplete download")
        if digest.hexdigest() != spec["sha256"]:
            raise OSError(f"{name}: model checksum mismatch")

        digest = hashlib.sha256()
        with gzip.open(archive, "rb") as source, output.open("wb") as target:
            for block in iter(lambda: source.read(_BLOCK), b""):
                digest.update(block)
                target.write(block)
        info = output.stat()
        if not info.st_size:
            raise OSError(f"{name}: empty model")
        marker.write_text(json.dumps({
            "archive_sha256": spec["sha256"],
            "size": info.st_size,
            "mtime_ns": info.st_mtime_ns,
            "sha256": digest.hexdigest(),
        }), encoding="utf-8")
        destination = root / name
        # The marker is published last; an interrupted install can be retried.
        _marker(destination).unlink(missing_ok=True)
        output.replace(destination)
        marker.replace(_marker(destination))


def download(code, progress):
    """Synchronously install a verified model pack; raise on failure."""
    import fcntl

    parts = _parts(code)
    root = _model_root()
    root.mkdir(parents=True, exist_ok=True)
    last = -1

    def report(percent):
        nonlocal last
        if last != percent:
            last = percent
            progress(percent)

    report(0)
    with (root / ".install.lock").open("a") as lock:
        # Serialize installers, even across two app instances sharing the cache.
        fcntl.flock(lock, fcntl.LOCK_EX)
        missing = [part for part in parts if not _verified(root / part)]
        total = sum(_CATALOG["files"][part]["bytes"] for part in missing)
        completed = 0
        for part in missing:
            _install_part(root, part, lambda n: report((completed + n) * 99 // total))
            completed += _CATALOG["files"][part]["bytes"]
    report(100)


class _Transcript:
    def __init__(self, captions=False):
        self._parts = []
        self._captions = captions
        self._committed = self._guess = ""

    @staticmethod
    def _fragments(words, previous):
        for word in words:
            text = word["text"]
            if not text:
                continue
            if previous and not word.get("join", False) and not previous.isspace() and not text[0].isspace():
                yield " "
            yield text
            previous = text[-1]

    def accept(self, events):
        if events is None:
            raise RuntimeError("TinyASR returned no result.")
        if events == b"[]":
            return
        for event in json.loads(events):
            kind = event["type"]
            if kind == "replace":
                self._parts.clear()
                self._committed = ""
            elif kind == "partial" and self._captions:
                self._guess = ""
                previous = self._committed[-1:]
                for fragment in self._fragments(event.get("open", []) + event.get("tail", []), previous):
                    self._guess = (self._guess + fragment[-_CAPTION_CHARS:])[-_CAPTION_CHARS:]
                continue
            elif kind != "commit":
                continue
            self._guess = ""
            previous = self._parts[-1][-1] if self._parts else ""
            for fragment in self._fragments(event["words"], previous):
                self._parts.append(fragment)
                if self._captions:
                    self._committed = (self._committed + fragment[-_CAPTION_CHARS:])[-_CAPTION_CHARS:]

    def preview(self):
        return (self._committed + self._guess)[-_CAPTION_CHARS:].strip()

    def __str__(self):
        return "".join(self._parts).strip()


class _PCM:
    def __init__(self):
        lib = C.CDLL(str(_HERE / "libpcm.so"))
        self.stats = lib.tinyflow_pcm_stats
        self.stats.argtypes = [C.c_char_p, C.c_size_t, C.POINTER(C.c_int)]
        self.stats.restype = C.c_uint64
        self.to_float = lib.tinyflow_pcm_float
        self.to_float.argtypes = [C.c_char_p, C.c_size_t, C.POINTER(C.c_float)]
        self.to_float.restype = None


class _TinyASR:
    """Native pointers belong to the inference thread and never cross into capture."""

    def __init__(self, pcm):
        self._to_float = pcm.to_float
        self._float_buffer = (C.c_float * (_FRAME_BYTES // 2))()
        lib = self.lib = C.CDLL(str(_HERE / "libtinyasr.so"))
        ptr, string, size, uint = C.c_void_p, C.c_char_p, C.c_size_t, C.c_uint32
        err = C.POINTER(C.c_char)
        for name, result, args in (
            ("load_file", ptr, [string, string, err, size]),
            ("set_para_file", C.c_int, [ptr, string, err, size]),
            ("set_threads", None, [ptr, uint]),
            ("free", None, [ptr]),
            ("session_new", ptr, [ptr, string, ptr, uint, C.c_int, err, size]),
            ("session_push", string, [ptr, C.POINTER(C.c_float), size]),
            ("session_finish", string, [ptr]),
            ("session_free", None, [ptr]),
        ):
            function = getattr(lib, "tinyasr_" + name)
            function.restype, function.argtypes = result, args
        self.model = self.session = self.pack = None

    @staticmethod
    def _failure(action, err):
        reason = err.value.decode("utf-8", errors="replace")
        return RuntimeError(f"TinyASR {action}: {reason}" if reason else f"TinyASR {action}.")

    def start(self, code, aborted):
        vad, para, pack = _parts(code)
        err = C.create_string_buffer(512)
        if pack != self.pack:
            self.close()
            root = _model_root()
            for name in (vad, para, pack):
                if aborted.is_set():
                    return
                if not _verified(root / name):
                    raise OSError(f"Model missing or damaged ({name}). Download it again.")
            if aborted.is_set():
                return
            self.model = self.lib.tinyasr_load_file(
                os.fsencode(root / pack), os.fsencode(root / vad), err, len(err))
            if not self.model:
                raise self._failure("could not load the model", err)
            if aborted.is_set():
                return
            if not self.lib.tinyasr_set_para_file(
                self.model, os.fsencode(root / para), err, len(err)
            ):
                raise self._failure("could not load paragraph formatting", err)
            self.lib.tinyasr_set_threads(self.model, 2)
            self.pack = pack
        if aborted.is_set():
            return
        self.session = self.lib.tinyasr_session_new(
            self.model, code.encode("utf-8"), None, 4, 0, err, len(err))
        if not self.session:
            raise self._failure("could not start recognition", err)

    def push(self, pcm):
        count = len(pcm) // 2
        if len(pcm) % 2 or count > len(self._float_buffer):
            raise ValueError("Invalid PCM frame size.")
        self._to_float(pcm, count, self._float_buffer)
        # The native call borrows this buffer only until it returns.
        return self.lib.tinyasr_session_push(self.session, self._float_buffer, count)

    def finish(self):
        return self.lib.tinyasr_session_finish(self.session)

    def end(self):
        if self.session:
            self.lib.tinyasr_session_free(self.session)
            self.session = None

    def close(self):
        self.end()
        if self.model:
            self.lib.tinyasr_free(self.model)
            self.model = self.pack = None


class Recorder:
    """A single dictation. Methods never wait for capture or inference.

    Callbacks run on workers and should return promptly; GUI callers must marshal
    them to their UI thread. Cancellation discards queued audio and any result
    not yet dispatched. An in-flight native call is allowed to return before
    its handles are freed.
    """

    def __init__(self, code, level, done, error, *, captions=False, overload=None):
        if code not in LANGUAGES:
            raise ValueError(f"Unknown recognition language: {code}")
        self._code, self._level, self._done, self._error = code, level, done, error
        self._captions, self._overload = captions, overload
        self._preview = ""
        self._reason = None
        self._frames = deque()
        self._lock = threading.Lock()
        self._ready = threading.Condition(self._lock)
        self._state = "new"
        self._halt = threading.Event()
        self._abort = threading.Event()
        self._capture_done = threading.Event()
        self._capture_error = None
        self._wake = None

    def start(self):
        with self._lock:
            if self._state != "new":
                return
            self._state = "recording"
        threading.Thread(target=self._run, name="tinyflow-inference", daemon=True).start()

    def switch(self, code):
        if code not in LANGUAGES:
            raise ValueError(f"Unknown recognition language: {code}")
        with self._lock:
            if self._state in ("new", "recording"):
                self._code = code

    def finish(self, reason="manual"):
        with self._lock:
            if self._state == "recording":
                self._state = "finishing"
                self._reason = reason
                self._preview = ""
                self._halt_capture()

    def caption(self):
        with self._lock:
            return self._preview

    def cancel(self):
        with self._ready:
            self._preview = ""
            if self._state != "terminal":
                self._state = "cancelled"
                self._abort.set()
                self._halt_capture()
                self._ready.notify()

    def _halt_capture(self):
        # Called with _lock held; fd ownership changes under the same lock.
        if not self._halt.is_set():
            self._halt.set()
            if self._wake is not None:
                os.write(self._wake, b"\0")

    def _capture(self, pcm):
        try:
            # A new recorder may start before a cancelled native call returns,
            # but it must never start parec before the old process is reaped.
            with _MIC:
                self._capture_exclusive(pcm)
        except Exception as exc:
            self._fail_capture(str(exc) or "Microphone capture failed.")
        finally:
            with self._ready:
                self._capture_done.set()
                self._ready.notify()

    def _capture_exclusive(self, pcm):
        with self._lock:
            if self._halt.is_set():
                return
            wake, self._wake = os.pipe2(os.O_NONBLOCK | os.O_CLOEXEC)
        process = None
        try:
            try:
                process = subprocess.Popen(
                    ["parec", "--raw", "--rate=16000", "--channels=1", "--format=s16le",
                     "--latency-msec=50"],
                    stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                )
            except FileNotFoundError:
                self._fail_capture("Microphone recorder not found. Install parec (PulseAudio utilities).")
                return
            fd = process.stdout.fileno()
            poller = select.poll()
            poller.register(fd, select.POLLIN)
            poller.register(wake, select.POLLIN)
            peak = C.c_int()
            peak_ref = C.byref(peak)
            carry = b""
            while not self._halt.is_set():
                poller.poll()
                if self._halt.is_set():
                    break
                # Stamp audio on capture, not when a lagging decoder dequeues it.
                with self._lock:
                    code = self._code
                block = os.read(fd, _FRAME_BYTES - len(carry))
                if not block:
                    if self._halt.is_set():
                        break
                    raise OSError("Microphone stream ended unexpectedly.")
                block = carry + block
                end = len(block) & ~1
                carry = block[end:]
                if not end or self._abort.is_set():
                    continue
                count = end // 2
                block = block[:end]
                power = pcm.stats(block, count, peak_ref)
                quiet = peak.value <= 650 and power <= count * 200 ** 2
                overflow = False
                with self._ready:
                    if self._abort.is_set():
                        break
                    if len(self._frames) >= _QUEUE_FRAMES:
                        # Stop at the first gap and decode the contiguous audio already queued.
                        self._state, self._reason = "finishing", "overload"
                        self._preview = ""
                        self._halt_capture()
                        overflow = True
                    else:
                        self._frames.append((code, block, quiet))
                        self._ready.notify()
                if overflow:
                    if self._overload is not None:
                        self._overload()
                    break
                if not self._halt.is_set():
                    self._level(min(1.0, math.sqrt(power / count) / 4500.0))
        except Exception as exc:
            self._fail_capture(str(exc) or "Microphone capture failed.")
        finally:
            try:
                if process is not None:
                    self._stop_process(process)
            except OSError as exc:
                self._fail_capture(f"Could not stop microphone capture: {exc}")
            finally:
                with self._lock:
                    writer = self._wake
                    self._wake = None
                try:
                    os.close(writer)
                finally:
                    os.close(wake)

    def _fail_capture(self, message):
        with self._ready:
            if self._capture_error is None:
                self._capture_error = message
            self._abort.set()
            self._halt_capture()
            self._ready.notify()

    @staticmethod
    def _stop_process(process):
        try:
            process.terminate()
            try:
                process.wait(timeout=0.5)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
        finally:
            process.stdout.close()

    def _take(self):
        with self._ready:
            while not (self._frames or self._abort.is_set() or self._capture_done.is_set()):
                self._ready.wait()
            if self._frames and not self._abort.is_set():
                return self._frames.popleft()

    def _transcribe(self, pcm):
        native = code = transcript = None
        segments = []
        samples_seen = quiet = 0

        def finalize():
            transcript.accept(native.finish())
            text = str(transcript)
            if text:
                segments.append(text)
            native.end()

        try:
            while not self._abort.is_set():
                frame = self._take()
                if self._abort.is_set():
                    break
                if frame is None:
                    if transcript is not None:
                        finalize()
                    break
                language, block, is_quiet = frame
                if transcript is not None and (language != code or quiet >= _PAUSE_SAMPLES):
                    finalize()
                    transcript = None
                if self._abort.is_set():
                    break
                if transcript is None:
                    if native is None:
                        native = _TinyASR(pcm)
                    native.start(language, self._abort)
                    if self._abort.is_set():
                        break
                    code, transcript = language, _Transcript(self._captions)
                    samples_seen = quiet = 0
                transcript.accept(native.push(block))
                if self._captions and not self._halt.is_set():
                    preview = transcript.preview()
                    with self._lock:
                        if self._state == "recording":
                            self._preview = preview
                count = len(block) // 2
                samples_seen += count
                if samples_seen >= _ROTATE_SAMPLES:
                    quiet = quiet + count if is_quiet else 0
        finally:
            if native is not None:
                native.close()
        return " ".join(segments)

    def _run(self):
        failure = None
        capture = None
        text = ""
        try:
            if not self._halt.is_set():
                pcm = _PCM()
                capture = threading.Thread(target=self._capture, args=(pcm,),
                                           name="tinyflow-capture", daemon=True)
                capture.start()
                text = self._transcribe(pcm)
        except Exception as exc:
            failure = str(exc) or "Speech recognition failed."
        finally:
            with self._lock:
                self._halt_capture()
            if capture is not None and capture.ident is not None:
                capture.join()
            # Discard remaining buffered audio on cancellation or failure.
            self._frames.clear()
        failure = failure or self._capture_error
        with self._lock:
            state, reason = self._state, self._reason
            self._state = "terminal"
            self._preview = ""
        if state == "cancelled":
            return
        if failure:
            self._error(failure)
        elif state == "finishing":
            self._done(text, reason)
