// SPDX-License-Identifier: GPL-3.0-or-later

use std::{
    cell::UnsafeCell,
    mem::{size_of, zeroed},
    ptr::null_mut,
    sync::{
        atomic::{AtomicBool, Ordering},
        mpsc::{self, Receiver, SyncSender, TryRecvError, TrySendError},
        Arc, Mutex,
    },
    thread,
    time::Duration,
};

use tinyasr::{Event, Options, Session};
use windows_sys::Win32::Media::{
    Audio::{
        waveInAddBuffer, waveInClose, waveInOpen, waveInPrepareHeader, waveInReset, waveInStart,
        waveInStop, waveInUnprepareHeader, CALLBACK_FUNCTION, HWAVEIN, WAVEFORMATEX, WAVEHDR,
        WAVE_FORMAT_PCM, WAVE_MAPPER,
    },
    MM_WIM_DATA,
};

const RATE: usize = 16_000;
const FRAME: usize = RATE / 20;
const QUEUE_FRAMES: usize = 200;
const ROTATE: usize = 60 * RATE;
const PAUSE: usize = 900 * RATE / 1000;
const POLL: Duration = Duration::from_millis(10);
static MIC: Mutex<()> = Mutex::new(());

pub enum Command {
    Finish,
    Cancel,
    Switch(String),
}

struct Frame {
    language: Arc<str>,
    pcm: [i16; FRAME],
    len: usize,
    quiet: bool,
}

impl Frame {
    fn from_pcm(language: Arc<str>, samples: &[i16]) -> (Self, u32) {
        let mut pcm = [0; FRAME];
        pcm[..samples.len()].copy_from_slice(samples);
        let mut power = 0u64;
        let mut peak = 0;
        for &sample in samples {
            let sample = i32::from(sample);
            peak = peak.max(sample.abs());
            power += (sample * sample) as u64;
        }
        let len = samples.len();
        let quiet = peak <= 650 && power <= len as u64 * 200 * 200;
        let level = ((power as f64 / len as f64).sqrt() * (100.0 / 4500.0)).min(100.0);
        (
            Self {
                language,
                pcm,
                len,
                quiet,
            },
            level.round() as u32,
        )
    }
}

#[derive(Default)]
struct Transcript(String);

impl Transcript {
    fn accept(&mut self, events: Vec<Event>) {
        for event in events {
            let words = match event {
                Event::Replace(words) => {
                    self.0.clear();
                    words
                }
                Event::Commit(words) => words,
                _ => continue,
            };
            for word in words {
                if word.text.is_empty() {
                    continue;
                }
                if !word.join
                    && self.0.ends_with(|c: char| !c.is_whitespace())
                    && !word.text.starts_with(char::is_whitespace)
                {
                    self.0.push(' ');
                }
                self.0.push_str(&word.text);
            }
        }
    }
}

fn decode(
    mut next: impl FnMut() -> Option<Frame>,
    abort: &AtomicBool,
    load: impl Fn(&str) -> Result<tinyasr::Models, String>,
) -> Result<String, String> {
    let mut text = String::new();
    let mut pending = next();
    let mut loaded = None;
    let mut float = [0.0; FRAME];
    while let Some(first) = pending.take() {
        if abort.load(Ordering::Acquire) {
            break;
        }
        let language = first.language.clone();
        if !matches!(&loaded, Some((code, _)) if *code == language) {
            drop(loaded.take());
            loaded = Some((language.clone(), load(&language)?));
        }
        if abort.load(Ordering::Acquire) {
            break;
        }
        let mut session = Session::new(
            &loaded.as_ref().expect("loaded model").1,
            &language,
            Options::default(),
        )?;
        let mut transcript = Transcript::default();
        let (mut samples_seen, mut quiet) = (0, 0);
        let mut current = Some(first);
        while let Some(frame) = current.take() {
            if abort.load(Ordering::Acquire) {
                return Ok(String::new());
            }
            if frame.language != language || quiet >= PAUSE {
                pending = Some(frame);
                break;
            }
            for (out, &sample) in float.iter_mut().zip(&frame.pcm[..frame.len]) {
                *out = f32::from(sample) / 32768.0;
            }
            transcript.accept(session.push(&float[..frame.len]));
            samples_seen += frame.len;
            if samples_seen >= ROTATE {
                quiet = if frame.quiet { quiet + frame.len } else { 0 };
            }
            if !abort.load(Ordering::Acquire) {
                current = next();
            }
        }
        if abort.load(Ordering::Acquire) {
            break;
        }
        transcript.accept(session.finish());
        let segment = transcript.0.trim();
        if !segment.is_empty() {
            if !text.is_empty() {
                text.push(' ');
            }
            text.push_str(segment);
        }
    }
    Ok(if abort.load(Ordering::Acquire) {
        String::new()
    } else {
        text
    })
}

