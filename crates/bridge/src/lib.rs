//! The one door between the Kotlin screens and the Rust engines: a JSON question in, a JSON answer
//! out. A panic in an engine becomes an error message, never a crash.
#![allow(unused_imports, dead_code)]
use serde::de::DeserializeOwned;
use serde_json::{json, Value};
use std::{path::{Path, PathBuf}, sync::{atomic::Ordering::Relaxed, Arc, Mutex, OnceLock}};

type R = Result<Value, String>;
fn e(x: impl ToString) -> String { x.to_string() }
fn arg<T: DeserializeOwned>(a: &Value, k: &str) -> Result<T, String> { serde_json::from_value(a.get(k).cloned().unwrap_or(Value::Null)).map_err(|x| format!("{k}: {x}")) }
fn or<T: DeserializeOwned>(a: &Value, k: &str, d: T) -> T { arg(a, k).unwrap_or(d) }

pub fn call(q: &[u8]) -> Vec<u8> {
    let r = std::panic::catch_unwind(|| {
        let a: Value = serde_json::from_slice(q).map_err(e)?;
        let m = a["m"].as_str().ok_or("no method")?.to_string();
        match m.split_once('.').unwrap_or((&m, "")) {
            #[cfg(feature = "shore")] ("shore", f) => shore_(f, &a),
            #[cfg(feature = "harbor")] ("harbor", f) => harbor_(f, &a),
            #[cfg(feature = "reef")] ("reef", f) => reef_(f, &a),
            #[cfg(feature = "tide")] ("tide", f) => tide_(f, &a),
            #[cfg(feature = "fathom")] ("fathom", f) => fathom_(f, &a),
            #[cfg(feature = "beacon")] ("beacon", f) => beacon_(f, &a),
            _ => Err(format!("unknown method {m}")),
        }
    }).unwrap_or_else(|_| Err("something went wrong inside the engine".into()));
    match r { Ok(v) => json!({ "ok": v }), Err(m) => json!({ "error": m }) }.to_string().into_bytes()
}

#[cfg(feature = "shore")]
fn shore_(f: &str, a: &Value) -> R {
    use shore::*;
    Ok(match f {
        "palette" => json!(color::palette(color::Rgb::parse(a["accent"].as_str().unwrap_or("")).ok_or("bad colour")?, or(a, "dark", false), or(a, "tint", 0.0), or(a, "boost", 0.0))),
        "shape" => json!(shape::outline(a["name"].as_str().unwrap_or(""), or(a, "corner", 0.4)).into_iter().flat_map(|p| [p.0, p.1]).collect::<Vec<_>>()),
        "search" => { let q: String = arg(a, "q")?; json!({ "apps": find::rank(&q, &arg::<Vec<find::App>>(a, "apps")?, or(a, "limit", 24)), "answer": calc::answer(&q) }) }
        _ => return Err("unknown".into()),
    })
}

