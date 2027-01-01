// SPDX-License-Identifier: GPL-3.0-or-later
//! TinyFlow's UI lives on the owner's Win32 message thread.
use crate::session::RecordingLimit;
use std::{
    cell::{Cell, RefCell},
    ffi::c_void,
    mem::{size_of, zeroed},
    ptr::{null, null_mut},
};
use windows_sys::{
    core::w,
    Win32::{
        Foundation::*,
        Graphics::Gdi::*,
        System::LibraryLoader::GetModuleHandleW,
        UI::{
            Controls::{DRAWITEMSTRUCT, ODS_FOCUS, WM_MOUSELEAVE},
            Input::KeyboardAndMouse::*,
            WindowsAndMessaging::*,
        },
    },
};

#[link(name = "user32")]
unsafe extern "system" {
    fn SetThreadDpiAwarenessContext(context: isize) -> isize;
    fn GetDpiForWindow(hwnd: HWND) -> u32;
    fn AdjustWindowRectExForDpi(rect: *mut RECT, style: u32, menu: BOOL, ex: u32, dpi: u32)
        -> BOOL;
}

#[link(name = "dwmapi")]
unsafe extern "system" {
    fn DwmSetWindowAttribute(hwnd: HWND, attribute: u32, value: *const c_void, size: u32) -> i32;
}

const ACTION: u32 = WM_APP + 10;
const CENTER_STYLE: u32 =
    WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX | WS_CLIPCHILDREN;
const CENTER_EX: u32 = WS_EX_APPWINDOW | WS_EX_CONTROLPARENT;
const OVERLAY_EX: u32 = WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE;
const WIDTH: i32 = 416;
const HEIGHT: i32 = 555;
const PILL_W: i32 = 238;
const PILL_H: i32 = 52;
const PANEL_W: i32 = 392;
const CAPTION_H: i32 = 74;
const RECOVERY_H: i32 = 96;

const BG: u32 = rgb(16, 17, 16);
const CARD: u32 = rgb(36, 37, 34);
const BUTTON: u32 = rgb(52, 54, 48);
const BORDER: u32 = rgb(66, 68, 62);
const WHITE: u32 = rgb(246, 246, 241);
const MUTED: u32 = rgb(188, 190, 182);
const DIM: u32 = rgb(127, 130, 119);
const LIME: u32 = rgb(218, 250, 135);
const PILL: u32 = rgb(26, 27, 25);

const LIST: usize = 0;
const SELECT: usize = 1;
const REMOVE: usize = 2;
const PICKER: usize = 3;
const ADD: usize = 4;
const AUTO: usize = 5;
const CAPTIONS: usize = 6;
const LIMIT: usize = 7;
const QUIT: usize = 8;

#[derive(Clone, Default)]
struct Model {
    languages: Vec<(String, String)>,
    selected: Vec<String>,
    current: String,
    auto: bool,
    shortcut: String,
    status: String,
    busy: bool,
    live_captions: bool,
    limit: RecordingLimit,
}

struct Center {
    owner: HWND,
    dpi: Cell<u32>,
    children: Cell<[HWND; 9]>,
    font: Cell<HFONT>,
    bg: HBRUSH,
    model: RefCell<Model>,
    rows: RefCell<Vec<usize>>,
    choices: RefCell<Vec<usize>>,
}

struct Overlay {
    owner: HWND,
    dpi: Cell<u32>,
    code: RefCell<String>,
    processing: Cell<bool>,
    can_switch: Cell<bool>,
    level: Cell<f32>,
    phase: Cell<f32>,
    hover: Cell<usize>,
    pressed: Cell<usize>,
    caption: RefCell<String>,
    recovery: Cell<Option<&'static str>>,
}

pub struct Ui {
    center: Box<Center>,
    overlay: Box<Overlay>,
    window: HWND,
    pill: HWND,
}

impl Ui {
    pub fn new(owner: HWND) -> Self {
        unsafe {
            let instance = GetModuleHandleW(null());
            register(
                w!("TinyFlowControlCenter"),
                Some(center_proc),
                instance,
                icon(instance),
            );
            register(
                w!("TinyFlowRecording"),
                Some(overlay_proc),
                instance,
                null_mut(),
            );
            Self {
                center: Box::new(Center {
                    owner,
                    dpi: Cell::new(96),
                    children: Cell::new([null_mut(); 9]),
                    font: Cell::new(null_mut()),
                    bg: CreateSolidBrush(CARD),
                    model: RefCell::new(Model::default()),
                    rows: RefCell::new(Vec::new()),
                    choices: RefCell::new(Vec::new()),
                }),
                overlay: Box::new(Overlay {
                    owner,
                    dpi: Cell::new(96),
                    code: RefCell::new(String::new()),
                    processing: Cell::new(false),
                    can_switch: Cell::new(false),
                    level: Cell::new(0.0),
                    phase: Cell::new(0.0),
                    hover: Cell::new(0),
                    pressed: Cell::new(0),
                    caption: RefCell::new(String::new()),
                    recovery: Cell::new(None),
                }),
                window: null_mut(),
                pill: null_mut(),
            }
        }
    }

