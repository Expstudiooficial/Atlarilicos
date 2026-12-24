//! The small button beside the phone, and the phone filling the screen. The phone's window belongs to Google's emulator,
//! so it is found by its title and only moved, never changed inside.
use crate::host::Host;
use std::{ptr::{null, null_mut}, sync::{Arc, Mutex, OnceLock, atomic::{AtomicBool, AtomicU16, Ordering::Relaxed}}};
use windows_sys::{core::{w, BOOL}, Win32::{Foundation::*, Graphics::Gdi::*, System::LibraryLoader::GetModuleHandleW, UI::{HiDpi::GetDpiForSystem, Input::KeyboardAndMouse::*, WindowsAndMessaging::*}}};

static HOST: OnceLock<Arc<Host>> = OnceLock::new();
/// Style and place of the phone's window before it filled the screen.
static BEFORE: Mutex<Option<(isize, [i32; 4])>> = Mutex::new(None);
static HOVER: AtomicBool = AtomicBool::new(false); static KEY: AtomicBool = AtomicBool::new(false); static ABOVE: AtomicBool = AtomicBool::new(false); static PORT: AtomicU16 = AtomicU16::new(0);
const WIDE: f32 = 176.0; const HIGH: f32 = 36.0;

fn wide(s: &str) -> Vec<u16> { s.encode_utf16().chain([0]).collect() }
unsafe extern "system" fn each(h: HWND, to: LPARAM) -> BOOL { unsafe {
    let mut b = [0u16; 200]; let n = GetWindowTextW(h, b.as_mut_ptr(), 200).max(0) as usize; let t = String::from_utf16_lossy(&b[..n]);
    if IsWindowVisible(h) != 0 && t.contains("Emulator") && t.trim_end().ends_with(&format!(":{}", PORT.load(Relaxed))) { *(to as *mut HWND) = h; 0 } else { 1 }
} }
fn phone(port: u16) -> Option<HWND> { PORT.store(port, Relaxed); let mut h: HWND = null_mut(); // SAFETY: `each` writes one window into `h`, which outlives the call.
    unsafe { EnumWindows(Some(each), &mut h as *mut HWND as LPARAM); } if h.is_null() { None } else { Some(h) } }
/// Google's strip of buttons beside the phone. It would lie on top of a full screen.
unsafe fn strip(h: HWND, show: bool) { unsafe {
    let mut mine = 0; GetWindowThreadProcessId(h, &mut mine); let mut t = null_mut();
    loop { t = FindWindowExW(null_mut(), t, null(), w!("Emulator")); if t.is_null() { break; } let mut its = 0; GetWindowThreadProcessId(t, &mut its); if its == mine { ShowWindow(t, if show { SW_SHOWNA } else { SW_HIDE }); } }
} }
/// Above the Windows taskbar while the phone is in front, and out of the way when another program is.
unsafe fn above(h: HWND, yes: bool) { unsafe {
    if ABOVE.swap(yes, Relaxed) == yes { return; } let back = FindWindowW(w!("AtlarilicBack"), null()); let to = if yes { HWND_TOPMOST } else { HWND_NOTOPMOST }; let f = SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE;
    SetWindowPos(back, to, 0, 0, 0, 0, f); SetWindowPos(h, to, 0, 0, 0, 0, f); if !yes { let front = GetForegroundWindow(); SetWindowPos(front, HWND_TOP, 0, 0, 0, 0, f); }
} }
unsafe fn screen(h: HWND) -> RECT { unsafe { let mut m: MONITORINFO = std::mem::zeroed(); m.cbSize = size_of::<MONITORINFO>() as u32; GetMonitorInfoW(MonitorFromWindow(h, MONITOR_DEFAULTTONEAREST), &mut m); m.rcMonitor } }

pub fn shape(port: u16) -> f32 { let Some(h) = phone(port) else { return 0.0 }; // SAFETY: only asks about a window that was just found.
    let m = unsafe { screen(h) }; (m.right - m.left) as f32 / (m.bottom - m.top).max(1) as f32 }
/// Where the phone's picture has to lie so that the part with this shape in its middle covers the monitor: place and size.
fn spread(m: [i32; 4], picture: f32, shape: f32) -> [i32; 4] { let (mw, mh) = (m[2] - m[0], m[3] - m[1]); 
    // The emulator rounds its size down, which would leave a thin line. Two more points on every side cover it.
    let (w, h) = if shape < picture { (((mh + 4) as f32 * picture).round() as i32, mh + 4) } else { (mw + 4, ((mw + 4) as f32 / picture).round() as i32) }; [m[0] + (mw - w) / 2, m[1] + (mh - h) / 2, w, h] }
