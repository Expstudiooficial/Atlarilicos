//! A small, strict HTTP/1.1 server core. Limits everywhere: it may face the open internet.
use std::{io::{self, BufRead, BufReader, Read, Write}, net::{IpAddr, TcpStream}, time::Duration};

pub struct Request { pub method: String, pub path: String, pub query: String, pub headers: Vec<(String, String)>, pub peer: IpAddr, pub len: Body, pub close: bool, pub target: String }
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Body { None, Len(u64), Chunked }
impl Request {
    pub fn header(&self, k: &str) -> Option<&str> { self.headers.iter().find(|h| h.0.eq_ignore_ascii_case(k)).map(|h| &h.1[..]) }
    pub fn arg(&self, k: &str) -> Option<String> { self.query.split('&').filter_map(|p| p.split_once('=')).find(|p| p.0 == k).and_then(|p| unescape(&p.1.replace('+', " "))) }
}
pub fn unescape(s: &str) -> Option<String> {
    let (b, mut o, mut i) = (s.as_bytes(), vec![], 0);
    while i < b.len() { if b[i] == b'%' { o.push(u8::from_str_radix(s.get(i + 1..i + 3)?, 16).ok()?); i += 3; } else { o.push(b[i]); i += 1; } }
    if o.contains(&0) { return None; }
    String::from_utf8(o).ok()
}
pub fn escape(s: &str) -> String { s.bytes().map(|b| if b.is_ascii_alphanumeric() || b"-_.~/".contains(&b) { (b as char).to_string() } else { format!("%{b:02X}") }).collect() }
pub fn html(s: &str) -> String { s.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;") }

pub type In = BufReader<TcpStream>;
fn bad<T>(m: &str) -> io::Result<T> { Err(io::Error::new(io::ErrorKind::InvalidData, m)) }
fn line(r: &mut In, left: &mut usize) -> io::Result<String> {
    let mut v = vec![];
    r.take(*left as u64 + 1).read_until(b'\n', &mut v)?;
    if v.is_empty() { return Err(io::ErrorKind::UnexpectedEof.into()); }
    if v.len() > *left || v.last() != Some(&b'\n') { return bad("headers too large"); }
    *left -= v.len();
    v.pop(); if v.last() == Some(&b'\r') { v.pop(); }
    String::from_utf8(v).or_else(|_| bad("bad header"))
}
pub fn read(r: &mut In) -> io::Result<Request> {
    let mut left = 32 << 10;
    let first = line(r, &mut left)?;
    let p: Vec<&str> = first.split(' ').collect();
    let [method, target, ver] = p[..] else { return bad("bad request line") };
    if !ver.starts_with("HTTP/1.") || !method.bytes().all(|b| b.is_ascii_uppercase()) { return bad("bad request line"); }
    let mut headers: Vec<(String, String)> = vec![];
    loop {
        let l = line(r, &mut left)?;
        if l.is_empty() { break; }
        let Some((k, v)) = l.split_once(':') else { return bad("bad header") };
        if k.is_empty() || k.contains([' ', '\t']) || headers.len() > 100 { return bad("bad header"); }
        headers.push((k.into(), v.trim().into()));
    }
    let get = |k: &str| { let mut i = headers.iter().filter(|h| h.0.eq_ignore_ascii_case(k)); (i.next().map(|h| h.1.clone()), i.next().is_some()) };
    // Two different body lengths is how request smuggling starts: refuse it outright.
    let len = match (get("transfer-encoding"), get("content-length")) {
        ((None, _), (None, _)) => Body::None,
        ((Some(t), false), (None, _)) if t.eq_ignore_ascii_case("chunked") => Body::Chunked,
        ((None, _), (Some(n), false)) if n.bytes().all(|b| b.is_ascii_digit()) => match n.parse() { Ok(0) => Body::None, Ok(n) => Body::Len(n), _ => return bad("bad length") },
        _ => return bad("bad body length"),
    };
    let path = target.strip_prefix("http://").map_or(target, |t| t.find('/').map_or("/", |i| &t[i..]));
    let (path, query) = path.split_once('?').unwrap_or((path, ""));
    let Some(path) = unescape(path).filter(|p| p.starts_with('/') || p == "*") else { return bad("bad path") };
    let close = get("connection").0.is_some_and(|c| c.eq_ignore_ascii_case("close")) || ver == "HTTP/1.0";
    Ok(Request { method: method.into(), path, query: query.into(), target: target.into(), peer: r.get_ref().peer_addr()?.ip().to_canonical(), headers, len, close })
}
/// The request body as a stream. Whatever is not read must be drained before the next request.
pub struct Payload<'a> { pub r: &'a mut In, mode: Body, left: u64, done: bool }
impl<'a> Payload<'a> {
    pub fn new(r: &'a mut In, mode: Body) -> Self { Payload { r, mode, left: if let Body::Len(n) = mode { n } else { 0 }, done: mode == Body::None } }
    pub fn text(&mut self, max: u64) -> io::Result<Vec<u8>> { let mut v = vec![]; self.take(max + 1).read_to_end(&mut v)?; if v.len() as u64 > max { return bad("body too large"); } Ok(v) }
    /// Skip a small remainder; false means the connection should close instead.
    pub fn drain(&mut self) -> bool { let mut b = [0; 8192]; let mut n = 0; while n < 1 << 20 { match self.read(&mut b) { Ok(0) => return true, Ok(k) => n += k, Err(_) => return false } } false }
}
impl Read for Payload<'_> {
    fn read(&mut self, b: &mut [u8]) -> io::Result<usize> {
        if self.done || b.is_empty() { return Ok(0); }
        if self.left == 0 {
            let mut lim = 1024;
            let l = line(self.r, &mut lim)?;
            let Ok(n) = u64::from_str_radix(l.split(';').next().unwrap_or("").trim(), 16) else { return bad("bad chunk") };
            if n == 0 { while !line(self.r, &mut lim)?.is_empty() {} self.done = true; return Ok(0); }
            self.left = n;
        }
        let k = self.left.min(b.len() as u64) as usize;
        let n = self.r.read(&mut b[..k])?;
        if n == 0 { return Err(io::ErrorKind::UnexpectedEof.into()); }
        self.left -= n as u64;
        if self.left == 0 { if self.mode == Body::Chunked { let mut lim = 8; if !line(self.r, &mut lim)?.is_empty() { return bad("bad chunk"); } } else { self.done = true; } }
        Ok(n)
    }
}

