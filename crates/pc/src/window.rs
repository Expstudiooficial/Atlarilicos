//! The program's one window. Shapes are drawn here with smooth edges; Windows draws the text.
use crate::{engine::{Home, Ui, VERSION}, host};
use std::{cell::RefCell, ptr::{null, null_mut}, sync::{Arc, Mutex}, time::{Duration, Instant}};
use windows_sys::{core::w, Win32::{Foundation::*, Graphics::Gdi::*, System::LibraryLoader::GetModuleHandleW, UI::{HiDpi::*, Input::KeyboardAndMouse::*, Shell::ShellExecuteW, WindowsAndMessaging::*}}};

const W: f32 = 460.0; const H: f32 = 560.0;
const INK: u32 = 0x182634; const SOFT: u32 = 0x5a6878; const SEA: u32 = 0x0b6f78;

#[derive(Clone, Copy, PartialEq)]
enum Go { Install, Licence, Stop, TurnOn, Anyway, Start, Quit }
#[derive(Clone)]
enum Page { Welcome, Work, Slow(String), Starting, Restart, Failed(String) }
impl Page { fn buttons(&self) -> Vec<(&'static str, Go)> { match self {
    Page::Welcome => vec![("Accept and install", Go::Install), ("Read Google's licence", Go::Licence)], Page::Work => vec![("", Go::Stop), ("Stop", Go::Stop)],
    Page::Slow(_) => vec![("Turn it on", Go::TurnOn), ("Start anyway, slowly", Go::Anyway)], Page::Starting => vec![], Page::Restart => vec![("Close", Go::Quit)], Page::Failed(_) => vec![("Try again", Go::Start), ("Close", Go::Quit)] } } }

struct App { page: Arc<Mutex<Page>>, ui: Ui, hover: Option<usize>, focus: usize, born: Instant, scale: f32, fonts: [HFONT; 4] }
thread_local! { static APP: RefCell<Option<App>> = const { RefCell::new(None) }; }

fn wide(s: &str) -> Vec<u16> { s.encode_utf16().chain([0]).collect() }
fn mix(a: u32, b: u32, t: f32) -> u32 { let t = t.clamp(0.0, 1.0); [16, 8, 0].iter().fold(0, |o, s| { let (x, y) = ((a >> s & 255) as f32, (b >> s & 255) as f32); o | ((x + (y - x) * t) as u32) << s }) }
/// The colours of mother-of-pearl, going round.
fn pearl(t: f32) -> u32 { const C: [u32; 6] = [0xf3c9d6, 0xf6dfc0, 0xd6eac9, 0xb9e4e0, 0xc3d3f3, 0xdcc9ef]; let x = t.rem_euclid(1.0) * 6.0; mix(C[x as usize % 6], C[(x as usize + 1) % 6], x.fract()) }

struct Canvas<'a> { px: &'a mut [u32], w: i32, h: i32, s: f32 }
impl Canvas<'_> {
    /// A rounded box, with `line` as the width of a pearl edge (0 for none).
    fn boxed(&mut self, (x, y, w, h): (f32, f32, f32, f32), r: f32, fill: u32, line: f32, turn: f32) {
        let s = self.s; let (cx, cy, hw, hh, r, line) = ((x + w / 2.0) * s, (y + h / 2.0) * s, w * s / 2.0, h * s / 2.0, r * s, line * s);
        for py in ((cy - hh) as i32 - 1).max(0)..((cy + hh) as i32 + 2).min(self.h) { for px in ((cx - hw) as i32 - 1).max(0)..((cx + hw) as i32 + 2).min(self.w) {
            let (dx, dy) = (px as f32 + 0.5 - cx, py as f32 + 0.5 - cy); let (qx, qy) = (dx.abs() - hw + r, dy.abs() - hh + r);
            let d = qx.max(0.0).hypot(qy.max(0.0)) + qx.max(qy).min(0.0) - r; let a = (0.5 - d).clamp(0.0, 1.0); if a == 0.0 { continue; }
            let c = if line > 0.0 { mix(fill, pearl(dy.atan2(dx) / std::f32::consts::TAU + turn), (d + line + 0.5).clamp(0.0, 1.0)) } else { fill };
            let i = (py * self.w + px) as usize; self.px[i] = mix(self.px[i], c, a);
        } }
    }
    fn wave(&mut self, cx: f32, y: f32, half: f32, c: u32, turn: f32) { let n = (half * 2.0) as i32; for i in 0..=n { let x = i as f32 - half; self.boxed((cx + x - 2.6, y + (x / 11.0 + turn).sin() * 3.2 - 2.6, 5.2, 5.2), 2.6, c, 0.0, 0.0); } }
}
fn spots(n: usize) -> Vec<(f32, f32, f32, f32)> { (0..n).map(|i| (40.0, H - 44.0 - 60.0 * (n - i) as f32, W - 80.0, 50.0)).collect() }

