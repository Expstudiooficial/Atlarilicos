//! Downloads what is needed, builds the phone's disk and starts it. The same code runs on Windows and Linux.
//! Google's emulator and base image come straight from Google and are never redistributed by this project.
use sha1::Digest;
use std::{fs::{self, File}, io::{self, Read}, path::{Path, PathBuf}, process::{Child, Command, Stdio}, sync::{atomic::{AtomicBool, Ordering::Relaxed}, Arc, Mutex}, time::{Duration, Instant}};

pub const VERSION: &str = env!("CARGO_PKG_VERSION");
const GOOGLE: &str = "https://dl.google.com/android/repository/";
const RELEASE: &str = match option_env!("ATLARILIC_RELEASE_URL") { Some(u) => u, None => "https://github.com/Expstudiooficial/Atlarilicos/releases/latest/download/" };
/// Set when the program is built for a release, so it accepts only that exact system.
const IMAGE_SHA256: Option<&str> = option_env!("ATLARILIC_IMAGE_SHA256");
const IMAGE_SIZE: Option<&str> = option_env!("ATLARILIC_IMAGE_SIZE");
const IMAGE: &str = concat!("atlarilic-", env!("CARGO_PKG_VERSION"), "-x86_64.img");

struct Part { name: &'static str, file: &'static str, url: &'static str, sum: &'static str, size: u64 }
#[cfg(windows)]
const PARTS: [Part; 3] = [
    Part { name: "Google's emulator", file: "emulator.zip", url: "emulator-windows_x64-16970787.zip", sum: "7599293267e61ce67423f87848ff8219da09258b", size: 456613348 },
    Part { name: "Google's connection tool", file: "tools.zip", url: "platform-tools_r37.0.3-win.zip", sum: "7fea85bc18d0480bc81d3603952d666f49496e5a", size: 8188601 },
    BASE];
#[cfg(not(windows))]
const PARTS: [Part; 1] = [BASE];
const BASE: Part = Part { name: "the virtual phone's parts from Google", file: "base.zip", url: "sys-img/android/x86_64-37.0_r06.zip", sum: "8842a57a6b146423debb46c1496a9c0986aa1b9e", size: 907680404 };

#[derive(Clone, Default)]
pub struct View { pub line: String, pub detail: String, pub part: f32 }
#[derive(Clone, Default)]
pub struct Ui { pub view: Arc<Mutex<View>>, pub stop: Arc<AtomicBool> }
impl Ui {
    pub fn say(&self, line: &str) { let mut v = self.view.lock().unwrap(); v.line = line.into(); v.detail.clear(); v.part = 0.0; }
    fn step(&self, done: u64, all: u64, detail: String) -> io::Result<()> { let mut v = self.view.lock().unwrap(); v.part = done as f32 / all.max(1) as f32; v.detail = detail; if self.stop.load(Relaxed) { Err(fail("Stopped")) } else { Ok(()) } }
}
pub fn fail(m: impl Into<String>) -> io::Error { io::Error::other(m.into()) }
fn size(b: u64) -> String { if b >= 1 << 30 { format!("{:.1} GB", b as f64 / (1u64 << 30) as f64) } else { format!("{} MB", b >> 20) } }