#[cfg(feature = "harbor")]
fn harbor_(f: &str, a: &Value) -> R {
    use harbor::*;
    static JOBS: OnceLock<Jobs> = OnceLock::new();
    let jobs = JOBS.get_or_init(Jobs::default);
    let path = || arg::<PathBuf>(a, "path");
    let paths = || arg::<Vec<PathBuf>>(a, "paths");
    Ok(match f {
        "list" => json!(list(&path()?, &or(a, "view", View::default())).map_err(e)?),
        "info" => { let p = path()?; let (n, b) = tree_size(&p); json!({ "item": Item::of(&p).map_err(e)?, "files": n, "bytes": b }) }
        "mkdir" => { let p = path()?; valid_name(&p.file_name().unwrap_or_default().to_string_lossy()).map_err(e)?; std::fs::create_dir(&p).map_err(e)?; json!(p) }
        "touch" => { let p = free_name(&path()?); std::fs::File::create_new(&p).map_err(e)?; json!(p) }
        "rename" => json!(rename(&path()?, &arg::<String>(a, "name")?).map_err(e)?),
        "batch_preview" => json!(batch_names(&paths()?, &arg(a, "pattern")?).map_err(e)?),
        "batch_rename" => json!(batch_rename(&paths()?, &arg(a, "pattern")?).map_err(e)?),
        "read" => json!(read_text(&path()?).map_err(e)?),
        "write" => { write_text(&path()?, &arg::<String>(a, "text")?).map_err(e)?; Value::Null }
        "hex" => json!(hex_view(&path()?, or(a, "from", 0)).map_err(e)?),
        "zip_list" => json!(zipkit::Zip::open(&path()?).map_err(e)?.entries.iter().take(5000).map(|x| json!({ "name": x.name, "size": x.size, "dir": x.is_dir() })).collect::<Vec<_>>()),
        "transfer" => { let (p, to, mv, c) = (paths()?, arg::<PathBuf>(a, "to")?, or(a, "move", false), arg(a, "clash")?); json!(jobs.start(move |j| transfer(&p, &to, mv, c, j))) }
        "delete" => { let (p, v, x) = (paths()?, arg::<PathBuf>(a, "volume")?, or(a, "forever", false)); json!(jobs.start(move |j| delete(&p, &v, x, j).map(|id| *j.now.lock().unwrap() = id.unwrap_or_default()))) }
        "search" => { let (r, q) = (path()?, arg::<Query>(a, "query")?); json!(jobs.start(move |j| { search(&r, &q, j); Ok(()) })) }
        "extract" => { let (p, to) = (path()?, free_name(&arg::<PathBuf>(a, "to")?)); json!(jobs.start(move |j| { j.total.store(std::fs::metadata(&p)?.len(), Relaxed); zipkit::extract(&p, &to, |n| { j.done.fetch_add(n, Relaxed); !j.stop.load(Relaxed) }).map(|_| ()) })) }
        "compress" => { let (p, to) = (paths()?, free_name(&arg::<PathBuf>(a, "to")?)); json!(jobs.start(move |j| { j.total.store(p.iter().map(|x| tree_size(x).1).sum(), Relaxed); zipkit::create(&to, &p, |n| { j.done.fetch_add(n, Relaxed); !j.stop.load(Relaxed) }) })) }
        "hash" => { let p = path()?; json!(jobs.start(move |j| sha256(&p, j).map(|h| *j.now.lock().unwrap() = h))) }
        "job" => {
            let id = arg(a, "id")?; let j = jobs.get(id).ok_or("no such job")?;
            if or(a, "stop", false) { j.stop.store(true, Relaxed); }
            let end = j.finished.load(Relaxed);
            let from: usize = or(a, "from", 0);
            let v = json!({ "done": j.done.load(Relaxed), "total": j.total.load(Relaxed), "now": *j.now.lock().unwrap(), "errors": *j.errors.lock().unwrap(), "found": j.found.lock().unwrap().iter().skip(from).collect::<Vec<_>>(), "finished": end });
            if end { jobs.forget(id); }
            v
        }
        "trash" => json!(trash::Trash::new(&arg::<PathBuf>(a, "volume")?).list()),
        "undo" => json!(trash::Trash::new(&arg::<PathBuf>(a, "volume")?).undo(&arg::<String>(a, "id")?).map_err(e)?),
        "purge" => json!(trash::Trash::new(&arg::<PathBuf>(a, "volume")?).purge(or(a, "days", 30))),
        _ => return Err("unknown".into()),
    })
}

/// One long scan at a time, watched from the screen.
struct Slot<P, T> { p: Arc<P>, out: Arc<Mutex<Option<Result<T, String>>>> }
fn spawn<P: Default + Send + Sync + 'static, T: Send + 'static>(f: impl FnOnce(&P) -> Result<T, String> + Send + 'static) -> Slot<P, T> {
    let (p, out) = (Arc::new(P::default()), Arc::new(Mutex::new(None)));
    let (p2, o2) = (p.clone(), out.clone());
    std::thread::spawn(move || { let r = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| f(&p2))).unwrap_or_else(|_| Err("the scan stopped unexpectedly".into())); *o2.lock().unwrap() = Some(r); });
    Slot { p, out }
}