pub struct Reply { pub code: u16, pub headers: Vec<(String, String)>, pub body: Out }
pub enum Out { Bytes(Vec<u8>), File(std::fs::File, u64), /// The handler already spoke on the socket itself.
    Taken }
pub fn reply(code: u16, ty: &str, body: impl Into<Vec<u8>>) -> Reply { Reply { code, headers: vec![("Content-Type".into(), ty.into())], body: Out::Bytes(body.into()) } }
pub fn json(v: &serde_json::Value) -> Reply { reply(200, "application/json", v.to_string()) }
pub fn fail(code: u16) -> Reply { reply(code, "text/plain; charset=utf-8", format!("{code} {}\n", phrase(code))) }
impl Reply {
    pub fn with(mut self, k: &str, v: impl Into<String>) -> Self { self.headers.push((k.into(), v.into())); self }
    pub fn size(&self) -> u64 { match &self.body { Out::Bytes(b) => b.len() as u64, Out::File(_, n) => *n, Out::Taken => 0 } }
}
fn phrase(c: u16) -> &'static str { match c { 200 => "OK", 201 => "Created", 204 => "No Content", 206 => "Partial Content", 207 => "Multi-Status", 301 => "Moved Permanently", 302 => "Found", 304 => "Not Modified", 400 => "Bad Request", 401 => "Password Needed", 403 => "Forbidden", 404 => "Not Found", 405 => "Method Not Allowed", 409 => "Conflict", 412 => "Precondition Failed", 413 => "Too Large", 416 => "Range Not Satisfiable", 429 => "Too Many Requests", 502 => "Bad Gateway", 503 => "Busy", 507 => "Insufficient Storage", _ => "Error" } }
pub fn send(s: &mut TcpStream, r: Reply, head: bool, close: bool) -> io::Result<()> {
    if matches!(r.body, Out::Taken) { return Ok(()); }
    let mut h = format!("HTTP/1.1 {} {}\r\n", r.code, phrase(r.code));
    // Header values can carry file names; a line break in one must not start a new header.
    for (k, v) in &r.headers { h += &format!("{k}: {}\r\n", v.replace(['\r', '\n'], " ")); }
    if r.code != 304 && r.code != 204 { h += &format!("Content-Length: {}\r\n", r.size()); }
    h += "X-Content-Type-Options: nosniff\r\n";
    h += if close { "Connection: close\r\n\r\n" } else { "\r\n" };
    let quiet = head || r.code == 304 || r.code == 204;
    match r.body {
        Out::Bytes(b) => { let mut v = h.into_bytes(); if !quiet { v.extend(b); } s.write_all(&v) }
        Out::File(f, n) => { s.write_all(h.as_bytes())?; if !quiet { let k = io::copy(&mut f.take(n), s)?; if k != n { return Err(io::ErrorKind::UnexpectedEof.into()); } } Ok(()) }
        Out::Taken => Ok(()),
    }
}
pub fn setup(s: &TcpStream) { let _ = s.set_nodelay(true); let _ = s.set_read_timeout(Some(Duration::from_secs(30))); let _ = s.set_write_timeout(Some(Duration::from_secs(60))); }
pub fn mime(p: &str) -> &'static str {
    match p.rsplit('.').next().unwrap_or("").to_lowercase().as_str() {
        "html" | "htm" => "text/html; charset=utf-8", "css" => "text/css; charset=utf-8", "js" | "mjs" => "text/javascript; charset=utf-8", "json" => "application/json", "svg" => "image/svg+xml", "png" => "image/png", "jpg" | "jpeg" => "image/jpeg", "gif" => "image/gif", "webp" => "image/webp", "ico" => "image/x-icon", "mp4" | "m4v" => "video/mp4", "webm" => "video/webm", "mp3" => "audio/mpeg", "m4a" => "audio/mp4", "ogg" | "opus" => "audio/ogg", "wav" => "audio/wav", "flac" => "audio/flac", "pdf" => "application/pdf", "wasm" => "application/wasm", "woff2" => "font/woff2", "xml" => "application/xml",
        "txt" | "md" | "log" | "csv" | "rs" | "kt" | "py" | "sh" | "toml" | "yml" => "text/plain; charset=utf-8", "zip" => "application/zip", "apk" => "application/vnd.android.package-archive", _ => "application/octet-stream",
    }
}
