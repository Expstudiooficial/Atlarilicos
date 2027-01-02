//! Instant answers for the simple things: timers, alarms, lights, Wi-Fi and opening apps. They are read here in a few
//! microseconds and done at once, without asking an AI, without the network and without a key. Anything longer or
//! less clear goes on to the AI as before.
use crate::{pick, plain, App};
use serde_json::{json, Value};

/// Close enough to a word, so "timr" and "flashlite" still count.
fn like(w: &str, k: &str) -> bool {
    if w == k { return true; } if ["time", "times", "tiger"].contains(&w) { return false; } let (a, b): (Vec<char>, Vec<char>) = (w.chars().collect(), k.chars().collect()); if b.len() < 5 || a.len().abs_diff(b.len()) > 1 { return false; }
    let mut d: Vec<usize> = (0..=b.len()).collect();
    for i in 1..=a.len() { let mut p = d[0]; d[0] = i; for j in 1..=b.len() { let t = d[j]; d[j] = (d[j] + 1).min(d[j - 1] + 1).min(p + usize::from(a[i - 1] != b[j - 1])); p = t; } }
    d[b.len()] <= 1
}
fn has(ws: &[&str], keys: &[&str]) -> bool { ws.iter().any(|w| keys.iter().any(|k| like(w, k))) }
fn phrase(s: &str, keys: &[&str]) -> bool { keys.iter().any(|k| format!(" {s} ").contains(&format!(" {k} "))) }

/// How long, from words like "5 min", "1 hour 30 minutes" or "90 s". A bare number counts as minutes.
fn span(ws: &[&str]) -> Option<i64> {
    let mut all = 0.0; let mut seen = false; let mut bare = None;
    for (i, w) in ws.iter().enumerate() {
        let (n, rest) = split_num(w); let Some(n) = n else { continue };
        let unit = if rest.is_empty() { ws.get(i + 1).copied().unwrap_or("") } else { rest };
        let k = match unit { u if u.starts_with('h') => 3600.0, u if u.starts_with("mi") || u == "m" => 60.0, u if u.starts_with('s') => 1.0, _ => { bare = Some(n); continue } };
        all += n * k; seen = true;
    }
    let s = if seen { all } else { bare? * 60.0 }; (s >= 1.0 && s <= 86_400.0).then_some(s.round() as i64)
}
fn split_num(w: &str) -> (Option<f64>, &str) { let i = w.find(|c: char| !(c.is_ascii_digit() || c == '.' || c == ',')).unwrap_or(w.len()); (w[..i].replace(',', ".").parse().ok(), &w[i..]) }
fn say_span(s: i64) -> String { let (h, m, x) = (s / 3600, s % 3600 / 60, s % 60); let mut p = vec![]; if h > 0 { p.push(format!("{h} hour{}", if h == 1 { "" } else { "s" })); } if m > 0 { p.push(format!("{m} minute{}", if m == 1 { "" } else { "s" })); } if x > 0 { p.push(format!("{x} second{}", if x == 1 { "" } else { "s" })); } p.join(" ") }

/// A clock time such as 7, 7:30, 730 or 6 pm.
fn clock(ws: &[&str]) -> Option<(i64, i64)> {
    for (i, w) in ws.iter().enumerate() {
        let t = w.trim_end_matches("am").trim_end_matches("pm"); let pm = w.ends_with("pm") || ws.get(i + 1) == Some(&"pm"); let am = w.ends_with("am") || ws.get(i + 1) == Some(&"am");
        let (h, m) = if let Some((h, m)) = t.split_once(':').or_else(|| t.split_once('.')) { (h.parse::<i64>().ok()?, m.parse::<i64>().ok()?) } else if t.len() >= 3 && t.len() <= 4 && t.chars().all(|c| c.is_ascii_digit()) { let v: i64 = t.parse().ok()?; (v / 100, v % 100) } else if let Ok(h) = t.parse::<i64>() { (h, 0) } else { continue };
        let h = if pm && h < 12 { h + 12 } else if am && h == 12 { 0 } else { h };
        if (0..24).contains(&h) && (0..60).contains(&m) { return Some((h, m)); }
    }
    None
}