const BUFFERS: usize = 4;
const HEADER_BYTES: u32 = size_of::<WAVEHDR>() as u32;

struct Slot {
    header: UnsafeCell<WAVEHDR>,
    pcm: UnsafeCell<[i16; FRAME]>,
    ready: AtomicBool,
}

struct WaveIn {
    handle: HWAVEIN,
    slots: Option<Box<[Slot; BUFFERS]>>,
    prepared: usize,
    head: usize,
}

// WinMM may invoke this on a system thread; do not allocate, take locks, or
// call back into WinMM. Publish the completed slot to its sole Rust consumer.
unsafe extern "system" fn wave_callback(
    _: HWAVEIN,
    message: u32,
    instance: usize,
    param: usize,
    _: usize,
) {
    if message == MM_WIM_DATA {
        // SAFETY: WinMM supplies a registered WAVEHDR until waveInClose.
        // dwUser holds the corresponding slot index, set before submission.
        unsafe {
            let slots = &*(instance as *const [Slot; BUFFERS]);
            let index = (*(param as *const WAVEHDR)).dwUser;
            if let Some(slot) = slots.get(index) {
                slot.ready.store(true, Ordering::Release);
            }
        }
    }
}

fn mm(status: u32, action: &str) -> Result<(), String> {
    if status == 0 {
        Ok(())
    } else {
        Err(format!("{action} (WinMM error {status})."))
    }
}

impl WaveIn {
    fn open() -> Result<Self, String> {
        let slots = Box::new(std::array::from_fn(|_| Slot {
            // SAFETY: WAVEHDR contains only integers and nullable raw pointers.
            header: UnsafeCell::new(unsafe { zeroed() }),
            pcm: UnsafeCell::new([0; FRAME]),
            ready: AtomicBool::new(false),
        }));
        let mut input = Self {
            handle: null_mut(),
            slots: Some(slots),
            prepared: 0,
            head: 0,
        };
        let slots = input.slots.as_deref().expect("allocated capture buffers");
        let format = WAVEFORMATEX {
            wFormatTag: WAVE_FORMAT_PCM as u16,
            nChannels: 1,
            nSamplesPerSec: RATE as u32,
            nAvgBytesPerSec: (RATE * 2) as u32,
            nBlockAlign: 2,
            wBitsPerSample: 16,
            cbSize: 0,
        };
        // SAFETY: format is readable for open; boxed headers, callback
        // context and PCM stay at fixed addresses through close.
        unsafe {
            mm(
                waveInOpen(
                    &mut input.handle,
                    WAVE_MAPPER,
                    &format,
                    wave_callback as *const () as usize,
                    slots as *const [Slot; BUFFERS] as usize,
                    CALLBACK_FUNCTION,
                ),
                "Could not open the microphone",
            )?;
            for (index, slot) in slots.iter().enumerate() {
                let header = slot.header.get();
                (*header).lpData = slot.pcm.get().cast::<u8>();
                (*header).dwBufferLength = (FRAME * 2) as u32;
                (*header).dwUser = index;
                mm(
                    waveInPrepareHeader(input.handle, header, HEADER_BYTES),
                    "Could not prepare a microphone buffer",
                )?;
                input.prepared += 1;
                mm(
                    waveInAddBuffer(input.handle, header, HEADER_BYTES),
                    "Could not queue a microphone buffer",
                )?;
            }
            mm(waveInStart(input.handle), "Could not start the microphone")?;
        }
        Ok(input)
    }

