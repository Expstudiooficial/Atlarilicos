//! For the tests: one call per line in, one answer per line out. News lines start with "news".
use maker_printer::{Hub, Ports};
use std::io::{BufRead, Write};
use std::sync::Arc;
fn main() {
    let a: Vec<u16> = std::env::args().skip(1).filter_map(|v| v.parse().ok()).collect(); let h = Arc::new(Hub::new(if a.len() == 3 { Ports { mqtt: a[0], ftp: a[1], camera: a[2] } } else { Ports::default() })); let n = h.clone();
    std::thread::spawn(move || loop { if let Some(v) = n.news(std::time::Duration::from_secs(1)) { println!("news {v}"); let _ = std::io::stdout().flush(); } });
    for l in std::io::stdin().lock().lines() { let Ok(l) = l else { break }; let v: serde_json::Value = serde_json::from_str(&l).unwrap(); let r = match h.call(v["call"].as_str().unwrap(), &v["with"]) { Ok(o) => serde_json::json!({"ok": o}), Err(e) => serde_json::json!({"error": e}) }; println!("{r}"); let _ = std::io::stdout().flush(); }
}