    pub fn show(&mut self) {
        unsafe {
            let _dpi_scope = DpiScope::enter();
            if self.window.is_null() {
                let work = active_work_area();
                self.window = create(
                    w!("TinyFlowControlCenter"),
                    w!("TinyFlow"),
                    CENTER_STYLE,
                    CENTER_EX,
                    &work,
                    WIDTH,
                    HEIGHT,
                    (&*self.center as *const Center).cast(),
                );
                if self.window.is_null() {
                    return;
                }
                let dark = 1i32;
                let value = (&dark as *const i32).cast();
                if DwmSetWindowAttribute(self.window, 20, value, 4) < 0 {
                    DwmSetWindowAttribute(self.window, 19, value, 4);
                }
                let dpi = dpi(self.window);
                let mut bounds = rect(0, 0, px(WIDTH, dpi), px(HEIGHT, dpi));
                AdjustWindowRectExForDpi(&mut bounds, CENTER_STYLE, 0, CENTER_EX, dpi);
                position(
                    self.window,
                    bounds.right - bounds.left,
                    bounds.bottom - bounds.top,
                    &work,
                    None,
                );
                self.center.build(self.window);
                self.center.sync(self.window, true, None);
            }
            if IsIconic(self.window) != 0 {
                ShowWindow(self.window, SW_RESTORE);
            } else {
                ShowWindow(self.window, SW_SHOW);
            }
            SetForegroundWindow(self.window);
            if GetFocus().is_null() || IsChild(self.window, GetFocus()) == 0 {
                SetFocus(self.center.children.get()[AUTO]);
            }
        }
    }

    pub fn update(
        &mut self,
        languages: &[(String, String)],
        selected: &[String],
        current: &str,
        autostart: bool,
        shortcut: &str,
        status: &str,
        downloading: bool,
        live_captions: bool,
        limit: RecordingLimit,
    ) {
        let (rebuild, previous_picker) = {
            let old = self.center.model.borrow();
            (
                old.languages != languages || old.selected != selected || old.current != current,
                !self.window.is_null(),
            )
        };
        let picker = if rebuild && previous_picker {
            unsafe { self.center.picker_code() }
        } else {
            None
        };
        {
            let mut model = self.center.model.borrow_mut();
            if rebuild {
                model.languages = languages.to_vec();
                model.selected = selected.to_vec();
                current.clone_into(&mut model.current);
            }
            model.auto = autostart;
            shortcut.clone_into(&mut model.shortcut);
            status.clone_into(&mut model.status);
            model.busy = downloading;
            model.live_captions = live_captions;
            model.limit = limit;
        }
        if !self.window.is_null() {
            unsafe { self.center.sync(self.window, rebuild, picker.as_deref()) };
        }
    }

    pub fn record(&mut self, code: &str, can_switch: bool, processing: bool) {
        *self.overlay.code.borrow_mut() = code
            .chars()
            .take(2)
            .flat_map(char::to_uppercase)
            .take(2)
            .collect();
        self.overlay.processing.set(processing);
        self.overlay.can_switch.set(can_switch);
        unsafe {
            let _dpi_scope = DpiScope::enter();
            if self.pill.is_null() || IsWindowVisible(self.pill) == 0 {
                let work = active_work_area();
                if self.pill.is_null() {
                    self.pill = create(
                        w!("TinyFlowRecording"),
                        w!("TinyFlow recording"),
                        WS_POPUP,
                        OVERLAY_EX,
                        &work,
                        PILL_W,
                        PILL_H,
                        (&*self.overlay as *const Overlay).cast(),
                    );
                    if self.pill.is_null() {
                        return;
                    }
                }
                // Move onto the target monitor first; PMv2 can update the window DPI here.
                SetWindowPos(
                    self.pill,
                    HWND_TOPMOST,
                    work.left + (work.right - work.left) / 2,
                    work.bottom - (work.bottom - work.top) / 2,
                    0,
                    0,
                    SWP_NOSIZE | SWP_NOACTIVATE,
                );
                self.overlay.place(self.pill, &work);
                ShowWindow(self.pill, SW_SHOWNOACTIVATE);
                SetTimer(self.pill, 1, 50, None);
            }
            InvalidateRect(self.pill, null(), 0);
        }
    }

    /// Microphone level in percent (0–100).
    pub fn level(&mut self, level: u32) {
        self.overlay.level.set(level.min(100) as f32 / 100.0);
    }

    pub fn caption(&mut self, caption: String) {
        if self.pill.is_null() || self.overlay.recovery.get().is_some() {
            return;
        }
        let height_changed = self.overlay.caption.borrow().is_empty() != caption.is_empty();
        *self.overlay.caption.borrow_mut() = caption;
        unsafe {
            if height_changed {
                self.overlay.place(
                    self.pill,
                    &work_area(MonitorFromWindow(self.pill, MONITOR_DEFAULTTONEAREST)),
                );
            }
            InvalidateRect(self.pill, null(), 0);
        }
    }

    pub fn offer_recovery(&mut self, message: &'static str) {
        self.overlay.caption.borrow_mut().clear();
        self.overlay.recovery.set(Some(message));
        self.overlay.hover.set(0);
        self.overlay.pressed.set(0);
        if !self.pill.is_null() {
            unsafe {
                KillTimer(self.pill, 1);
                self.overlay.place(
                    self.pill,
                    &work_area(MonitorFromWindow(self.pill, MONITOR_DEFAULTTONEAREST)),
                );
                InvalidateRect(self.pill, null(), 0);
            }
        }
    }