    fn capture_ready(
        &mut self,
        language: &Arc<str>,
        frames: &SyncSender<Frame>,
        level: &impl Fn(u32),
        requeue: bool,
    ) -> Result<(), String> {
        let slots = self.slots.as_deref().expect("active capture buffers");
        // WinMM fills buffers in submission order, including successive laps.
        // Bound this pass even if a slow level callback lets WinMM catch up.
        for _ in 0..BUFFERS {
            let slot = &slots[self.head];
            if !slot.ready.swap(false, Ordering::Acquire) {
                break;
            }
            let header = slot.header.get();
            // SAFETY: WIM_DATA returned this buffer; WinMM cannot write to it
            // again until it is resubmitted below.
            let bytes = unsafe { (*header).dwBytesRecorded } as usize;
            if bytes > FRAME * 2 || bytes % 2 != 0 {
                return Err("Microphone returned an invalid PCM frame.".into());
            }
            if bytes != 0 {
                let (frame, meter) = Frame::from_pcm(language.clone(), unsafe {
                    &(&*slot.pcm.get())[..bytes / 2]
                });
                match frames.try_send(frame) {
                    Ok(()) if requeue => level(meter),
                    Ok(()) => {}
                    Err(TrySendError::Full(_)) => {
                        return Err(
                            "Speech recognition fell behind. Try a shorter recording.".into()
                        )
                    }
                    Err(TrySendError::Disconnected(_)) => return Ok(()),
                }
            }
            if requeue {
                // SAFETY: the prepared header is no longer queued, and no Rust
                // reference to the PCM crosses this call.
                mm(
                    unsafe { waveInAddBuffer(self.handle, header, HEADER_BYTES) },
                    "Could not requeue a microphone buffer",
                )?;
            }
            self.head = (self.head + 1) % BUFFERS;
        }
        Ok(())
    }

    fn close(&mut self) -> Result<(), String> {
        if self.handle.is_null() {
            return Ok(());
        }
        let slots = self.slots.take().expect("active capture buffers");
        // SAFETY: reset returns the queued headers, then unprepare and close
        // release WinMM's references. Never let a driver retain a dangling
        // pointer if it refuses to close or release a header.
        unsafe {
            let mut result = mm(waveInReset(self.handle), "Could not reset the microphone");
            let mut released = true;
            for slot in slots.iter().take(self.prepared) {
                let unprepare = mm(
                    waveInUnprepareHeader(self.handle, slot.header.get(), HEADER_BYTES),
                    "Could not release a microphone buffer",
                );
                released &= unprepare.is_ok();
                result = result.and(unprepare);
            }
            let close = mm(waveInClose(self.handle), "Could not close the microphone");
            if !released || close.is_err() {
                let _ = Box::into_raw(slots);
            }
            self.handle = null_mut();
            result.and(close)
        }
    }
}

impl Drop for WaveIn {
    fn drop(&mut self) {
        let _ = self.close();
    }
}

#[derive(Default)]
struct State {
    stop: AtomicBool,
    abort: AtomicBool,
    cancelled: AtomicBool,
}

impl State {
    fn cancel(&self) {
        self.cancelled.store(true, Ordering::Relaxed);
        self.abort.store(true, Ordering::Release);
    }
}

struct StopOnDrop<'a>(&'a State);

