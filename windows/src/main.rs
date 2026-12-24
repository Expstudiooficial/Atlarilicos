//! Maker for Windows: the same screens as on the phone, in a window of their own.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
mod update;
use include_dir::{Dir, include_dir};
use maker_printer::Hub;
use serde_json::{Value, json};
use std::borrow::Cow;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tao::{dpi::LogicalSize, event::{Event, WindowEvent}, event_loop::{ControlFlow, EventLoopBuilder}, window::WindowBuilder};
use wry::{WebContext, WebViewBuilder, WebViewBuilderExtWindows, http::{Response, header::CONTENT_TYPE}};

static UI: Dir = include_dir!("$CARGO_MANIFEST_DIR/../ui");
const HOME: &str = "https://maker.localhost/";
type Incoming = Arc<Mutex<Option<(String, Vec<u8>)>>>;

fn tell(text: &str) { rfd::MessageDialog::new().set_title("Maker").set_description(text).show(); }
fn folder() -> PathBuf { std::env::var_os("LOCALAPPDATA").map(PathBuf::from).unwrap_or_else(std::env::temp_dir).join("Maker") }
/// Name of a file as Windows accepts it.
fn safe(name: &str) -> String { let n: String = name.chars().map(|c| if c.is_control() || "\\/:*?\"<>|".contains(c) { ' ' } else { c }).take(90).collect(); let n = n.trim().trim_matches('.'); if n.is_empty() { "Maker.3mf".into() } else { n.into() } }

/// Files on the way to another program. Old ones are removed after a week.
fn hand_over(name: &str, data: &[u8]) -> Result<PathBuf, String> {
    let d = folder().join("Handed over"); std::fs::create_dir_all(&d).map_err(|e| e.to_string())?;
    for f in std::fs::read_dir(&d).into_iter().flatten().flatten() { if f.metadata().and_then(|m| m.modified()).ok().and_then(|t| t.elapsed().ok()).is_some_and(|t| t > Duration::from_secs(7 * 86400)) { let _ = std::fs::remove_file(f.path()); } }
    let p = d.join(safe(name)); std::fs::write(&p, data).map_err(|e| format!("The file could not be saved: {e}"))?; Ok(p)
}
fn studio() -> Option<PathBuf> {
    let mut l: Vec<PathBuf> = ["ProgramFiles", "ProgramW6432", "ProgramFiles(x86)", "LOCALAPPDATA"].iter().filter_map(std::env::var_os).flat_map(|d| { let d = PathBuf::from(d); [d.join("Bambu Studio"), d.join("Programs").join("Bambu Studio")] }).collect();
    for root in [windows_registry::LOCAL_MACHINE, windows_registry::CURRENT_USER] { for k in ["SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\Bambu Studio", "SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\Bambu Studio"] { if let Ok(k) = root.open(k) { if let Ok(v) = k.get_string("InstallLocation") { l.push(v.trim_matches('"').into()); } if let Ok(v) = k.get_string("UninstallString") && let Some(p) = Path::new(v.trim_matches('"')).parent() { l.push(p.into()); } } } }
    l.into_iter().map(|d| d.join("bambu-studio.exe")).find(|p| p.is_file())
}
/// Opens an address with the program Windows has for it. Only fixed addresses come here.
fn open(address: &str) -> Result<(), String> { std::process::Command::new("rundll32.exe").args(["url.dll,FileProtocolHandler", address]).spawn().map(|_| ()).map_err(|e| e.to_string()) }
fn coded(t: &str) -> String { t.bytes().map(|b| if b.is_ascii_alphanumeric() || b"-_.~".contains(&b) { (b as char).to_string() } else { format!("%{b:02X}") }).collect() }

fn call(hub: &Hub, what: &str, q: &Value, first: &Incoming) -> Result<Value, String> {
    let file = || q["file"].as_u64().and_then(|i| hub.file(i)).ok_or("The file is gone. Try again.".to_string());
    match what {
        "file.save" | "file.share" => {
            let (name, data) = file()?; let name = safe(&name); let ext = if name.ends_with(".gcode.3mf") { "3mf" } else { name.rsplit('.').next().unwrap_or("3mf") }; let mut d = rfd::FileDialog::new().set_file_name(&name).add_filter(ext.to_uppercase(), &[ext]); if let Some(p) = std::env::var_os("USERPROFILE") { let p = PathBuf::from(p).join("Downloads"); if p.is_dir() { d = d.set_directory(p); } }
            let Some(p) = d.save_file() else { return Ok(Value::Null) }; std::fs::write(&p, data).map_err(|e| format!("The file could not be saved: {e}"))?; Ok(json!({"where": p.display().to_string()}))
        }
        "studio" => { let (name, data) = file()?; let Some(s) = studio() else { return Ok(json!({"opened": false})) }; let p = hand_over(&name, &data)?; std::process::Command::new(s).arg(p).spawn().map_err(|e| format!("Bambu Studio did not start: {e}"))?; Ok(json!({"opened": true})) }
        "connect" => { if windows_registry::CLASSES_ROOT.open("bambu-connect").is_err() { return Err("Bambu Connect is not on this PC. It is a small free program by Bambu Lab.".into()); } let (name, data) = file()?; let p = hand_over(&name, &data)?; open(&format!("bambu-connect://import-file?path={}&name={}&version=1.0.0", coded(&p.display().to_string()), coded(name.trim_end_matches(".gcode.3mf")))).map(|_| Value::Null) }
        "web" => match q["to"].as_str() { Some("studio") => open("https://bambulab.com/en/download/studio").map(|_| Value::Null), _ => Err("unknown page".into()) },
        "ready" => Ok(json!({"open": first.lock().unwrap().as_ref().map(|f| f.0.clone())})),
        _ => hub.call(what, q),
    }
}
fn serve(path: &str, first: &Incoming) -> Response<Cow<'static, [u8]>> {
    let path = path.trim_start_matches('/'); let path = if path.is_empty() { "index.html" } else { path };
    let (kind, body): (&str, Cow<'static, [u8]>) = if path == "incoming" { match first.lock().unwrap().take() { Some((_, b)) => ("application/octet-stream", b.into()), None => ("", Cow::Borrowed(&[])) } } else { match UI.get_file(path) { Some(f) => (match path.rsplit('.').next() { Some("html") => "text/html; charset=utf-8", Some("js") => "text/javascript; charset=utf-8", Some("css") => "text/css; charset=utf-8", Some("wasm") => "application/wasm", Some("webp") => "image/webp", _ => "application/octet-stream" }, f.contents().into()), None => ("", Cow::Borrowed(&[])) } };
    if kind.is_empty() { return Response::builder().status(404).body(Cow::Borrowed(&[][..])).unwrap(); } Response::builder().header(CONTENT_TYPE, kind).header("X-Content-Type-Options", "nosniff").header("Cache-Control", "no-cache").body(body).unwrap()
}