#[cfg(feature = "reef")]
fn reef_(f: &str, a: &Value) -> R {
    use reef::{vault::Vault, *};
    static S: Mutex<Option<Arc<Scanner>>> = Mutex::new(None);
    static JOB: Mutex<Option<Slot<Progress, Vec<Report>>>> = Mutex::new(None);
    let get = |fresh: bool| -> Result<Arc<Scanner>, String> { let mut g = S.lock().map_err(e)?; if fresh || g.is_none() { *g = Some(Arc::new(Scanner::new(Some(&arg::<PathBuf>(a, "db")?))?)); } Ok(g.clone().unwrap()) };
    let vault = || Vault::open(&arg::<PathBuf>(a, "vault")?).map_err(e);
    Ok(match f {
        "load" => { let c = get(true)?.counts(); json!({ "rules": c.0, "fingerprints": c.1 }) }
        "scan" => json!(get(false)?.scan(&arg::<PathBuf>(a, "path")?).map_err(e)?),
        "start" => { let (s, r) = (get(false)?, arg::<Vec<PathBuf>>(a, "roots")?); *JOB.lock().unwrap() = Some(spawn(move |p: &Progress| Ok(s.scan_tree(&r, p)))); Value::Null }
        "progress" => { let g = JOB.lock().unwrap(); let s = g.as_ref().ok_or("no scan is running")?; let p = &s.p; if or(a, "stop", false) { p.stop.store(true, Relaxed); }
            let o = s.out.lock().unwrap(); json!({ "done": p.done.load(Relaxed), "total": p.total.load(Relaxed), "bytes": p.bytes.load(Relaxed), "found": p.found.load(Relaxed), "now": *p.now.lock().unwrap(), "finished": o.is_some(), "reports": o.as_ref().and_then(|r| r.as_ref().ok()) }) }
        "quarantine" => { let r = get(false)?.scan(&arg::<PathBuf>(a, "path")?).map_err(e)?; json!(vault()?.put(&r).map_err(e)?) }
        "vault" => json!(vault()?.list().map_err(e)?),
        "restore" => json!(vault()?.restore(&arg::<String>(a, "id")?).map_err(e)?),
        "erase" => { vault()?.delete(&arg::<String>(a, "id")?).map_err(e)?; Value::Null }
        _ => return Err("unknown".into()),
    })
}

#[cfg(feature = "tide")]
fn tide_(f: &str, a: &Value) -> R {
    use tide::*;
    static JOB: Mutex<Option<Slot<Progress, Value>>> = Mutex::new(None);
    let root = || arg::<PathBuf>(a, "root");
    Ok(match f {
        "start" => { let (r, o) = (root()?, arg::<Options>(a, "options")?); *JOB.lock().unwrap() = Some(spawn(move |p: &Progress| scan(&r, &o, p).map(|r| json!(r)).map_err(e))); Value::Null }
        "progress" => { let g = JOB.lock().unwrap(); let s = g.as_ref().ok_or("no scan is running")?; let p = &s.p; if or(a, "stop", false) { p.stop.store(true, Relaxed); }
            let o = s.out.lock().unwrap(); json!({ "files": p.files.load(Relaxed), "bytes": p.bytes.load(Relaxed), "stage": *p.stage.lock().unwrap(), "finished": o.is_some(), "result": o.as_ref().and_then(|r| r.as_ref().ok()), "error": o.as_ref().and_then(|r| r.as_ref().err()) }) }
        "clean" => json!(clean(&root()?, &arg::<Vec<Found>>(a, "picks")?, &arg(a, "options")?).map_err(e)?),
        "trash" => json!(harbor::trash::Trash::new(&root()?).list()),
        "undo" => json!(harbor::trash::Trash::new(&root()?).undo(&arg::<String>(a, "id")?).map_err(e)?),
        "purge" => json!(harbor::trash::Trash::new(&root()?).purge(or(a, "days", 30))),
        _ => return Err("unknown".into()),
    })
}