impl Drop for StopOnDrop<'_> {
    fn drop(&mut self) {
        self.0.stop.store(true, Ordering::Release);
    }
}

// Capture is the only command consumer while the microphone is active. Drain
// completed device buffers before applying a switch; the language then travels
// with the PCM so a backlogged decoder still observes switches in audio order.
fn record(
    mut language: Arc<str>,
    commands: &Receiver<Command>,
    frames: &SyncSender<Frame>,
    state: &State,
    level: impl Fn(u32),
) -> Result<(), String> {
    let _mic = MIC.lock().unwrap_or_else(|poison| poison.into_inner());
    let mut input = None::<WaveIn>;
    while !state.stop.load(Ordering::Acquire) {
        let command = match commands.try_recv() {
            Ok(command) => Some(command),
            Err(TryRecvError::Disconnected) => {
                state.cancel();
                break;
            }
            Err(TryRecvError::Empty) if input.is_some() => match commands.recv_timeout(POLL) {
                Ok(command) => Some(command),
                Err(mpsc::RecvTimeoutError::Timeout) => None,
                Err(mpsc::RecvTimeoutError::Disconnected) => {
                    state.cancel();
                    break;
                }
            },
            Err(TryRecvError::Empty) => {
                input = Some(WaveIn::open()?);
                continue;
            }
        };
        if matches!(command, Some(Command::Cancel)) {
            state.cancel();
            break;
        }
        if state.stop.load(Ordering::Acquire) {
            break;
        }
        let finishing = matches!(command, Some(Command::Finish));
        if let Some(input) = &mut input {
            if finishing {
                // SAFETY: the mic is open and its buffers still belong to
                // input. Stop returns the current partially filled buffer;
                // reset during close only discards buffers still queued.
                mm(
                    unsafe { waveInStop(input.handle) },
                    "Could not stop the microphone",
                )?;
            }
            input.capture_ready(&language, frames, &level, !finishing)?;
        }
        match command {
            Some(Command::Finish) => break,
            Some(Command::Switch(code)) => language = code.into(),
            _ => {}
        }
    }
    input.as_mut().map_or(Ok(()), WaveIn::close)
}

