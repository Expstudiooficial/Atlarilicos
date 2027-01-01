#![cfg_attr(windows, windows_subsystem = "windows")]
//! Atlarilic OS on a PC: installs and starts the phone in a window.
#[cfg(windows)]
mod button;
mod desk;
#[cfg(windows)]
mod draw;
mod engine;
mod host;
#[cfg(windows)]
mod window;

#[cfg(windows)]
fn main() { if std::env::args().any(|a| a == "--prepare") { host::prepare() } else { window::run() } }

#[cfg(not(windows))]
fn main() {
    let mut a: Vec<String> = std::env::args().skip(1).collect(); let h = engine::Home::find(); let ui = engine::Ui::default(); if a.first().is_some_and(|x| x == "--prepare") { return host::prepare(); }
    // After an update the phone starts with the same options as before.
    let opts = h.0.join("options.txt"); if a.first().is_some_and(|x| x == "--updated") { a = std::fs::read_to_string(&opts).unwrap_or_default().lines().map(String::from).collect(); } else { let _ = std::fs::create_dir_all(&h.0).and_then(|_| std::fs::write(&opts, a.join("\n"))); }
    host::tidy(&h); if let Err(e) = h.settle() { eprintln!("{e}"); }
    if a.first().is_some_and(|x| x == "--remove") { if let Err(e) = h.forget() { eprintln!("{e}"); } return; }
    if !h.ready() {
        eprintln!("This downloads parts from Google. By going on you accept the Android SDK licence: https://developer.android.com/studio/terms\nPress Enter to accept, or Ctrl+C to stop."); let _ = std::io::stdin().read_line(&mut String::new());
        let (v, me) = (ui.view.clone(), std::env::current_exe().ok().and_then(|p| p.parent().map(|p| p.to_path_buf())));
        std::thread::spawn(move || { let mut last = String::new(); loop { let x = v.lock().unwrap().clone(); let s = format!("{} {:.0}% {}", x.line, x.part * 100.0, x.detail); if s != last { eprint!("\r\x1b[K{s}"); last = s; } std::thread::sleep(std::time::Duration::from_millis(250)); } });
        if let Err(e) = h.install(&ui, me.as_deref()) { eprintln!("\n{e}"); std::process::exit(1); }
    }
    let slow = h.slow(); if let Some(w) = &slow { eprintln!("\nThis computer will run it slowly: {w}"); }
    let host = match host::Host::open(&h) { Ok(x) => x, Err(e) => { eprintln!("{e}"); std::process::exit(1) } };
    match h.start(slow.is_none(), (host.port, &host.token, host.desk.console), &a).and_then(|mut c| host.stay(&mut c)) { _ if host.restarting() => {} Ok(s) if s.success() => {} Ok(_) => { eprintln!("{}", h.complaint()); std::process::exit(1) } Err(e) => { eprintln!("{e}"); std::process::exit(1) } }
}
