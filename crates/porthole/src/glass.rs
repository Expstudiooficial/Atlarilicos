//! The near side of the invisible screen: reads its picture (the VNC protocol), keeps a copy, draws it, and sends keys and touches back.
//! What arrives comes out of the sandbox, so every size and place is checked before use.
use std::{fs::File, io::{self, Read, Write}, sync::{Arc, Mutex, MutexGuard, atomic::{AtomicBool, AtomicU64, Ordering::Relaxed}}};

/// Somewhere to draw. On the phone this is a window of Android.
pub trait Pane: Send { fn show(&mut self, f: &Frame, area: Rect); }
#[derive(Clone, Copy, Debug, PartialEq, Default)]
pub struct Rect { pub x: usize, pub y: usize, pub w: usize, pub h: usize }
impl Rect { fn join(self, o: Rect) -> Rect { if self.w == 0 { return o; } if o.w == 0 { return self; } let (x, y) = (self.x.min(o.x), self.y.min(o.y)); Rect { x, y, w: (self.x + self.w).max(o.x + o.w) - x, h: (self.y + self.h).max(o.y + o.h) - y } } }
/// The picture: four bytes a dot, red first.
#[derive(Default)]
pub struct Frame { pub w: usize, pub h: usize, pub px: Vec<u8> }

#[derive(Default)]
struct Shared { frame: Mutex<Frame>, pane: Mutex<Option<Box<dyn Pane>>>, clip: Mutex<Option<String>>, why: Mutex<Option<String>>, frames: AtomicU64, over: AtomicBool }
#[derive(Clone)]
pub struct Glass { s: Arc<Shared>, out: Arc<Mutex<File>> }
fn lock<T: ?Sized>(m: &Mutex<T>) -> MutexGuard<'_, T> { m.lock().unwrap_or_else(|e| e.into_inner()) }
fn odd(t: &str) -> io::Error { io::Error::new(io::ErrorKind::InvalidData, t) }
const MOST: usize = 8192;

impl Glass {
    /// Greets the screen and keeps reading on a thread of its own.
    pub fn open(from: File, to: File) -> Glass {
        let g = Glass { s: Default::default(), out: Arc::new(Mutex::new(to)) }; let t = g.clone();
        std::thread::spawn(move || { let mut r = io::BufReader::with_capacity(256 << 10, from); let e = t.run(&mut r).err(); *lock(&t.s.why) = e.map(|e| if e.kind() == io::ErrorKind::UnexpectedEof { String::new() } else { e.to_string() }); t.s.over.store(true, Relaxed); }); g
    }
    fn send(&self, b: &[u8]) -> io::Result<()> { lock(&self.out).write_all(b) }
    fn run(&self, r: &mut impl Read) -> io::Result<()> {
        let mut v = [0; 12]; r.read_exact(&mut v)?; if &v[..4] != b"RFB " { return Err(odd("That is no screen")); } self.send(b"RFB 003.008\n")?;
        let n = one(r)? as usize; let ways = some(r, n)?; if !ways.contains(&1) { return Err(odd("The screen asks for a password")); } self.send(&[1])?; if four(r)? != 0 { return Err(odd("The screen said no")); } self.send(&[1])?;
        let (w, h) = (two(r)?, two(r)?); some(r, 16)?; let n = four(r)?; if n > 4096 { return Err(odd("The screen's name is too long")); } some(r, n)?; self.size(w, h)?;
        // Red, green and blue in the order Android draws them. Then: whole pictures, moved parts, and new sizes.
        self.send(&[0, 0, 0, 0, 32, 24, 0, 1, 0, 255, 0, 255, 0, 255, 0, 8, 16, 0, 0, 0])?; let mut e = vec![2, 0, 0, 3]; for k in [1i32, 0, -223] { e.extend(k.to_be_bytes()); } self.send(&e)?; self.want(false)?;
        loop { match one(r)? {
            0 => { some(r, 1)?; let n = two(r)?; let mut a = Rect::default(); let mut grown = false; for _ in 0..n {
                let (x, y, w, h, k) = (two(r)?, two(r)?, two(r)?, two(r)?, four(r)? as i32);
                if k == -223 { self.size(w, h)?; grown = true; break; }
                let mut f = lock(&self.s.frame); if x + w > f.w || y + h > f.h { return Err(odd("The picture is bigger than the screen")); } let wide = f.w * 4;
                match k {
                    0 => for line in y..y + h { let at = line * wide + x * 4; r.read_exact(&mut f.px[at..at + w * 4])?; }
                    1 => { let (sx, sy) = (two(r)?, two(r)?); if sx + w > f.w || sy + h > f.h { return Err(odd("The picture is bigger than the screen")); } for i in 0..h { let i = if sy < y { h - 1 - i } else { i }; let from = (sy + i) * wide + sx * 4; f.px.copy_within(from..from + w * 4, (y + i) * wide + x * 4); } }
                    _ => return Err(odd("The screen speaks a dialect nobody asked for")),
                } a = a.join(Rect { x, y, w, h });
            } self.draw(a); self.s.frames.fetch_add(1, Relaxed); self.want(!grown)?; }
            1 => { some(r, 3)?; let n = two(r)?; some(r, n * 6)?; } 2 => {}
            3 => { some(r, 3)?; let n = four(r)?; if n > 1 << 20 { return Err(odd("The copied text is too long")); } let b = some(r, n)?; *lock(&self.s.clip) = Some(b.iter().map(|&c| c as char).collect()); }
            _ => return Err(odd("The screen said something odd")),
        } }
    }
    fn size(&self, w: usize, h: usize) -> io::Result<()> { if w == 0 || h == 0 || w > MOST || h > MOST || w * h > 1 << 24 { return Err(odd("The screen has an odd size")); } let mut f = lock(&self.s.frame); *f = Frame { w, h, px: vec![0; w * h * 4] }; Ok(()) }
    fn want(&self, changes: bool) -> io::Result<()> { let (w, h) = { let f = lock(&self.s.frame); (f.w as u16, f.h as u16) }; let mut b = vec![3, changes as u8, 0, 0, 0, 0]; b.extend(w.to_be_bytes()); b.extend(h.to_be_bytes()); self.send(&b) }
    fn draw(&self, a: Rect) { if a.w > 0 && let Some(p) = lock(&self.s.pane).as_mut() { p.show(&lock(&self.s.frame), a); } }

