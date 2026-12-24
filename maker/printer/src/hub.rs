//! What the screens can ask for. The same on Android and on Windows.
use crate::{Ports, R, Say, camera, find, ftp, mqtt, tls::Door};
use md5::{Digest, Md5};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::sync::{Arc, Mutex, atomic::{AtomicBool, AtomicU64, Ordering::Relaxed}, mpsc};
use std::time::{Duration, Instant};

struct Link { door: Door, line: mqtt::Line, code: String, ports: Ports, camera: Option<Arc<AtomicBool>> }
struct File { name: String, data: Vec<u8>, size: usize }
pub struct Hub { link: Mutex<Option<Arc<Mutex<Link>>>>, files: Mutex<HashMap<u64, File>>, next: AtomicU64, say: Say, news: Mutex<mpsc::Receiver<Value>>, pub ports: Ports }

fn unbase64(t: &str) -> R<Vec<u8>> { let (mut o, mut v, mut n) = (Vec::with_capacity(t.len() * 3 / 4), 0u32, 0); for c in t.bytes() { let x = match c { b'A'..=b'Z' => c - 65, b'a'..=b'z' => c - 71, b'0'..=b'9' => c + 4, b'+' => 62, b'/' => 63, b'=' => break, _ => return Err("damaged data".into()) } as u32; v = v << 6 | x; n += 6; if n >= 8 { n -= 8; o.push((v >> n) as u8); } } Ok(o) }
/// Safe on every card and in every order to the printer.
pub fn plain(name: &str) -> String { let n = name.strip_suffix(".gcode.3mf").unwrap_or(name); let s: String = n.chars().map(|c| if c.is_ascii_alphanumeric() || c == '-' { c } else { '_' }).take(48).collect(); let s = s.trim_matches('_'); format!("{}.gcode.3mf", if s.is_empty() { "Maker" } else { s }) }

impl Default for Hub { fn default() -> Self { Self::new(Ports::default()) } }
impl Hub {
    pub fn new(ports: Ports) -> Self { let (tx, rx) = mpsc::sync_channel::<Value>(64); Self { link: Mutex::new(None), files: Default::default(), next: 1.into(), say: Arc::new(move |v| { let _ = tx.try_send(v); }), news: Mutex::new(rx), ports } }
    /// The next piece of news, if one comes in time.
    pub fn news(&self, wait: Duration) -> Option<Value> { self.news.lock().unwrap().recv_timeout(wait).ok() }
    /// Name and content of a file the screens handed over.
    pub fn file(&self, id: u64) -> Option<(String, Vec<u8>)> { self.files.lock().unwrap().remove(&id).map(|f| (f.name, f.data)) }
    fn link(&self) -> R<Arc<Mutex<Link>>> { self.link.lock().unwrap().clone().ok_or_else(|| "No printer is connected.".into()) }

    fn leave(&self) { let l = self.link.lock().unwrap().take(); if let Some(l) = l { let c = l.lock().unwrap().camera.take(); if let Some(c) = c { c.store(true, Relaxed); } } }

