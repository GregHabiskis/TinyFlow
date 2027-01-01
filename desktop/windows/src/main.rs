// SPDX-License-Identifier: GPL-3.0-or-later
#![cfg_attr(not(test), windows_subsystem = "windows")]
mod audio;
mod desktop;
mod models;
mod session;
mod ui;

use audio::Command;
use desktop::wide;
use session::{End, RecordingLimit};
use std::{
    fs,
    mem::{size_of, zeroed},
    path::PathBuf,
    ptr::null_mut,
    sync::{
        mpsc::{self, Sender},
        Arc, Mutex,
    },
    thread,
};
use windows_sys::{
    core::w,
    Win32::{
        Foundation::*,
        System::{LibraryLoader::GetModuleHandleW, RemoteDesktop::*, Threading::CreateMutexW},
        UI::{Input::KeyboardAndMouse::*, Shell::*, WindowsAndMessaging::*},
    },
};

const CLASS: *const u16 = w!("TinyFlowDesktopOwner");
const TRAY: u32 = WM_APP + 1;
const WAKE: u32 = WM_APP + 2;
const ACTION: u32 = WM_APP + 10;
fn data_dir() -> PathBuf {
    PathBuf::from(std::env::var_os("LOCALAPPDATA").expect("LocalAppData")).join("TinyFlow")
}

enum Event {
    Level(u32),
    Caption(CaptionSlot),
    Stopping,
    Done(Result<Option<(End, String)>, String>),
    Progress(u32),
    Installed(String, Result<(), String>),
}

type CaptionSlot = Arc<Mutex<Option<(usize, String)>>>;

#[derive(Clone)]
struct Events(usize, Sender<Event>);
impl Events {
    fn send(&self, event: Event) {
        if self.1.send(event).is_ok() {
            unsafe {
                PostMessageW(self.0 as HWND, WAKE, 0, 0);
            }
        }
    }
}

struct App {
    hwnd: HWND,
    ui: ui::Ui,
    events: Events,
    languages: Vec<(String, String)>,
    selected: Vec<String>,
    current: String,
    shortcut: &'static str,
    status: String,
    downloading: bool,
    recorder: Option<Sender<Command>>,
    processing: bool,
    cancelled: bool,
    target: Option<desktop::Target>,
    live_captions: bool,
    recording_limit: RecordingLimit,
    revision: usize,
    pending: Option<String>,
}

