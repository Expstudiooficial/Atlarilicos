//! Atla for the app: the brain in `pilot`, and its thinking on the phone with the model that AI Chat has loaded.
use super::*;
use crate::chat::cur;
use fathom::Opts;
use pilot::{brain::{self, Shot}, screen::Raws, small::Bit, Pilot, Setup};

static NOW: Mutex<Option<Pilot>> = Mutex::new(None);
/// The last picture and its place in the model, so it is looked at only once.
static SEEN: Mutex<Option<(String, String, Vec<u32>)>> = Mutex::new(None);

pub fn atla_(f: &str, a: &Value) -> R {
    let (words, yes) = (a["text"].as_str().unwrap_or(""), or(a, "yes", false));
    let service = a["service"].as_str().unwrap_or("");
    let (kind, key) = (brain::kind(service), a["key"].as_str().unwrap_or(""));
    let url = || brain::safe_url(match a["url"].as_str().unwrap_or("").trim() { "" => brain::home(service).0, u => u });
    match f {
        "models" => return Ok(brain::models(kind, &url()?, key)),
        "models_read" => return Ok(json!(brain::read_models(kind, words))),
        "first" => return Ok(json!(brain::home(service).1)),
        "hear" => return Ok(brain::hear(&url()?, key, a["model"].as_str().filter(|m| !m.is_empty()).unwrap_or(brain::home("gemini").1), words)),
        "heard_words" => return Ok(json!(brain::heard(words))),
        "risk" => return Ok(json!(pilot::risk::of_name(words))),
        // The instant answer for simple things, or null when the AI should think.
        "quick" => return Ok(pilot::quick::read(words, &or::<Vec<pilot::App>>(a, "apps", vec![]), a["now"].as_str().unwrap_or(""), or(a, "battery", -1)).unwrap_or(Value::Null)),
        _ => {}
    }
    let mut g = NOW.lock().unwrap_or_else(|x| x.into_inner());
    if f == "begin" { *g = Some(Pilot::new(arg::<Setup>(a, "setup")?)?); return Ok(Value::Null); }
    if f == "end" { *g = None; return Ok(Value::Null); }
    let p = g.as_mut().ok_or("Nothing is running")?;
    let r: Raws = or(a, "screen", Raws::default());
    let view = or(a, "view", (0, 0));
    let shots: Vec<Shot> = a["shots"].as_array().into_iter().flatten().filter_map(|s| Some(Shot { data: s["data"].as_str()?.into(), ago: s["ago"].as_f64().unwrap_or(0.0) })).collect();
    Ok(match f {
        "say" => p.say(words, &r, view, &shots),
        "saw" => p.saw(&r, view, &shots),
        "did" => p.did(yes, words, &r),
        "answer" => p.answer(yes, words, &r),
        "heard" => p.heard(or(a, "status", 0), words, or(a, "after", 0), &r),
        // Takes as long as the model needs. `fathom.stop` ends it early.
        "think" => {
            let (bits, thin) = (p.prompt(), p.thin());
            drop(g);
            let t = think(&bits, a["pictures"].as_str().unwrap_or("auto"), thin, a["eyes"].as_str().unwrap_or(""))?;
            let mut g = NOW.lock().unwrap_or_else(|x| x.into_inner());
            g.as_mut().ok_or("Stopped")?.heard(200, &t, 0, &r)
        }
        _ => return Err("unknown".into()),
    })
}