/// Record and decode on background threads. Cancel discards any pending result.
pub fn run(
    code: String,
    mut commands: Receiver<Command>,
    level: impl Fn(u32) + Send + 'static,
) -> Result<String, String> {
    let state = State::default();
    let (send, receive) = mpsc::sync_channel(QUEUE_FRAMES);
    let (recognition, capture) = thread::scope(|scope| {
        let state = &state;
        let commands: &mut Receiver<_> = &mut commands;
        let worker = thread::Builder::new()
            .name("tinyflow-capture".into())
            .spawn_scoped(scope, move || {
                let result = record(code.into(), commands, &send, state, level);
                if result.is_err() {
                    state.abort.store(true, Ordering::Release);
                }
                drop(send);
                // After Finish the decoder can still be running. A later
                // Cancel aborts queued inference as soon as a native call returns.
                while result.is_ok()
                    && !state.abort.load(Ordering::Acquire)
                    && !state.stop.load(Ordering::Acquire)
                {
                    match commands.recv_timeout(POLL) {
                        Ok(Command::Cancel) => state.cancel(),
                        Err(mpsc::RecvTimeoutError::Disconnected) => break,
                        _ => {}
                    }
                }
                result
            })
            .map_err(|error| format!("Could not start microphone worker: {error}"))?;
        let stop = StopOnDrop(state);
        let recognition = decode(|| receive.recv().ok(), &state.abort, crate::models::load);
        drop(stop);
        let capture = worker
            .join()
            .unwrap_or_else(|_| Err("Microphone worker stopped unexpectedly.".into()));
        Ok::<_, String>((recognition, capture))
    })?;
    if state.cancelled.load(Ordering::Relaxed)
        || commands
            .try_iter()
            .any(|cmd| matches!(cmd, Command::Cancel))
    {
        return Ok(String::new());
    }
    recognition.and_then(|text| capture.map(|()| text))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn word(text: &str, join: bool) -> tinyasr::Word {
        tinyasr::Word {
            text: text.into(),
            start: 0.0,
            end: 0.0,
            join,
        }
    }

    #[test]
    fn final_replace_honors_join_and_whitespace() {
        let mut text = Transcript::default();
        text.accept(vec![Event::Commit(vec![word("discard", false)])]);
        text.accept(vec![
            Event::Replace(vec![
                word("Hello", false),
                word(",", true),
                word("世界", false),
                word("！", true),
                word("\n\n", true),
            ]),
            Event::Commit(vec![
                word("Next", false),
                word("", false),
                word("line", false),
            ]),
        ]);
        assert_eq!(text.0, "Hello, 世界！\n\nNext line");
    }

    #[test]
    fn empty_and_cancelled_input_need_no_models() {
        let abort = AtomicBool::new(false);
        let load = |_: &str| panic!("unexpected model load");
        assert_eq!(decode(|| None, &abort, load).unwrap(), "");
        abort.store(true, Ordering::Release);
        let (frame, _) = Frame::from_pcm("no-such-language".into(), &[1, -1]);
        let mut pending = Some(frame);
        assert_eq!(decode(|| pending.take(), &abort, load).unwrap(), "");
    }

    fn fixture() -> Option<Vec<u8>> {
        let Some(path) = std::env::var_os("TINYFLOW_PCM") else {
            eprintln!("skipping fixture: set TINYFLOW_PCM to raw 16 kHz mono s16le speech");
            return None;
        };
        let pcm = std::fs::read(path).expect("read TINYFLOW_PCM");
        assert!(
            !pcm.is_empty() && pcm.len() % 2 == 0,
            "invalid s16le fixture"
        );
        Some(pcm)
    }

    fn english_frames(pcm: &[u8]) -> impl Iterator<Item = Frame> + '_ {
        let language = Arc::<str>::from("en");
        pcm.chunks(FRAME * 2).map(move |bytes| {
            let mut samples = [0; FRAME];
            for (sample, bytes) in samples.iter_mut().zip(bytes.chunks_exact(2)) {
                *sample = i16::from_le_bytes([bytes[0], bytes[1]]);
            }
            Frame::from_pcm(language.clone(), &samples[..bytes.len() / 2]).0
        })
    }

    #[test]
    fn offline_english_pcm() {
        let Some(pcm) = fixture() else { return };
        let mut frames = english_frames(&pcm);
        let text = decode(
            || frames.next(),
            &AtomicBool::new(false),
            crate::models::load,
        )
        .expect("decode fixture");
        println!("TINYFLOW_PCM transcript: {text}");
        assert!(!text.is_empty(), "no speech recognized in fixture");
    }

    #[test]
    fn offline_language_switch_keeps_segments_in_order() {
        let Some(pcm) = fixture() else { return };
        let abort = AtomicBool::new(false);
        let mut english = english_frames(&pcm);
        let expected =
            decode(|| english.next(), &abort, crate::models::load).expect("decode English fixture");
        assert!(!expected.is_empty(), "no speech recognized in fixture");

        let (silence, _) = Frame::from_pcm("uk".into(), &[0; FRAME]);
        let mut frames = english_frames(&pcm)
            .chain(std::iter::once(silence))
            .chain(english_frames(&pcm));
        let loaded = std::cell::RefCell::new(Vec::new());
        let text = decode(
            || frames.next(),
            &abort,
            |code| {
                loaded.borrow_mut().push(code.to_owned());
                // The bundled English pack also recognizes Ukrainian.
                crate::models::load("en")
            },
        )
        .expect("decode English → Ukrainian → English");
        assert_eq!(*loaded.borrow(), ["en", "uk", "en"]);
        assert_eq!(text, format!("{expected} {expected}"));
    }
}