impl App {
    fn new(hwnd: HWND, events: Events) -> Self {
        let shortcut = unsafe {
            if RegisterHotKey(hwnd, 1, MOD_ALT | MOD_NOREPEAT, VK_SPACE.into()) != 0 {
                "Alt + Space"
            } else if RegisterHotKey(hwnd, 1, MOD_ALT | MOD_SHIFT | MOD_NOREPEAT, VK_SPACE.into())
                != 0
            {
                "Alt + Shift + Space"
            } else {
                "Unavailable — use the tray menu"
            }
        };
        let languages = models::languages();
        let prefs: serde_json::Value = fs::read(data_dir().join("settings.json"))
            .ok()
            .and_then(|d| serde_json::from_slice(&d).ok())
            .unwrap_or_default();
        let mut selected = vec![];
        if let Some(entries) = prefs["languages"].as_array() {
            for code in entries.iter().filter_map(|v| v.as_str()) {
                if languages.iter().any(|l| l.0 == code)
                    && models::present(code)
                    && !selected.iter().any(|s: &String| s[..2] == code[..2])
                {
                    selected.push(code.to_owned())
                }
            }
        } else if models::present("en") {
            selected.push("en".into());
        }
        let current = selected
            .iter()
            .find(|v| Some(v.as_str()) == prefs["current"].as_str())
            .or(selected.first())
            .cloned()
            .unwrap_or_default();
        let mut app = Self {
            hwnd,
            ui: ui::Ui::new(hwnd),
            events,
            languages,
            selected,
            current,
            shortcut,
            status: String::new(),
            downloading: false,
            recorder: None,
            processing: false,
            cancelled: false,
            target: None,
            live_captions: prefs["liveCaptions"].as_bool().unwrap_or(false),
            recording_limit: RecordingLimit::from_minutes(prefs["recordingLimitMinutes"].as_u64()),
            revision: 0,
            pending: None,
        };
        app.refresh();
        app
    }
    fn refresh(&mut self) {
        self.ui.update(
            &self.languages,
            &self.selected,
            &self.current,
            desktop::startup(),
            self.shortcut,
            &self.status,
            self.downloading,
            self.live_captions,
            self.recording_limit,
        );
    }
    fn save(&mut self) {
        let dir = data_dir();
        let bytes = serde_json::json!({
            "languages": self.selected,
            "current": self.current,
            "liveCaptions": self.live_captions,
            "recordingLimitMinutes": self.recording_limit.minutes(),
        })
        .to_string();
        if fs::create_dir_all(&dir)
            .and_then(|_| fs::write(dir.join("settings.tmp"), bytes))
            .and_then(|_| fs::rename(dir.join("settings.tmp"), dir.join("settings.json")))
            .is_err()
        {
            self.status = "Could not save preferences.".into();
        }
        self.refresh();
    }
    fn pill(&mut self) {
        self.ui
            .record(&self.current, self.selected.len() > 1, self.processing);
    }
    fn select(&mut self, code: String) {
        if self.processing {
            return;
        }
        if !self.selected.contains(&code) {
            self.selected.retain(|c| c[..2] != code[..2]);
            self.selected.push(code.clone());
        }
        if self.current != code {
            self.current = code;
            if let Some(tx) = &self.recorder {
                self.revision += 1;
                let _ = tx.send(Command::Switch(self.current.clone(), self.revision));
                self.ui.caption(String::new());
                self.pill();
            }
        }
        self.save();
    }
    fn toggle(&mut self) {
        if self.processing || self.pending.is_some() {
            return;
        }
        if let Some(tx) = &self.recorder {
            self.processing = true;
            self.ui.caption(String::new());
            let _ = tx.send(Command::Finish);
            self.pill();
            return;
        }
        if self.current.is_empty() {
            self.status = "Choose a language to start dictating.".into();
            self.refresh();
            self.ui.show();
            return;
        }
        self.target = desktop::target();
        self.cancelled = false;
        self.revision = 0;
        let (tx, rx) = mpsc::channel();
        self.recorder = Some(tx);
        let code = self.current.clone();
        let events = self.events.clone();
        let captions = self.live_captions;
        let limit = self.recording_limit;
        thread::spawn(move || {
            let updates = events.clone();
            let slot = CaptionSlot::default();
            let publish = |revision, text| {
                let notify = slot.lock().unwrap().replace((revision, text)).is_none();
                if notify {
                    events.send(Event::Caption(slot.clone()));
                }
            };
            let result = audio::run(
                code,
                rx,
                limit,
                move |v| updates.send(Event::Level(v)),
                captions.then_some(&publish as &dyn Fn(usize, String)),
                || events.send(Event::Stopping),
            );
            events.send(Event::Done(result));
        });
        self.pill();
    }
    fn cancel(&mut self) {
        if let Some(tx) = &self.recorder {
            self.cancelled = true;
            self.processing = true;
            let _ = tx.send(Command::Cancel);
            self.ui.hide_recording();
        }
        if self.pending.take().is_some() {
            self.target = None;
            self.ui.hide_recording();
        }
    }
    fn deliver(&mut self, text: &str) {
        if !desktop::type_text(self.target.take(), text) {
            desktop::recover(self.hwnd, text);
        }
    }
    fn tray_menu(&mut self) {
        let choice = unsafe {
            let menu = CreatePopupMenu();
            if menu.is_null() {
                return;
            }
            AppendMenuW(menu, MF_STRING, 8, w!("Control Center"));
            if self.pending.is_some() {
                AppendMenuW(menu, MF_STRING, 11, w!("Keep transcript"));
                AppendMenuW(menu, MF_STRING, 2, w!("Discard transcript"));
            } else {
                AppendMenuW(menu, MF_STRING, 1, w!("Start / finish dictation"));
            }
            AppendMenuW(menu, MF_STRING, 7, w!("Quit TinyFlow"));
            let mut p = zeroed();
            GetCursorPos(&mut p);
            SetForegroundWindow(self.hwnd);
            let choice = TrackPopupMenu(
                menu,
                TPM_RETURNCMD | TPM_RIGHTBUTTON,
                p.x,
                p.y,
                0,
                self.hwnd,
                null_mut(),
            );
            DestroyMenu(menu);
            PostMessageW(self.hwnd, WM_NULL, 0, 0);
            // The native menu has a nested message loop. Rewake the outer
            // loop in case it dispatched a notification without draining it.
            if choice != 7 {
                PostMessageW(self.hwnd, WAKE, 0, 0);
            }
            choice
        };
        self.action(choice as usize, 0);
    }
    fn action(&mut self, action: usize, index: usize) {
        match action {
            1 => self.toggle(),
            2 => self.cancel(),
            3 if self.recorder.is_some() && !self.processing => {
                if let Some(i) = self.selected.iter().position(|c| c == &self.current) {
                    self.select(self.selected[(i + 1) % self.selected.len()].clone())
                }
            }
            4 if !self.downloading && !self.processing => {
                let Some((code, _)) = self.languages.get(index).cloned() else {
                    return;
                };
                self.status.clear();
                if self.selected.contains(&code) {
                    self.select(code);
                    return;
                }
                self.downloading = true;
                self.status = "Downloading language files…".into();
                self.refresh();
                let events = self.events.clone();
                thread::spawn(move || {
                    let result = if models::installed(&code) {
                        Ok(())
                    } else {
                        models::install(&code, |p| events.send(Event::Progress(p)))
                    };
                    events.send(Event::Installed(code, result));
                });
            }
            5 if self.recorder.is_none() => {
                if let Some((code, _)) = self.languages.get(index) {
                    self.selected.retain(|c| c != code);
                    if self.current == *code {
                        self.current = self.selected.first().cloned().unwrap_or_default()
                    }
                    self.save();
                }
            }
            6 => {
                self.status = if desktop::set_startup(!desktop::startup()) {
                    String::new()
                } else {
                    "Could not change startup settings.".into()
                };
                self.refresh();
            }
            7 => unsafe { PostQuitMessage(0) },
            8 => {
                self.refresh();
                self.ui.show()
            }
            9 => {
                self.live_captions = index != 0;
                self.save();
            }
            10 => {
                if let Some(&(limit, _)) = RecordingLimit::OPTIONS.get(index) {
                    self.recording_limit = limit;
                    self.save();
                }
            }
            11 => {
                if let Some(text) = self.pending.take() {
                    self.ui.hide_recording();
                    self.deliver(&text);
                }
            }
            12 => self.tray_menu(),
            _ => {}
        }
    }
    fn event(&mut self, e: Event) {
        match e {
            Event::Level(v) => {
                if !self.processing && self.recorder.is_some() {
                    self.ui.level(v)
                }
            }
            Event::Caption(slot) => {
                let caption = slot.lock().unwrap().take();
                if let Some((revision, text)) = caption {
                    if self.recorder.is_some() && !self.processing && revision == self.revision {
                        self.ui.caption(text);
                    }
                }
            }
            Event::Stopping => {
                if self.recorder.is_some() && !self.cancelled {
                    self.processing = true;
                    self.ui.caption(String::new());
                    self.pill();
                }
            }
            Event::Progress(p) => {
                self.status = format!("Downloading… {p}%");
                self.refresh()
            }
            Event::Installed(code, result) => {
                self.downloading = false;
                match result {
                    Ok(()) => {
                        self.status = "Language ready.".into();
                        if self.recorder.is_none() {
                            self.select(code)
                        } else {
                            self.refresh()
                        }
                    }
                    Err(err) => {
                        self.status = err;
                        self.refresh();
                        self.ui.show()
                    }
                }
            }
            Event::Done(result) => {
                self.recorder = None;
                self.processing = false;
                if self.cancelled {
                    self.target = None;
                    return;
                }
                match result {
                    Ok(Some((end, text))) => {
                        let clean: String = text
                            .chars()
                            .filter(|c| !c.is_control() || c.is_whitespace())
                            .collect();
                        let line = clean.split_whitespace().collect::<Vec<_>>().join(" ");
                        if let Some(message) = end.recovery_message() {
                            if !line.is_empty() {
                                self.pending = Some(line);
                                self.ui.offer_recovery(message);
                                return;
                            }
                            self.status = format!("{message}. No text recognized.");
                            self.refresh();
                        } else if !line.is_empty() {
                            self.ui.hide_recording();
                            self.deliver(&line);
                            return;
                        }
                    }
                    Err(err) => {
                        self.ui.hide_recording();
                        self.status = err;
                        self.refresh();
                        self.ui.show()
                    }
                    _ => {}
                }
                self.target = None;
                self.ui.hide_recording();
            }
        }
    }
}

