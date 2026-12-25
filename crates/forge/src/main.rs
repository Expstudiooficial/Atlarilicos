//! The Forge service. Init starts it as root with a security label that can reach nothing but its own folder.
//! It keeps a small Linux system with compilers under /data/forge and runs each job in it as a user of its own.
use forge::{lang, wire::*};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::{ffi::CString, fs, io::{self, Read, Write}, os::{fd::{AsRawFd, FromRawFd, OwnedFd, RawFd}, unix::{fs::{chown, DirBuilderExt, OpenOptionsExt, PermissionsExt}, net::{UnixListener, UnixStream}}}, path::{Component, Path, PathBuf}, sync::{Arc, Mutex}, time::{Duration, Instant}};

/// Users that nothing else on Android has: one owns nothing but its folder.
const FIRST: u32 = 2_000_100_000; const BOXES: u32 = 50_000;
fn fail(m: impl Into<String>) -> io::Error { io::Error::other(m.into()) }
fn os(n: i32) -> io::Result<i32> { if n < 0 { Err(io::Error::last_os_error()) } else { Ok(n) } }
fn c(s: &str) -> CString { CString::new(s.replace('\0', "")).unwrap() }

struct Forge { live: Mutex<std::collections::HashMap<u32, u32>>, dir: PathBuf, busy: Mutex<()>, mounted: Mutex<bool> }
impl Forge {
    fn root(&self) -> PathBuf { self.dir.join("root") }
    fn home(&self, uid: u32) -> PathBuf { self.root().join(format!("home/b{uid}")) }
    fn ready(&self) -> bool { self.root().join("bin/busybox").exists() }
    fn state(&self) -> Value {
        let r = self.root(); let has = |p: &str| r.join(p).symlink_metadata().is_ok();
        let mut s: libc::statvfs = unsafe { std::mem::zeroed() }; let free = if unsafe { libc::statvfs(c(&self.dir.to_string_lossy()).as_ptr(), &mut s) } == 0 { s.f_bavail as u64 * s.f_frsize as u64 } else { 0 };
        json!({ "base": self.ready(), "url": lang::BASE.url, "size": lang::BASE.size, "free": free, "languages": lang::LANGS.iter().filter(|l| self.ready() && has(l.probe)).map(|l| l.id).collect::<Vec<_>>(), "extra": lang::EXTRA.iter().filter(|e| has(&format!("usr/bin/{}", e.id))).map(|e| e.id).collect::<Vec<_>>() })
    }
    /// Unpacks the base system, but only the exact file this version of Forge knows.
    fn base(&self, tgz: &[u8]) -> io::Result<()> {
        let sum: String = Sha256::digest(tgz).iter().map(|b| format!("{b:02x}")).collect(); if sum != lang::BASE.sha256 { return Err(fail("The download is not the file Forge expects")); }
        let _one = self.busy.lock().unwrap(); if self.ready() { return Ok(()); }
        let new = self.dir.join("root.new"); if new.exists() { fs::remove_dir_all(&new)?; } fs::DirBuilder::new().mode(0o755).create(&new)?;
        let mut t = tar::Archive::new(flate2::read::GzDecoder::new(tgz)); t.set_preserve_permissions(true); t.set_preserve_mtime(false);
        for e in t.entries()? { let mut e = e?; if matches!(e.header().entry_type(), tar::EntryType::Char | tar::EntryType::Block) { continue; } if !e.unpack_in(&new)? { return Err(fail("The base system has a file outside its folder")); } }
        // Nobody's folder may be listed, and there is no shared place to leave things for another job.
        fs::set_permissions(new.join("home"), fs::Permissions::from_mode(0o711))?; fs::set_permissions(new.join("tmp"), fs::Permissions::from_mode(0o755))?; fs::set_permissions(new.join("var/tmp"), fs::Permissions::from_mode(0o755))?;
        for f in ["null", "zero", "full", "random", "urandom", "tty"] { fs::write(new.join("dev").join(f), "")?; } fs::create_dir(new.join("dev/pts"))?; std::os::unix::fs::symlink("pts/ptmx", new.join("dev/ptmx"))?;
        fs::rename(&new, self.root())
    }
    /// Programs expect these. They are borrowed from the phone inside this service's own view of the file system.
    fn mounts(&self) -> io::Result<()> {
        let mut m = self.mounted.lock().unwrap(); if *m { return Ok(()); } fs::set_permissions(self.root(), fs::Permissions::from_mode(0o755))?;
        for f in ["dev/null", "dev/zero", "dev/full", "dev/random", "dev/urandom", "dev/tty", "proc"] {
            let (a, b) = (c(&format!("/{f}")), c(&self.root().join(f).to_string_lossy())); os(unsafe { libc::mount(a.as_ptr(), b.as_ptr(), std::ptr::null(), libc::MS_BIND, std::ptr::null()) }).map_err(|e| fail(format!("{f} could not be prepared: {e}")))?;
        }
        // Terminals of its own, so programs here never see the ones Android uses.
        let (n, at, o) = (c("devpts"), c(&self.root().join("dev/pts").to_string_lossy()), c("newinstance,ptmxmode=0666,mode=0600,max=64")); os(unsafe { libc::mount(n.as_ptr(), at.as_ptr(), n.as_ptr(), libc::MS_NOSUID | libc::MS_NOEXEC, o.as_ptr() as _) }).map_err(|e| fail(format!("Terminals could not be prepared: {e}")))?;
        *m = true; Ok(())
    }
    /// A folder for one app's jobs. Its owner is the only user who may look inside.
    fn open_box(&self, n: u32) -> io::Result<(u32, PathBuf)> {
        if n >= BOXES { return Err(fail("That box number is too high")); } let uid = FIRST + n; let h = self.home(uid);
        if !h.exists() { fs::DirBuilder::new().mode(0o700).create(&h)?; chown(&h, Some(uid), Some(uid))?; } Ok((uid, h))
    }
    /// A box's own /tmp. It lies where no box can reach the way to it, so nobody can bend that way with a link.
    /// Removes the box's /tmp. A program that was just told to end can still write for a moment, so this tries again.
    fn empty(&self, uid: u32) { let p = self.dir.join("tmp").join(format!("b{uid}")); for _ in 0..20 { if fs::remove_dir_all(&p).is_ok() || !p.exists() { return; } std::thread::sleep(std::time::Duration::from_millis(50)); } }
    fn tmp(&self, uid: u32) -> io::Result<PathBuf> { let d = self.dir.join("tmp"); if !d.exists() { fs::DirBuilder::new().mode(0o700).create(&d)?; } let p = d.join(format!("b{uid}")); if !p.exists() { fs::DirBuilder::new().mode(0o700).create(&p)?; chown(&p, Some(uid), Some(uid))?; } Ok(p) }
    fn inside(&self, home: &Path, rel: &str) -> io::Result<PathBuf> { let p = Path::new(rel); if rel.is_empty() || rel.len() > 500 || p.components().any(|x| !matches!(x, Component::Normal(_))) { return Err(fail("File names may not leave their folder")); } Ok(home.join(p)) }
    fn dns(&self, servers: &Value) -> io::Result<()> { let s: String = servers.as_array().into_iter().flatten().filter_map(|x| x.as_str()?.parse::<std::net::IpAddr>().ok()).map(|a| format!("nameserver {a}\n")).collect(); let p = self.root().join("etc/resolv.conf"); fs::write(&p, if s.is_empty() { "nameserver 1.1.1.1\nnameserver 9.9.9.9\n".into() } else { s })?; fs::set_permissions(p, fs::Permissions::from_mode(0o644)) }
}