    /// Draws here from now on, or nowhere.
    pub fn pane(&self, p: Option<Box<dyn Pane>>) { *lock(&self.s.pane) = p; let a = { let f = lock(&self.s.frame); Rect { x: 0, y: 0, w: f.w, h: f.h } }; self.draw(a); }
    pub fn point(&self, x: u16, y: u16, buttons: u8) { let (x, y) = (x.to_be_bytes(), y.to_be_bytes()); let _ = self.send(&[5, buttons, x[0], x[1], y[0], y[1]]); }
    pub fn key(&self, sym: u32, down: bool) { let s = sym.to_be_bytes(); let _ = self.send(&[4, down as u8, 0, 0, s[0], s[1], s[2], s[3]]); }
    pub fn text(&self, t: &str) { for c in t.chars().take(20_000) { let s = crate::pad::of(c); self.key(s, true); self.key(s, false); } }
    /// Words for the clipboard of the program. The protocol knows Western letters only.
    pub fn give(&self, t: &str) { let b: Vec<u8> = t.chars().take(60_000).map(|c| if (c as u32) < 256 { c as u8 } else { b'?' }).collect(); let mut m = vec![6, 0, 0, 0]; m.extend((b.len() as u32).to_be_bytes()); m.extend(b); let _ = self.send(&m); }
    pub fn clip(&self) -> Option<String> { lock(&self.s.clip).take() }
    /// Width, height, pictures so far, and why it ended if it did.
    pub fn state(&self) -> (usize, usize, u64, Option<String>) { let f = lock(&self.s.frame); (f.w, f.h, self.s.frames.load(Relaxed), if self.s.over.load(Relaxed) { Some(lock(&self.s.why).clone().unwrap_or_default()) } else { None }) }
}
fn some(r: &mut impl Read, n: usize) -> io::Result<Vec<u8>> { let mut b = vec![0; n]; r.read_exact(&mut b)?; Ok(b) }
fn one(r: &mut impl Read) -> io::Result<u8> { Ok(some(r, 1)?[0]) }
fn two(r: &mut impl Read) -> io::Result<usize> { let b = some(r, 2)?; Ok(u16::from_be_bytes([b[0], b[1]]) as usize) }
fn four(r: &mut impl Read) -> io::Result<usize> { let b = some(r, 4)?; Ok(u32::from_be_bytes([b[0], b[1], b[2], b[3]]) as usize) }

