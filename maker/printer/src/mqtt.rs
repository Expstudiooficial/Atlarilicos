//! The live line to the printer (MQTT 3.1.1): status in, orders out.
use crate::{R, Say, tls::{Door, Seen, Stream}};
use serde_json::{Map, Value, json};
use std::io::{ErrorKind, Read, Write};
use std::sync::{Arc, Mutex, mpsc};
use std::time::{Duration, Instant};

fn packet(kind: u8, body: &[u8]) -> Vec<u8> { let mut o = vec![kind]; let mut n = body.len(); loop { let b = (n & 127) as u8; n >>= 7; o.push(if n > 0 { b | 128 } else { b }); if n == 0 { break; } } o.extend(body); o }
fn text(o: &mut Vec<u8>, t: &str) { o.extend((t.len() as u16).to_be_bytes()); o.extend(t.as_bytes()); }

/// Takes whole packets out of what has arrived.
fn take(b: &mut Vec<u8>) -> R<Option<(u8, Vec<u8>)>> {
    let (mut n, mut k) = (0usize, 1); loop { let Some(&c) = b.get(k) else { return Ok(None) }; n |= ((c & 127) as usize) << (7 * (k - 1)); k += 1; if c < 128 { break; } if k > 4 { return Err("The printer’s answer makes no sense.".into()); } }
    if n > 4 << 20 { return Err("The printer’s answer makes no sense.".into()); } if b.len() < k + n { return Ok(None); }
    let p = b[k..k + n].to_vec(); let h = b[0]; b.drain(..k + n); Ok(Some((h, p)))
}
/// P1 and A1 only send what changed, so news is laid over what is known.
pub(crate) fn merge(a: &mut Value, b: &Value) {
    match (a, b) {
        (Value::Object(a), Value::Object(b)) => for (k, v) in b { merge(a.entry(k.clone()).or_insert(Value::Null), v); },
        (Value::Array(a), Value::Array(b)) if !b.is_empty() && b.iter().all(|v| v.get("id").is_some()) => for v in b { match a.iter_mut().find(|x| x["id"] == v["id"]) { Some(x) => merge(x, v), None => a.push(v.clone()) } },
        (a, b) => *a = b.clone(),
    }
}
/// The few things a person wants to know.
pub(crate) fn short(p: &Value, serial: &str) -> Value {
    let n = |k: &str| p[k].as_f64().or_else(|| p[k].as_str().and_then(|v| v.trim_end_matches("dBm").parse().ok())); let t = |k: &str| p[k].as_str().unwrap_or("").to_string();
    let mut trays = vec![]; for a in p["ams"]["ams"].as_array().into_iter().flatten() { for t in a["tray"].as_array().into_iter().flatten() { let kind = t["tray_type"].as_str().unwrap_or(""); if !kind.is_empty() { let c = t["tray_color"].as_str().unwrap_or(""); trays.push(json!({"type": kind, "color": format!("#{}", c.get(..6).unwrap_or("cccccc"))})); } } }
    let light = p["lights_report"].as_array().into_iter().flatten().any(|l| l["node"] == "chamber_light" && l["mode"] == "on"); let err = n("print_error").unwrap_or(0.0) as u64;
    let error = if err != 0 { format!("The printer reports a problem ({:04X}-{:04X}). Its screen says what to do.", err >> 16, err & 0xffff) } else { String::new() }; let m = crate::model(serial);
    json!({"state": t("gcode_state"), "percent": n("mc_percent"), "left": n("mc_remaining_time"), "layer": n("layer_num"), "layers": n("total_layer_num"), "nozzle": n("nozzle_temper"), "nozzleTo": n("nozzle_target_temper"), "bed": n("bed_temper"), "bedTo": n("bed_target_temper"), "job": t("subtask_name"), "error": error, "trays": trays, "light": light,
        "wifi": n("wifi_signal").map(|v| if v > -60.0 { "Strong" } else if v > -72.0 { "Good" } else { "Weak" }), "model": m.map(|m| m.0), "camera": m.is_none_or(|m| matches!(m.0, "a1" | "a1mini" | "p1p" | "p1s"))})
}