/// How a job runs.
struct Job { size: Option<[u16; 2]>, uid: u32, tmp: Option<PathBuf>, cwd: String, argv: Vec<String>, env: Vec<(String, String)>, label: &'static str, secs: u64, mem: u64, files: u64 }
const PATH: &str = "/usr/local/bin:/usr/bin:/bin:/usr/lib/jvm/java-21-openjdk/bin:/usr/sbin:/sbin";

/// What no program in a box needs, and what holes in the kernel have been reached through before.
const NEVER: &[libc::c_long] = &[libc::SYS_bpf, libc::SYS_perf_event_open, libc::SYS_userfaultfd, libc::SYS_io_uring_setup, libc::SYS_io_uring_enter, libc::SYS_io_uring_register, libc::SYS_keyctl, libc::SYS_add_key, libc::SYS_request_key, libc::SYS_mount, libc::SYS_umount2, libc::SYS_pivot_root, libc::SYS_unshare, libc::SYS_setns, libc::SYS_kexec_load, libc::SYS_init_module, libc::SYS_finit_module, libc::SYS_delete_module, libc::SYS_ptrace, libc::SYS_process_vm_readv, libc::SYS_process_vm_writev, libc::SYS_swapon, libc::SYS_reboot, libc::SYS_acct, libc::SYS_quotactl, libc::SYS_open_by_handle_at, libc::SYS_name_to_handle_at, libc::SYS_move_mount, libc::SYS_fsopen, libc::SYS_open_tree, libc::SYS_kcmp, libc::SYS_chroot];
/// A small program the kernel runs before every system call: the list above answers "not allowed".
fn filter() -> Vec<libc::sock_filter> {
    const ARCH: u32 = if cfg!(target_arch = "aarch64") { 0xC000_00B7 } else { 0xC000_003E }; const NO: u32 = 0x0005_0000;
    let op = |code: u32, jt: u8, jf: u8, k: u32| libc::sock_filter { code: code as u16, jt, jf, k }; let (load, eq, ge, bit, ret) = (0x20, 0x15, 0x35, 0x45, 0x06);
    // On PC chips, 32-bit Windows programs need one 32-bit call: number 243 sets the thread's own pointer to its data. Every other one ends the program.
    let mut f = if cfg!(target_arch = "aarch64") { vec![op(load, 0, 0, 4), op(eq, 1, 0, ARCH), op(ret, 0, 0, 0x8000_0000)] } else { vec![op(load, 0, 0, 4), op(eq, 5, 0, ARCH), op(eq, 0, 2, 0x4000_0003), op(load, 0, 0, 0), op(eq, 1, 0, 243), op(ret, 0, 0, 0x8000_0000), op(ret, 0, 0, 0x7fff_0000)] };
    f.extend([op(load, 0, 0, 0), op(ge, 0, 1, 0x4000_0000), op(ret, 0, 0, NO | libc::EPERM as u32)]);
    for n in NEVER { f.extend([op(eq, 0, 1, *n as u32), op(ret, 0, 0, NO | libc::EPERM as u32)]); }
    // Programs fall back to the older call, whose flags can be read here: no new user namespaces.
    f.extend([op(eq, 0, 1, libc::SYS_clone3 as u32), op(ret, 0, 0, NO | libc::ENOSYS as u32), op(eq, 0, 3, libc::SYS_clone as u32), op(load, 0, 0, 16), op(bit, 0, 1, 0x1000_0000), op(ret, 0, 0, NO | libc::EPERM as u32), op(ret, 0, 0, 0x7fff_0000)]); f
}

/// Forks a child that locks itself in and becomes the program. Everything between fork and exec avoids allocating.
fn spawn(root: &Path, j: &Job) -> io::Result<(i32, [OwnedFd; 3])> {
    // A terminal is one thing for words both ways. Its other end belongs to the box's user alone.
    let tty = match j.size { None => None, Some(z) => { let m = os(unsafe { libc::open(c(&root.join("dev/pts/ptmx").to_string_lossy()).as_ptr(), libc::O_RDWR | libc::O_NOCTTY | libc::O_CLOEXEC) })?; let m = unsafe { OwnedFd::from_raw_fd(m) }; let (mut n, zero) = (0i32, 0i32); os(unsafe { libc::ioctl(m.as_raw_fd(), libc::TIOCSPTLCK as _, &zero) })?; os(unsafe { libc::ioctl(m.as_raw_fd(), libc::TIOCGPTN as _, &mut n) })?; resize(&m, z); chown(root.join(format!("dev/pts/{n}")), Some(j.uid), Some(j.uid))?; Some((m, c(&format!("/dev/pts/{n}")))) } };
    let pipe = || -> io::Result<(OwnedFd, OwnedFd)> { let mut p = [0; 2]; os(unsafe { libc::pipe2(p.as_mut_ptr(), libc::O_CLOEXEC) })?; Ok(unsafe { (OwnedFd::from_raw_fd(p[0]), OwnedFd::from_raw_fd(p[1])) }) };
    let ((ir, iw), (or, ow), (er, ew)) = (pipe()?, pipe()?, pipe()?);
    let tmp = j.tmp.as_ref().map(|t| (c(&t.to_string_lossy()), c(&root.join("tmp").to_string_lossy()))); let (root, cwd, label) = (c(&root.to_string_lossy()), c(&j.cwd), c(j.label)); let argv: Vec<_> = j.argv.iter().map(|a| c(a)).collect(); let env: Vec<_> = j.env.iter().map(|(k, v)| c(&format!("{k}={v}"))).collect();
    // The program's full path is found here, since the child may not allocate.
    let prog: Vec<_> = if j.argv[0].contains('/') { vec![c(&j.argv[0])] } else { PATH.split(':').map(|d| c(&format!("{d}/{}", j.argv[0]))).collect() };
    let (mut av, mut ev): (Vec<_>, Vec<_>) = (argv.iter().map(|a| a.as_ptr()).collect(), env.iter().map(|a| a.as_ptr()).collect()); av.push(std::ptr::null()); ev.push(std::ptr::null());
    let selinux = Path::new("/sys/fs/selinux/enforce").exists(); let attr = c("/proc/thread-self/attr/current"); let uid = j.uid; let caps = uid == 0;
    let lims = [(libc::RLIMIT_CORE, 0), (libc::RLIMIT_CPU, j.secs), (libc::RLIMIT_FSIZE, j.files), (libc::RLIMIT_NPROC, 400), (libc::RLIMIT_NOFILE, 1024)]; let bpf = filter(); let guard = libc::sock_fprog { len: bpf.len() as u16, filter: bpf.as_ptr() as *mut _ };
    let pid = os(unsafe { libc::fork() })?;
    if pid == 0 { unsafe {
        // SAFETY: only async-signal-safe calls until exec, and _exit on any failure.
        let die = |m: &[u8]| -> ! { libc::write(2, m.as_ptr() as _, m.len()); libc::_exit(126) };
        libc::setsid(); if tty.is_none() && (libc::dup2(ir.as_raw_fd(), 0) < 0 || libc::dup2(ow.as_raw_fd(), 1) < 0 || libc::dup2(ew.as_raw_fd(), 2) < 0) { libc::_exit(126) }
        for fd in 3..1024 { libc::close(fd); }
        let mut set: libc::sigset_t = std::mem::zeroed(); libc::sigemptyset(&mut set); libc::sigprocmask(libc::SIG_SETMASK, &set, std::ptr::null_mut()); for n in 1..32 { libc::signal(n, libc::SIG_DFL); }
        let at = if selinux { libc::open(attr.as_ptr(), libc::O_WRONLY) } else { -1 }; if selinux && at < 0 { die(b"The sandbox could not be labelled\n") }
        // Every box sees a /tmp of its own. The change holds for this program and its children only.
        if let Some((a, b)) = &tmp { if libc::unshare(libc::CLONE_NEWNS) < 0 || libc::mount(a.as_ptr(), b.as_ptr(), std::ptr::null(), libc::MS_BIND, std::ptr::null()) < 0 { die(b"The sandbox got no folder for temporary files\n") } }
        if libc::chroot(root.as_ptr()) < 0 || libc::chdir(cwd.as_ptr()) < 0 { die(b"The sandbox could not be entered\n") }
        if !caps { for (r, v) in lims { let l = libc::rlimit { rlim_cur: v as _, rlim_max: v as _ }; libc::setrlimit(r as _, &l); } libc::nice(5); }
        if let Some((_, name)) = &tty { let t = libc::open(name.as_ptr(), libc::O_RDWR); if t < 0 || libc::ioctl(t, libc::TIOCSCTTY as _, 0) < 0 { die(b"The terminal could not be opened\n") } for i in 0..3 { libc::dup2(t, i); } if t > 2 { libc::close(t); } }
        libc::umask(if caps { 0o022 } else { 0o077 });
        if !caps {
            for cap in 0..64 { libc::prctl(libc::PR_CAPBSET_DROP, cap, 0, 0, 0); }
            if libc::setgroups(0, std::ptr::null()) < 0 || libc::setresgid(uid, uid, uid) < 0 || libc::setresuid(uid, uid, uid) < 0 || libc::setuid(0) == 0 { die(b"The sandbox could not change user\n") }
        }
        // The label is what keeps the program away from the rest of the phone, so without it nothing runs.
        if selinux { let b = label.as_bytes(); if libc::write(at, b.as_ptr() as _, b.len()) != b.len() as isize { die(b"The sandbox could not be labelled\n") } libc::close(at); }
        if libc::prctl(libc::PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) < 0 { die(b"The sandbox could not be locked\n") }
        if !caps && libc::prctl(libc::PR_SET_SECCOMP, 2, &guard as *const _, 0, 0) < 0 { die(b"The sandbox could not be guarded\n") }
        for p in &prog { libc::execve(p.as_ptr(), av.as_ptr(), ev.as_ptr()); }
        die(b"That program is not installed\n")
    } }
    drop((ir, ow, ew)); Ok((pid, match tty { Some((m, _)) => [m.try_clone()?, m, er], None => [iw, or, er] }))
}
fn resize(m: &impl AsRawFd, [cols, rows]: [u16; 2]) { let w = libc::winsize { ws_row: rows.clamp(1, 1000), ws_col: cols.clamp(1, 1000), ws_xpixel: 0, ws_ypixel: 0 }; unsafe { libc::ioctl(m.as_raw_fd(), libc::TIOCSWINSZ as _, &w); } }
/// Ends every program a box still has running, however it hid.
fn sweep(uid: u32) { if uid < FIRST { return; } unsafe { let p = libc::fork(); if p == 0 { if libc::setresuid(uid, uid, uid) == 0 { libc::kill(-1, libc::SIGKILL); } libc::_exit(0) } if p > 0 { libc::waitpid(p, std::ptr::null_mut(), 0); } } }
/// Memory used by all programs of one user, in bytes.
fn memory(uid: u32) -> u64 { use std::os::unix::fs::MetadataExt; fs::read_dir("/proc").into_iter().flatten().flatten().filter(|e| e.file_name().to_string_lossy().bytes().all(|b| b.is_ascii_digit()) && e.metadata().is_ok_and(|m| m.uid() == uid)).filter_map(|e| fs::read_to_string(e.path().join("statm")).ok()?.split(' ').nth(1)?.parse::<u64>().ok()).sum::<u64>() * 4096 }

/// Runs one program and carries its words both ways until it ends, breaks a limit or the app hangs up.
fn drive(f: &Forge, s: &UnixStream, j: &Job, max: u64) -> io::Result<Value> {
    let (pid, [input, out, err]) = spawn(&f.root(), j)?; let start = Instant::now(); let mut input = Some(fs::File::from(input));
    let fds: [RawFd; 3] = [out.as_raw_fd(), err.as_raw_fd(), s.as_raw_fd()]; let mut open = [true, true, true]; let (mut b, mut sent, mut why, mut looked) = (vec![0u8; 64 << 10], 0u64, "", Instant::now()); let mut w = s; let mut status = 0; let mut gone = false; let mut last = Instant::now();
    unsafe { libc::fcntl(input.as_ref().unwrap().as_raw_fd(), libc::F_SETFL, libc::O_NONBLOCK); }
    let mut queue: std::collections::VecDeque<u8> = Default::default(); let mut eof = false;
    loop {
        let mut p = [0, 1, 2].map(|i| libc::pollfd { fd: if open[i] { fds[i] } else { -1 }, events: libc::POLLIN, revents: 0 }); unsafe { libc::poll(p.as_mut_ptr(), 3, if open[0] || open[1] || gone { 100 } else { 3 }) };
        for (i, kind) in [(0, OUT), (1, ERR)] { if p[i].revents != 0 { let n = unsafe { libc::read(fds[i], b.as_mut_ptr() as _, b.len()) }; if n < 0 && io::Error::last_os_error().kind() == io::ErrorKind::WouldBlock { continue; } if n <= 0 { open[i] = false; } else { sent += n as u64; last = Instant::now(); if sent > max { why = "It printed too much"; } else { send(&mut w, kind, &b[..n as usize])?; } } } }
        if p[2].revents != 0 { match recv(&mut w) { Ok((DATA, d)) => queue.extend(d), Ok((DONE, _)) => if j.size.is_some() { queue.push_back(4) } else { eof = true }, Ok((SIZE, d)) if d.len() == 4 => if let (Some(i), true) = (&input, j.size.is_some()) { resize(i, [u16::from_be_bytes([d[0], d[1]]), u16::from_be_bytes([d[2], d[3]])]) }, _ => { why = "Stopped"; open[2] = false; } } }
        if let Some(i) = &mut input { while !queue.is_empty() { let (a, _) = queue.as_slices(); match i.write(a) { Ok(n) if n > 0 => { queue.drain(..n); } Err(e) if e.kind() == io::ErrorKind::WouldBlock => break, _ => { queue.clear(); eof = true; } } } if eof && queue.is_empty() { input = None; } }
        if !gone && unsafe { libc::waitpid(pid, &mut status, libc::WNOHANG) } == pid { gone = true; last = Instant::now(); }
        if start.elapsed().as_secs() >= j.secs { why = "It took too long"; }
        if j.uid != 0 && looked.elapsed() > Duration::from_millis(400) { looked = Instant::now(); if memory(j.uid) > j.mem { why = "It used too much memory"; sweep(j.uid); } }
        if !why.is_empty() { break; }
        // A child that keeps the pipe open may not keep the job open.
        if gone && (!open[0] && !open[1] || last.elapsed() > Duration::from_millis(500)) { break; }
    }
    unsafe { libc::kill(-pid, libc::SIGKILL); if !gone { libc::waitpid(pid, &mut status, 0); } }
    let code = if libc::WIFEXITED(status) { libc::WEXITSTATUS(status) } else { 128 + libc::WTERMSIG(status) };
    Ok(json!({ "code": if why.is_empty() { code } else { -1 }, "why": why, "ms": start.elapsed().as_millis() as u64 }))
}

fn serve(f: &Forge, mut s: UnixStream) -> io::Result<Value> {
    s.set_read_timeout(Some(Duration::from_secs(60)))?; let (k, b) = recv(&mut s)?; if k != ASK { return Err(fail("Ask first")); } let q: Value = serde_json::from_slice(&b).map_err(|e| fail(e.to_string()))?;
    let list = |k: &str| -> Vec<String> { q[k].as_array().into_iter().flatten().filter_map(|x| x.as_str().map(String::from)).collect() }; let num = |k: &str, d: u64, top: u64| q[k].as_u64().unwrap_or(d).min(top);
    let body = |s: &mut UnixStream, top: usize| -> io::Result<Vec<u8>> { let mut v = vec![]; loop { match recv(s)? { (DATA, d) => { if v.len() + d.len() > top { return Err(fail("That file is too big")); } v.extend(d) } (DONE, _) => return Ok(v), _ => return Err(fail("The file stopped halfway")) } } };
    let cmd = q["cmd"].as_str().unwrap_or(""); if cmd == "state" { return Ok(f.state()); }
    if cmd == "base" { let b = body(&mut s, 16 << 20)?; f.base(&b)?; f.mounts()?; return Ok(f.state()); }
    if !f.ready() { return Err(fail("The compilers are not set up yet")); } f.mounts()?;
    let n = q["box"].as_u64().unwrap_or(u64::MAX).min(u32::MAX as u64) as u32;
    match cmd {
        "add" | "drop" => {
            let _one = f.busy.lock().unwrap(); f.dns(&q["dns"])?;
            // Any copy of Alpine's server will do: what it sends is checked against Alpine's own keys.
            let from = q["from"].as_str().unwrap_or(lang::SERVER).trim_end_matches('/'); if !(from.starts_with("https://") || from.starts_with("http://")) || from.len() > 200 || !from.bytes().all(|b| b.is_ascii_alphanumeric() || b"._-:/".contains(&b)) { return Err(fail("That is not the address of a package server")); }
            let v = lang::BASE.url.split('/').find(|p| p.starts_with("v3")).unwrap_or("edge"); fs::write(f.root().join("etc/apk/repositories"), format!("{from}/{v}/main\n{from}/{v}/community\n"))?;
            // Names only: no options, addresses or files. Alpine signs what it hands out, and the installer checks that.
            let more = list("packages"); if more.len() > 50 || more.iter().any(|p| p.len() > 80 || !p.bytes().next().is_some_and(|b| b.is_ascii_alphanumeric()) || !p.bytes().all(|b| b.is_ascii_alphanumeric() || b"._+-".contains(&b))) { return Err(fail("That is not a package name")); }
            let mut p: Vec<&str> = vec![]; for id in list("what") { if let Some(l) = lang::find(&id) { p.extend(l.packages) } else if let Some(e) = lang::EXTRA.iter().find(|e| e.id == id) { p.extend(e.package.split(' ')) } else { return Err(fail(format!("Forge does not know {id}"))); } }
            p.extend(more.iter().map(String::as_str)); if p.is_empty() { return Err(fail("Nothing to do")); } p.sort(); p.dedup();
            if cmd == "drop" { let keep: Vec<&str> = lang::LANGS.iter().filter(|l| f.root().join(l.probe).exists() && !list("what").iter().any(|w| w == l.id)).flat_map(|l| l.packages.iter().copied()).collect(); p.retain(|x| !keep.contains(x)); if p.is_empty() { return Err(fail("Another language still needs these files")); } }
            let argv: Vec<String> = ["/sbin/apk", if cmd == "add" { "add" } else { "del" }, "--no-interactive", "--update-cache", "--no-cache"].iter().filter(|a| cmd == "add" || !a.contains("cache")).map(|a| a.to_string()).chain(p.iter().map(|x| x.to_string())).collect();
            let r = drive(f, &s, &Job { size: None, uid: 0, tmp: None, cwd: "/".into(), argv, env: vec![("PATH".into(), PATH.into()), ("HOME".into(), "/root".into())], label: "u:r:forge_install:s0", secs: 3600, mem: u64::MAX, files: u64::MAX }, 8 << 20)?;
            if r["code"] != 0 { return Err(fail(if r["why"] == "" { "The installer could not finish. Check the internet connection".into() } else { r["why"].as_str().unwrap_or("").to_string() })); } Ok(f.state())
        }
        "put" => {
            let (uid, h) = f.open_box(n)?; let p = f.inside(&h, q["path"].as_str().unwrap_or(""))?;
            // The file is opened with the box's rights and then filled through that one handle.
            let mut o = as_user(uid, || { if let Some(d) = p.parent() { fs::create_dir_all(d)?; } if p.symlink_metadata().is_ok() { fs::remove_file(&p)?; } fs::OpenOptions::new().write(true).create_new(true).mode(if q["exec"] == true { 0o700 } else { 0o600 }).open(&p) })?; let mut n = 0u64;
            loop { match recv(&mut s)? { (DATA, d) => { n += d.len() as u64; if n > 4 << 30 { return Err(fail("That file is too big")); } o.write_all(&d)? } (DONE, _) => return Ok(json!(n)), _ => return Err(fail("The file stopped halfway")) } }
        }
        "get" => { let (uid, h) = f.open_box(n)?; let p = f.inside(&h, q["path"].as_str().unwrap_or(""))?; let mut i = as_user(uid, || { if !fs::metadata(&p)?.is_file() { return Err(fail("That is not a file")); } fs::File::open(&p) })?; let (mut b, mut n) = (vec![0; 256 << 10], 0u64); loop { let x = i.read(&mut b)?; if x == 0 { return Ok(json!(n)); } n += x as u64; send(&mut s, OUT, &b[..x])?; } }
        "remove" => { let (uid, h) = f.open_box(n)?; let p = f.inside(&h, q["path"].as_str().unwrap_or(""))?; as_user(uid, || if p.symlink_metadata()?.is_dir() { fs::remove_dir_all(&p) } else { fs::remove_file(&p) })?; Ok(Value::Null) }
        "list" => { let (uid, h) = f.open_box(n)?; let h = match q["path"].as_str().unwrap_or("") { "" => h, p => f.inside(&h, p)? }; Ok(as_user(uid, || Ok(json!(fs::read_dir(&h)?.flatten().map(|e| json!({ "name": e.file_name().to_string_lossy(), "size": e.metadata().map_or(0, |m| m.len()), "dir": e.path().is_dir() })).collect::<Vec<_>>())))?) }
        "wipe" => { let (uid, h) = f.open_box(n)?; sweep(uid); f.empty(uid); fs::remove_dir_all(&h)?; Ok(Value::Null) }
        "run" => {
            let (uid, h) = f.open_box(n)?; let argv = list("argv"); if argv.is_empty() || argv.len() > 500 || argv.iter().any(|a| a.len() > 100_000) { return Err(fail("Nothing to run")); } if q["net"] == true { f.dns(&q["dns"])?; }
            let at = format!("/home/b{uid}"); let tmp = h.join(".tmp"); as_user(uid, || { if !tmp.exists() { fs::create_dir(&tmp)?; } Ok(()) })?;
            let mut env: Vec<(String, String)> = [("PATH", PATH.to_string()), ("HOME", at.clone()), ("TMPDIR", format!("{at}/.tmp")), ("LANG", "C.UTF-8".into()), ("TERM", if q["tty"].is_array() { "xterm-256color" } else { "dumb" }.into()), ("SHELL", "/bin/sh".into()), ("PYTHONUNBUFFERED", "1".into()), ("GOCACHE", format!("{at}/.go")), ("GOFLAGS", "-buildvcs=false".into()), ("ZIG_GLOBAL_CACHE_DIR", format!("{at}/.zig")), ("CARGO_HOME", format!("{at}/.cargo")), ("ATLARILIC", "1".into())].map(|(k, v)| (k.to_string(), v)).to_vec();
            if q["chip"] == true { if let Some(c) = chip() { env.push(("CHIP".into(), c)); } }
            for (k, v) in q["env"].as_object().into_iter().flatten().take(100) { if k.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_') && !k.starts_with("LD_") && k != "PATH" && k != "HOME" { env.push((k.clone(), v.as_str().unwrap_or("").into())); } }
            s.set_read_timeout(Some(Duration::from_secs(10)))?;
            let size = q["tty"].as_array().map(|z| [0, 1].map(|i| z.get(i).and_then(Value::as_u64).unwrap_or(80).min(1000) as u16)); let cwd = match q["cwd"].as_str().unwrap_or("") { "" => at, p => { f.inside(&h, p)?; format!("{at}/{p}") } };
            let own = { let mut l = f.live.lock().unwrap(); let own = f.tmp(uid)?; *l.entry(uid).or_insert(0) += 1; own }; struct Out<'a>(&'a Forge, u32); impl Drop for Out<'_> { fn drop(&mut self) { let mut l = self.0.live.lock().unwrap(); if let Some(n) = l.get_mut(&self.1) { *n -= 1; if *n == 0 { l.remove(&self.1); sweep(self.1); self.0.empty(self.1); } } } } let _out = Out(f, uid);
            drive(f, &s, &Job { size, uid, tmp: Some(own), cwd, argv, env, label: if q["net"] == true { "u:r:forge_box_net:s0" } else { "u:r:forge_box:s0" }, secs: num("secs", 60, 90 * 86_400), mem: num("mem", 1 << 30, 16 << 30), files: num("files", 512 << 20, 8 << 30) }, num("max", 16 << 20, u64::MAX))
        }
        "kill" => { let (uid, _) = f.open_box(n)?; sweep(uid); Ok(Value::Null) }
        _ => Err(fail("Forge does not know that")),
    }
}
/// Touches a box's files with the box's own rights, so a trick with links reaches nothing more than its owner could.
fn as_user<T>(uid: u32, f: impl FnOnce() -> io::Result<T>) -> io::Result<T> {
    // Raw calls change only this thread.
    unsafe { os(libc::syscall(libc::SYS_setfsgid, uid) as i32).ok(); libc::syscall(libc::SYS_setfsuid, uid); if libc::syscall(libc::SYS_setfsuid, -1i32) as u32 != uid { libc::syscall(libc::SYS_setfsuid, 0); return Err(fail("Could not change user")); } }
    let r = f(); unsafe { libc::syscall(libc::SYS_setfsuid, 0); libc::syscall(libc::SYS_setfsgid, 0); } r
}
/// What the chip can do, written as lines for the registry of Windows: the translator for ARM phones looks for them there. The kernel answers these questions for every program, with one answer that fits all cores.
#[cfg(target_arch = "aarch64")]
fn chip() -> Option<String> {
    // Without this sign the kernel does not answer, and asking would end the service.
    if unsafe { libc::getauxval(libc::AT_HWCAP) } & (1 << 11) == 0 { return None; }
    macro_rules! r { ($n:literal, $r:literal) => {{ let v: u64; unsafe { std::arch::asm!(concat!("mrs {}, ", $r), out(reg) v, options(nomem, nostack)); } format!("\"CP {}\"=hex(b):{}\n", $n, v.to_le_bytes().map(|b| format!("{b:02x}")).join(",")) }}; }
    Some([r!("4000", "S3_0_C0_C0_0"), r!("4020", "S3_0_C0_C4_0"), r!("4021", "S3_0_C0_C4_1"), r!("4022", "S3_0_C0_C4_2"), r!("4024", "S3_0_C0_C4_4"), r!("4025", "S3_0_C0_C4_5"), r!("4030", "S3_0_C0_C6_0"), r!("4031", "S3_0_C0_C6_1"), r!("4032", "S3_0_C0_C6_2"), r!("4033", "S3_0_C0_C6_3"), r!("4038", "S3_0_C0_C7_0"), r!("4039", "S3_0_C0_C7_1"), r!("403A", "S3_0_C0_C7_2"), r!("403B", "S3_0_C0_C7_3"), r!("5801", "S3_3_C0_C0_1"),].concat())
}
#[cfg(not(target_arch = "aarch64"))]
fn chip() -> Option<String> { None }

fn main() -> io::Result<()> {
    // Android starts services so that nobody else may read what they make. Here the programs in the sandbox have to.
    unsafe { libc::umask(0o022); }
    let a: Vec<String> = std::env::args().skip(1).collect(); let get = |k: &str| a.iter().position(|x| x == k).and_then(|i| a.get(i + 1)).cloned();
    let dir = PathBuf::from(get("--dir").unwrap_or("/data/forge".into())); fs::create_dir_all(&dir)?;
    // Before any thread starts: borrowed mounts stay private to this service.
    os(unsafe { libc::unshare(libc::CLONE_NEWNS) })?; os(unsafe { libc::mount(std::ptr::null(), c("/").as_ptr(), std::ptr::null(), libc::MS_REC | libc::MS_SLAVE, std::ptr::null()) })?;
    let l = match std::env::var("ANDROID_SOCKET_forge").ok().and_then(|x| x.parse().ok()) { Some(fd) => { let l = unsafe { UnixListener::from_raw_fd(fd) }; os(unsafe { libc::listen(fd, 16) })?; l } None => { let p = get("--socket").ok_or_else(|| fail("No socket"))?; let _ = fs::remove_file(&p); UnixListener::bind(p)? } };
    let f = Arc::new(Forge { live: Default::default(), dir, busy: Mutex::new(()), mounted: Mutex::new(false) });
    for s in l.incoming() { let Ok(s) = s else { continue }; let f = f.clone(); std::thread::spawn(move || { let Ok(mut w) = s.try_clone() else { return }; let r = serve(&f, s); let _ = send(&mut w, END, match r { Ok(v) => json!({ "ok": v }), Err(e) => json!({ "error": e.to_string() }) }.to_string().as_bytes()); let _ = w.shutdown(std::net::Shutdown::Write); let mut b = [0; 1024]; let _ = w.set_read_timeout(Some(Duration::from_secs(2))); while matches!(w.read(&mut b), Ok(n) if n > 0) {} }); }
    Ok(())
}
