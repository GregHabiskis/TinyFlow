// SPDX-License-Identifier: GPL-3.0-or-later
use std::{
    mem::{size_of, zeroed},
    ptr::null_mut,
};
use windows_sys::{
    core::w,
    Win32::{
        Foundation::*,
        System::{DataExchange::*, Memory::*, Registry::*},
        UI::{Input::KeyboardAndMouse::*, WindowsAndMessaging::*},
    },
};

pub fn wide(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(Some(0)).collect()
}

pub fn startup() -> bool {
    unsafe {
        let mut len = 0;
        RegGetValueW(
            HKEY_CURRENT_USER,
            w!("Software\\Microsoft\\Windows\\CurrentVersion\\Run"),
            w!("TinyFlow"),
            RRF_RT_REG_SZ,
            null_mut(),
            null_mut(),
            &mut len,
        ) == 0
            && len > 2
    }
}

pub fn set_startup(enable: bool) -> bool {
    let key = w!("Software\\Microsoft\\Windows\\CurrentVersion\\Run");
    unsafe {
        if !enable {
            return RegDeleteKeyValueW(HKEY_CURRENT_USER, key, w!("TinyFlow")) == 0;
        }
        let Ok(path) = std::env::current_exe() else {
            return false;
        };
        let value = wide(&format!("\"{}\" --tray", path.display()));
        RegSetKeyValueW(
            HKEY_CURRENT_USER,
            key,
            w!("TinyFlow"),
            REG_SZ,
            value.as_ptr().cast(),
            (value.len() * 2) as u32,
        ) == 0
    }
}

#[derive(PartialEq, Copy, Clone)]
pub struct Target(HWND, HWND, u32);

pub fn target() -> Option<Target> {
    unsafe {
        let window = GetForegroundWindow();
        if window.is_null() {
            return None;
        }
        let mut pid = 0;
        let thread = GetWindowThreadProcessId(window, &mut pid);
        if thread == 0 || pid == std::process::id() {
            return None;
        }
        let mut gui: GUITHREADINFO = zeroed();
        gui.cbSize = size_of::<GUITHREADINFO>() as u32;
        if GetGUIThreadInfo(thread, &mut gui) == 0 || gui.hwndFocus.is_null() {
            return None;
        }
        Some(Target(window, gui.hwndFocus, pid))
    }
}

// Do not paste through the clipboard or synthesize control characters.
pub fn type_text(to: Option<Target>, text: &str) -> bool {
    if to.is_none() {
        return false;
    }
    unsafe {
        let mut keys = Vec::with_capacity(256);
        for unit in text.encode_utf16() {
            for up in [0, KEYEVENTF_KEYUP] {
                let mut input: INPUT = zeroed();
                input.r#type = INPUT_KEYBOARD;
                input.Anonymous.ki.wScan = unit;
                input.Anonymous.ki.dwFlags = KEYEVENTF_UNICODE | up;
                keys.push(input);
            }
            if keys.len() >= 256 && !(0xd800..=0xdbff).contains(&unit) {
                if !send(to, &keys) {
                    return false;
                }
                keys.clear();
            }
        }
        keys.is_empty() || send(to, &keys)
    }
}

unsafe fn send(to: Option<Target>, keys: &[INPUT]) -> bool {
    if [VK_MENU, VK_CONTROL, VK_SHIFT, VK_LWIN, VK_RWIN]
        .iter()
        .any(|v| GetAsyncKeyState(*v as i32) < 0)
        || target() != to
    {
        return false;
    }
    SendInput(keys.len() as u32, keys.as_ptr(), size_of::<INPUT>() as i32) == keys.len() as u32
}

pub fn recover(owner: HWND, text: &str) {
    unsafe {
        if MessageBoxW(owner,w!("The destination changed or Windows blocked typing. Copy the full transcript to the clipboard instead?"),w!("TinyFlow"),MB_YESNO|MB_DEFBUTTON2|MB_ICONQUESTION)!=IDYES{return}
        let data = wide(text);
        let mem = GlobalAlloc(GMEM_MOVEABLE, data.len() * 2);
        if !mem.is_null() {
            let p = GlobalLock(mem);
            if !p.is_null() {
                std::ptr::copy_nonoverlapping(data.as_ptr(), p.cast(), data.len());
                GlobalUnlock(mem);
                if OpenClipboard(owner) != 0 {
                    let copied = EmptyClipboard() != 0 && !SetClipboardData(13, mem).is_null();
                    CloseClipboard();
                    if copied {
                        return;
                    }
                }
            }
            GlobalFree(mem);
        }
        MessageBoxW(
            owner,
            data.as_ptr(),
            w!("Clipboard unavailable — TinyFlow"),
            MB_OK,
        );
    }
}
