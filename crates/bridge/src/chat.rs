//! Fathom for the app: one loaded model, chats watched from the screen, and an API in the shape
//! most AI apps already speak (`/v1/chat/completions`), so any of them can use the phone's own model.
use super::*;
use beacon::{guard, http::{self, reply, send, Out}};
use fathom::{Config, Engine, Opts, Stats};
use std::{io::{self, Write}, net::{IpAddr, TcpListener, TcpStream}, sync::atomic::{AtomicBool, AtomicU64, AtomicUsize}, time::{Duration, SystemTime, UNIX_EPOCH}};

#[derive(Default)]
struct Live { text: Mutex<Vec<u8>>, layer: AtomicUsize, layers: AtomicUsize, passes: AtomicUsize, done: AtomicBool, end: Mutex<Value> }
pub(crate) struct Loaded { pub name: String, pub e: Mutex<(Engine, Option<Engine>)>, pub cancel: Vec<Arc<AtomicBool>>, live: Mutex<Arc<Live>> }
static M: Mutex<Option<Arc<Loaded>>> = Mutex::new(None);
static SERVER: Mutex<Option<Arc<AtomicBool>>> = Mutex::new(None);
static ASKED: AtomicU64 = AtomicU64::new(0);

pub(crate) fn cur() -> Result<Arc<Loaded>, String> { M.lock().unwrap().clone().ok_or_else(|| "no model is loaded".to_string()) }
fn opts(a: &Value) -> Opts { Opts { max: or(a, "max", 512), temp: or(a, "temp", 0.7), top_k: or(a, "top_k", 40), top_p: or(a, "top_p", 0.9), repeat: or(a, "repeat", 1.05), seed: or(a, "seed", 1), guess: or(a, "guess", 8) } }

impl Loaded {
    fn answer(&self, g: &mut (Engine, Option<Engine>), msgs: &[(String, String)], think: bool, o: &Opts, step: impl FnMut(usize, usize), mut out: impl FnMut(&[u8]) -> bool) -> Result<Stats, String> {
        self.cancel.iter().for_each(|c| c.store(false, Relaxed));
        let (m, h) = g;
        let prompt = m.tok.chat(&msgs.iter().map(|x| (&x.0[..], &x.1[..])).collect::<Vec<_>>(), think);
        let stop = m.cancel.clone();
        match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| m.generate(&prompt, o, h.as_mut(), step, |b| out(b) && !stop.load(Relaxed)))) {
            Ok(Ok(s)) => Ok(s),
            Ok(Err(x)) if x.kind() == io::ErrorKind::Interrupted => Err("stopped".into()),
            Ok(Err(x)) => Err(x.to_string()), Err(_) => Err("the model stopped unexpectedly".into()),
        }
    }
}