    pub fn hide_recording(&mut self) {
        self.overlay.caption.borrow_mut().clear();
        self.overlay.recovery.set(None);
        self.overlay.level.set(0.0);
        self.overlay.phase.set(0.0);
        self.overlay.hover.set(0);
        self.overlay.pressed.set(0);
        if !self.pill.is_null() {
            unsafe {
                KillTimer(self.pill, 1);
                ShowWindow(self.pill, SW_HIDE);
            }
        }
    }
}

impl Drop for Ui {
    fn drop(&mut self) {
        unsafe {
            // Clear userdata before destroying; neither window may outlive its boxed state.
            for window in [self.pill, self.window] {
                if !window.is_null() && IsWindow(window) != 0 {
                    SetWindowLongPtrW(window, GWLP_USERDATA, 0);
                    DestroyWindow(window);
                }
            }
            DeleteObject(self.center.font.get());
            DeleteObject(self.center.bg);
        }
    }
}

impl Center {
    unsafe fn build(&self, hwnd: HWND) {
        let tab = WS_CHILD | WS_VISIBLE | WS_TABSTOP;
        let button = tab | BS_OWNERDRAW as u32;
        let definitions = [
            (
                w!("LISTBOX"),
                w!("Installed languages"),
                tab | (LBS_NOTIFY | LBS_NOINTEGRALHEIGHT) as u32 | WS_VSCROLL,
            ),
            (w!("BUTTON"), w!("Select"), button),
            (w!("BUTTON"), w!("Remove"), button),
            (
                w!("COMBOBOX"),
                w!("Available languages"),
                tab | CBS_DROPDOWNLIST as u32 | WS_VSCROLL,
            ),
            (w!("BUTTON"), w!("Add / download"), button),
            (w!("BUTTON"), w!("Start automatically"), button),
            (w!("BUTTON"), w!("Live captions"), button),
            (
                w!("COMBOBOX"),
                w!("Recording limit"),
                tab | CBS_DROPDOWNLIST as u32 | WS_VSCROLL,
            ),
            (w!("BUTTON"), w!("Quit TinyFlow"), button),
        ];
        let instance = GetModuleHandleW(null());
        self.children.set(std::array::from_fn(|id| {
            let (class, text, style) = definitions[id];
            CreateWindowExW(
                0,
                class,
                text,
                style,
                0,
                0,
                0,
                0,
                hwnd,
                (100 + id) as HMENU,
                instance,
                null(),
            )
        }));
        for (_, label) in RecordingLimit::OPTIONS {
            SendMessageW(
                self.children.get()[LIMIT],
                CB_ADDSTRING,
                0,
                wide(label).as_ptr() as isize,
            );
        }
        self.layout(hwnd, dpi(hwnd));
    }

    unsafe fn layout(&self, hwnd: HWND, dpi: u32) {
        self.dpi.set(dpi);
        let old = self.font.replace(font(dpi, 14, 400));
        for (child, (x, y, w, h)) in self.children.get().into_iter().zip([
            (36, 131, 344, 105),
            (36, 244, 74, 29),
            (118, 244, 82, 29),
            (36, 282, 207, 230),
            (251, 280, 129, 32),
            (319, 342, 61, 28),
            (319, 421, 61, 28),
            (235, 455, 145, 130),
            (288, 508, 104, 31),
        ]) {
            if !child.is_null() {
                SendMessageW(child, WM_SETFONT, self.font.get() as usize, 0);
                MoveWindow(child, px(x, dpi), px(y, dpi), px(w, dpi), px(h, dpi), 1);
            }
        }
        DeleteObject(old);
        InvalidateRect(hwnd, null(), 0);
    }

    unsafe fn picker_code(&self) -> Option<String> {
        let row = SendMessageW(self.children.get()[PICKER], CB_GETCURSEL, 0, 0) as usize;
        let index = *self.choices.borrow().get(row)?;
        Some(self.model.borrow().languages.get(index)?.0.clone())
    }