/// A monitor is less wide than a phone on its side, which left black bars. Says whether the phone's window went along with it.
pub fn cover(port: u16, part: f32) -> bool {
    let Some(h) = phone(port) else { return false }; if BEFORE.lock().unwrap().is_none() { return false; }
    // SAFETY: plain window calls on a window that was just found. The region belongs to Windows after SetWindowRgn.
    unsafe {
        let m = screen(h); let (mut c, mut was): (RECT, RECT) = (std::mem::zeroed(), std::mem::zeroed()); GetClientRect(h, &mut c); GetWindowRect(h, &mut was); if c.bottom <= 0 || c.right <= c.bottom { return false; }
        let [x, y, w, hh] = spread([m.left, m.top, m.right, m.bottom], c.right as f32 / c.bottom as f32, part); let f = SWP_FRAMECHANGED | SWP_NOACTIVATE | SWP_NOZORDER;
        // Only the part on this monitor shows, so nothing reaches into a second one.
        SetWindowRgn(h, CreateRectRgn(m.left - x, m.top - y, m.right - x, m.bottom - y), 1); SetWindowPos(h, null_mut(), x, y, w, hh, f); std::thread::sleep(std::time::Duration::from_millis(700));
        let mut n: RECT = std::mem::zeroed(); GetWindowRect(h, &mut n); let good = (n.right - n.left - w).abs() <= 4 && (n.bottom - n.top - hh).abs() <= 4 && (n.left - x).abs() <= 4 && (n.top - y).abs() <= 4;
        if !good { SetWindowRgn(h, null_mut(), 1); SetWindowPos(h, null_mut(), was.left, was.top, was.right - was.left, was.bottom - was.top, f); } good
    }
}
pub fn fill(port: u16, on: bool) {
    // The lock is never held during a window call: those may wait for the thread that runs `follow`, which wants the lock too.
    let Some(h) = phone(port) else { return }; let old = *BEFORE.lock().unwrap();
    // SAFETY: plain window calls on a window that was just found. If it closed meanwhile, they do nothing.
    unsafe {
        let back = FindWindowW(w!("AtlarilicBack"), null());
        if on && old.is_none() {
            let mut r: RECT = std::mem::zeroed(); GetWindowRect(h, &mut r); let style = GetWindowLongPtrW(h, GWL_STYLE); *BEFORE.lock().unwrap() = Some((style, [r.left, r.top, r.right - r.left, r.bottom - r.top]));
            let m = screen(h); let (mw, mh) = (m.right - m.left, m.bottom - m.top);
            // The picture of the phone on its side, as large as it fits.
            let mut c: RECT = std::mem::zeroed(); GetClientRect(h, &mut c); let shape = if c.right > c.bottom && c.bottom > 0 { c.right as f32 / c.bottom as f32 } else { 2340.0 / 1080.0 };
            let (w, hh) = if mw as f32 / shape <= mh as f32 { (mw, (mw as f32 / shape) as i32) } else { ((mh as f32 * shape) as i32, mh) };
            SetWindowLongPtrW(h, GWL_STYLE, style & !((WS_CAPTION | WS_THICKFRAME | WS_SYSMENU | WS_MINIMIZEBOX | WS_MAXIMIZEBOX) as isize));
            SetWindowPos(h, HWND_TOP, m.left + (mw - w) / 2, m.top + (mh - hh) / 2, w, hh, SWP_FRAMECHANGED | SWP_NOACTIVATE);
            SetWindowPos(back, h, m.left, m.top, mw, mh, SWP_NOACTIVATE | SWP_SHOWWINDOW); strip(h, false); above(h, true);
        } else if !on {
            let Some((style, [x, y, w, hh])) = old else { return }; *BEFORE.lock().unwrap() = None;
            above(h, false); ShowWindow(back, SW_HIDE); strip(h, true); SetWindowRgn(h, null_mut(), 1); SetWindowLongPtrW(h, GWL_STYLE, style); SetWindowPos(h, HWND_TOP, x, y, w, hh, SWP_FRAMECHANGED | SWP_NOACTIVATE);
        }
    }
}
fn press() { if let Some(h) = HOST.get().cloned() { std::thread::spawn(move || h.desk.set(!h.desk.on())); } }

