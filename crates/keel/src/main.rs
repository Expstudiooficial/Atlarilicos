//! Keel: the system service under Reef. On kernels with fanotify it decides, before the kernel lets
//! a program start, whether it may run. On other kernels it watches folders and removes threats as
//! soon as they are written.
mod lock;
use reef::{vault::Vault, Level, Report, Scanner};
use serde_json::json;
use std::{collections::{HashMap, VecDeque}, ffi::CString, fs::{self, File}, io::{self, Read, Write}, mem::size_of, os::{fd::{AsRawFd, FromRawFd, OwnedFd, RawFd}, unix::ffi::OsStrExt}, path::{Path, PathBuf}, sync::{Arc, Mutex}, time::{Duration, Instant, SystemTime}};

struct Ctx { scan: Scanner, vault: Vault, log: Mutex<File>, state: PathBuf, watch: Vec<PathBuf>, bursts: Mutex<HashMap<i32, VecDeque<Instant>>>, lock: Option<lock::Lock>, blocked: Mutex<Vec<Blocked>> }
/// A file the kernel refuses to open. Kept in blocked.json so the block survives a restart.
#[derive(Clone)]
struct Blocked { path: PathBuf, sha256: String, name: String, label: String }
/// What installed apps carry, for the rare case that the first label was not written down.
const APP: &str = "u:object_r:apk_data_file:s0";