    pub fn call(&self, what: &str, q: &Value) -> R<Value> {
        let t = |k: &str| q[k].as_str().unwrap_or("").trim().to_string();
        match what {
            "file.begin" => { let size = q["size"].as_u64().unwrap_or(0) as usize; if size > 400 << 20 { return Err("This file is too large.".into()); } let mut f = self.files.lock().unwrap(); if f.len() > 8 { f.clear(); } let id = self.next.fetch_add(1, Relaxed); f.insert(id, File { name: t("name"), data: Vec::with_capacity(size), size }); Ok(json!({"file": id})) }
            "file.more" => { let d = unbase64(q["data"].as_str().unwrap_or(""))?; let mut f = self.files.lock().unwrap(); let f = q["file"].as_u64().and_then(|i| f.get_mut(&i)).ok_or("The file is gone. Try again.")?; if f.data.len() + d.len() > f.size { return Err("The file is larger than announced.".into()); } f.data.extend(d); Ok(Value::Null) }
            "printer.find" => Ok(Value::Array(find::find(Duration::from_millis(q["wait"].as_u64().unwrap_or(5500).min(15000))))),
            "printer.connect" => {
                let ip = t("ip").parse().map_err(|_| "This address does not look right. It has four numbers, for example 192.168.1.50.")?; let code = t("code"); if code.is_empty() || code.len() > 32 || !code.is_ascii() { return Err("Type the access code from the printer’s screen.".into()); }
                if let std::net::IpAddr::V4(a) = ip && !(a.is_private() || a.is_loopback() || a.is_link_local()) { return Err("This address is not in your home network.".into()); }
                self.leave(); let door = Door::new(ip, &t("trust"))?; let line = mqtt::Line::open(&door, self.ports.mqtt, &code, &t("serial"), self.say.clone())?;
                let mut s = mqtt::short(&line.shared.print.lock().unwrap(), &line.serial); s["serial"] = json!(line.serial); s["trust"] = json!(line.seen.print); if t("name").is_empty() { s["name"] = json!(crate::model(&line.serial).map(|m| m.1).unwrap_or("My printer")); }
                *self.link.lock().unwrap() = Some(Arc::new(Mutex::new(Link { door, line, code, ports: self.ports, camera: None }))); Ok(s)
            }
            "printer.leave" => { self.leave(); Ok(Value::Null) }
            "printer.do" => {
                let l = self.link()?; let l = l.lock().unwrap(); *l.line.shared.refused.lock().unwrap() = None;
                l.line.send(match t("what").as_str() { w @ ("pause" | "resume" | "stop") => json!({"print": {"command": w, "param": ""}}), "light" => json!({"system": {"command": "ledctrl", "led_node": "chamber_light", "led_mode": if q["on"] == true { "on" } else { "off" }, "led_on_time": 500, "led_off_time": 500, "loop_times": 1, "interval_time": 1000}}), _ => return Err("unknown order".into()) })?;
                let t = Instant::now(); while t.elapsed() < Duration::from_millis(1500) { if let Some(e) = l.line.shared.refused.lock().unwrap().take() { return Err(e); } std::thread::sleep(Duration::from_millis(50)); } Ok(Value::Null)
            }
            "printer.camera" => { let l = self.link()?; let mut l = l.lock().unwrap(); if let Some(c) = l.camera.take() { c.store(true, Relaxed); } if q["on"] == true { let stop = Arc::new(AtomicBool::new(false)); camera::watch(l.door.clone(), l.ports.camera, l.code.clone(), self.say.clone(), stop.clone())?; l.camera = Some(stop); } Ok(Value::Null) }
            "printer.print" => {
                let (name, data) = q["file"].as_u64().and_then(|i| self.file(i)).ok_or("The file is gone. Try again.")?; let l = self.link()?; let l = l.lock().unwrap(); let p = l.line.shared.print.lock().unwrap().clone(); let m = crate::model(&l.line.serial); let made = t("model");
                // Things that would go wrong are stopped here, before anything moves.
                match m { Some(m) if m.0 != made => return Err(format!("This printer is an {}. Choose it on the print page, so the print fits.", m.1)), None => return Err("Maker does not know this printer yet. Print with Bambu Studio.".into()), _ => {} }
                if !matches!(p["gcode_state"].as_str(), Some("IDLE" | "FINISH" | "FAILED")) { return Err("The printer is busy. Wait until it is done.".into()); }
                if let Some(d) = p["nozzle_diameter"].as_str() && !d.is_empty() && d.parse() != Ok(0.4f32) { return Err(format!("The printer has a {d} mm nozzle. Maker only prints with 0.4 mm.")); }
                if p["sdcard"] == false { return Err("There is no memory card in the printer.".into()); }
                let name = plain(&if name.is_empty() { t("name") } else { name }); let mut last = 200; ftp::send(&l.door, l.ports.ftp, &l.code, &name, &data, |n| if n != last { last = n; (self.say)(json!({"sent": n})); })?;
                std::thread::sleep(Duration::from_millis(q["rest"].as_u64().unwrap_or(4000))); let md5: String = Md5::digest(&data).iter().map(|b| format!("{b:02X}")).collect(); *l.line.shared.refused.lock().unwrap() = None; let level = q["level"] != false;
                let url = if m.is_some_and(|m| m.0.starts_with('x')) { format!("ftp:///{name}") } else { format!("file:///sdcard/{name}") };
                l.line.send(json!({"print": {"command": "project_file", "param": "Metadata/plate_1.gcode", "project_id": "0", "profile_id": "0", "task_id": "0", "subtask_id": "0", "subtask_name": name.trim_end_matches(".gcode.3mf"), "file": "", "url": url, "md5": md5, "timelapse": false, "bed_type": "auto", "bed_leveling": level, "bed_levelling": level, "flow_cali": false, "vibration_cali": false, "layer_inspect": false, "use_ams": false, "ams_mapping": ""}}))?;
                let t = Instant::now(); while t.elapsed() < Duration::from_secs(20) { if let Some(e) = l.line.shared.refused.lock().unwrap().take() { return Err(e); } if matches!(l.line.shared.print.lock().unwrap()["gcode_state"].as_str(), Some("RUNNING" | "PREPARE" | "SLICING")) { return Ok(Value::Null); } std::thread::sleep(Duration::from_millis(80)); }
                Err("The file is on the printer, but it did not start. Newer printers need LAN Only and Developer Mode for this. You can also start it on the printer’s screen, under Print Files.".into())
            }
            _ => Err("unknown call".into()),
        }
    }
}
#[cfg(test)]
mod tests { use super::*; #[test] fn names_and_base64() { assert_eq!(plain("Müllers Box \"1\".gcode.3mf"), "M_llers_Box__1.gcode.3mf"); assert_eq!(plain("../../"), "Maker.gcode.3mf"); for n in 0..9 { let b: Vec<u8> = (0..n).map(|v| v * 31).collect(); assert_eq!(unbase64(&camera::base64(&b)).unwrap(), b); } } }