fn think(bits: &[Bit], pictures: &str, thin: bool, eyes: &str) -> Result<String, String> {
    let l = cur()?;
    let mut g = l.e.try_lock().map_err(|_| "AI Chat is still answering another question")?;
    l.cancel.iter().for_each(|c| c.store(false, Relaxed));
    let (m, h) = &mut *g;
    if !m.tok.gemma() { return Err("Atla on the phone needs the Gemma 4 model. Get it in AI Chat.".into()); }
    let look = pictures == "always" || pictures == "auto" && thin;
    if look && !m.sees() && !eyes.is_empty() { m.open_eye(Path::new(eyes), !m.streaming()).map_err(e)?; }
    let mut t = vec![];
    for (i, b) in bits.iter().enumerate() {
        let pic = |j: usize| matches!(bits.get(j), Some(Bit::Pic(_)));
        match b {
            // The signs around a picture go with it.
            Bit::Mark(s) if (pic(i + 1) || i > 0 && pic(i - 1)) && !(look && m.sees()) => { let _ = s; }
            Bit::Mark(s) => m.tok.control(s, &mut t),
            Bit::Text(s) => m.tok.encode(s, &mut t),
            Bit::Pic(s) if look && m.sees() => t.extend(see(m, &l.name, s)?),
            Bit::Pic(_) => {}
        }
    }
    let mut out = vec![];
    let o = Opts { max: 400, temp: 0.2, top_k: 40, top_p: 0.9, repeat: 1.0, seed: 1, guess: 8 };
    m.keep_pics(&t);
    let stop = m.cancel.clone();
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| m.generate(&t, &o, h.as_mut(), |_, _| {}, |b| { out.extend_from_slice(b); !stop.load(Relaxed) && !out.ends_with(b"<tool_call|>") }))).map_err(|_| "the model stopped unexpectedly")?.map_err(e)?;
    if stop.load(Relaxed) { return Err("stopped".into()); }
    Ok(String::from_utf8_lossy(&out).into_owned())
}
/// A picture for the phone's own model is "rgb:WIDTH:HEIGHT:" and its colours in base64.
fn see(m: &mut fathom::Engine, name: &str, s: &str) -> Result<Vec<u32>, String> {
    let mut c = SEEN.lock().unwrap_or_else(|x| x.into_inner());
    if let Some((n, d, t)) = &*c { if n == name && d == s && m.has(t) { return Ok(t.clone()); } }
    let mut p = s.splitn(4, ':');
    let (Some("rgb"), Some(Ok(w)), Some(Ok(h)), Some(b)) = (p.next(), p.next().map(str::parse::<usize>), p.next().map(str::parse::<usize>), p.next()) else { return Err("that picture cannot be read".into()) };
    let t = m.look(&unbase(b).ok_or("that picture cannot be read")?, w, h, 140).map_err(e)?;
    *c = Some((name.into(), s.into(), t.clone()));
    Ok(t)
}
fn unbase(s: &str) -> Option<Vec<u8>> {
    let (mut o, mut acc, mut n) = (Vec::with_capacity(s.len() * 3 / 4), 0u32, 0);
    for c in s.bytes() {
        let v = match c { b'A'..=b'Z' => c - b'A', b'a'..=b'z' => c - b'a' + 26, b'0'..=b'9' => c - b'0' + 52, b'+' => 62, b'/' => 63, b'=' => break, b'\n' | b'\r' => continue, _ => return None };
        acc = acc << 6 | v as u32; n += 6;
        if n >= 8 { n -= 8; o.push((acc >> n) as u8); }
    }
    Some(o)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn base64_comes_back() { assert_eq!(unbase("aGVsbG8gd29ybGQ=").unwrap(), b"hello world"); }
    /// With the real model: GEMMA=/path/to/model.gguf cargo test --release -p bridge gemma -- --ignored --nocapture
    #[test]
    #[ignore]
    fn gemma_uses_a_phone() {
        let Ok(path) = std::env::var("GEMMA") else { return };
        let ask = |q: Value| -> Value { let v: Value = serde_json::from_slice(&call(q.to_string().as_bytes())).unwrap(); assert!(v["error"].is_null(), "{v}"); v["ok"].clone() };
        ask(json!({ "m": "fathom.load", "path": path, "full": std::env::var("STREAM").is_err(), "ram_mb": 700, "ctx": 8192 }));
        ask(json!({ "m": "atla.begin", "setup": { "service": "local", "steps": 20, "apps": [{ "name": "YouTube", "pkg": "com.google.android.youtube", "go": "yt" }, { "name": "Gmail", "pkg": "gm", "go": "gm" }] } }));
        let n = |t: &str, f: u32, y: i32| json!({ "t": t, "f": f, "b": [0, y, 1000, y + 90], "up": -1 });
        let home = json!({ "app": "Home", "pkg": "com.expstudio.atlarilic.shore", "w": 1000, "h": 2000, "nodes": [n("Gmail", 1, 100), n("Files", 1, 200), n("Camera", 1, 300), n("Phone", 1, 400)] });
        let tube = json!({ "app": "YouTube", "pkg": "com.google.android.youtube", "w": 1000, "h": 2000, "nodes": [n("Search YouTube", 2, 10), n("Ad: Buy a car today", 1, 200), n("Cat falls off a sofa, 2 million views", 1, 400), n("Home", 1, 1800), n("Shorts", 1, 1900)] });
        let t = std::time::Instant::now();
        let mut v = ask(json!({ "m": "atla.say", "text": "Open YouTube and search for lofi music", "screen": home }));
        let mut screen = home;
        for _ in 0..8 {
            v = match v["do"].as_str().unwrap() { "local" => ask(json!({ "m": "atla.think", "screen": screen })), "act" => { if v["act"] == "open" { screen = tube.clone(); } ask(json!({ "m": "atla.did", "yes": true, "text": "", "screen": screen })) } "look" => ask(json!({ "m": "atla.saw", "screen": screen })), _ => break };
            println!("{:5.1}s {v}", t.elapsed().as_secs_f64());
        }
    }
}