unsafe fn text(dc: HDC, f: HFONT, c: u32, t: &str, r: (f32, f32, f32, f32), s: f32, flags: u32) {
    let mut b = wide(t); let mut q = RECT { left: (r.0 * s) as i32, top: (r.1 * s) as i32, right: ((r.0 + r.2) * s) as i32, bottom: ((r.1 + r.3) * s) as i32 };
    unsafe { SelectObject(dc, f as _); SetTextColor(dc, c >> 16 & 255 | c & 0xff00 | (c & 255) << 16); SetBkMode(dc, TRANSPARENT as _); DrawTextW(dc, b.as_mut_ptr(), -1, &mut q, flags | DT_NOPREFIX); }
}
unsafe fn paint(h: HWND, a: &App) { unsafe {
    let mut ps: PAINTSTRUCT = std::mem::zeroed(); let dc = BeginPaint(h, &mut ps); let mut rc: RECT = std::mem::zeroed(); GetClientRect(h, &mut rc); let (w, hh, s) = (rc.right, rc.bottom, a.scale);
    if w <= 0 || hh <= 0 { EndPaint(h, &ps); return; }
    let mem = CreateCompatibleDC(dc); let mut bi: BITMAPINFO = std::mem::zeroed(); bi.bmiHeader = BITMAPINFOHEADER { biSize: size_of::<BITMAPINFOHEADER>() as u32, biWidth: w, biHeight: -hh, biPlanes: 1, biBitCount: 32, ..std::mem::zeroed() };
    let mut bits = null_mut(); let bmp = CreateDIBSection(dc, &bi, DIB_RGB_COLORS, &mut bits, null_mut(), 0); if bmp.is_null() || bits.is_null() { DeleteDC(mem); EndPaint(h, &ps); return; } let old = SelectObject(mem, bmp as _);
    let page = a.page.lock().unwrap().clone(); let v = a.ui.view.lock().unwrap().clone(); let t = a.born.elapsed().as_secs_f32();
    {
        let mut c = Canvas { px: std::slice::from_raw_parts_mut(bits as *mut u32, (w * hh) as usize), w, h: hh, s };
        for y in 0..hh { for x in 0..w { let (u, q) = (x as f32 / w as f32, y as f32 / hh as f32); let g = |cx: f32, cy: f32| (1.0 - ((u - cx) * 1.1).hypot(q - cy) * 1.5).max(0.0) * 0.30; c.px[(y * w + x) as usize] = mix(mix(mix(0xf6f8fa, 0xb9e4e0, g(0.0, 0.05)), 0xf3c9d6, g(1.0, 0.45)), 0xf6dfc0, g(0.35, 1.0)); } }
        let turn = t * 0.12; c.boxed((W / 2.0 - 56.0, 47.0, 112.0, 112.0), 56.0, 0xe6eaef, 0.0, 0.0); c.boxed((W / 2.0 - 56.0, 44.0, 112.0, 112.0), 56.0, 0xffffff, 6.0, turn);
        for (i, (half, col)) in [(26.0, INK), (32.0, SEA), (20.0, INK)].into_iter().enumerate() { c.wave(W / 2.0, 86.0 + i as f32 * 14.0, half, col, t * 2.0 + i as f32 * 0.5); }
        if matches!(page, Page::Work | Page::Starting) {
            c.boxed((40.0, 330.0, W - 80.0, 14.0), 7.0, 0xe3e8ee, 0.0, 0.0);
            if matches!(page, Page::Work) && v.part > 0.0 { c.boxed((40.0, 330.0, ((W - 80.0) * v.part.min(1.0)).max(14.0), 14.0), 7.0, SEA, 0.0, 0.0); } else { let x = (t * 1.6).sin() * 0.5 + 0.5; c.boxed((40.0 + x * (W - 80.0 - 90.0), 330.0, 90.0, 14.0), 7.0, SEA, 0.0, 0.0); }
        }
        let b = page.buttons(); for (i, r) in spots(b.len()).into_iter().enumerate() { if b[i].0.is_empty() { continue; } let on = a.hover == Some(i); let main = i == 0;
            c.boxed((r.0, r.1 + 2.0, r.2, r.3), 25.0, 0xdfe5eb, 0.0, 0.0); c.boxed(r, 25.0, match (main, on) { (true, false) => SEA, (true, true) => 0x0d818b, (false, false) => 0xffffff, _ => 0xf0f6f7 }, if a.focus == i { 3.0 } else { 1.6 }, turn); }
    }
    let mid = DT_CENTER | DT_WORDBREAK; let one = DT_CENTER | DT_SINGLELINE | DT_VCENTER;
    text(mem, a.fonts[0], INK, "Atlarilic OS", (0.0, 172.0, W, 44.0), s, one);
    let (head, body) = match &page {
        Page::Welcome => ("The whole phone, in a window".to_string(), "This downloads about 2.5 GB and needs 16 GB of free space.\n\nThe emulator and base parts come from Google. By installing, you accept Google's Android SDK licence.".to_string()),
        Page::Work => (v.line.clone(), String::new()), Page::Slow(_) => ("Windows is missing a feature".into(), "Phones in a window need the Windows Hypervisor Platform, which is off on this computer. Turning it on needs your permission and one restart.\n\nIf it is already on, switch on virtualization in the computer's BIOS.".into()),
        Page::Starting => ("Starting your phone".into(), String::new()), Page::Restart => ("Restart Windows".into(), "The feature is on. Restart Windows, then open Atlarilic OS again.".into()), Page::Failed(e) => ("That did not work".into(), e.clone()) };
    let l = if matches!(page, Page::Work | Page::Starting) { 288.0 } else { 224.0 }; text(mem, a.fonts[1], INK, &head, (30.0, l, W - 60.0, 32.0), s, one);
    text(mem, a.fonts[2], SOFT, &body, (40.0, l + 40.0, W - 80.0, 170.0), s, mid);
    if matches!(page, Page::Work) { text(mem, a.fonts[2], SOFT, &v.detail, (30.0, 354.0, W - 60.0, 26.0), s, one); }
    if matches!(page, Page::Starting) { text(mem, a.fonts[2], SOFT, "The first start takes a few minutes. This window closes by itself.", (40.0, 354.0, W - 80.0, 60.0), s, mid); }
    let b = page.buttons(); for (i, r) in spots(b.len()).into_iter().enumerate() { text(mem, a.fonts[3], if i == 0 { 0xffffff } else { INK }, b[i].0, r, s, one); }
    text(mem, a.fonts[2], 0x8894a0, &format!("Version {VERSION} by Exp_Studio"), (0.0, H - 36.0, W, 24.0), s, one);
    BitBlt(dc, 0, 0, w, hh, mem, 0, 0, SRCCOPY); SelectObject(mem, old); DeleteObject(bmp as _); DeleteDC(mem); EndPaint(h, &ps);
} }

