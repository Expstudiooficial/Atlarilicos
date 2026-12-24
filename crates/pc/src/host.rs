//! What the phone may ask this computer for: look whether a new version is ready, get it, and start again into it.
//! It listens on this computer only, answers only who knows the word the phone was started with, and takes no addresses
//! or file names from the phone: where updates come from is fixed here.
use crate::engine::{fail, fetch, own, quiet, Home, Sum, Ui, VERSION};
use serde_json::{json, Value};
use std::{fs, hash::{BuildHasher, Hasher}, io::{self, BufRead, BufReader, Read, Write}, net::{Ipv4Addr, TcpListener, TcpStream}, path::{Path, PathBuf}, process::{Child, Stdio}, sync::{atomic::{AtomicBool, Ordering::Relaxed}, Arc, Mutex}, time::Duration};

const FEED: &str = "https://github.com/Expstudiooficial/Atlarilicos/releases/latest/download/update.json";
fn feed() -> String { #[cfg(not(windows))] if let Ok(u) = std::env::var("ATLARILIC_FEED") { return u; } FEED.into() }

#[derive(Clone)]
enum State { Idle, Busy, Ready { version: String, program: PathBuf }, Failed(String) }
pub struct Host { pub port: u16, pub token: String, state: Mutex<State>, ui: Ui, home: PathBuf, again: AtomicBool, pub desk: crate::desk::Desk }
/// "1.10.0" is newer than "1.9.2".
pub fn newer(a: &str, b: &str) -> bool { let n = |s: &str| s.trim_start_matches('v').split('.').map(|x| x.parse::<u32>().unwrap_or(0)).chain([0, 0]).take(3).collect::<Vec<_>>(); n(a) > n(b) }

impl Host {
    pub fn open(home: &Home) -> io::Result<Arc<Host>> {
        // A phone that wakes from its saved state still knows the numbers it was first started with, so they stay the same.
        let keep = home.0.join("host.txt"); let last = fs::read_to_string(&keep).unwrap_or_default(); let mut last = last.split_whitespace(); let (port, token) = (last.next().and_then(|p| p.parse::<u16>().ok()), last.next().filter(|t| t.len() == 32).map(String::from));
        let old = port.zip(token).and_then(|(p, t)| Some((TcpListener::bind((Ipv4Addr::LOCALHOST, p)).ok()?, t))); let word = || { let mut h = std::collections::hash_map::RandomState::new().build_hasher(); h.write_u32(std::process::id()); h.finish() };
        let (l, token) = match old { Some(x) => x, None => { let l = TcpListener::bind((Ipv4Addr::LOCALHOST, 0))?; let t = format!("{:016x}{:016x}", word(), word()); fs::create_dir_all(&home.0)?; fs::write(&keep, format!("{} {t}", l.local_addr()?.port()))?; home.wake_fresh(); (l, t) } };
        let h = Arc::new(Host { port: l.local_addr()?.port(), token, state: Mutex::new(State::Idle), ui: Ui::default(), home: home.0.clone(), again: AtomicBool::new(false), desk: crate::desk::Desk::new() });
        let me = h.clone(); std::thread::spawn(move || for s in l.incoming().flatten() { let h = me.clone(); std::thread::spawn(move || h.answer(s)); }); Ok(h)
    }
    fn answer(self: Arc<Host>, mut s: TcpStream) {
        let _ = s.set_read_timeout(Some(Duration::from_secs(3))); let mut line = String::new(); if BufReader::new((&s).take(200)).read_line(&mut line).is_err() { return; }
        let (word, ask) = line.trim().split_once(' ').unwrap_or(("", "")); if word.len() != self.token.len() || word.bytes().zip(self.token.bytes()).fold(0, |a, (x, y)| a | (x ^ y)) != 0 { return; }
        let r = match ask { "status" => Ok(self.status()), "get" => { self.clone().get(); Ok(self.status()) } "cancel" => { self.ui.stop.store(true, Relaxed); Ok(self.status()) }
            "desk on" | "desk off" => { self.desk.set(ask == "desk on"); Ok(json!({ "state": "done" })) }
            // The phone hears about computer mode this way: the answer comes when there is something new.
            q if q.starts_with("wait ") => { let (on, n) = self.desk.wait(q[5..].parse().unwrap_or(0)); Ok(json!({ "state": "news", "on": on, "n": n, "shape": if on { self.desk.shape() } else { 0.0 } })) }
            q if q.starts_with("fits ") => Ok(json!({ "state": "done", "fits": self.desk.fits(q[5..].parse().unwrap_or(0.0)) })),
            "restart" => if let State::Ready { .. } = *self.state.lock().unwrap() { self.again.store(true, Relaxed); Ok(json!({ "state": "restarting" })) } else { Err(fail("Nothing is ready yet")) }, _ => Err(fail("Unknown question")) };
        let _ = s.write_all(format!("{}\n", r.unwrap_or_else(|e| json!({ "error": e.to_string() }))).as_bytes());
    }
    fn status(&self) -> Value {
        let v = self.ui.view.lock().unwrap().clone();
        match &*self.state.lock().unwrap() { State::Idle => json!({ "state": "idle", "host": VERSION }), State::Busy => json!({ "state": "busy", "line": v.line, "detail": v.detail, "part": v.part }), State::Ready { version, .. } => json!({ "state": "ready", "version": version }), State::Failed(e) => json!({ "state": "failed", "error": e }) }
    }
    fn get(self: Arc<Host>) {
        { let mut s = self.state.lock().unwrap(); if matches!(*s, State::Busy | State::Ready { .. }) { return; } *s = State::Busy; } self.ui.stop.store(false, Relaxed);
        std::thread::spawn(move || { let r = self.fetch(); *self.state.lock().unwrap() = match r { Ok((version, program)) => State::Ready { version, program }, Err(e) if e.to_string() == "Stopped" => State::Idle, Err(e) => State::Failed(e.to_string()) }; });
    }
    fn fetch(&self) -> io::Result<(String, PathBuf)> {
        self.ui.say("Looking for the new version"); let o = quiet(own("curl")).args(["-fsSL", "--retry", "3", "--max-time", "60", "--max-filesize", "100000"]).arg(feed()).output()?; if !o.status.success() { return Err(fail("The new version could not be found. Check the internet connection")); }
        let v: Value = serde_json::from_slice(&o.stdout).map_err(|_| fail("The page of the new version is damaged"))?; let version = v["version"].as_str().unwrap_or("").to_string(); if !newer(&version, VERSION) { return Err(fail("This is the newest version already")); }
        let p = &v[if cfg!(windows) { "windows" } else { "linux" }]; let (url, sum, size) = (p["url"].as_str().unwrap_or(""), p["sha256"].as_str().unwrap_or(""), p["size"].as_u64().unwrap_or(0));
        if sum.len() != 64 || !(url.starts_with("https://github.com/") || cfg!(not(windows))) || !version.bytes().all(|b| b.is_ascii_digit() || b == b'.') { return Err(fail("The new version cannot be installed this way")); }
        let d = self.home.join("updates"); fs::create_dir_all(&d)?; let exe = d.join(format!("AtlarilicOS-{version}{}", std::env::consts::EXE_SUFFIX)); fetch(&self.ui, "the new program", url, &exe, size, Sum::Two(sum))?;
        #[cfg(not(windows))] { use std::os::unix::fs::PermissionsExt; fs::set_permissions(&exe, fs::Permissions::from_mode(0o755))?; }
        // The new program knows best which system it needs. It gets and builds it while the phone goes on running.
        let mut c = quiet(&exe).arg("--prepare").stdout(Stdio::piped()).spawn()?; let mut end = Err(fail("The new version could not be prepared"));
        for l in BufReader::new(c.stdout.take().unwrap()).lines().map_while(Result::ok) {
            let f: Vec<_> = l.splitn(4, '\t').collect();
            match f[..] { ["view", part, line, detail] => { let mut v = self.ui.view.lock().unwrap(); v.part = part.parse().unwrap_or(0.0); v.line = line.into(); v.detail = detail.into(); } ["ok", ..] => end = Ok(()), ["error", m, ..] => end = Err(fail(m)), _ => {} }
            if self.ui.stop.load(Relaxed) { let _ = c.kill(); end = Err(fail("Stopped")); break; }
        }
        let _ = c.wait(); end.map(|_| (version, exe))
    }
    /// Waits for the phone to switch off. If the user asked to start again into the new version, does that.
    pub fn stay(&self, c: &mut Child) -> io::Result<std::process::ExitStatus> {
        let s = c.wait()?; self.ui.stop.store(true, Relaxed);
        if self.again.load(Relaxed) { if let State::Ready { program, .. } = &*self.state.lock().unwrap() { hand_over(program)?; } } Ok(s)
    }
    pub fn restarting(&self) -> bool { self.again.load(Relaxed) }
}
/// The new program takes this one's place, so the user's shortcut keeps working. If it may not, it runs from where it is.
fn hand_over(new: &Path) -> io::Result<()> {
    let me = std::env::current_exe()?; let old = me.with_extension("old"); let _ = fs::remove_file(&old);
    let go = if fs::rename(&me, &old).is_ok() { if fs::copy(new, &me).is_ok() { me } else { let _ = fs::rename(&old, &me); new.to_path_buf() } } else { new.to_path_buf() };
    quiet(go).arg("--updated").spawn().map(|_| ())
}
/// Removes what an update left behind.
pub fn tidy(home: &Home) { if let Ok(me) = std::env::current_exe() { let old = me.with_extension("old"); for _ in 0..20 { if !old.exists() || fs::remove_file(&old).is_ok() { break; } std::thread::sleep(Duration::from_millis(250)); } if me.parent() != Some(&home.0.join("updates")) { let _ = fs::remove_dir_all(home.0.join("updates")); } } }
/// `--prepare`: run by the version before this one, which reads what is printed here.
pub fn prepare() {
    let h = Home::find(); let ui = Ui::default(); let v = ui.view.clone(); let done = Arc::new(AtomicBool::new(false)); let d = done.clone(); let clean = |s: &str| s.replace(['\t', '\n', '\r'], " ");
    let t = std::thread::spawn(move || while !d.load(Relaxed) { let x = v.lock().unwrap().clone(); if writeln!(io::stdout(), "view\t{}\t{}\t{}", x.part, clean(&x.line), clean(&x.detail)).is_err() { std::process::exit(1); } std::thread::sleep(Duration::from_millis(400)); });
    let r = h.prepare(&ui, None); done.store(true, Relaxed); let _ = t.join(); let _ = match r { Ok(()) => writeln!(io::stdout(), "ok"), Err(e) => writeln!(io::stdout(), "error\t{}", clean(&e.to_string())) };
}
#[cfg(test)]
mod tests { #[test] fn versions() { use super::newer; assert!(newer("1.10.0", "1.9.2")); assert!(newer("v1.3", "1.2.9")); assert!(!newer("1.2", "1.2.0")); assert!(!newer("", "1.2.0")); } }