    unsafe fn sync(&self, hwnd: HWND, rebuild: bool, previous: Option<&str>) {
        let c = self.children.get();
        if rebuild {
            let model = self.model.borrow().clone();
            let rows: Vec<_> = model
                .selected
                .iter()
                .filter_map(|code| model.languages.iter().position(|(key, _)| key == code))
                .collect();
            let choices: Vec<_> = (0..model.languages.len())
                .filter(|&i| !model.selected.contains(&model.languages[i].0))
                .collect();
            SendMessageW(c[LIST], WM_SETREDRAW, 0, 0);
            SendMessageW(c[LIST], LB_RESETCONTENT, 0, 0);
            SendMessageW(c[PICKER], CB_RESETCONTENT, 0, 0);
            let mut selected_row = 0;
            for (row, &index) in rows.iter().enumerate() {
                let (code, label) = &model.languages[index];
                let entry = if *code == model.current {
                    selected_row = row;
                    wide(&format!("{label}  ·  Active"))
                } else {
                    wide(label)
                };
                SendMessageW(c[LIST], LB_ADDSTRING, 0, entry.as_ptr() as isize);
            }
            let preferred = previous.or(if rows.is_empty() { Some("en") } else { None });
            let mut picker_row = 0;
            for (row, &index) in choices.iter().enumerate() {
                let (code, label) = &model.languages[index];
                if Some(code.as_str()) == preferred {
                    picker_row = row;
                }
                SendMessageW(c[PICKER], CB_ADDSTRING, 0, wide(label).as_ptr() as isize);
            }
            *self.rows.borrow_mut() = rows;
            *self.choices.borrow_mut() = choices;
            SendMessageW(c[LIST], LB_SETCURSEL, selected_row, 0);
            SendMessageW(c[PICKER], CB_SETCURSEL, picker_row, 0);
            SendMessageW(c[LIST], WM_SETREDRAW, 1, 0);
            let empty = self.rows.borrow().is_empty();
            ShowWindow(c[LIST], if empty { SW_HIDE } else { SW_SHOW });
            InvalidateRect(c[LIST], null(), 1);
            let has_choices = !self.choices.borrow().is_empty();
            EnableWindow(c[PICKER], has_choices as BOOL);
        }
        let (auto, captions, limit) = {
            let model = self.model.borrow();
            (model.auto, model.live_captions, model.limit)
        };
        SetWindowTextW(
            c[AUTO],
            if auto {
                w!("Start automatically: On")
            } else {
                w!("Start automatically: Off")
            },
        );
        SetWindowTextW(
            c[CAPTIONS],
            if captions {
                w!("Live captions: On")
            } else {
                w!("Live captions: Off")
            },
        );
        if let Some(row) = RecordingLimit::OPTIONS
            .iter()
            .position(|&(value, _)| value == limit)
        {
            SendMessageW(c[LIMIT], CB_SETCURSEL, row, 0);
        }
        self.buttons();
        InvalidateRect(hwnd, null(), 0);
    }

    unsafe fn index(&self, picker: bool) -> Option<usize> {
        let c = self.children.get();
        let (child, get_sel, indices) = if picker {
            (c[PICKER], CB_GETCURSEL, &self.choices)
        } else {
            (c[LIST], LB_GETCURSEL, &self.rows)
        };
        let row = SendMessageW(child, get_sel, 0, 0) as usize;
        indices.borrow().get(row).copied()
    }

    unsafe fn buttons(&self) {
        let index = self.index(false);
        let can_add = self.index(true).is_some();
        let (can_select, busy) = {
            let model = self.model.borrow();
            (
                index.is_some_and(|i| model.languages[i].0 != model.current),
                model.busy,
            )
        };
        let children = self.children.get();
        for (id, enabled) in [
            (SELECT, can_select),
            (REMOVE, index.is_some()),
            (ADD, can_add && !busy),
        ] {
            EnableWindow(children[id], enabled as BOOL);
        }
    }

    unsafe fn command(&self, id: usize, notice: u32) {
        match (id, notice) {
            (LIST, LBN_SELCHANGE) | (PICKER, CBN_SELCHANGE) => self.buttons(),
            (LIST, LBN_DBLCLK) | (SELECT, BN_CLICKED) => {
                if let Some(index) = self.index(false) {
                    if self.model.borrow().languages[index].0 != self.model.borrow().current {
                        send(self.owner, 4, index);
                    }
                }
            }
            (ADD, BN_CLICKED) if !self.model.borrow().busy => {
                if let Some(index) = self.index(true) {
                    send(self.owner, 4, index);
                }
            }
            (REMOVE, BN_CLICKED) => {
                if let Some(index) = self.index(false) {
                    send(self.owner, 5, index);
                }
            }
            (AUTO, BN_CLICKED) => send(self.owner, 6, 0),
            (CAPTIONS, BN_CLICKED) => {
                send(self.owner, 9, (!self.model.borrow().live_captions) as usize)
            }
            (LIMIT, CBN_SELCHANGE) => {
                let row = SendMessageW(self.children.get()[LIMIT], CB_GETCURSEL, 0, 0);
                if row >= 0 {
                    send(self.owner, 10, row as usize);
                }
            }
            (QUIT, BN_CLICKED) => send(self.owner, 7, 0),
            _ => {}
        }
    }