/// A program that comes with the computer, without opening a console window.
pub fn quiet(program: impl AsRef<std::ffi::OsStr>) -> Command {
    let mut c = Command::new(program); c.stdin(Stdio::null());
    #[cfg(windows)] { use std::os::windows::process::CommandExt; c.creation_flags(0x0800_0000); }
    c
}
/// Windows 10 and 11 include curl and tar. Full paths, so a file next to this program cannot take their place.
pub fn own(name: &str) -> PathBuf {
    #[cfg(windows)] { PathBuf::from(std::env::var_os("SystemRoot").unwrap_or("C:\\Windows".into())).join("System32").join(format!("{name}.exe")) }
    #[cfg(not(windows))] { PathBuf::from(name) }
}
pub enum Sum<'a> { One(&'a str), Two(&'a str) }
fn check(p: &Path, want: &Sum, ui: &Ui) -> io::Result<bool> {
    let (mut f, all, mut b, mut n) = (File::open(p)?, fs::metadata(p)?.len(), vec![0u8; 1 << 20], 0); let (mut a, mut c) = (sha1::Sha1::new(), sha2::Sha256::new());
    loop { let k = f.read(&mut b)?; if k == 0 { break; } match want { Sum::One(_) => a.update(&b[..k]), Sum::Two(_) => c.update(&b[..k]) } n += k as u64; ui.step(n, all, "Checking the download".into())?; }
    let hex = |b: &[u8]| b.iter().map(|x| format!("{x:02x}")).collect::<String>();
    Ok(match want { Sum::One(w) => hex(&a.finalize()) == *w, Sum::Two(w) => hex(&c.finalize()) == *w })
}
pub fn fetch(ui: &Ui, name: &str, url: &str, to: &Path, all: u64, sum: Sum) -> io::Result<()> {
    if to.exists() && check(to, &sum, ui)? { return Ok(()); }
    let part = to.with_extension("part");
    for go in 0..2 {
        ui.say(&format!("Downloading {name}"));
        // curl carries on where a broken download stopped.
        let mut c = quiet(own("curl")).args(["-fsSL", "--retry", "8", "--retry-delay", "3", "--connect-timeout", "20", "-C", "-", "-o"]).arg(&part).arg(url).stderr(Stdio::piped()).spawn().map_err(|e| fail(format!("This computer has no curl: {e}")))?;
        let (start, first) = (Instant::now(), fs::metadata(&part).map_or(0, |m| m.len()));
        let ended = loop {
            if let Some(s) = c.try_wait()? { break s; }
            let n = fs::metadata(&part).map_or(0, |m| m.len()); let speed = (n - first.min(n)) as f64 / start.elapsed().as_secs_f64().max(1.0);
            let left = if speed > 1e5 { let s = (all.saturating_sub(n)) as f64 / speed; if s > 90.0 { format!(", about {} minutes left", (s / 60.0).ceil()) } else { ", almost there".into() } } else { String::new() };
            if let Err(e) = ui.step(n, all, format!("{} of {}{left}", size(n), size(all))) { let _ = c.kill(); let _ = c.wait(); return Err(e); }
            std::thread::sleep(Duration::from_millis(200));
        };
        if !ended.success() && fs::metadata(&part).map_or(0, |m| m.len()) < all { let mut s = String::new(); let _ = c.stderr.take().map(|mut e| e.read_to_string(&mut s)); return Err(fail(format!("The download of {name} stopped. Check the internet connection and try again. {}", s.trim()))); }
        if check(&part, &sum, ui)? { return fs::rename(&part, to); }
        fs::remove_file(&part)?; if go == 1 { return Err(fail(format!("The download of {name} arrived damaged twice"))); }
    }
    unreachable!()
}
fn unpack(ui: &Ui, name: &str, zip: &Path, to: &Path) -> io::Result<()> {
    ui.say(&format!("Unpacking {name}")); fs::create_dir_all(to)?;
    #[cfg(windows)] let mut c = quiet(own("tar")).arg("-xf").arg(zip).arg("-C").arg(to).spawn()?;
    #[cfg(not(windows))] let mut c = quiet("unzip").arg("-oq").arg(zip).arg("-d").arg(to).spawn()?;
    let s = loop { if let Some(s) = c.try_wait()? { break s; } if let Err(e) = ui.step(1, 2, String::new()) { let _ = c.kill(); return Err(e); } std::thread::sleep(Duration::from_millis(150)); };
    if s.success() { Ok(()) } else { Err(fail(format!("{name} could not be unpacked. Is the drive full?"))) }
}

pub struct Home(pub PathBuf);
impl Home {
    pub fn find() -> Home {
        #[cfg(windows)] { let p = PathBuf::from(std::env::var_os("LOCALAPPDATA").unwrap_or("C:\\ProgramData".into())); // The emulator cannot handle accents in its path.
            Home(if p.to_str().is_some_and(|s| s.is_ascii()) { p } else { PathBuf::from("C:\\ProgramData") }.join("AtlarilicOS")) }
        #[cfg(not(windows))] { Home(PathBuf::from(std::env::var_os("HOME").unwrap_or(".".into())).join(".local/share/atlarilic")) }
    }
    fn sdk(&self) -> PathBuf { self.0.join("sdk") }
    fn image(&self) -> PathBuf { self.sdk().join("system-images").join("android-37.0").join("atlarilic").join("x86_64") }
    fn emulator(&self) -> PathBuf { std::env::var_os("ATLARILIC_EMULATOR").map(PathBuf::from).unwrap_or_else(|| self.sdk().join("emulator").join(if cfg!(windows) { "emulator.exe" } else { "emulator" })) }
    /// Knows the exact system, so a newer build under the same version number still gets installed.
    pub fn ready(&self) -> bool { fs::read_to_string(self.0.join("installed.txt")).is_ok_and(|v| v.trim() == IMAGE_SHA256.unwrap_or(VERSION)) }

    /// Any version is there. A newer program goes on by itself: the licence was accepted before.
    #[cfg_attr(not(windows), allow(dead_code))]
    pub fn installed(&self) -> bool { self.0.join("installed.txt").exists() }
    /// Google's parts, by fingerprint. Versions 1.0 and 1.1 did not write this down, but used the same ones.
    fn parts() -> String { PARTS.iter().map(|p| p.sum).collect::<Vec<_>>().join(" ") }
    const FIRST: &str = "7599293267e61ce67423f87848ff8219da09258b 7fea85bc18d0480bc81d3603952d666f49496e5a 8842a57a6b146423debb46c1496a9c0986aa1b9e";
    fn has_parts(&self) -> bool {
        let known = fs::read_to_string(self.0.join("parts.txt")).ok().or_else(|| self.0.join("installed.txt").exists().then(|| if cfg!(windows) { Self::FIRST.into() } else { BASE.sum.to_string() }));
        self.emulator().exists() && self.image().join("system.img").exists() && known.is_some_and(|k| k.trim() == Self::parts())
    }
    /// Gets the system file this program belongs to. The second answer says whether it may be deleted afterwards.
    fn system(&self, ui: &Ui, beside: Option<&Path>) -> io::Result<(PathBuf, bool)> {
        let dl = self.0.join("downloads"); fs::create_dir_all(&dl)?;
        // A system image next to this program is used in place of the download, so one download can serve several computers.
        let local = beside.map(|d| d.join(IMAGE)).filter(|p| p.exists());
        match (IMAGE_SHA256, local) {
            (Some(s), Some(p)) => { ui.say("Checking the system file"); if !check(&p, &Sum::Two(s), ui)? { return Err(fail(format!("The {IMAGE} next to this program is damaged or from another version. Remove it and try again."))); } Ok((p, false)) }
            (Some(s), None) => { let to = dl.join(IMAGE); fetch(ui, "Atlarilic OS", &format!("{RELEASE}{IMAGE}"), &to, IMAGE_SIZE.and_then(|s| s.parse().ok()).unwrap_or(1 << 30), Sum::Two(s))?; Ok((to, true)) }
            (None, Some(p)) => Ok((p, false)),
            (None, None) => Err(fail(format!("This is a test build. Put {IMAGE} next to it."))),
        }
    }
    fn build(ui: &Ui, base: &Path, system: &Path, to: &Path) -> io::Result<()> {
        ui.say("Building your phone"); let mut stop = None;
        disk::install(&mut File::open(base)?, &mut File::open(system)?, &["product", "system_ext"], &mut File::create(to)?, &mut |d, t| if stop.is_none() { stop = ui.step(d, t, String::new()).err() })?;
        match stop { Some(e) => { let _ = fs::remove_file(to); Err(e) } None => Ok(()) }
    }
    /// Builds the new system beside the one in use, which may be running. The next start of this program puts it in place.
    pub fn prepare(&self, ui: &Ui, beside: Option<&Path>) -> io::Result<()> {
        if !self.has_parts() { return Err(fail("This update needs new parts from Google. Open the new program once to install it.")); }
        let img = self.image(); let (system, mine) = self.system(ui, beside)?; let _ = fs::remove_file(self.0.join("next.txt"));
        Self::build(ui, &img.join("system.img"), &system, &img.join("next.img"))?; if mine { let _ = fs::remove_file(&system); }
        fs::write(self.0.join("next.txt"), IMAGE_SHA256.unwrap_or(VERSION))
    }
    /// Forgets the saved running state, which belongs to the system it was made with. Apps and files are not part of it.
    pub fn wake_fresh(&self) { let _ = fs::remove_dir_all(self.0.join("phones").join("Atlarilic.avd").join("snapshots")); }
    /// Puts a prepared system in place. Apps and files are kept elsewhere and stay.
    pub fn settle(&self) -> io::Result<()> {
        let n = self.0.join("next.txt"); let img = self.image(); if !fs::read_to_string(&n).is_ok_and(|v| v.trim() == IMAGE_SHA256.unwrap_or(VERSION)) || !img.join("next.img").exists() { return Ok(()); }
        fs::rename(img.join("next.img"), img.join("system.img"))?; self.wake_fresh(); self.phone()?; fs::write(self.0.join("parts.txt"), Self::parts())?; fs::write(self.0.join("installed.txt"), IMAGE_SHA256.unwrap_or(VERSION))?; fs::remove_file(n)
    }

    /// About 2.5 GB to download and 9 GB on disk once running. Over an older version it is only the system itself.
    pub fn install(&self, ui: &Ui, beside: Option<&Path>) -> io::Result<()> {
        if self.has_parts() { self.prepare(ui, beside)?; return self.settle(); }
        let dl = self.0.join("downloads"); fs::create_dir_all(&dl)?; let sdk = self.sdk(); let img = self.image();
        for d in ["platforms", "platform-tools"] { fs::create_dir_all(sdk.join(d))?; }
        for p in &PARTS { fetch(ui, p.name, &format!("{GOOGLE}{}", p.url), &dl.join(p.file), p.size, Sum::One(p.sum))?; }
        let (system, mine) = self.system(ui, beside)?;
        for p in PARTS.iter().filter(|p| p.file != "base.zip") { unpack(ui, p.name, &dl.join(p.file), &sdk)?; }
        let raw = self.0.join("unpacked"); let _ = fs::remove_dir_all(&raw); unpack(ui, BASE.name, &dl.join(BASE.file), &raw)?;
        let _ = fs::remove_dir_all(&img); fs::create_dir_all(img.parent().unwrap())?; fs::rename(raw.join("x86_64"), &img)?; let _ = fs::remove_dir_all(&raw);
        let old = img.join("base.img"); fs::rename(img.join("system.img"), &old)?; Self::build(ui, &old, &system, &img.join("system.img"))?; fs::remove_file(old)?;
        // As on any phone with its own system installed, the boot check reports "unlocked".
        fs::write(img.join("VerifiedBootParams.textproto"), "major_version: 2\nparam: \"androidboot.verifiedbootstate=orange\"\n")?;
        fs::write(img.join("source.properties"), "Pkg.Desc=Atlarilic OS\nPkg.Revision=1\nAndroidVersion.ApiLevel=37.0\nSystemImage.Abi=x86_64\nSystemImage.GpuSupport=true\nSystemImage.TagId=atlarilic\nSystemImage.TagDisplay=Atlarilic OS\n")?; let _ = fs::remove_file(img.join("package.xml"));
        self.wake_fresh(); self.phone()?;
        for p in &PARTS { let _ = fs::remove_file(dl.join(p.file)); } if mine { let _ = fs::remove_file(&system); }
        fs::write(self.0.join("parts.txt"), Self::parts())?;
        fs::write(self.0.join("installed.txt"), IMAGE_SHA256.unwrap_or(VERSION))
    }
    /// The virtual phone's settings. An existing phone keeps its apps and files.
    fn phone(&self) -> io::Result<()> {
        let d = self.0.join("phones"); let a = d.join("Atlarilic.avd"); fs::create_dir_all(&a)?;
        fs::write(d.join("Atlarilic.ini"), format!("avd.ini.encoding=UTF-8\npath={}\npath.rel=Atlarilic.avd\ntarget=android-37.0\n", a.display()))?;
        let cores = std::thread::available_parallelism().map_or(2, |n| n.get() / 2).clamp(2, 8);
        fs::write(a.join("config.ini"), format!("AvdId=Atlarilic\navd.ini.displayname=Atlarilic OS\navd.ini.encoding=UTF-8\nPlayStore.enabled=no\nabi.type=x86_64\nhw.cpu.arch=x86_64\nhw.cpu.ncore={cores}\nhw.ramSize={}\nvm.heapSize=512\ndisk.dataPartition.size=8G\nhw.lcd.width=1080\nhw.lcd.height=2340\nhw.lcd.density=420\nhw.gpu.enabled=yes\nhw.gpu.mode=auto\nhw.keyboard=yes\nhw.mainKeys=no\nhw.audioInput=yes\nhw.audioOutput=yes\nhw.camera.back=emulated\nhw.camera.front=emulated\nhw.accelerometer=yes\nhw.gyroscope=yes\nhw.sdCard=no\nshowDeviceFrame=no\nfastboot.forceFastBoot=yes\nimage.sysdir.1=system-images/android-37.0/atlarilic/x86_64/\ntag.id=atlarilic\ntag.display=Atlarilic OS\n", memory()))
    }
    fn command(&self, p: PathBuf) -> Command { let mut c = quiet(p); c.env("ANDROID_HOME", self.sdk()).env("ANDROID_SDK_ROOT", self.sdk()).env("ANDROID_AVD_HOME", self.0.join("phones")).env("ANDROID_EMULATOR_HOME", &self.0); c }
    /// Why the processor's virtual machine support cannot be used, if it cannot.
    pub fn slow(&self) -> Option<String> {
        let o = self.command(self.emulator()).arg("-accel-check").output().ok()?; if o.status.success() { None } else { Some(String::from_utf8_lossy(&o.stdout).lines().filter(|l| !l.trim().is_empty() && !l.starts_with("accel")).take(2).collect::<Vec<_>>().join(" ")) }
    }
    pub fn start(&self, fast: bool, host: (u16, &str, u16), more: &[String]) -> io::Result<Child> {
        let log = File::create(self.0.join("phone.log"))?; let mut c = self.command(self.emulator()); c.args(["-avd", "Atlarilic", "-netdelay", "none", "-netspeed", "full"]);
        // Android saves a picture of every app that is closed. Without these two, Google's graphics driver for the emulator
        // gives up on that and takes all of Android down with it.
        c.args(["-feature", "GLDirectMem,HasSharedSlotsHostMemoryAllocator"]);
        let (port, token, console) = host; c.args(["-port", &console.to_string()]); c.args(["-append-userspace-opt", &format!("androidboot.atlarilic={port}.{token}")]);
        if !fast { c.args(["-accel", "off"]).env("ANDROID_I_WANT_MY_TCG", "yes"); }
        c.args(more).stdout(log.try_clone()?).stderr(log).spawn().map_err(|e| fail(format!("The emulator did not start: {e}")))
    }
    /// The last lines the emulator wrote, for when it closes by itself.
    pub fn complaint(&self) -> String { fs::read_to_string(self.0.join("phone.log")).unwrap_or_default().lines().rev().filter(|l| l.contains("ERROR") || l.contains("FATAL") || l.contains("PANIC")).take(3).collect::<Vec<_>>().join("\n") }
    pub fn forget(&self) -> io::Result<()> { fs::remove_dir_all(&self.0) }
}
/// A quarter to a half of the computer's memory, in MB.
fn memory() -> u64 {
    #[cfg(windows)] let all = { use windows_sys::Win32::System::SystemInformation::*; // SAFETY: the structure is sized as the call asks.
        unsafe { let mut m: MEMORYSTATUSEX = std::mem::zeroed(); m.dwLength = size_of::<MEMORYSTATUSEX>() as u32; GlobalMemoryStatusEx(&mut m); m.ullTotalPhys >> 20 } };
    #[cfg(not(windows))] let all = fs::read_to_string("/proc/meminfo").ok().and_then(|s| s.split_whitespace().nth(1)?.parse::<u64>().ok()).unwrap_or(8 << 20) >> 10;
    (all / 3).clamp(2048, 8192)
}