/// Installs if needed, then starts. Runs beside the window.
fn work(page: Arc<Mutex<Page>>, ui: Ui, anyway: bool, window: isize) {
    std::thread::spawn(move || {
        let set = |p: Page| *page.lock().unwrap() = p; let home = Home::find(); host::tidy(&home); if let Err(e) = home.settle() { return set(Page::Failed(format!("The new version could not be put in place: {e}"))); }
        if !home.ready() { set(Page::Work); ui.stop.store(false, std::sync::atomic::Ordering::Relaxed); let me = std::env::current_exe().ok().and_then(|p| p.parent().map(|p| p.to_path_buf())); if let Err(e) = home.install(&ui, me.as_deref()) { return set(if e.to_string() == "Stopped" { Page::Welcome } else { Page::Failed(e.to_string()) }); } }
        set(Page::Starting); let slow = home.slow(); if let (Some(w), false) = (&slow, anyway) { return set(Page::Slow(w.clone())); }
        let host = match host::Host::open(&home) { Ok(x) => x, Err(e) => return set(Page::Failed(e.to_string())) };
        match home.start(slow.is_none(), (host.port, &host.token, host.desk.console), &[]) { Err(e) => set(Page::Failed(e.to_string())), Ok(mut c) => {
            for _ in 0..80 { std::thread::sleep(Duration::from_millis(250)); if let Ok(Some(s)) = c.try_wait() { if s.success() { break; } let w = home.complaint(); return set(Page::Failed(if w.is_empty() { "The emulator closed by itself. Update your graphics driver, then try again.".into() } else { w })); } }
            // This program stays, unseen, while the phone runs: it gets updates for it.
            // SAFETY: only posts messages to our own window.
            unsafe { PostMessageW(window as HWND, WM_APP, 0, Arc::into_raw(host.clone()) as LPARAM); } let r = host.stay(&mut c); if let Err(e) = r { unsafe { PostMessageW(window as HWND, WM_APP + 1, 0, 0); } return set(Page::Failed(format!("The new version could not be started: {e}"))); }
            unsafe { PostMessageW(window as HWND, WM_CLOSE, 0, 0); } } }
    });
}
fn press(h: HWND, i: usize) {
    let Some((go, page, ui)) = APP.with_borrow(|a| a.as_ref().and_then(|a| { let b = a.page.lock().unwrap().buttons(); b.get(i).filter(|b| !b.0.is_empty()).map(|b| (b.1, a.page.clone(), a.ui.clone())) })) else { return };
    // SAFETY: plain calls with strings that outlive them.
    unsafe { match go {
        Go::Install | Go::Start => work(page, ui, false, h as isize), Go::Anyway => work(page, ui, true, h as isize), Go::Stop => ui.stop.store(true, std::sync::atomic::Ordering::Relaxed),
        Go::Licence => { ShellExecuteW(h, w!("open"), w!("https://developer.android.com/studio/terms"), null(), null(), SW_SHOWNORMAL); }
        Go::TurnOn => { let ok = ShellExecuteW(h, w!("runas"), w!("dism.exe"), w!("/online /enable-feature /featurename:HypervisorPlatform /all /norestart"), null(), SW_SHOWNORMAL) as isize > 32; if ok { *page.lock().unwrap() = Page::Restart; } }
        Go::Quit => { DestroyWindow(h); }
    } }
}
unsafe extern "system" fn handle(h: HWND, m: u32, wp: WPARAM, lp: LPARAM) -> LRESULT { unsafe {
    match m {
        WM_PAINT => { APP.with_borrow(|a| if let Some(a) = a { paint(h, a) } else { ValidateRect(h, null()); }); 0 }
        WM_ERASEBKGND => 1,
        WM_APP => { KillTimer(h, 1); ShowWindow(h, SW_HIDE); if lp != 0 { crate::button::show(Arc::from_raw(lp as *const host::Host)); } 0 }
        x if x == WM_APP + 1 => { SetTimer(h, 1, 33, None); ShowWindow(h, SW_SHOW); 0 }
        WM_TIMER => { InvalidateRect(h, null(), 0); 0 }
        WM_MOUSEMOVE | WM_LBUTTONUP => {
            let hit = APP.with_borrow_mut(|a| { let a = a.as_mut()?; let (x, y) = ((lp & 0xffff) as i16 as f32 / a.scale, (lp >> 16 & 0xffff) as i16 as f32 / a.scale); let n = a.page.lock().unwrap().buttons().len(); a.hover = spots(n).iter().position(|r| x >= r.0 && x < r.0 + r.2 && y >= r.1 && y < r.1 + r.3); a.hover });
            if m == WM_LBUTTONUP { if let Some(i) = hit { press(h, i); } } 0
        }
        WM_KEYDOWN => { let k = wp as u16; let f = APP.with_borrow_mut(|a| { let Some(a) = a else { return 0 }; let n = a.page.lock().unwrap().buttons().len().max(1); if k == VK_TAB { a.focus = (a.focus + 1) % n; } a.focus % n }); if k == VK_RETURN || k == VK_SPACE { press(h, f); } if k == VK_ESCAPE { PostMessageW(h, WM_CLOSE, 0, 0); } 0 }
        WM_DESTROY => { APP.with_borrow(|a| if let Some(a) = a { a.ui.stop.store(true, std::sync::atomic::Ordering::Relaxed) }); PostQuitMessage(0); 0 }
        _ => DefWindowProcW(h, m, wp, lp),
    }
} }
pub fn run() {
    // SAFETY: standard window setup; every pointer passed is valid for the call.
    unsafe {
        SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_SYSTEM_AWARE); let scale = GetDpiForSystem() as f32 / 96.0; let me = GetModuleHandleW(null());
        let c = WNDCLASSW { lpfnWndProc: Some(handle), hInstance: me, lpszClassName: w!("Atlarilic"), hCursor: LoadCursorW(null_mut(), IDC_ARROW), hIcon: LoadIconW(me, 1 as _), ..std::mem::zeroed() }; RegisterClassW(&c);
        let style = WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX; let mut r = RECT { left: 0, top: 0, right: (W * scale) as i32, bottom: (H * scale) as i32 }; AdjustWindowRect(&mut r, style, 0);
        let (w, h) = (r.right - r.left, r.bottom - r.top); let win = CreateWindowExW(0, w!("Atlarilic"), w!("Atlarilic OS"), style, (GetSystemMetrics(SM_CXSCREEN) - w) / 2, (GetSystemMetrics(SM_CYSCREEN) - h) / 2, w, h, null_mut(), null_mut(), me, null());
        let font = |px: f32, weight: u32| CreateFontW(-(px * scale) as i32, 0, 0, 0, weight as i32, 0, 0, 0, DEFAULT_CHARSET as _, OUT_DEFAULT_PRECIS as _, CLIP_DEFAULT_PRECIS as _, CLEARTYPE_QUALITY as _, 0, w!("Segoe UI"));
        let page = Arc::new(Mutex::new(Page::Welcome)); let ui = Ui::default();
        APP.set(Some(App { page: page.clone(), ui: ui.clone(), hover: None, focus: 0, born: Instant::now(), scale, fonts: [font(30.0, FW_BOLD), font(18.0, FW_SEMIBOLD), font(14.0, FW_NORMAL), font(15.0, FW_SEMIBOLD)] }));
        if Home::find().installed() { work(page, ui, false, win as isize); }
        SetTimer(win, 1, 33, None); ShowWindow(win, SW_SHOW); let mut m: MSG = std::mem::zeroed(); while GetMessageW(&mut m, null_mut(), 0, 0) > 0 { TranslateMessage(&m); DispatchMessageW(&m); }
    }
}
