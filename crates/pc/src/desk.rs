//! Computer mode: the phone turns on its side and shows its desktop, and on Windows its window fills the screen.
//! The button beside the phone, F11 and the phone itself all end up in `set`. The phone waits in `wait` for the news.
use std::{io::{self, Read, Write}, net::{Ipv4Addr, TcpListener, TcpStream}, sync::{Condvar, Mutex}, time::Duration};

pub struct Desk { pub console: u16, state: Mutex<(bool, u64)>, bell: Condvar, busy: Mutex<()> }
impl Desk {
    pub fn new() -> Desk {
        // The emulator takes two numbers in a row, the first one even.
        let free = |p: u16| TcpListener::bind((Ipv4Addr::LOCALHOST, p)).is_ok(); let console = (5554..5680).step_by(2).find(|p| free(*p) && free(p + 1)).unwrap_or(5554);
        Desk { console, state: Mutex::new((false, 1)), bell: Condvar::new(), busy: Mutex::new(()) }
    }
    pub fn on(&self) -> bool { self.state.lock().unwrap().0 }
    pub fn set(&self, on: bool) {
        { let mut s = self.state.lock().unwrap(); if s.0 == on { return; } *s = (on, s.1 + 1); } self.bell.notify_all();
        let _one = self.busy.lock().unwrap(); if self.on() != on { return; }
        #[cfg(windows)] if !on { crate::button::fill(self.console, false); }
        let _ = turn(self.console, on);
        #[cfg(windows)] if on { std::thread::sleep(Duration::from_millis(500)); crate::button::fill(self.console, true); }
    }
    /// Width by height of the monitor the phone is on, so the phone can give its desktop the same shape. 0 where nobody knows.
    pub fn shape(&self) -> f32 { #[cfg(windows)] { crate::button::shape(self.console) } #[cfg(not(windows))] { 0.0 } }
    /// The phone draws its desktop in this shape now, in the middle of its picture. The empty edges go off the monitor.
    pub fn fits(&self, shape: f32) -> bool { let _one = self.busy.lock().unwrap(); if !self.on() || !(1.0..4.0).contains(&shape) { return false; } #[cfg(windows)] { crate::button::cover(self.console, shape) } #[cfg(not(windows))] { false } }
    /// Answers as soon as something is new for whoever last heard number `seen`, or after a while.
    pub fn wait(&self, seen: u64) -> (bool, u64) { *self.bell.wait_timeout_while(self.state.lock().unwrap(), Duration::from_secs(40), |s| s.1 == seen).unwrap().0 }
}

struct Line(TcpStream);
impl Line {
    /// Google's emulator listens on this computer only and wants the word from a file in the user's folder. Its greeting names the file.
    fn open(port: u16) -> io::Result<Line> {
        let s = TcpStream::connect_timeout(&(Ipv4Addr::LOCALHOST, port).into(), Duration::from_secs(2))?; s.set_read_timeout(Some(Duration::from_secs(3)))?; let mut l = Line(s); let hello = l.answer()?;
        if let Some(f) = hello.lines().find_map(|x| x.trim().strip_prefix('\'')?.strip_suffix('\'')) { let word = std::fs::read_to_string(f)?; l.say(&format!("auth {}", word.trim()))?; } Ok(l)
    }
    fn answer(&mut self) -> io::Result<String> { let mut o = Vec::new(); let mut b = [0; 1024]; loop { let n = self.0.read(&mut b)?; if n == 0 { break; } o.extend_from_slice(&b[..n]); let t = String::from_utf8_lossy(&o); if t.trim_end().ends_with("OK") || t.lines().last().is_some_and(|l| l.starts_with("KO")) { break; } } Ok(String::from_utf8_lossy(&o).into_owned()) }
    fn say(&mut self, t: &str) -> io::Result<String> { self.0.write_all(format!("{t}\n").as_bytes())?; self.answer() }
    /// How the phone is held, by where it feels the ground: upright 0, on its side 1, on its head 2, on the other side 3.
    fn held(&mut self) -> io::Result<u8> { let a = self.say("sensor get acceleration")?; Ok(side(&a)) }
}
fn side(a: &str) -> u8 { let v: Vec<f32> = a.split('=').nth(1).unwrap_or("").split(':').filter_map(|x| x.split_whitespace().next()?.parse().ok()).collect(); let (x, y) = (v.first().copied().unwrap_or(0.0), v.get(1).copied().unwrap_or(9.8)); if x.abs() > y.abs() { if x < 0.0 { 1 } else { 3 } } else if y < 0.0 { 2 } else { 0 } }
fn turn(port: u16, wide: bool) -> io::Result<()> {
    let mut l = Line::open(port)?; for _ in 0..4 { if l.held()? == wide as u8 { break; } l.say("rotate")?; std::thread::sleep(Duration::from_millis(900)); } let _ = l.0.write_all(b"quit\n"); Ok(())
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn sides() { for (t, n) in [("acceleration = 0:9.77:0.81\r\nOK", 0), ("acceleration = -9.81:-1.9e-06:0\r\nOK", 1), ("acceleration = -8.5e-07:-9.81:0\r\nOK", 2), ("acceleration = 9.81:0:0\r\nOK", 3), ("OK", 0)] { assert_eq!(side(t), n, "{t}"); } }
    #[test] fn news() { let d = std::sync::Arc::new(Desk::new()); let (on, n) = d.wait(0); assert!(!on); let e = d.clone(); let t = std::thread::spawn(move || e.wait(n)); std::thread::sleep(Duration::from_millis(50)); d.set(true); let (on, m) = t.join().unwrap(); assert!(on && m > n); d.set(true); assert_eq!(d.wait(0).1, m); }
    /// Against a running emulator: ATLARILIC_TURN=5554 cargo test -p pc -- --ignored
    #[test] #[ignore] fn real() { let p = std::env::var("ATLARILIC_TURN").unwrap().parse().unwrap(); for w in [true, true, false] { turn(p, w).unwrap(); assert_eq!(Line::open(p).unwrap().held().unwrap(), w as u8); } }
}