    unsafe fn paint(&self, hwnd: HWND) {
        let dpi = self.dpi.get();
        let (shortcut, status, busy) = {
            let model = self.model.borrow();
            (model.shortcut.clone(), model.status.clone(), model.busy)
        };
        let empty = self.rows.borrow().is_empty();
        paint(hwnd, |dc, bounds| {
            box_fill(dc, bounds, 0, BG);
            let r = |x, y, w, h| scaled(x, y, w, h, dpi);
            let regular = self.font.get();
            let heading = font(dpi, 26, 750);
            let strong = font(dpi, 14, 650);
            let hicon = icon(GetModuleHandleW(null()));
            if !hicon.is_null() {
                DrawIconEx(
                    dc,
                    px(24, dpi),
                    px(22, dpi),
                    hicon,
                    px(40, dpi),
                    px(40, dpi),
                    0,
                    null_mut(),
                    DI_NORMAL,
                );
            }
            text(dc, "TinyFlow", r(75, 19, 310, 29), heading, WHITE, SINGLE);
            text(
                dc,
                "Offline dictation",
                r(76, 49, 310, 16),
                regular,
                MUTED,
                SINGLE,
            );
            text(
                dc,
                "Language models",
                r(24, 79, 368, 20),
                strong,
                WHITE,
                SINGLE,
            );
            box_fill(dc, r(24, 104, 368, 222), px(15, dpi), CARD);
            text(
                dc,
                "Selected languages",
                r(36, 112, 344, 16),
                regular,
                MUTED,
                SINGLE,
            );
            if empty {
                text(
                    dc,
                    "Add a language to get started.",
                    r(36, 147, 344, 24),
                    regular,
                    MUTED,
                    SINGLE,
                );
            }
            box_fill(dc, r(24, 336, 368, 69), px(15, dpi), CARD);
            text(
                dc,
                "Start automatically",
                r(36, 345, 250, 22),
                strong,
                WHITE,
                SINGLE,
            );
            text(
                dc,
                "Start or finish dictation",
                r(36, 375, 185, 20),
                regular,
                MUTED,
                SINGLE,
            );
            box_fill(dc, r(222, 374, 158, 22), px(6, dpi), BUTTON);
            text(
                dc,
                &shortcut,
                r(227, 374, 148, 22),
                strong,
                WHITE,
                SINGLE | DT_CENTER,
            );
            box_fill(dc, r(24, 415, 368, 82), px(15, dpi), CARD);
            text(
                dc,
                "Live captions",
                r(36, 424, 250, 22),
                strong,
                WHITE,
                SINGLE,
            );
            text(
                dc,
                "Recording limit",
                r(36, 455, 185, 24),
                regular,
                MUTED,
                SINGLE,
            );
            let status = if status.is_empty() {
                if busy {
                    "Downloading…"
                } else {
                    ""
                }
            } else {
                &status
            };
            text(
                dc,
                status,
                r(24, 509, 254, 37),
                regular,
                MUTED,
                DT_WORDBREAK | DT_END_ELLIPSIS,
            );
            DeleteObject(heading);
            DeleteObject(strong);
        });
    }

    unsafe fn draw_button(&self, item: &DRAWITEMSTRUCT) {
        let dpi = self.dpi.get();
        let id = (item.CtlID as usize).wrapping_sub(100);
        let disabled = IsWindowEnabled(item.hwndItem) == 0;
        let pressed = item.itemState & 1 != 0;
        let on = match id {
            AUTO => self.model.borrow().auto,
            CAPTIONS => self.model.borrow().live_captions,
            _ => false,
        };
        let accent = (id == ADD || on) && !disabled;
        let parent_color = if id == QUIT { BG } else { CARD };
        box_fill(item.hDC, item.rcItem, 0, parent_color);
        let surface = if pressed && accent {
            rgb(189, 221, 108)
        } else if pressed {
            BORDER
        } else if accent {
            LIME
        } else if disabled || id == QUIT {
            parent_color
        } else {
            BUTTON
        };
        box_fill(item.hDC, item.rcItem, px(8, dpi), surface);
        let label = match id {
            SELECT => "Select",
            REMOVE => "Remove",
            ADD => "Add / download",
            AUTO | CAPTIONS if on => "On",
            AUTO | CAPTIONS => "Off",
            QUIT => "Quit TinyFlow",
            _ => "",
        };
        text(
            item.hDC,
            label,
            item.rcItem,
            self.font.get(),
            if accent {
                PILL
            } else if disabled {
                DIM
            } else {
                WHITE
            },
            SINGLE | DT_CENTER,
        );
        if item.itemState & ODS_FOCUS != 0 {
            let mut focus = item.rcItem;
            InflateRect(&mut focus, -px(3, dpi), -px(3, dpi));
            DrawFocusRect(item.hDC, &focus);
        }
    }
}

impl Overlay {
    fn caption_visible(&self) -> bool {
        !self.caption.borrow().is_empty() && self.recovery.get().is_none()
    }

    unsafe fn place(&self, hwnd: HWND, work: &RECT) {
        let dpi = dpi(hwnd);
        self.dpi.set(dpi);
        let (width, height) = if self.recovery.get().is_some() {
            (PANEL_W, RECOVERY_H)
        } else if self.caption_visible() {
            (PANEL_W, CAPTION_H + PILL_H)
        } else {
            (PILL_W, PILL_H)
        };
        position(
            hwnd,
            px(width, dpi),
            px(height, dpi),
            work,
            Some(px(28, dpi)),
        );
        pill_region(hwnd, dpi);
    }

    fn action(&self, action: usize) -> usize {
        match action {
            2 => 2,
            3 if self.can_switch.get() && !self.processing.get() => 3,
            1 if !self.processing.get() => 1,
            _ => 0,
        }
    }

    fn hit(&self, lparam: LPARAM) -> usize {
        let mut x = lparam as i16 as i32;
        let mut y = (lparam >> 16) as i16 as i32;
        let dpi = self.dpi.get();
        if self.recovery.get().is_some() {
            if (px(49, dpi)..px(84, dpi)).contains(&y) {
                if (px(12, dpi)..px(192, dpi)).contains(&x) {
                    return 2;
                }
                if (px(200, dpi)..px(380, dpi)).contains(&x) {
                    return 11;
                }
            }
            return 0;
        }
        if self.caption_visible() {
            x -= px((PANEL_W - PILL_W) / 2, dpi);
            y -= px(CAPTION_H, dpi);
        }
        if y < px(6, dpi) || y >= px(46, dpi) {
            return 0;
        }
        for (left, right, action) in [(6, 46, 2), (144, 186, 3), (190, 230, 1)] {
            if x >= px(left, dpi) && x < px(right, dpi) {
                return self.action(action);
            }
        }
        0
    }