pub struct Shared { pub print: Mutex<Value>, pub refused: Mutex<Option<String>> }
pub struct Line { tx: mpsc::Sender<Value>, pub shared: Arc<Shared>, pub serial: String, pub seen: Seen, n: std::sync::atomic::AtomicU32 }
impl Line {
    pub fn open(door: &Door, port: u16, code: &str, serial: &str, say: Say) -> R<Self> {
        let mut s = door.open(port)?; let seen = door.seen(); let named = seen.name.clone(); let looks = |v: &str| v.len() >= 10 && v.bytes().all(|c| c.is_ascii_alphanumeric());
        let serial = if serial.is_empty() { if !looks(&named) { return Err("Type the serial number too. The printer shows it under Device.".into()); } named } else { if !looks(serial) { return Err("This serial number has a typing mistake. It has letters and numbers only.".into()); } serial.to_string() };
        let mut b = vec![]; text(&mut b, "MQTT"); b.extend([4, 0xc2, 0, 45]); text(&mut b, &format!("maker-{:08x}", std::process::id() ^ std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.subsec_nanos()).unwrap_or(0))); text(&mut b, "bblp"); text(&mut b, code);
        s.write_all(&packet(0x10, &b)).and_then(|_| s.flush()).map_err(|e| e.to_string())?; let mut buf = vec![]; let hello = wait(&mut s, &mut buf, 0x20)?;
        match hello.get(1) { Some(0) => {} Some(4 | 5) => return Err("The access code is not right. It changes when you press the arrows next to it on the printer.".into()), c => return Err(format!("The printer refused the connection ({}).", c.copied().unwrap_or(99))) }
        let mut b = vec![0, 1]; text(&mut b, &format!("device/{serial}/report")); b.push(0); s.write_all(&packet(0x82, &b)).and_then(|_| s.flush()).map_err(|e| e.to_string())?;
        let (tx, rx) = mpsc::channel::<Value>(); let shared = Arc::new(Shared { print: Mutex::new(Value::Object(Map::new())), refused: Mutex::new(None) }); let sh = shared.clone(); let topic = format!("device/{serial}/request"); let sn = serial.clone();
        std::thread::spawn(move || { let why = run(s, buf, rx, &topic, &sn, &sh, &say); say(json!({"printer": {"on": false, "why": why}})); });
        let l = Self { tx, shared, serial, seen, n: 1.into() }; l.send(json!({"pushing": {"command": "pushall", "version": 1, "push_target": 1}}))?;
        let t = Instant::now(); while l.shared.print.lock().unwrap().get("gcode_state").is_none() { if t.elapsed() > Duration::from_secs(9) { return Err("The printer answers, but sends no status. Is the serial number right?".into()); } std::thread::sleep(Duration::from_millis(40)); } Ok(l)
    }
    /// Every order gets its own number.
    pub fn send(&self, mut v: Value) -> R<()> { let n = self.n.fetch_add(1, std::sync::atomic::Ordering::Relaxed).to_string(); if let Some(o) = v.as_object_mut() { for x in o.values_mut() { x["sequence_id"] = json!(n); } } self.tx.send(v).map_err(|_| "The connection to the printer is gone. Connect again.".into()) }
}
fn wait(s: &mut Stream, buf: &mut Vec<u8>, kind: u8) -> R<Vec<u8>> { loop { if let Some((k, p)) = take(buf)? && k & 0xf0 == kind { return Ok(p); } let mut b = [0; 4096]; match s.read(&mut b) { Ok(0) | Err(_) => return Err("The access code is not right, or the printer allows no connection from this network.".into()), Ok(n) => buf.extend(&b[..n]) } } }