unsafe extern "system" fn proc(hwnd: HWND, msg: u32, wp: usize, lp: isize) -> isize {
    let action = match msg {
        WM_HOTKEY => 1,
        WM_WTSSESSION_CHANGE if wp == WTS_SESSION_LOCK as usize => 2,
        WM_POWERBROADCAST if wp == PBT_APMSUSPEND as usize => 2,
        WM_CLOSE => 7,
        TRAY if lp as u32 == WM_LBUTTONUP => 8,
        TRAY if lp as u32 == WM_RBUTTONUP => 12,
        _ => return DefWindowProcW(hwnd, msg, wp, lp),
    };
    PostMessageW(hwnd, ACTION, action, 0);
    0
}

fn main() {
    unsafe {
        let lock = CreateMutexW(null_mut(), 0, w!("Local\\TinyFlowDesktop"));
        if lock.is_null() {
            return;
        }
        if GetLastError() == ERROR_ALREADY_EXISTS {
            let existing = FindWindowW(CLASS, null_mut());
            if !existing.is_null() && !std::env::args().any(|s| s == "--tray") {
                PostMessageW(existing, ACTION, 8, 0);
            }
            return;
        }
        let instance = GetModuleHandleW(null_mut());
        let class = WNDCLASSW {
            lpfnWndProc: Some(proc),
            hInstance: instance,
            lpszClassName: CLASS,
            ..zeroed()
        };
        if RegisterClassW(&class) == 0 {
            return;
        }
        let hwnd = CreateWindowExW(
            WS_EX_TOOLWINDOW,
            CLASS,
            w!("TinyFlow owner"),
            WS_POPUP,
            0,
            0,
            0,
            0,
            null_mut(),
            null_mut(),
            instance,
            null_mut(),
        );
        if hwnd.is_null() {
            return;
        }
        let (tx, rx) = mpsc::channel();
        let mut app = App::new(hwnd, Events(hwnd as usize, tx));
        let mut icon: NOTIFYICONDATAW = zeroed();
        icon.cbSize = size_of::<NOTIFYICONDATAW>() as u32;
        icon.hWnd = hwnd;
        icon.uID = 1;
        icon.uFlags = NIF_ICON | NIF_MESSAGE | NIF_TIP;
        icon.hIcon = LoadIconW(instance, 1usize as _);
        icon.uCallbackMessage = TRAY;
        let tip = wide(&format!("TinyFlow · {}", app.shortcut));
        icon.szTip[..tip.len()].copy_from_slice(&tip);
        let taskbar = RegisterWindowMessageW(w!("TaskbarCreated"));
        let has_tray = Shell_NotifyIconW(NIM_ADD, &icon) != 0;
        WTSRegisterSessionNotification(hwnd, NOTIFY_FOR_THIS_SESSION);
        if !has_tray || !std::env::args().any(|s| s == "--tray") {
            app.ui.show()
        }
        let mut msg: MSG = zeroed();
        while GetMessageW(&mut msg, null_mut(), 0, 0) > 0 {
            if msg.hwnd == hwnd {
                match msg.message {
                    ACTION => {
                        app.action(msg.wParam, msg.lParam as usize);
                        continue;
                    }
                    WAKE => {
                        while let Ok(event) = rx.try_recv() {
                            app.event(event)
                        }
                        continue;
                    }
                    n if n == taskbar => {
                        Shell_NotifyIconW(NIM_ADD, &icon);
                        continue;
                    }
                    _ => {}
                }
            }
            let active = GetActiveWindow();
            let mut class = [0u16; 64];
            if !active.is_null()
                && GetClassNameW(active, class.as_mut_ptr(), 64) > 0
                && class.starts_with(&wide("TinyFlowControlCenter"))
                && IsDialogMessageW(active, &msg) != 0
            {
                continue;
            }
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
        app.cancel();
        Shell_NotifyIconW(NIM_DELETE, &icon);
        WTSUnRegisterSessionNotification(hwnd);
        UnregisterHotKey(hwnd, 1);
        DestroyWindow(hwnd);
        CloseHandle(lock);
    }
}