    unsafe fn paint(&self, hwnd: HWND) {
        let dpi = self.dpi.get();
        let code = self.code.borrow().clone();
        let caption = self.caption.borrow();
        let recovery = self.recovery.get();
        let processing = self.processing.get();
        let active = |id| self.hover.get() == id;
        let panel_rect = |x, y, w, h| scaled(x, y, w, h, dpi);
        let (left, top) = if caption.is_empty() {
            (0, 0)
        } else {
            ((PANEL_W - PILL_W) / 2, CAPTION_H)
        };
        let r = |x, y, w, h| panel_rect(x + left, y + top, w, h);
        paint(hwnd, |dc, bounds| {
            box_fill(dc, bounds, 0, BORDER);
            if let Some(message) = recovery {
                box_fill(
                    dc,
                    panel_rect(1, 1, PANEL_W - 2, RECOVERY_H - 2),
                    px(16, dpi),
                    PILL,
                );
                let face = font(dpi, 15, 650);
                text(
                    dc,
                    message,
                    panel_rect(12, 8, 368, 36),
                    face,
                    WHITE,
                    SINGLE | DT_CENTER,
                );
                for (x, id, label) in [(12, 2, "Discard"), (200, 11, "Keep transcript")] {
                    let button = panel_rect(x, 49, 180, 35);
                    let color = if id == 11 {
                        if active(id) {
                            rgb(231, 255, 174)
                        } else {
                            LIME
                        }
                    } else if active(id) {
                        BORDER
                    } else {
                        BUTTON
                    };
                    box_fill(dc, button, px(8, dpi), color);
                    text(
                        dc,
                        label,
                        button,
                        face,
                        if id == 11 { PILL } else { WHITE },
                        SINGLE | DT_CENTER,
                    );
                }
                DeleteObject(face);
                return;
            }
            if caption.is_empty() {
                box_fill(dc, r(1, 1, 236, 50), px(50, dpi), PILL);
            } else {
                box_fill(
                    dc,
                    panel_rect(1, 1, PANEL_W - 2, CAPTION_H + PILL_H - 2),
                    px(16, dpi),
                    PILL,
                );
                let face = font(dpi, 16, 550);
                text(
                    dc,
                    &caption,
                    panel_rect(14, 9, PANEL_W - 28, CAPTION_H - 11),
                    face,
                    WHITE,
                    DT_WORDBREAK | DT_END_ELLIPSIS | DT_NOPREFIX,
                );
                DeleteObject(face);
            }
            if active(2) {
                box_fill(dc, r(6, 6, 40, 40), px(40, dpi), BUTTON);
            }
            if active(3) && self.action(3) != 0 {
                box_fill(dc, r(144, 6, 42, 40), px(40, dpi), BUTTON);
            }
            let confirm = if processing {
                BUTTON
            } else if active(1) {
                rgb(231, 255, 174)
            } else {
                LIME
            };
            box_fill(dc, r(190, 6, 40, 40), px(40, dpi), confirm);
            let face = font(dpi, 14, 700);
            text(
                dc,
                &code,
                r(144, 6, 42, 40),
                face,
                if self.action(3) != 0 { WHITE } else { DIM },
                SINGLE | DT_CENTER,
            );
            DeleteObject(face);
            let point = |x, y| (x + left, y + top);
            stroke(dc, &[point(21, 21), point(31, 31)], dpi, MUTED);
            stroke(dc, &[point(31, 21), point(21, 31)], dpi, MUTED);
            stroke(
                dc,
                &[point(202, 26), point(208, 31), point(218, 21)],
                dpi,
                if processing { DIM } else { PILL },
            );
            for i in 0..10 {
                let movement = (self.phase.get() + i as f32 * 0.75).sin().abs();
                let amount = if processing {
                    0.18 + 0.32 * movement
                } else {
                    0.08 + self.level.get() * (0.25 + 0.75 * movement)
                };
                let half = (2.0 + amount.min(1.0) * 13.0).round() as i32;
                box_fill(
                    dc,
                    r(54 + i * 9, 26 - half, 3, half * 2),
                    px(3, dpi),
                    if processing { LIME } else { WHITE },
                );
            }
        });
    }
}

unsafe extern "system" fn center_proc(hwnd: HWND, msg: u32, w: WPARAM, l: LPARAM) -> LRESULT {
    if let Some(state) = state::<Center>(hwnd, msg, l) {
        match msg {
            WM_CLOSE => {
                ShowWindow(hwnd, SW_HIDE);
                return 0;
            }
            WM_ERASEBKGND => return 1,
            WM_PAINT => {
                state.paint(hwnd);
                return 0;
            }
            WM_COMMAND if l != 0 => {
                state.command((w & 0xffff).wrapping_sub(100), (w >> 16) as u32);
                return 0;
            }
            WM_DRAWITEM if l != 0 => {
                state.draw_button(&*(l as *const _));
                return 1;
            }
            WM_CTLCOLORLISTBOX | WM_CTLCOLORSTATIC => {
                SetTextColor(w as HDC, WHITE);
                SetBkColor(w as HDC, CARD);
                return state.bg as LRESULT;
            }
            WM_DPICHANGED => {
                suggested(hwnd, l);
                state.layout(hwnd, (w & 0xffff) as u32);
                return 0;
            }
            _ => {}
        }
    }
    DefWindowProcW(hwnd, msg, w, l)
}