pub fn fathom_(f: &str, a: &Value) -> R {
    Ok(match f {
        "info" => { let p: PathBuf = arg(a, "path")?; let g = fathom::gguf::Gguf::open(&p).map_err(e)?; let s = |k: &str| g.meta.get(k).and_then(|v| v.s()).unwrap_or("").to_string(); json!({ "name": s("general.name"), "family": s("general.architecture"), "bytes": g.file_len }) }
        "load" => {
            unload();
            let c = Config { budget: or(a, "ram_mb", 0u64) << 20, ctx: or(a, "ctx", 4096), drop_cache: or(a, "drop_cache", false), ..Default::default() };
            let c = Config { threads: match or(a, "threads", 0) { 0 => c.threads, n => n }, ..c };
            let all = Config { budget: u64::MAX, ..c.clone() };
            let m = Engine::open(&arg::<PathBuf>(a, "path")?, if or(a, "full", false) { &all } else { &c }).map_err(e)?;
            let h = match or(a, "helper", String::new()) { s if s.is_empty() => None, s => Some(Engine::open(Path::new(&s), &all).map_err(e)?) };
            let v = json!({ "name": m.name, "streaming": m.streaming(), "bytes": m.file_len, "helper": h.as_ref().is_some_and(|h| h.vocab() == m.vocab()) });
            let cancel = std::iter::once(&m).chain(&h).map(|x| x.cancel.clone()).collect();
            *M.lock().unwrap() = Some(Arc::new(Loaded { name: m.name.clone(), e: Mutex::new((m, h)), cancel, live: Default::default() }));
            v
        }
        "unload" => { unload(); Value::Null }
        "ask" => {
            let l = cur()?;
            // Only checks: the thread below takes the lock for real.
            if l.e.try_lock().is_err() { return Err("it is still answering the last question".into()); }
            let (msgs, o, think): (Vec<(String, String)>, _, _) = (arg(a, "messages")?, opts(a), or(a, "think", false));
            let live = Arc::new(Live::default());
            *l.live.lock().unwrap() = live.clone();
            std::thread::spawn(move || {
                let mut g = l.e.lock().unwrap_or_else(|p| p.into_inner());
                let r = l.answer(&mut g, &msgs, think, &o, |i, n| { live.layer.store(i, Relaxed); live.layers.store(n, Relaxed); if i == n { live.passes.fetch_add(1, Relaxed); } }, |b| { live.text.lock().unwrap().extend_from_slice(b); true });
                *live.end.lock().unwrap() = match r {
                    Ok(s) => json!({ "tokens": s.tokens, "prompt": s.prompt, "speed": s.tokens as f64 / s.gen_time.as_secs_f64().max(1e-6), "guessed": s.guessed, "accepted": s.accepted, "ram": g.0.weight_ram() + g.0.kv_ram(), "read": g.0.bytes_read() }),
                    Err(x) => json!({ "error": x }),
                };
                live.done.store(true, Relaxed);
            });
            Value::Null
        }
        "poll" => {
            let l = cur()?.live.lock().unwrap().clone();
            let done = l.done.load(Relaxed);
            let t = l.text.lock().unwrap();
            json!({ "text": whole(&t, done), "done": done, "layer": l.layer.load(Relaxed), "layers": l.layers.load(Relaxed), "passes": l.passes.load(Relaxed), "end": *l.end.lock().unwrap() })
        }
        "stop" => { cur()?.cancel.iter().for_each(|c| c.store(true, Relaxed)); Value::Null }
        "serve" => { serve(or(a, "port", 8090), or(a, "lan", false), or(a, "key", String::new())).map_err(e)?; Value::Null }
        "unserve" => { if let Some(s) = SERVER.lock().unwrap().take() { s.store(true, Relaxed); } Value::Null }
        "serving" => json!({ "on": SERVER.lock().unwrap().is_some(), "asked": ASKED.load(Relaxed), "ip": beacon::net::lan_ip().map(|i| i.to_string()) }),
        _ => return Err("unknown".into()),
    })
}
fn unload() { if let Some(l) = M.lock().unwrap().take() { l.cancel.iter().for_each(|c| c.store(true, Relaxed)); } }
/// Holds back a character that has only half arrived.
fn whole(t: &[u8], done: bool) -> String { let n = match std::str::from_utf8(t) { Err(x) if x.error_len().is_none() && !done => x.valid_up_to(), _ => t.len() }; String::from_utf8_lossy(&t[..n]).into_owned() }

fn serve(port: u16, lan: bool, key: String) -> io::Result<()> {
    // Open to the network without a key would let anyone nearby use the phone's processor.
    if lan && key.len() < 8 { return Err(io::Error::other("choose an access key of at least 8 characters before allowing other devices")); }
    if let Some(s) = SERVER.lock().unwrap().take() { s.store(true, Relaxed); std::thread::sleep(Duration::from_millis(60)); }
    let l = TcpListener::bind((if lan { "0.0.0.0" } else { "127.0.0.1" }, port))?;
    l.set_nonblocking(true)?;
    let off = Arc::new(AtomicBool::new(false));
    *SERVER.lock().unwrap() = Some(off.clone());
    let key = Arc::new((guard::hash(&key), key.is_empty(), key));
    let open = Arc::new(AtomicUsize::new(0));
    std::thread::spawn(move || while !off.load(Relaxed) {
        let Ok((s, _)) = l.accept() else { std::thread::sleep(Duration::from_millis(25)); continue };
        if open.load(Relaxed) >= 32 { continue; }
        let (key, open) = (key.clone(), open.clone());
        open.fetch_add(1, Relaxed);
        std::thread::spawn(move || { let _ = s.set_nonblocking(false); http::setup(&s); let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| one(s, key.1, &key.2))); open.fetch_sub(1, Relaxed); });
    });
    Ok(())
}
fn same(a: &[u8], b: &[u8]) -> bool { a.len() == b.len() && a.iter().zip(b).fold(0, |x, (a, b)| x | (a ^ b)) == 0 }
fn oops(code: u16, m: &str) -> http::Reply { reply(code, "application/json", json!({ "error": { "message": m, "type": "invalid_request_error" } }).to_string()) }
/// Message contents are plain text or a list of parts; only text parts are understood.
fn content(v: &Value) -> Option<String> { match v { Value::String(s) => Some(s.clone()), Value::Array(p) => p.iter().map(|x| x["text"].as_str().map(str::to_string)).collect(), Value::Null => Some(String::new()), _ => None } }