/// The instant answer for these words, or None when the AI should think about them.
/// `now` is the time as the phone shows it and `battery` the charge in percent, for the two questions it can answer itself.
pub fn read(words: &str, apps: &[App], now: &str, battery: i64) -> Option<Value> {
    let low = words.to_lowercase(); let s: String = low.chars().map(|c| if c.is_alphanumeric() || c == ':' || c == '.' || c == '%' { c } else { ' ' }).collect();
    let s = s.split_whitespace().map(|w| w.trim_end_matches('.')).collect::<Vec<_>>().join(" "); let ws: Vec<&str> = s.split(' ').filter(|w| !w.is_empty()).collect();
    // Long requests, or several steps in one, need the AI.
    if ws.is_empty() || ws.len() > 9 || phrase(&s, &["and then", "then", "after that", "if", "when", "message", "text", "send", "call", "email", "buy", "pay"]) { return None; }
    let on = phrase(&s, &["on", "turn on", "switch on", "enable", "start", "zapni", "an", "ein"]); let off = phrase(&s, &["off", "turn off", "switch off", "disable", "stop", "vypni", "aus"]);
    let act = |a: Value, done: String| { let mut a = a; a["do"] = json!("act"); a["why"] = json!(""); a["done"] = json!(done); Some(a) };

    if has(&ws, &["timer", "countdown", "casovac", "minutnik"]) && !off { let t = span(&ws)?; return act(json!({ "act": "timer", "seconds": t, "text": "", "label": "Start a timer" }), format!("A timer for {} is running.", say_span(t))); }
    if has(&ws, &["alarm", "budik", "wecker"]) || phrase(&s, &["wake me", "wake me up"]) { if off { return None; } let (h, m) = clock(&ws)?; return act(json!({ "act": "alarm", "hour": h, "minute": m, "text": "", "label": "Set an alarm" }), format!("The alarm is set for {h:02}:{m:02}.")); }
    let what = if has(&ws, &["flashlight", "flashlite", "torch", "baterka", "lampa", "taschenlampe"]) || phrase(&s, &["flash light", "light"]) && ws.len() <= 4 { Some(("flashlight", "The flashlight")) }
        else if has(&ws, &["wifi", "wi-fi", "wlan"]) || phrase(&s, &["wi fi"]) { Some(("wifi", "Wi-Fi")) } else if has(&ws, &["bluetooth"]) { Some(("bluetooth", "Bluetooth")) }
        else if phrase(&s, &["dark mode", "dark theme", "night mode", "tmavy rezim"]) { Some(("dark_mode", "Dark mode")) } else if phrase(&s, &["do not disturb", "dont disturb", "dnd", "nerusit"]) { Some(("do_not_disturb", "Do not disturb")) }
        else if phrase(&s, &["battery saver", "power saving", "power saver", "saving mode"]) { Some(("battery_saver", "Battery saver")) } else { None };
    if let Some((w, name)) = what { let v = if off { 0 } else if on || w == "flashlight" { 1 } else { return None }; return act(json!({ "act": "phone", "what": w, "value": v, "label": format!("{name} {}", if v == 1 { "on" } else { "off" }) }), format!("{name} is {}.", if v == 1 { "on" } else { "off" })); }
    for (key, w) in [("volume", "volume"), ("brightness", "brightness"), ("hlasitost", "volume"), ("jas", "brightness")] {
        if has(&ws, &[key]) { let n = if phrase(&s, &["max", "full", "maximum"]) { 100.0 } else if phrase(&s, &["mute", "zero", "min"]) { 0.0 } else { ws.iter().find_map(|x| split_num(x).0)? }; let n = n.clamp(0.0, 100.0) as i64;
            return act(json!({ "act": "phone", "what": w, "value": n, "label": format!("Set {w} to {n}%") }), format!("The {w} is at {n}%.")); }
    }
    if let Some(rest) = ["open the app ", "open app ", "open ", "launch ", "start ", "otvor ", "spusti ", "offne ", "öffne "].iter().find_map(|p| s.strip_prefix(p)) {
        let rest = rest.trim_start_matches("the ").trim_end_matches(" app"); let a = pick(apps, rest)?; let (q, n) = (plain(rest), plain(&a.name));
        // Only a name that is clearly this app, so "open my last photo" still goes to the AI.
        if !(n == q || n.starts_with(&q) && q.chars().count() >= 3 || q.starts_with(&n) && q.len() - n.len() <= 2) { return None; }
        return act(json!({ "act": "open", "app": a.go, "pkg": a.pkg, "label": format!("Open {}", a.name) }), format!("{} is open.", a.name));
    }
    if let Some(q) = ["search for ", "search ", "google ", "look up ", "hladaj "].iter().find_map(|p| s.strip_prefix(p)) { if q.len() > 1 { return act(json!({ "act": "link", "link": q, "web": false, "label": format!("Search {q}") }), format!("Here is what the web says about {q}.")); } }
    if !now.is_empty() && (phrase(&s, &["what time is it", "whats the time", "what is the time", "time", "kolko je hodin"]) && ws.len() <= 5) { return Some(json!({ "do": "done", "text": format!("It is {now}.") })); }
    if battery >= 0 && has(&ws, &["battery", "bateria", "akku"]) && ws.len() <= 5 && !phrase(&s, &["saver", "saving"]) { return Some(json!({ "do": "done", "text": format!("The battery is at {battery}%.") })); }
    None
}