/// Follows the phone: outside its left edge, or in the corner of a full screen. Gone while another program is in front.
unsafe fn follow(me: HWND) { unsafe {
    let Some(host) = HOST.get() else { return }; let front = GetForegroundWindow(); let h = phone(host.desk.console); let (mut a, mut b) = (0, 1);
    if let Some(h) = h { GetWindowThreadProcessId(front, &mut a); GetWindowThreadProcessId(h, &mut b); }
    let seen = h.is_some() && a == b && IsIconic(h.unwrap()) == 0;
    // F11 belongs to the phone only while it is in front.
    if seen != KEY.load(Relaxed) { KEY.store(seen, Relaxed); if seen { RegisterHotKey(me, 1, 0, VK_F11 as u32); } else { UnregisterHotKey(me, 1); } }
    // The emulator suggests 16 GB of memory in a box of its own. That is only a suggestion, and this program has already chosen what fits.
    let t = FindWindowW(null(), w!("Compatibility Warnings")); if !t.is_null() && h.is_some() { let mut its = 0; GetWindowThreadProcessId(t, &mut its); if its == b { PostMessageW(t, WM_CLOSE, 0, 0); } }
    let full = BEFORE.lock().unwrap().is_some(); if let Some(h) = h { if full { above(h, seen); if seen { strip(h, false); } } }
    if !seen { ShowWindow(me, SW_HIDE); return; } let h = h.unwrap();
    let k = GetDpiForSystem() as f32 / 96.0; let (w, hh, gap) = ((WIDE * k) as i32, (HIGH * k) as i32, (10.0 * k) as i32); let m = screen(h); let mut r: RECT = std::mem::zeroed(); GetWindowRect(h, &mut r);
    let (x, y) = if full { (m.right - w - gap, m.top + gap) } else if r.left - w - gap >= m.left { (r.left - w - gap, r.top.max(m.top) + gap) } else { (r.left.max(m.left) + gap, (r.top - hh - gap / 2).max(m.top)) };
    let mut p: POINT = std::mem::zeroed(); GetCursorPos(&mut p); let hover = p.x >= x && p.x < x + w && p.y >= y && p.y < y + hh; HOVER.store(hover, Relaxed);
    SetLayeredWindowAttributes(me, 0, if full && !hover { 90 } else { 245 }, LWA_ALPHA); SetWindowPos(me, HWND_TOPMOST, x, y, w, hh, SWP_NOACTIVATE | SWP_SHOWWINDOW); InvalidateRect(me, null(), 0);
} }
unsafe extern "system" fn handle(h: HWND, m: u32, wp: WPARAM, lp: LPARAM) -> LRESULT { unsafe {
    match m {
        WM_TIMER => { follow(h); 0 }
        WM_LBUTTONUP | WM_HOTKEY => { press(); 0 }
        WM_MOUSEACTIVATE => MA_NOACTIVATE as LRESULT,
        WM_PAINT => {
            let mut ps: PAINTSTRUCT = std::mem::zeroed(); let dc = BeginPaint(h, &mut ps); let mut r: RECT = std::mem::zeroed(); GetClientRect(h, &mut r); let on = HOST.get().is_some_and(|x| x.desk.on());
            let c = if HOVER.load(Relaxed) { 0x008b810d } else { 0x00786f0b }; let b = CreateSolidBrush(c); FillRect(dc, &r, b); DeleteObject(b as _);
            let k = GetDpiForSystem() as f32 / 96.0; let f = CreateFontW(-(14.0 * k) as i32, 0, 0, 0, FW_SEMIBOLD as i32, 0, 0, 0, DEFAULT_CHARSET as _, OUT_DEFAULT_PRECIS as _, CLIP_DEFAULT_PRECIS as _, CLEARTYPE_QUALITY as _, 0, w!("Segoe UI")); let old = SelectObject(dc, f as _);
            let mut t = wide(if on { "Back to phone   F11" } else { "Computer mode   F11" }); SetTextColor(dc, 0x00ffffff); SetBkMode(dc, TRANSPARENT as _); DrawTextW(dc, t.as_mut_ptr(), -1, &mut r, DT_CENTER | DT_VCENTER | DT_SINGLELINE); SelectObject(dc, old); DeleteObject(f as _); EndPaint(h, &ps); 0
        }
        _ => DefWindowProcW(h, m, wp, lp),
    }
} }
/// Called on the thread of the program's window, once the phone runs.
pub fn show(host: Arc<Host>) {
    if HOST.set(host).is_err() { return; }
    // SAFETY: standard window setup; every pointer passed is valid for the call.
    unsafe {
        let me = GetModuleHandleW(null()); let k = GetDpiForSystem() as f32 / 96.0; let (w, h) = ((WIDE * k) as i32, (HIGH * k) as i32);
        RegisterClassW(&WNDCLASSW { lpfnWndProc: Some(DefWindowProcW), hInstance: me, lpszClassName: w!("AtlarilicBack"), hbrBackground: GetStockObject(BLACK_BRUSH) as _, hCursor: LoadCursorW(null_mut(), IDC_ARROW), ..std::mem::zeroed() });
        CreateWindowExW(WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE, w!("AtlarilicBack"), null(), WS_POPUP, 0, 0, 1, 1, null_mut(), null_mut(), me, null());
        RegisterClassW(&WNDCLASSW { lpfnWndProc: Some(handle), hInstance: me, lpszClassName: w!("AtlarilicButton"), hCursor: LoadCursorW(null_mut(), IDC_HAND), ..std::mem::zeroed() });
        let b = CreateWindowExW(WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_LAYERED | WS_EX_NOACTIVATE, w!("AtlarilicButton"), w!("Computer mode"), WS_POPUP, 0, 0, w, h, null_mut(), null_mut(), me, null());
        SetWindowRgn(b, CreateRoundRectRgn(0, 0, w + 1, h + 1, h, h), 1); SetTimer(b, 1, 120, None);
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn covers() {
        let p = 2340.0 / 1080.0; assert_eq!(spread([0, 0, 1920, 1080], p, 16.0 / 9.0), [-214, -2, 2349, 1084]); assert_eq!(spread([1920, 0, 3840, 1200], p, 1.6), [1920 - 344, -2, 2609, 1204]);
        let [x, y, w, h] = spread([0, 0, 3440, 1440], p, 3440.0 / 1440.0); assert!(x == -2 && w == 3444 && h > 1440 && y < 0);
    }
}