impl Ctx {
    fn say(&self, what: &str, v: serde_json::Value) {
        let t = SystemTime::now().duration_since(SystemTime::UNIX_EPOCH).map_or(0, |d| d.as_secs());
        let line = json!({ "time": t, "event": what, "data": v });
        println!("{line}");
        let mut f = self.log.lock().unwrap();
        // Keep the log bounded: this runs for months.
        if f.metadata().is_ok_and(|m| m.len() > 1 << 20) { let _ = f.set_len(0); }
        let _ = writeln!(f, "{line}");
    }
    /// First the kernel stops everyone from opening the file, then it moves to quarantine. An installed app cannot be
    /// moved without breaking Android's records, so it stays blocked in place until the user removes or trusts it.
    fn act(&self, r: Report) {
        let (mut kept, mut held) = (None, false);
        if r.level == Level::Malicious {
            let label = self.lock.as_ref().and_then(|l| match l.block(&r.path) { Ok(x) => Some(x), Err(e) => { self.say("error", json!({ "path": r.path, "error": format!("could not be blocked: {e}") })); None } });
            if !r.path.starts_with("/data/app") { match self.vault.put(&r) { Ok(i) => kept = Some(i.id), Err(e) => self.say("error", json!({ "path": r.path, "error": e.to_string() })) } }
            if let (Some(label), None) = (label, &kept) {
                held = true; let label = label.or_else(|| self.blocked.lock().unwrap().iter().find(|b| b.path == r.path).map(|b| b.label.clone())).unwrap_or(APP.into());
                self.hold(Blocked { path: r.path.clone(), sha256: r.sha256.clone(), name: r.name.clone(), label });
            }
        }
        self.say(if held { "blocked" } else { "found" }, json!({ "path": r.path, "level": r.level, "name": r.name, "why": r.why, "sha256": r.sha256, "quarantined": kept, "held": held }));
    }
    fn hold(&self, b: Blocked) { let mut l = self.blocked.lock().unwrap(); l.retain(|x| x.path != b.path && x.path.exists()); l.push(b); self.save(&l); }
    fn save(&self, l: &[Blocked]) {
        let v: Vec<_> = l.iter().map(|b| json!({ "path": b.path, "sha256": b.sha256, "name": b.name, "label": b.label })).collect(); let t = self.state.join("blocked.json.new");
        let _ = fs::write(&t, serde_json::Value::from(v).to_string()).and_then(|_| fs::rename(&t, self.state.join("blocked.json")));
    }
    /// Put last session's blocks back. Files that are gone, or were replaced by something clean, are let go.
    fn again(&self) {
        let old: Vec<serde_json::Value> = fs::read(self.state.join("blocked.json")).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default(); let mut l = vec![];
        for o in old {
            let (p, label) = (PathBuf::from(o["path"].as_str().unwrap_or("")), o["label"].as_str().unwrap_or(APP).to_string()); let (Some(k), Ok(r)) = (&self.lock, self.scan.scan(&p)) else { continue };
            if r.level == Level::Malicious { if k.block(&p).is_ok() { l.push(Blocked { path: p, sha256: r.sha256, name: r.name, label }); } } else { let _ = k.free(&p, &label); }
        }
        self.save(&l); *self.blocked.lock().unwrap() = l;
    }
    /// Reef cannot change anything here itself. It leaves an empty file named after what the user chose.
    fn wish(&self, name: &str) {
        if let Some(sha) = name.strip_prefix("trust-") {
            if sha.len() != 64 || !self.scan.trust(sha) { return; }
            if let Ok(mut f) = File::options().create(true).append(true).open(self.state.join("db/trusted.txt")) { let _ = writeln!(f, "{sha}"); }
            let mut l = self.blocked.lock().unwrap(); l.retain(|b| { let same = b.sha256 == sha; if same { if let Some(k) = &self.lock { let _ = k.free(&b.path, &b.label); } } !same }); self.save(&l); self.say("trusted", json!({ "name": sha }));
        } else if let Some(id) = name.strip_prefix("restore-") {
            match self.vault.list().ok().and_then(|l| l.into_iter().find(|i| i.id == id)) {
                Some(_) => match self.vault.restore(id) { Ok(p) => self.say("restored", json!({ "path": p })), Err(e) => self.say("error", json!({ "path": id, "error": e.to_string() })) }, None => {}
            }
        }
    }
    fn wishes(&self) -> io::Result<()> {
        let d = self.state.join("ask"); fs::create_dir_all(&d)?;
        // SAFETY: plain syscalls; the descriptor is owned from here on.
        let mut f = unsafe { let fd = File::from_raw_fd(check(libc::inotify_init1(libc::IN_CLOEXEC))?); check(libc::inotify_add_watch(fd.as_raw_fd(), cstr(&d)?.as_ptr(), libc::IN_CLOSE_WRITE | libc::IN_MOVED_TO))?; fd };
        let mut b = [0u8; 4096];
        loop {
            for e in fs::read_dir(&d)?.flatten() { let n = e.file_name(); let _ = fs::remove_file(e.path()); self.wish(&n.to_string_lossy()); }
            let _ = f.read(&mut b)?;
        }
    }
    fn written(&self, path: &Path, pid: i32) {
        if !self.watch.iter().any(|w| path.starts_with(w)) { return; }
        let Ok(f) = File::open(path) else { return };
        self.burst(&f, path, pid);
        match self.scan.quick(f, path) {
            Ok((l, Some(r))) if l > Level::Clean => self.act(r),
            // Known already, but under another path: an app moves once while Android installs it.
            Ok((Level::Malicious, None)) if !self.relabelled(path) => { if let Ok(r) = self.scan.scan(path) { if r.level == Level::Malicious { self.act(r); } } }
            _ => {}
        }
    }
    /// Android resets the labels of an app as the last step of installing it, so a block is put back when that happens.
    /// Says whether the file is one that should be blocked.
    fn relabelled(&self, path: &Path) -> bool {
        let l = self.blocked.lock().unwrap(); let ours = l.iter().any(|b| b.path == path);
        if let (true, Some(k)) = (ours, &self.lock) { let _ = k.block(path); }
        ours
    }
    /// Ransomware rewrites many files as random-looking data in a hurry. Freeze it, ask the user later.
    fn burst(&self, f: &File, path: &Path, pid: i32) {
        const PACKED: &[&str] = &["zip", "gz", "jpg", "jpeg", "png", "webp", "mp4", "mkv", "mp3", "ogg", "apk", "pdf", "7z", "xz", "heic", "m4a", "gguf", "part", "tmp"];
        if pid <= 1 || path.extension().is_some_and(|e| PACKED.contains(&&e.to_string_lossy().to_lowercase()[..])) { return; }
        let mut b = vec![0; 16384];
        let Ok(n) = (&*f).read(&mut b) else { return };
        let _ = io::Seek::rewind(&mut &*f);
        if n < 4096 || reef::entropy(&b[..n]) < 7.9 { return; }
        let mut m = self.bursts.lock().unwrap();
        m.retain(|_, q| q.back().is_some_and(|t| t.elapsed() < Duration::from_secs(10)));
        let q = m.entry(pid).or_default();
        q.push_back(Instant::now());
        while q.front().is_some_and(|t| t.elapsed() > Duration::from_secs(10)) { q.pop_front(); }
        if q.len() == 20 {
            let exe = fs::read_link(format!("/proc/{pid}/exe")).unwrap_or_default();
            // SAFETY: plain syscall.
            unsafe { libc::kill(pid, libc::SIGSTOP) };
            self.say("frozen", json!({ "pid": pid, "program": exe, "why": "It was scrambling many files very quickly, the way ransomware does." }));
        }
    }
    fn status(&self, mode: &str) {
        let (rules, prints) = self.scan.counts();
        let _ = fs::write(self.state.join("status.json"), json!({ "mode": mode, "blocks": self.lock.is_some(), "rules": rules, "fingerprints": prints, "pid": std::process::id(), "watching": self.watch }).to_string());
        self.say("started", json!({ "mode": mode, "rules": rules, "fingerprints": prints }));
    }
}
fn cstr(p: &Path) -> io::Result<CString> { CString::new(p.as_os_str().as_bytes()).map_err(io::Error::other) }
fn check(r: i32) -> io::Result<i32> { if r < 0 { Err(io::Error::last_os_error()) } else { Ok(r) } }