#[cfg(feature = "fathom")]
fn fathom_(f: &str, a: &Value) -> R {
    use fathom::{Config, Engine, Opts};
    use std::sync::atomic::{AtomicBool, AtomicUsize};
    #[derive(Default)]
    struct Live { text: Mutex<Vec<u8>>, layer: AtomicUsize, layers: AtomicUsize, passes: AtomicUsize, done: AtomicBool, end: Mutex<Value> }
    struct Loaded { e: Mutex<(Engine, Option<Engine>)>, cancel: Vec<Arc<AtomicBool>>, live: Mutex<Arc<Live>> }
    static M: Mutex<Option<Arc<Loaded>>> = Mutex::new(None);
    let cur = || M.lock().unwrap().clone().ok_or_else(|| "no model is loaded".to_string());
    Ok(match f {
        "info" => { let p: PathBuf = arg(a, "path")?; let g = fathom::gguf::Gguf::open(&p).map_err(e)?; let s = |k: &str| g.meta.get(k).and_then(|v| v.s()).unwrap_or("").to_string(); json!({ "name": s("general.name"), "family": s("general.architecture"), "bytes": g.file_len }) }
        "load" => {
            *M.lock().unwrap() = None;
            let c = Config { budget: or(a, "ram_mb", 0u64) << 20, ctx: or(a, "ctx", 4096), threads: or(a, "threads", Config::default().threads), drop_cache: or(a, "drop_cache", false), ..Default::default() };
            let m = Engine::open(&arg::<PathBuf>(a, "path")?, &if or(a, "full", false) { Config { budget: u64::MAX, ..c.clone() } } else { c.clone() }).map_err(e)?;
            let h = match or(a, "helper", String::new()) { s if s.is_empty() => None, s => Some(Engine::open(Path::new(&s), &Config { budget: u64::MAX, ..c }).map_err(e)?) };
            let v = json!({ "name": m.name, "streaming": m.streaming(), "bytes": m.file_len, "helper": h.as_ref().is_some_and(|h| h.vocab() == m.vocab()) });
            let cancel = std::iter::once(&m).chain(&h).map(|x| x.cancel.clone()).collect();
            *M.lock().unwrap() = Some(Arc::new(Loaded { e: Mutex::new((m, h)), cancel, live: Default::default() }));
            v
        }
        "unload" => { if let Some(l) = M.lock().unwrap().take() { l.cancel.iter().for_each(|c| c.store(true, Relaxed)); } Value::Null }
        "ask" => {
            let l = cur()?;
            let Ok(g) = l.e.try_lock() else { return Err("it is still answering the last question".into()) };
            drop(g);
            let msgs: Vec<(String, String)> = arg(a, "messages")?;
            let o = Opts { max: or(a, "max", 512), temp: or(a, "temp", 0.7), top_k: or(a, "top_k", 40), top_p: or(a, "top_p", 0.9), repeat: or(a, "repeat", 1.05), seed: or(a, "seed", 1), guess: or(a, "guess", 8) };
            let think = or(a, "think", false);
            let live = Arc::new(Live::default());
            *l.live.lock().unwrap() = live.clone();
            l.cancel.iter().for_each(|c| c.store(false, Relaxed));
            std::thread::spawn(move || {
                let mut g = l.e.lock().unwrap_or_else(|p| p.into_inner());
                let (m, h) = &mut *g;
                let prompt = m.tok.chat(&msgs.iter().map(|x| (&x.0[..], &x.1[..])).collect::<Vec<_>>(), think);
                let cancel = m.cancel.clone();
                let r = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| m.generate(&prompt, &o, h.as_mut(), |i, n| { live.layer.store(i, Relaxed); live.layers.store(n, Relaxed); if i == n { live.passes.fetch_add(1, Relaxed); } }, |b| { live.text.lock().unwrap().extend_from_slice(b); !cancel.load(Relaxed) })));
                *live.end.lock().unwrap() = match r {
                    Ok(Ok(s)) => json!({ "tokens": s.tokens, "prompt": s.prompt, "prompt_s": s.prompt_time.as_secs_f64(), "speed": s.tokens as f64 / s.gen_time.as_secs_f64().max(1e-6), "guessed": s.guessed, "accepted": s.accepted, "ram": m.weight_ram() + m.kv_ram(), "read": m.bytes_read() }),
                    Ok(Err(x)) if x.kind() == std::io::ErrorKind::Interrupted => json!({ "stopped": true }),
                    Ok(Err(x)) => json!({ "error": x.to_string() }), Err(_) => json!({ "error": "the model stopped unexpectedly" }),
                };
                live.done.store(true, Relaxed);
            });
            Value::Null
        }
        "poll" => { let l = cur()?.live.lock().unwrap().clone(); let done = l.done.load(Relaxed); let t = l.text.lock().unwrap();
            // Hold back a character that is only half there.
            let n = match std::str::from_utf8(&t) { Ok(_) => t.len(), Err(x) if x.error_len().is_none() && !done => x.valid_up_to(), _ => t.len() };
            json!({ "text": String::from_utf8_lossy(&t[..n]), "done": done, "layer": l.layer.load(Relaxed), "layers": l.layers.load(Relaxed), "passes": l.passes.load(Relaxed), "end": *l.end.lock().unwrap() }) }
        "stop" => { cur()?.cancel.iter().for_each(|c| c.store(true, Relaxed)); Value::Null }
        _ => return Err("unknown".into()),
    })
}