/// A window of Android. The phone's display stretches the picture, so only as many dots are copied as the program drew.
#[cfg(target_os = "android")]
pub mod window {
    use super::{Frame, Pane, Rect}; use std::ffi::c_void;
    #[repr(C)] struct Buffer { width: i32, height: i32, stride: i32, format: i32, bits: *mut u8, reserved: [u32; 6] }
    #[repr(C)] struct Area { left: i32, top: i32, right: i32, bottom: i32 }
    #[link(name = "android")] unsafe extern "C" { fn ANativeWindow_fromSurface(env: *mut c_void, surface: *mut c_void) -> *mut c_void; fn ANativeWindow_release(w: *mut c_void); fn ANativeWindow_setBuffersGeometry(w: *mut c_void, width: i32, height: i32, format: i32) -> i32; fn ANativeWindow_lock(w: *mut c_void, b: *mut Buffer, dirty: *mut Area) -> i32; fn ANativeWindow_unlockAndPost(w: *mut c_void) -> i32; }
    pub struct Window(*mut c_void, (usize, usize)); unsafe impl Send for Window {}
    impl Window {
        /// # Safety
        /// `env` and `surface` are what Android gave to the native function that calls this.
        pub unsafe fn of(env: *mut c_void, surface: *mut c_void) -> Option<Window> { let w = unsafe { ANativeWindow_fromSurface(env, surface) }; if w.is_null() { None } else { Some(Window(w, (0, 0))) } }
    }
    impl Drop for Window { fn drop(&mut self) { unsafe { ANativeWindow_release(self.0) } } }
    impl Pane for Window {
        fn show(&mut self, f: &Frame, a: Rect) {
            let new = self.1 != (f.w, f.h); let a = if new { Rect { x: 0, y: 0, w: f.w, h: f.h } } else { a };
            // SAFETY: the window is ours until dropped, and rows are copied only inside both pictures.
            unsafe {
                if new { if ANativeWindow_setBuffersGeometry(self.0, f.w as i32, f.h as i32, 2) != 0 { return; } self.1 = (f.w, f.h); }
                let mut b: Buffer = std::mem::zeroed(); let mut d = Area { left: a.x as i32, top: a.y as i32, right: (a.x + a.w) as i32, bottom: (a.y + a.h) as i32 };
                if ANativeWindow_lock(self.0, &mut b, &mut d) != 0 { return; }
                // Android may ask for more than what changed.
                let (w, h) = (f.w.min(b.width.max(0) as usize), f.h.min(b.height.max(0) as usize)); let (l, r) = ((d.left.max(0) as usize).min(w), (d.right.max(0) as usize).min(w));
                if !b.bits.is_null() && r > l { for y in d.top.max(0) as usize..(d.bottom.max(0) as usize).min(h) { let from = &f.px[(y * f.w + l) * 4..(y * f.w + r) * 4]; std::ptr::copy_nonoverlapping(from.as_ptr(), b.bits.add((y * b.stride as usize + l) * 4), from.len()); } }
                ANativeWindow_unlockAndPost(self.0);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::fd::OwnedFd;
    fn pipe() -> (File, File) { let mut p = [0; 2]; assert_eq!(unsafe { libc::pipe(p.as_mut_ptr()) }, 0); use std::os::fd::FromRawFd; unsafe { (File::from(OwnedFd::from_raw_fd(p[0])), File::from(OwnedFd::from_raw_fd(p[1]))) } }
    fn hello(w: u16, h: u16) -> Vec<u8> { let mut b = b"RFB 003.008\n\x01\x01\0\0\0\0".to_vec(); b.extend(w.to_be_bytes()); b.extend(h.to_be_bytes()); b.extend([0; 16]); b.extend([0, 0, 0, 1, b'x']); b }
    fn part(x: u16, y: u16, w: u16, h: u16, k: i32) -> Vec<u8> { [x, y, w, h].iter().flat_map(|v| v.to_be_bytes()).chain(k.to_be_bytes()).collect() }
    fn play(b: &[u8]) -> (Glass, Vec<u8>) { let ((r, mut w), (mut back, to)) = (pipe(), pipe()); let g = Glass::open(r, to); w.write_all(b).unwrap(); drop(w); while g.state().3.is_none() { std::thread::sleep(std::time::Duration::from_millis(2)); } let mut said = vec![0; 4096]; let n = back.read(&mut said).unwrap(); said.truncate(n); (g, said) }
    #[test] fn pictures_and_moved_parts_arrive() {
        let mut b = hello(2, 2); b.extend([0, 0, 0, 2]); b.extend(part(0, 0, 2, 1, 0)); b.extend([1, 2, 3, 0, 4, 5, 6, 0]); b.extend(part(0, 1, 2, 1, 1)); b.extend([0, 0, 0, 0]); b.extend([3, 0, 0, 0, 0, 0, 0, 2, b'o', b'k']);
        let (g, said) = play(&b); assert_eq!(lock(&g.s.frame).px, [1, 2, 3, 0, 4, 5, 6, 0, 1, 2, 3, 0, 4, 5, 6, 0]); assert_eq!(g.clip().as_deref(), Some("ok")); assert_eq!(g.state(), (2, 2, 1, Some(String::new()))); assert!(said.ends_with(&[3, 1, 0, 0, 0, 0, 0, 2, 0, 2]));
    }
    #[test] fn a_lying_screen_is_cut_off() {
        for (w, h, p) in [(2, 2, part(1, 0, 2, 1, 0)), (2, 2, part(0, 0, 1, 1, 99)), (0, 5, vec![]), (9000, 1, vec![]), (2, 2, [part(0, 0, 2, 2, 1), vec![0, 1, 0, 1]].concat())] { let mut b = hello(w, h); b.extend([0, 0, 0, 1]); b.extend(p); b.extend([0; 64]); let (g, _) = play(&b); assert!(!g.state().3.unwrap().is_empty(), "{w}x{h}"); }
    }
}