unsafe extern "system" fn overlay_proc(hwnd: HWND, msg: u32, w: WPARAM, l: LPARAM) -> LRESULT {
    if let Some(state) = state::<Overlay>(hwnd, msg, l) {
        match msg {
            WM_MOUSEACTIVATE => return MA_NOACTIVATE as LRESULT,
            WM_ERASEBKGND => return 1,
            WM_PAINT => {
                state.paint(hwnd);
                return 0;
            }
            WM_TIMER if w == 1 => {
                state
                    .phase
                    .set((state.phase.get() + 0.22) % std::f32::consts::TAU);
                InvalidateRect(hwnd, null(), 0);
                return 0;
            }
            WM_MOUSEMOVE => {
                let hit = state.hit(l);
                if state.hover.replace(hit) != hit {
                    InvalidateRect(hwnd, null(), 0);
                }
                let mut track = TRACKMOUSEEVENT {
                    cbSize: size_of::<TRACKMOUSEEVENT>() as u32,
                    dwFlags: TME_LEAVE,
                    hwndTrack: hwnd,
                    dwHoverTime: 0,
                };
                TrackMouseEvent(&mut track);
                SetCursor(LoadCursorW(
                    null_mut(),
                    if hit != 0 { IDC_HAND } else { IDC_ARROW },
                ));
                return 0;
            }
            WM_MOUSELEAVE => {
                state.hover.set(0);
                state.pressed.set(0);
                InvalidateRect(hwnd, null(), 0);
                return 0;
            }
            WM_LBUTTONDOWN => {
                state.pressed.set(state.hit(l));
                return 0;
            }
            WM_LBUTTONUP => {
                let hit = state.hit(l);
                if state.pressed.replace(0) == hit && hit != 0 {
                    send(state.owner, hit, 0);
                }
                return 0;
            }
            WM_DPICHANGED => {
                state.dpi.set((w & 0xffff) as u32);
                suggested(hwnd, l);
                pill_region(hwnd, state.dpi.get());
                return 0;
            }
            WM_CLOSE => return 0,
            _ => {}
        }
    }
    DefWindowProcW(hwnd, msg, w, l)
}

unsafe fn state<'a, T>(hwnd: HWND, msg: u32, l: LPARAM) -> Option<&'a T> {
    if msg == WM_NCCREATE {
        SetWindowLongPtrW(
            hwnd,
            GWLP_USERDATA,
            (*(l as *const CREATESTRUCTW)).lpCreateParams as isize,
        );
    } else if msg == WM_NCDESTROY {
        SetWindowLongPtrW(hwnd, GWLP_USERDATA, 0);
        return None;
    }
    (GetWindowLongPtrW(hwnd, GWLP_USERDATA) as *const T).as_ref()
}

unsafe fn register(name: *const u16, proc: WNDPROC, instance: HINSTANCE, icon: HICON) {
    let class = WNDCLASSW {
        lpfnWndProc: proc,
        hInstance: instance,
        hIcon: icon,
        hCursor: LoadCursorW(null_mut(), IDC_ARROW),
        lpszClassName: name,
        ..zeroed()
    };
    RegisterClassW(&class);
}

unsafe fn icon(instance: HINSTANCE) -> HICON {
    LoadIconW(instance, 1usize as *const u16)
}

unsafe fn create(
    class: *const u16,
    title: *const u16,
    style: u32,
    ex: u32,
    work: &RECT,
    width: i32,
    height: i32,
    data: *const c_void,
) -> HWND {
    CreateWindowExW(
        ex,
        class,
        title,
        style,
        work.left + (work.right - work.left) / 2,
        work.top + (work.bottom - work.top) / 2,
        width,
        height,
        null_mut(),
        null_mut(),
        GetModuleHandleW(null()),
        data,
    )
}

// Keep PMv2 local to our operations; the owner retains its original DPI awareness.
struct DpiScope(isize);
impl DpiScope {
    unsafe fn enter() -> Self {
        Self(SetThreadDpiAwarenessContext(-4))
    }
}
impl Drop for DpiScope {
    fn drop(&mut self) {
        if self.0 != 0 {
            unsafe { SetThreadDpiAwarenessContext(self.0) };
        }
    }
}

unsafe fn active_work_area() -> RECT {
    let foreground = GetForegroundWindow();
    let mut cursor = POINT { x: 0, y: 0 };
    let monitor = if foreground.is_null() {
        GetCursorPos(&mut cursor);
        MonitorFromPoint(cursor, MONITOR_DEFAULTTONEAREST)
    } else {
        MonitorFromWindow(foreground, MONITOR_DEFAULTTONEAREST)
    };
    work_area(monitor)
}

unsafe fn work_area(monitor: HMONITOR) -> RECT {
    let mut info: MONITORINFO = zeroed();
    info.cbSize = size_of::<MONITORINFO>() as u32;
    if GetMonitorInfoW(monitor, &mut info) != 0 {
        info.rcWork
    } else {
        rect(
            0,
            0,
            GetSystemMetrics(SM_CXSCREEN),
            GetSystemMetrics(SM_CYSCREEN),
        )
    }
}

unsafe fn position(hwnd: HWND, width: i32, height: i32, work: &RECT, bottom: Option<i32>) {
    let x = work.left + ((work.right - work.left - width) / 2).max(0);
    let y = if let Some(margin) = bottom {
        (work.bottom - height - margin).max(work.top)
    } else {
        work.top + ((work.bottom - work.top - height) / 2).max(0)
    };
    SetWindowPos(
        hwnd,
        if bottom.is_some() {
            HWND_TOPMOST
        } else {
            HWND_TOP
        },
        x,
        y,
        width,
        height,
        SWP_NOACTIVATE,
    );
}