fn main() {
    if wry::webview_version().is_err() { tell("Maker needs Microsoft’s WebView2, which is missing on this PC. The page to get it opens now: choose the Evergreen Bootstrapper, install it, then start Maker again."); let _ = open("https://developer.microsoft.com/microsoft-edge/webview2/"); return; }
    if let Err(e) = run() { tell(&format!("Maker could not start.\n\n{e}")); std::process::exit(1); }
}
fn run() -> Result<(), Box<dyn std::error::Error>> {
    // A file given to the program is opened at once.
    let first: Incoming = Arc::new(Mutex::new(std::env::args_os().nth(1).map(PathBuf::from).filter(|p| p.is_file()).and_then(|p| Some((p.file_name()?.to_string_lossy().into_owned(), std::fs::read(&p).ok()?)))));
    let hub = Arc::new(Hub::default()); let ev = EventLoopBuilder::<String>::with_user_event().build(); let post = ev.create_proxy();
    let icon = { let b = include_bytes!("../../art/icon.rgba"); tao::window::Icon::from_rgba(b.to_vec(), 64, 64).ok() };
    let win = WindowBuilder::new().with_title("Maker").with_inner_size(LogicalSize::new(1240.0, 820.0)).with_min_inner_size(LogicalSize::new(420.0, 520.0)).with_window_icon(icon).build(&ev)?;
    let mut ctx = WebContext::new(Some(folder().join("Projects")));
    let (h, p, f, f2) = (hub.clone(), post.clone(), first.clone(), first.clone());
    let mut view = WebViewBuilder::new_with_web_context(&mut ctx);
    // For tests/windows.js: a number here lets a test program press the buttons.
    if let Some(n) = std::env::var("MAKER_TEST_PORT").ok().and_then(|v| v.parse::<u16>().ok()) { view = view.with_additional_browser_args(format!("--disable-features=msWebOOUI,msPdfOOUI,msSmartScreenProtection --enable-unsafe-swiftshader --remote-debugging-port={n}")); }
    let view = view
        .with_https_scheme(true)
        .with_custom_protocol("maker".into(), move |_, r| serve(r.uri().path(), &f))
        .with_navigation_handler(|u| u.starts_with(HOME) || u == "about:blank")
        .with_new_window_req_handler(|_, _| wry::NewWindowResponse::Deny)
        .with_devtools(cfg!(debug_assertions)).with_default_context_menus(false)
        .with_ipc_handler(move |r| {
            if !r.uri().to_string().starts_with(HOME) { return; }
            let Ok(q) = serde_json::from_str::<Value>(r.body()) else { return }; let (h, p, f) = (h.clone(), p.clone(), f2.clone());
            // Pieces of a file have to stay in order; everything else may take its time.
            let go = move || { let a = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| call(&h, q["call"].as_str().unwrap_or(""), &q["with"], &f))).unwrap_or_else(|_| Err("Something went wrong. Try again.".into())); let a = match a { Ok(v) => json!({"ok": v}), Err(e) => json!({"error": e}) }; let _ = p.send_event(format!("window.__host({}, {a})", q["id"].as_u64().unwrap_or(0))); };
            if q_is_quick(r.body()) { go() } else { std::thread::spawn(go); }
        })
        .with_url(HOME).build(&win)?;
    std::thread::spawn(move || loop { if let Some(v) = hub.news(Duration::from_secs(1)) && post.send_event(format!("window.__host(0, {v})")).is_err() { break; } });
    let up = ev.create_proxy(); update::look(folder(), move |t| { let _ = up.send_event(format!("(function f() {{ window.__say ? window.__say({}) : setTimeout(f, 500); }})()", json!(t))); });
    ev.run(move |e, _, flow| { *flow = ControlFlow::Wait; match e { Event::UserEvent(js) => { let _ = view.evaluate_script(&js); } Event::WindowEvent { event: WindowEvent::CloseRequested, .. } => { let _ = &win; *flow = ControlFlow::Exit; } _ => {} } });
}
fn q_is_quick(b: &str) -> bool { b.get(..60).unwrap_or(b).contains("\"file.begin\"") || b.get(..60).unwrap_or(b).contains("\"file.more\"") }