/// Ask the kernel to hold every program start on these filesystems until we answer.
fn fanotify(mounts: &[PathBuf]) -> io::Result<OwnedFd> {
    // SAFETY: plain syscalls with valid arguments; the descriptor is owned from here on.
    unsafe {
        let fd = OwnedFd::from_raw_fd(check(libc::fanotify_init(libc::FAN_CLASS_CONTENT | libc::FAN_CLOEXEC, (libc::O_RDONLY | libc::O_LARGEFILE | libc::O_CLOEXEC) as _))?);
        for m in mounts { check(libc::fanotify_mark(fd.as_raw_fd(), libc::FAN_MARK_ADD | libc::FAN_MARK_FILESYSTEM, libc::FAN_OPEN_EXEC_PERM | libc::FAN_CLOSE_WRITE, libc::AT_FDCWD, cstr(m)?.as_ptr()))?; }
        Ok(fd)
    }
}
fn guard(c: &Ctx, fd: RawFd) -> io::Result<()> {
    #[repr(align(8))] struct B([u8; 8192]);
    let mut b = B([0; 8192]);
    let me = std::process::id() as i32;
    loop {
        // SAFETY: the buffer is valid for its whole length.
        let n = unsafe { libc::read(fd, b.0.as_mut_ptr() as _, b.0.len()) };
        if n < 0 { let e = io::Error::last_os_error(); if matches!(e.raw_os_error(), Some(libc::EINTR | libc::EACCES | libc::ETXTBSY | libc::ENOENT | libc::EPERM)) { continue; } return Err(e); }
        let mut at = 0;
        while at + size_of::<libc::fanotify_event_metadata>() <= n as usize {
            // SAFETY: the kernel wrote whole, aligned event records into the buffer.
            let ev = unsafe { &*(b.0.as_ptr().add(at) as *const libc::fanotify_event_metadata) };
            if ev.vers != libc::FANOTIFY_METADATA_VERSION { return Err(io::Error::other("kernel uses a different fanotify version")); }
            if ev.event_len == 0 { break; }
            at += ev.event_len as usize;
            if ev.fd < 0 { continue; }
            // SAFETY: the event hands us ownership of this descriptor.
            let f = unsafe { File::from_raw_fd(ev.fd) };
            let path = fs::read_link(format!("/proc/self/fd/{}", ev.fd)).unwrap_or_default();
            if ev.mask & libc::FAN_OPEN_EXEC_PERM != 0 {
                let verdict = if ev.pid == me { Ok((Level::Clean, None)) } else { f.try_clone().and_then(|f| c.scan.quick(f, &path)) };
                // A file we cannot read is allowed: a broken scanner must never brick the phone.
                let deny = matches!(verdict, Ok((Level::Malicious, _)));
                let resp = libc::fanotify_response { fd: ev.fd, response: if deny { libc::FAN_DENY } else { libc::FAN_ALLOW } };
                // SAFETY: writes one plain struct.
                unsafe { libc::write(fd, &resp as *const _ as _, size_of::<libc::fanotify_response>()) };
                if deny { c.say("blocked", json!({ "path": path, "pid": ev.pid })); if let Ok((_, Some(r))) = verdict { c.act(r); } }
            } else if ev.pid != me { c.written(&path, ev.pid); }
        }
    }
}