unsafe fn suggested(hwnd: HWND, l: LPARAM) {
    let r = &*(l as *const RECT);
    SetWindowPos(
        hwnd,
        null_mut(),
        r.left,
        r.top,
        r.right - r.left,
        r.bottom - r.top,
        SWP_NOACTIVATE | SWP_NOZORDER,
    );
}

unsafe fn pill_region(hwnd: HWND, dpi: u32) {
    let mut r = rect(0, 0, 0, 0);
    GetClientRect(hwnd, &mut r);
    if r.right > 0 && r.bottom > 0 {
        let radius = if r.bottom > px(PILL_H, dpi) {
            px(18, dpi)
        } else {
            r.bottom
        };
        let region = CreateRoundRectRgn(0, 0, r.right + 1, r.bottom + 1, radius, radius);
        if !region.is_null() && SetWindowRgn(hwnd, region, 1) == 0 {
            DeleteObject(region);
        }
    }
}

unsafe fn send(owner: HWND, action: usize, index: usize) {
    PostMessageW(owner, ACTION, action, index as isize);
}

unsafe fn dpi(hwnd: HWND) -> u32 {
    GetDpiForWindow(hwnd).max(96)
}
fn px(value: i32, dpi: u32) -> i32 {
    (value * dpi as i32 + 48) / 96
}
fn wide(value: &str) -> Vec<u16> {
    value.encode_utf16().chain([0]).collect()
}
const fn rgb(r: u32, g: u32, b: u32) -> u32 {
    r | (g << 8) | (b << 16)
}
fn rect(x: i32, y: i32, w: i32, h: i32) -> RECT {
    RECT {
        left: x,
        top: y,
        right: x + w,
        bottom: y + h,
    }
}
fn scaled(x: i32, y: i32, w: i32, h: i32, dpi: u32) -> RECT {
    rect(px(x, dpi), px(y, dpi), px(w, dpi), px(h, dpi))
}

unsafe fn font(dpi: u32, height: i32, weight: i32) -> HFONT {
    CreateFontW(
        -px(height, dpi),
        0,
        0,
        0,
        weight,
        0,
        0,
        0,
        DEFAULT_CHARSET as u32,
        0,
        0,
        CLEARTYPE_QUALITY as u32,
        0,
        w!("Segoe UI"),
    )
}

const SINGLE: u32 = DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS;

unsafe fn text(dc: HDC, value: &str, mut r: RECT, font: HFONT, color: u32, flags: u32) {
    let old = if font.is_null() {
        null_mut()
    } else {
        SelectObject(dc, font)
    };
    SetBkMode(dc, TRANSPARENT as i32);
    SetTextColor(dc, color);
    DrawTextW(dc, wide(value).as_ptr(), -1, &mut r, flags | DT_NOPREFIX);
    if !old.is_null() {
        SelectObject(dc, old);
    }
}

unsafe fn box_fill(dc: HDC, r: RECT, radius: i32, color: u32) {
    let brush = CreateSolidBrush(color);
    if radius == 0 {
        FillRect(dc, &r, brush);
    } else {
        let old_brush = SelectObject(dc, brush);
        let old_pen = SelectObject(dc, GetStockObject(NULL_PEN));
        RoundRect(dc, r.left, r.top, r.right, r.bottom, radius, radius);
        SelectObject(dc, old_pen);
        SelectObject(dc, old_brush);
    }
    DeleteObject(brush);
}

unsafe fn stroke(dc: HDC, points: &[(i32, i32)], dpi: u32, color: u32) {
    let points: Vec<_> = points
        .iter()
        .map(|&(x, y)| POINT {
            x: px(x, dpi),
            y: px(y, dpi),
        })
        .collect();
    let pen = CreatePen(PS_SOLID, px(2, dpi), color);
    let old = SelectObject(dc, pen);
    Polyline(dc, points.as_ptr(), points.len() as i32);
    SelectObject(dc, old);
    DeleteObject(pen);
}

unsafe fn paint(hwnd: HWND, draw: impl FnOnce(HDC, RECT)) {
    let mut ps: PAINTSTRUCT = zeroed();
    let dc = BeginPaint(hwnd, &mut ps);
    let mut bounds = rect(0, 0, 0, 0);
    GetClientRect(hwnd, &mut bounds);
    if !dc.is_null() && bounds.right > 0 && bounds.bottom > 0 {
        let buffer = CreateCompatibleDC(dc);
        let bitmap = if buffer.is_null() {
            null_mut()
        } else {
            CreateCompatibleBitmap(dc, bounds.right, bounds.bottom)
        };
        if bitmap.is_null() {
            draw(dc, bounds);
        } else {
            let old = SelectObject(buffer, bitmap);
            draw(buffer, bounds);
            BitBlt(dc, 0, 0, bounds.right, bounds.bottom, buffer, 0, 0, SRCCOPY);
            SelectObject(buffer, old);
            DeleteObject(bitmap);
        }
        if !buffer.is_null() {
            DeleteDC(buffer);
        }
    }
    EndPaint(hwnd, &ps);
}