#[cfg(test)]
mod tests {
    use super::*;
    fn apps() -> Vec<App> { ["YouTube", "Camera", "Files", "Google Maps", "Settings"].iter().map(|n| App { name: n.to_string(), pkg: format!("p.{n}"), go: format!("p.{n}/.Main") }).collect() }
    fn r(w: &str) -> Option<Value> { read(w, &apps(), "11:04", 70) }
    #[test] fn timers() { assert_eq!(r("set a timer for 5 minutes").unwrap()["seconds"], 300); assert_eq!(r("timr 1 hour 30 min").unwrap()["seconds"], 5400); assert_eq!(r("90s timer").unwrap()["seconds"], 90); assert_eq!(r("timer 10").unwrap()["seconds"], 600); assert!(r("timer").is_none()); }
    #[test] fn alarms() { let a = r("wake me up at 6:45").unwrap(); assert_eq!((a["hour"].as_i64(), a["minute"].as_i64()), (Some(6), Some(45))); assert_eq!(r("alarm 7 pm").unwrap()["hour"], 19); assert_eq!(r("set an alarm for 730").unwrap()["minute"], 30); }
    #[test] fn switches() {
        assert_eq!(r("turn on the flashlight").unwrap()["what"], "flashlight"); assert_eq!(r("flashlite off").unwrap()["value"], 0); assert_eq!(r("wifi off").unwrap()["what"], "wifi"); assert_eq!(r("dark mode on").unwrap()["value"], 1);
        assert!(r("bluetooth").is_none()); assert_eq!(r("volume 40").unwrap()["value"], 40); assert_eq!(r("brightness max").unwrap()["value"], 100);
    }
    #[test] fn apps_and_search() {
        assert_eq!(r("open youtube").unwrap()["pkg"], "p.YouTube"); assert_eq!(r("Open the camera app").unwrap()["pkg"], "p.Camera"); assert_eq!(r("open maps").map(|v| v["pkg"].clone()), None);
        assert!(r("open my last photo").is_none()); assert_eq!(r("search for pizza near me").unwrap()["link"], "pizza near me");
    }
    #[test] fn leaves_the_rest_to_the_ai() { for w in ["open youtube and then scroll shorts for 20 minutes", "send a message to mum", "what is on my screen", "turn on wifi if i am at home", "fill in this form"] { assert!(r(w).is_none(), "{w}"); } }
    #[test] fn questions() { assert_eq!(r("what time is it?").unwrap()["text"], "It is 11:04."); assert_eq!(r("battery?").unwrap()["text"], "The battery is at 70%."); assert_eq!(r("battery saver on").unwrap()["what"], "battery_saver"); }
}