fn one(mut s: TcpStream, open: bool, key: &str) -> io::Result<()> {
    let mut r: http::In = io::BufReader::new(s.try_clone()?);
    let q = http::read(&mut r)?;
    let body = http::Payload::new(&mut r, q.len).text(4 << 20)?;
    let _: IpAddr = q.peer;
    // A web page open on the phone must not be able to use a server meant for apps.
    if let Some(o) = q.header("origin") { if open && !o.starts_with("http://localhost") && !o.starts_with("http://127.0.0.1") { return send(&mut s, oops(403, "web pages may not use this server without an access key"), false, true); } }
    if !open && !q.header("authorization").and_then(|h| h.strip_prefix("Bearer ")).is_some_and(|k| same(k.trim().as_bytes(), key.as_bytes())) { return send(&mut s, oops(401, "wrong or missing access key"), false, true); }
    let l = match cur() { Ok(l) => l, Err(m) => return send(&mut s, oops(503, &m), false, true) };
    let now = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs());
    if q.path == "/v1/models" { return send(&mut s, http::json(&json!({ "object": "list", "data": [{ "id": l.name, "object": "model", "created": now, "owned_by": "fathom" }] })), false, true); }
    if q.path != "/v1/chat/completions" { return send(&mut s, oops(404, "this server has /v1/models and /v1/chat/completions"), false, true); }
    if q.method != "POST" { return send(&mut s, oops(405, "send a POST request"), false, true); }
    let Ok(b) = serde_json::from_slice::<Value>(&body) else { return send(&mut s, oops(400, "that is not JSON"), false, true) };
    let msgs: Option<Vec<(String, String)>> = b["messages"].as_array().and_then(|m| m.iter().map(|x| Some((x["role"].as_str()?.to_string(), content(&x["content"])?))).collect());
    let Some(msgs) = msgs.filter(|m| !m.is_empty()) else { return send(&mut s, oops(400, "messages must be a list of role and text content"), false, true) };
    let Ok(mut g) = l.e.try_lock() else { return send(&mut s, oops(503, "the model is busy with another question"), false, true) };
    ASKED.fetch_add(1, Relaxed);
    let o = Opts { max: or(&b, "max_tokens", or(&b, "max_completion_tokens", 512)), temp: or(&b, "temperature", 0.7), top_p: or(&b, "top_p", 0.9), seed: or(&b, "seed", now), ..opts(&Value::Null) };
    let id = format!("chatcmpl-{:x}{:x}", now, ASKED.load(Relaxed));
    let piece = |delta: Value, end: Value| format!("data: {}\n\n", json!({ "id": id, "object": "chat.completion.chunk", "created": now, "model": l.name, "choices": [{ "index": 0, "delta": delta, "finish_reason": end }] }));
    let stream = or(&b, "stream", false);
    let (mut text, mut sent) = (vec![], 0);
    if stream { s.write_all(b"HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")?; s.write_all(piece(json!({ "role": "assistant", "content": "" }), Value::Null).as_bytes())?; }
    let mut w = s.try_clone()?;
    let res = l.answer(&mut g, &msgs, or(&b, "think", false), &o, |_, _| {}, |x| { text.extend_from_slice(x); if !stream { return true; } let t = whole(&text, false); let n = t.len(); if n <= sent { return true; } let ok = w.write_all(piece(json!({ "content": &t[sent..] }), Value::Null).as_bytes()).is_ok(); sent = n; ok });
    drop(g);
    let end = match &res { Ok(x) if x.tokens >= o.max => "length", _ => "stop" };
    if stream { if let Err(m) = &res { s.write_all(format!("data: {}\n\n", json!({ "error": { "message": m } })).as_bytes())?; } return s.write_all(format!("{}data: [DONE]\n\n", piece(json!({}), json!(end))).as_bytes()); }
    let r = match res { Err(m) => oops(500, &m), Ok(x) => http::json(&json!({ "id": id, "object": "chat.completion", "created": now, "model": l.name, "choices": [{ "index": 0, "message": { "role": "assistant", "content": whole(&text, true) }, "finish_reason": end }], "usage": { "prompt_tokens": x.prompt, "completion_tokens": x.tokens, "total_tokens": x.prompt + x.tokens } })) };
    debug_assert!(matches!(r.body, Out::Bytes(_)));
    send(&mut s, r, false, true)
}