/// Fallback for kernels without fanotify: watch the folders where files arrive.
fn inotify(c: &Ctx) -> io::Result<()> {
    // SAFETY: plain syscall; descriptor owned below.
    let fd = unsafe { OwnedFd::from_raw_fd(check(libc::inotify_init1(libc::IN_CLOEXEC))?) };
    let mut dirs: HashMap<i32, PathBuf> = HashMap::new();
    let mask = libc::IN_CLOSE_WRITE | libc::IN_MOVED_TO | libc::IN_CREATE | libc::IN_DELETE_SELF | libc::IN_ATTRIB;
    let add = |dirs: &mut HashMap<i32, PathBuf>, root: &Path, scan: bool| {
        let mut todo = vec![root.to_path_buf()];
        while let Some(d) = todo.pop() {
            let Ok(p) = cstr(&d) else { continue };
            // SAFETY: valid C string.
            let w = unsafe { libc::inotify_add_watch(fd.as_raw_fd(), p.as_ptr(), mask | libc::IN_ONLYDIR | libc::IN_DONT_FOLLOW) };
            if w < 0 { continue; }
            dirs.insert(w, d.clone());
            for e in fs::read_dir(&d).into_iter().flatten().flatten() {
                match e.file_type() { Ok(t) if t.is_dir() => todo.push(e.path()), Ok(t) if t.is_file() && scan => c.written(&e.path(), 0), _ => {} }
            }
        }
    };
    for w in &c.watch { add(&mut dirs, w, false); }
    let mut f = File::from(fd.try_clone()?);
    let mut b = vec![0u8; 65536];
    // Apps that Android streams while they install are mounted later, which sends no event. A look every ten minutes finds them.
    const LOOK: Duration = Duration::from_secs(600);
    let (mut last, mut lost) = (Instant::now(), false);
    // The kernel tells us about a new label just before it takes effect, so blocked files are looked at again a little later.
    let mut again: Vec<(Instant, PathBuf)> = vec![];
    loop {
        if lost || last.elapsed() >= LOOK { for w in c.watch.iter().filter(|w| lost || w.starts_with("/data/app")) { add(&mut dirs, w, true); } (last, lost) = (Instant::now(), false); }
        again.retain(|(t, p)| { let due = *t <= Instant::now(); if due { c.relabelled(p); } !due });
        let wait = again.iter().map(|(t, _)| t.saturating_duration_since(Instant::now())).min().unwrap_or(LOOK).min(LOOK.saturating_sub(last.elapsed()));
        let mut p = libc::pollfd { fd: f.as_raw_fd(), events: libc::POLLIN, revents: 0 };
        // SAFETY: one valid pollfd.
        if unsafe { libc::poll(&mut p, 1, wait.as_millis() as i32 + 1) } <= 0 { continue; }
        let n = f.read(&mut b)?;
        let mut i = 0;
        while i + 16 <= n {
            let g = |k: usize| u32::from_ne_bytes(b[i + k..i + k + 4].try_into().unwrap());
            let (wd, m, len) = (g(0) as i32, g(4), g(12) as usize);
            let name = b[i + 16..i + 16 + len].split(|&x| x == 0).next().unwrap_or(&[]).to_vec();
            i += 16 + len;
            if m & libc::IN_Q_OVERFLOW != 0 { lost = true; continue; }
            if m & libc::IN_IGNORED != 0 { dirs.remove(&wd); continue; }
            let Some(d) = dirs.get(&wd) else { continue };
            let p = d.join(std::ffi::OsStr::from_bytes(&name));
            if m & libc::IN_ISDIR != 0 { if m & (libc::IN_CREATE | libc::IN_MOVED_TO) != 0 { add(&mut dirs, &p, true); } }
            else if m & (libc::IN_CLOSE_WRITE | libc::IN_MOVED_TO) != 0 { c.written(&p, 0); }
            else if m & libc::IN_ATTRIB != 0 { if c.relabelled(&p) { for ms in [200, 3000] { again.push((Instant::now() + Duration::from_millis(ms), p.clone())); } } }
        }
    }
}