#[cfg(feature = "beacon")]
fn beacon_(f: &str, a: &Value) -> R {
    use beacon::*;
    static B: OnceLock<Arc<Beacon>> = OnceLock::new();
    if f == "init" { B.get_or_init(|| Beacon::new(or(a, "dir", PathBuf::from(".")))); return Ok(Value::Null); }
    let host = || arg::<String>(a, "host");
    match f {
        "hash" => return Ok(json!(guard::hash(&arg::<String>(a, "password")?))),
        "lookup" => return Ok(json!(net::lookup(&host()?).map_err(e)?)),
        "ping" => return Ok(json!(net::ping(&host()?, or(a, "port", 443)).map_err(e)?)),
        "ports" => return Ok(json!(net::ports(host()?.parse().map_err(|_| "enter an address like 192.168.1.5")?).map_err(e)?)),
        "devices" => return Ok(json!(net::devices().map_err(e)?)),
        "wake" => { net::wake(&arg::<String>(a, "mac")?).map_err(e)?; return Ok(Value::Null) }
        "interfaces" => return Ok(json!(net::interfaces())),
        _ => {}
    }
    let b = B.get().ok_or("Beacon has not been started")?;
    Ok(match f {
        "apply" => json!(b.apply(&arg::<Config>(a, "config")?)),
        "status" => b.status(), "log" => json!(b.log()), "inbox" => json!(b.inbox()),
        "pardon" => { b.pardon(host()?.parse().map_err(e)?); Value::Null }
        _ => return Err("unknown".into()),
    })
}

/// Kotlin: `external fun call(q: ByteArray): ByteArray` in com.expstudio.atlarilic.kit.Native
///
/// # Safety
/// Called by the Java runtime with a valid environment and array.
#[no_mangle]
pub unsafe extern "system" fn Java_com_expstudio_atlarilic_kit_Native_call(env: *mut jni_sys::JNIEnv, _: jni_sys::jclass, q: jni_sys::jbyteArray) -> jni_sys::jbyteArray {
    let f = &**env;
    let n = f.GetArrayLength.unwrap()(env, q);
    let mut b = vec![0u8; n as usize];
    f.GetByteArrayRegion.unwrap()(env, q, 0, n, b.as_mut_ptr() as *mut i8);
    let r = call(&b);
    let o = f.NewByteArray.unwrap()(env, r.len() as i32);
    if !o.is_null() { f.SetByteArrayRegion.unwrap()(env, o, 0, r.len() as i32, r.as_ptr() as *const i8); }
    o
}

#[cfg(test)]
mod tests {
    use super::*;
    fn ask(v: Value) -> Value { serde_json::from_slice(&call(v.to_string().as_bytes())).unwrap() }
    #[test]
    fn answers_and_errors() {
        assert_eq!(ask(json!({ "m": "shore.search", "q": "2+2", "apps": [] }))["ok"]["answer"], "4");
        assert!(ask(json!({ "m": "shore.palette", "accent": "red" }))["error"].is_string());
        assert!(ask(json!({ "m": "nope.x" }))["error"].is_string()); assert!(serde_json::from_slice::<Value>(&call(b"\xff{")).unwrap()["error"].is_string());
        let d = std::env::temp_dir().join(format!("bridge-{}", std::process::id())); std::fs::create_dir_all(d.join("a")).unwrap(); std::fs::create_dir_all(d.join("b")).unwrap(); std::fs::write(d.join("a/f"), "x").unwrap();
        let id = ask(json!({ "m": "harbor.transfer", "paths": [d.join("a/f")], "to": d.join("b"), "clash": "rename" }))["ok"].clone();
        for i in 0.. { let j = ask(json!({ "m": "harbor.job", "id": id })); if j["ok"]["finished"] == true { assert_eq!(j["ok"]["errors"], json!([])); break; } assert!(i < 200); std::thread::sleep(std::time::Duration::from_millis(10)); }
        assert!(d.join("b/f").exists()); assert!(ask(json!({ "m": "fathom.ask", "messages": [] }))["error"].is_string());
        std::fs::remove_dir_all(d).unwrap();
    }
}
