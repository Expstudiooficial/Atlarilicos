//! Beam: a page for a computer on the same Wi-Fi. It opens in any browser, nothing to install. Files dropped on it land on
//! the phone, text goes both ways, and files the phone shares can be downloaded. Only someone who knows the secret address
//! gets in. This part is plain http on your own network, so use it at home, not on a cafe's Wi-Fi.
use crate::{safe_name, unique, Ferry};
use std::{io::{BufRead, BufReader, Read, Write}, net::{Ipv4Addr, TcpListener, TcpStream}, os::unix::fs::FileExt, sync::{atomic::{AtomicBool, Ordering}, Arc}, thread, time::Duration};

pub struct Web { pub port: u16, pub code: String, stop: Arc<AtomicBool> }
impl Drop for Web { fn drop(&mut self) { self.stop.store(true, Ordering::Relaxed); let _ = TcpStream::connect_timeout(&(Ipv4Addr::LOCALHOST, self.port).into(), Duration::from_millis(300)); } }

const PAGE: &str = include_str!("beam.html");
/// Biggest file a computer may send at once.
const MOST: u64 = 16 << 30;

pub fn start(f: &Arc<Ferry>) -> std::io::Result<(u16, String)> {
    let l = TcpListener::bind((Ipv4Addr::UNSPECIFIED, 0))?; let port = l.local_addr()?.port();
    let code: String = { let mut b = [0u8; 10]; let _ = getrandom::getrandom(&mut b); b.iter().map(|x| b"abcdefghijkmnpqrstuvwxyz23456789"[(*x as usize) % 32] as char).collect() };
    let stop = Arc::new(AtomicBool::new(false)); f.lock().web = Some(Web { port, code: code.clone(), stop: stop.clone() });
    let g = Arc::downgrade(f); let c2 = code.clone();
    thread::spawn(move || for s in l.incoming() { if stop.load(Ordering::Relaxed) { break; } let (Some(f), Ok(s)) = (g.upgrade(), s) else { continue }; let c = c2.clone(); thread::spawn(move || { let _ = serve(&f, s, &c); }); });
    Ok((port, code))
}
pub fn stop(f: &Ferry) { f.lock().web = None; }

fn reply(s: &mut TcpStream, code: &str, kind: &str, body: &[u8]) -> std::io::Result<()> { write!(s, "HTTP/1.1 {code}\r\nContent-Type: {kind}\r\nContent-Length: {}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n", body.len())?; s.write_all(body) }
fn query<'a>(q: &'a str, k: &str) -> Option<String> { q.split('&').find_map(|p| p.strip_prefix(&format!("{k}="))).map(unescape) }
fn unescape(s: &str) -> String { let b = s.as_bytes(); let mut o = vec![]; let mut i = 0; while i < b.len() { if b[i] == b'%' && i + 2 < b.len() { if let Ok(v) = u8::from_str_radix(&s[i + 1..i + 3], 16) { o.push(v); i += 3; continue; } } o.push(if b[i] == b'+' { b' ' } else { b[i] }); i += 1; } String::from_utf8_lossy(&o).into() }

fn serve(f: &Arc<Ferry>, mut s: TcpStream, code: &str) -> std::io::Result<()> {
    s.set_read_timeout(Some(Duration::from_secs(30)))?; let mut r = BufReader::new(s.try_clone()?); let mut line = String::new(); r.read_line(&mut line)?;
    let mut parts = line.split_whitespace(); let (method, target) = (parts.next().unwrap_or(""), parts.next().unwrap_or("/"));
    let mut len: u64 = 0; loop { let mut h = String::new(); if r.read_line(&mut h)? == 0 || h == "\r\n" || h == "\n" { break; } if let Some((k, v)) = h.split_once(':') { if k.eq_ignore_ascii_case("content-length") { len = v.trim().parse().unwrap_or(0); } } }
    let (path, q) = target.split_once('?').unwrap_or((target, "")); let mut seg = path.trim_start_matches('/').splitn(3, '/');
    // A wrong code gets the same answer as a wrong page, so it cannot be guessed piece by piece.
    if seg.next() != Some(code) { return reply(&mut s, "404 Not Found", "text/plain", b"Not here"); }
    match (method, seg.next().unwrap_or(""), seg.next().unwrap_or("")) {
        ("GET", "", _) => reply(&mut s, "200 OK", "text/html; charset=utf-8", PAGE.replace("{name}", &html(&f.lock().name)).as_bytes()),
        ("POST", "up", _) => {
            if len == 0 || len > MOST { return reply(&mut s, "413 Too Big", "text/plain", b"Too big"); }
            let name = safe_name(&query(q, "name").unwrap_or_default()); let p = unique(&f.inbox(), &name); let mut out = std::fs::File::create(&p)?;
            let n = std::io::copy(&mut (&mut r).take(len), &mut out)?; if n != len { let _ = std::fs::remove_file(&p); return reply(&mut s, "400 Bad Request", "text/plain", b"It stopped halfway"); }
            f.arrived(p, n); reply(&mut s, "200 OK", "text/plain", b"ok")
        }
        ("POST", "clip", _) => { let mut b = vec![]; (&mut r).take(len.min(200_000)).read_to_end(&mut b)?; f.clip_in(String::from_utf8_lossy(&b).into()); reply(&mut s, "200 OK", "text/plain", b"ok") }
        ("GET", "clip", _) => { let t = f.lock().clip.clone(); reply(&mut s, "200 OK", "text/plain; charset=utf-8", t.as_bytes()) }
        ("GET", "list", _) => { let l: Vec<_> = f.lock().shared.iter().map(|x| serde_json::json!({ "name": x.0, "size": x.1 })).collect(); reply(&mut s, "200 OK", "application/json", serde_json::to_vec(&l)?.as_slice()) }
        ("GET", "get", i) => {
            let x = i.parse::<usize>().ok().and_then(|i| f.lock().shared.get(i).cloned()); let Some((name, size, file)) = x else { return reply(&mut s, "404 Not Found", "text/plain", b"Not here") };
            write!(s, "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: {size}\r\nContent-Disposition: attachment; filename=\"{}\"\r\nConnection: close\r\n\r\n", name.replace('"', ""))?;
            let mut buf = vec![0u8; 256 * 1024]; let mut at = 0u64; while at < size { let k = (size - at).min(buf.len() as u64) as usize; let n = file.read_at(&mut buf[..k], at)?; if n == 0 { break; } s.write_all(&buf[..n])?; at += n as u64; } Ok(())
        }
        _ => reply(&mut s, "404 Not Found", "text/plain", b"Not here"),
    }
}
fn html(t: &str) -> String { t.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;") }