fn main() {
    if let Err(e) = run() { eprintln!("keel: {e}"); std::process::exit(1); }
}
fn run() -> io::Result<()> {
    let a: Vec<String> = std::env::args().collect();
    let all = |k: &str| -> Vec<PathBuf> { a.windows(2).filter(|w| w[0] == k).map(|w| w[1].clone().into()).collect() };
    let once = all("--scan");
    if !once.is_empty() {
        let s = Scanner::new(None).map_err(io::Error::other)?;
        let p = reef::Progress::default();
        for r in s.scan_tree(&once, &p) { println!("{}", serde_json::to_string(&r)?); }
        eprintln!("{} files, {} MB, {} unreadable", p.done.into_inner(), p.bytes.into_inner() >> 20, p.skipped.into_inner());
        return Ok(());
    }
    let (state, watch, mounts) = (all("--state").pop().unwrap_or("/data/keel".into()), all("--watch"), all("--mount"));
    if watch.is_empty() { println!("keel --scan PATH\nkeel --watch DIR [--watch DIR] [--mount DIR] [--state DIR]"); return Ok(()); }
    // Android starts services with a private file mode, but Reef has to read the status and the log. Quarantine stays closed.
    // SAFETY: plain syscall.
    unsafe { libc::umask(0o022) };
    fs::create_dir_all(state.join("db"))?; fs::create_dir_all(state.join("vault"))?;
    fs::set_permissions(state.join("vault"), std::os::unix::fs::PermissionsExt::from_mode(0o700))?;
    let lock = lock::Lock::new(&state); let why = lock.as_ref().err().map(|e| e.to_string());
    let c = Arc::new(Ctx { lock: lock.ok(), blocked: Default::default(), scan: Scanner::new(Some(&state.join("db"))).map_err(io::Error::other)?, vault: Vault::open(&state.join("vault"))?, log: Mutex::new(File::options().create(true).append(true).open(state.join("events.jsonl"))?), state, watch, bursts: Default::default() });
    if let Some(w) = why { c.say("fallback", json!({ "why": format!("files cannot be blocked in the kernel: {w}") })); }
    c.again();
    { let c = c.clone(); std::thread::spawn(move || if let Err(e) = c.wishes() { c.say("error", json!({ "path": "ask", "error": e.to_string() })); }); }
    if !mounts.is_empty() {
        match fanotify(&mounts) {
            Ok(fd) => {
                c.status("kernel");
                // Several readers, so one large file cannot hold up every other program start.
                let hs: Vec<_> = (0..4).map(|_| { let (c, fd) = (c.clone(), fd.as_raw_fd()); std::thread::spawn(move || guard(&c, fd)) }).collect();
                for h in hs { h.join().map_err(|_| io::Error::other("guard thread died"))??; }
                return Ok(());
            }
            Err(e) => c.say("fallback", json!({ "why": format!("this kernel cannot hold program starts: {e}") })),
        }
    }
    c.status("watch");
    inotify(&c)
}