fn run(mut s: Stream, mut buf: Vec<u8>, rx: mpsc::Receiver<Value>, topic: &str, serial: &str, sh: &Shared, say: &Say) -> String {
    let _ = s.sock.set_read_timeout(Some(Duration::from_millis(120))); let (mut heard, mut ping, mut told) = (Instant::now(), Instant::now(), Instant::now() - Duration::from_secs(5)); let mut news = false; let gone = "The connection to the printer was lost.".to_string(); let mut b = [0; 16384];
    loop {
        loop { match rx.try_recv() { Ok(v) => { let mut p = vec![]; text(&mut p, topic); p.extend(v.to_string().as_bytes()); if s.write_all(&packet(0x30, &p)).and_then(|_| s.flush()).is_err() { return gone; } } Err(mpsc::TryRecvError::Empty) => break, Err(_) => { let _ = s.write_all(&packet(0xe0, &[])); let _ = s.flush(); return "Not connected".into(); } } }
        if ping.elapsed() > Duration::from_secs(20) { ping = Instant::now(); if s.write_all(&packet(0xc0, &[])).and_then(|_| s.flush()).is_err() { return gone; } }
        match s.read(&mut b) { Ok(0) => return gone, Ok(n) => { buf.extend(&b[..n]); heard = Instant::now(); } Err(e) if matches!(e.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut | ErrorKind::Interrupted) => {} Err(_) => return gone }
        if heard.elapsed() > Duration::from_secs(60) { return gone; }
        loop {
            let (k, p) = match take(&mut buf) { Ok(Some(v)) => v, Ok(None) => break, Err(e) => return e }; if k & 0xf0 != 0x30 || p.len() < 2 { continue; }
            let mut at = 2 + u16::from_be_bytes([p[0], p[1]]) as usize; if k & 6 != 0 { let Some(id) = p.get(at..at + 2) else { continue }; let _ = s.write_all(&packet(0x40, id)); let _ = s.flush(); at += 2; }
            let Some(v) = p.get(at..).and_then(|b| serde_json::from_slice::<Value>(b).ok()) else { continue };
            for part in ["print", "system"] { let q = &v[part]; let r = q["result"].as_str().unwrap_or("").to_lowercase(); if !r.is_empty() && r != "success" && q["command"] != "push_status" { let why = q["reason"].as_str().unwrap_or(""); let why = if why.contains("verif") || q["err_code"].as_u64() == Some(84033543) { "The printer only listens to Bambu’s own programs. Switch on LAN Only and Developer Mode on the printer, or print with Bambu Studio.".to_string() } else { format!("The printer refused: {}", if why.is_empty() { &r } else { why }) }; *sh.refused.lock().unwrap() = Some(why.clone()); say(json!({"refused": why})); } }
            if let Some(q) = v.get("print") && (q["command"] == "push_status" || q.get("gcode_state").is_some()) { merge(&mut sh.print.lock().unwrap(), q); news = true; }
        }
        if news && told.elapsed() > Duration::from_millis(400) { news = false; told = Instant::now(); let v = short(&sh.print.lock().unwrap(), serial); say(json!({"printer": v})); }
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn news_is_laid_over() {
        let mut a = json!({"gcode_state": "RUNNING", "mc_percent": 3, "ams": {"ams": [{"id": "0", "tray": [{"id": "0", "tray_type": "PLA", "tray_color": "FF0000FF"}, {"id": "1"}]}]}}); merge(&mut a, &json!({"mc_percent": 4, "ams": {"ams": [{"id": "0", "tray": [{"id": "1", "tray_type": "PETG", "tray_color": "00FF00FF"}]}]}}));
        let s = short(&a, "01P00A000000001"); assert_eq!(s["percent"], 4.0); assert_eq!(s["trays"], json!([{"type": "PLA", "color": "#FF0000"}, {"type": "PETG", "color": "#00FF00"}])); assert_eq!(s["model"], "p1s"); assert_eq!(s["state"], "RUNNING");
    }
    #[test] fn packets_in_pieces() { let p = packet(0x30, &vec![7; 300]); let mut b = p[..100].to_vec(); assert!(take(&mut b).unwrap().is_none()); b.extend(&p[100..]); b.push(1); let (k, v) = take(&mut b).unwrap().unwrap(); assert_eq!((k, v.len(), b.len()), (0x30, 300, 1)); assert!(take(&mut vec![0x30, 255, 255, 255, 255, 1]).is_err()); }
}
