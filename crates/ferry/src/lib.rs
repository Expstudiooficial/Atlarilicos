//! Ferry, which people know as AtlaDrop: photos, videos, files and text through the air, from phone to phone, with no
//! internet and no cloud. Phones with AtlaDrop on say hello on every network they share (the same Wi-Fi, or a direct
//! Wi-Fi link between the two), and a transfer goes straight from one to the other, sealed (see [wire]).
//! It also lets a computer on the same Wi-Fi swap files and text with the phone through a page in its browser ([web]).
pub mod web;
pub mod wire;

use serde_json::{json, Value};
use std::{collections::HashMap, fs::File, io::{Read, Write}, net::{IpAddr, Ipv4Addr, SocketAddr, TcpListener, TcpStream, UdpSocket}, path::{Path, PathBuf}, sync::{Arc, Condvar, Mutex}, thread, time::{Duration, Instant}};
use wire::Line;

/// Where phones say hello.
pub const HELLO_PORT: u16 = 47474;
const CHUNK: usize = 256 * 1024;

#[derive(Clone, Debug, PartialEq)]
pub enum State { Asking, Going, Done, Declined, Failed(String) }
impl State { fn word(&self) -> &str { match self { State::Asking => "asking", State::Going => "going", State::Done => "done", State::Declined => "declined", State::Failed(_) => "failed" } } }

#[derive(Clone, Debug)]
pub struct Item { pub name: String, pub size: u64, pub mime: String }
pub struct Job { pub id: u64, pub out: bool, pub peer: String, pub items: Vec<Item>, text: Option<String>, pub got: u64, pub total: u64, pub state: State, pub check: String, pub saved: Vec<PathBuf>, answer: Option<bool> }
struct Peer { name: String, addr: SocketAddr, seen: Instant }

pub struct Inner { pub name: String, id: u64, port: u16, inbox: PathBuf, seen: bool, peers: HashMap<u64, Peer>, jobs: Vec<Job>, next: u64, pub web: Option<web::Web>, pub clip: String, clips_in: Vec<String>, pub shared: Vec<(String, u64, Arc<File>)> }
pub struct Ferry { pub inner: Mutex<Inner>, cv: Condvar }

fn rnd() -> u64 { let mut b = [0u8; 8]; let _ = getrandom::getrandom(&mut b); u64::from_le_bytes(b) }
/// A file name that cannot climb out of the inbox or hide itself.
pub fn safe_name(n: &str) -> String {
    let n = n.rsplit(['/', '\\']).next().unwrap_or(""); let n: String = n.chars().filter(|c| !c.is_control() && !"<>:\"|?*".contains(*c)).take(120).collect(); let n = n.trim().trim_start_matches('.').trim();
    if n.is_empty() { "file".into() } else { n.into() }
}
fn unique(dir: &Path, name: &str) -> PathBuf {
    let p = dir.join(name); if !p.exists() { return p; } let (stem, ext) = match name.rsplit_once('.') { Some((s, e)) if !s.is_empty() => (s.to_string(), format!(".{e}")), _ => (name.to_string(), String::new()) };
    (2..).map(|i| dir.join(format!("{stem} ({i}){ext}"))).find(|p| !p.exists()).unwrap()
}

impl Ferry {
    /// Starts listening for transfers. `inbox` is where received files wait until the phone moves them to Downloads.
    pub fn start(name: &str, inbox: &Path) -> std::io::Result<Arc<Ferry>> {
        std::fs::create_dir_all(inbox)?; let l = TcpListener::bind((Ipv4Addr::UNSPECIFIED, 0))?; let port = l.local_addr()?.port();
        let f = Arc::new(Ferry { inner: Mutex::new(Inner { name: name.chars().take(40).collect(), id: rnd(), port, inbox: inbox.into(), seen: false, peers: HashMap::new(), jobs: vec![], next: 1, web: None, clip: String::new(), clips_in: vec![], shared: vec![] }), cv: Condvar::new() });
        let g = Arc::downgrade(&f); thread::spawn(move || for s in l.incoming() { let Some(f) = g.upgrade() else { break }; if let Ok(s) = s { thread::spawn(move || f.take(s)); } });
        let g = Arc::downgrade(&f); thread::spawn(move || hello(g));
        Ok(f)
    }
    pub fn lock(&self) -> std::sync::MutexGuard<'_, Inner> { self.inner.lock().unwrap_or_else(|x| x.into_inner()) }
    pub fn port(&self) -> u16 { self.lock().port }
    pub fn set_seen(&self, on: bool, name: &str) { let mut g = self.lock(); g.seen = on; if !name.trim().is_empty() { g.name = name.trim().chars().take(40).collect(); } if !on { g.peers.clear(); } }
    /// Everything the screen needs, in one answer.
    pub fn state(&self) -> Value {
        let mut g = self.lock(); g.peers.retain(|_, p| p.seen.elapsed() < Duration::from_secs(9));
        json!({ "name": g.name, "seen": g.seen, "port": g.port,
            "peers": g.peers.values().map(|p| json!({ "name": p.name, "addr": p.addr.to_string() })).collect::<Vec<_>>(),
            "jobs": g.jobs.iter().map(|j| json!({ "id": j.id, "out": j.out, "peer": j.peer, "state": j.state.word(), "why": if let State::Failed(w) = &j.state { w.as_str() } else { "" }, "check": j.check, "got": j.got, "total": j.total,
                "items": j.items.iter().map(|i| json!({ "name": i.name, "size": i.size, "mime": i.mime })).collect::<Vec<_>>(), "text": if j.state == State::Done { j.text.clone() } else { None }, "saved": j.saved.iter().map(|p| p.to_string_lossy().to_string()).collect::<Vec<_>>() })).collect::<Vec<_>>(),
            "web": g.web.as_ref().map(|w| json!({ "port": w.port, "code": w.code })) })
    }
    pub fn answer(&self, id: u64, yes: bool) { let mut g = self.lock(); if let Some(j) = g.jobs.iter_mut().find(|j| j.id == id && j.state == State::Asking && !j.out) { j.answer = Some(yes); } self.cv.notify_all(); }
    /// Forgets finished transfers, once the phone has moved their files.
    pub fn forget(&self, id: u64) { self.lock().jobs.retain(|j| j.id != id || matches!(j.state, State::Asking | State::Going)); }
    fn add(&self, j: impl FnOnce(u64) -> Job) -> u64 { let mut g = self.lock(); let id = g.next; g.next += 1; g.jobs.push(j(id)); while g.jobs.len() > 60 { if let Some(i) = g.jobs.iter().position(|j| !matches!(j.state, State::Asking | State::Going)) { g.jobs.remove(i); } else { break } } id }
    fn set(&self, id: u64, f: impl FnOnce(&mut Job)) { if let Some(j) = self.lock().jobs.iter_mut().find(|j| j.id == id) { f(j) } }

    /// Sends files and, or, a text to the phone at `addr`. Returns at once; the screen follows the job.
    pub fn send(self: &Arc<Self>, addr: SocketAddr, files: Vec<(Item, File)>, text: Option<String>) -> u64 {
        let items: Vec<Item> = files.iter().map(|f| Item { name: safe_name(&f.0.name), ..f.0.clone() }).collect(); let total = items.iter().map(|i| i.size).sum();
        let peer = self.lock().peers.values().find(|p| p.addr == addr).map(|p| p.name.clone()).unwrap_or_else(|| addr.ip().to_string());
        let id = self.add(|id| Job { id, out: true, peer, items: items.clone(), text: text.clone(), got: 0, total, state: State::Asking, check: String::new(), saved: vec![], answer: None });
        let me = self.clone(); thread::spawn(move || { let r = me.give(id, addr, items, files, text); if let Err(e) = r { me.set(id, |j| if j.state != State::Declined { j.state = State::Failed(e.to_string()) }); } });
        id
    }
    fn give(&self, id: u64, addr: SocketAddr, items: Vec<Item>, files: Vec<(Item, File)>, text: Option<String>) -> std::io::Result<()> {
        let s = TcpStream::connect_timeout(&addr, Duration::from_secs(6))?; s.set_read_timeout(Some(Duration::from_secs(30)))?; let s2 = s.try_clone()?;
        let mut l = Line::open(s, true)?; let name = self.lock().name.clone(); l.send_json(&json!({ "name": name }))?; let h = l.recv_json()?;
        let check = l.check.clone(); self.set(id, |j| { j.check = check; if let Some(n) = h["name"].as_str() { j.peer = n.chars().take(40).collect(); } });
        l.send_json(&json!({ "items": items.iter().map(|i| json!({ "name": i.name, "size": i.size, "mime": i.mime })).collect::<Vec<_>>(), "text": text }))?;
        // The other person has two minutes to say yes.
        s2.set_read_timeout(Some(Duration::from_secs(130)))?; let ok = l.recv_json()?; s2.set_read_timeout(Some(Duration::from_secs(30)))?;
        if ok["ok"] != true { self.set(id, |j| j.state = State::Declined); return Ok(()); }
        self.set(id, |j| j.state = State::Going); let mut buf = vec![0u8; CHUNK];
        for (it, mut f) in files { let mut left = it.size; while left > 0 { let n = f.read(&mut buf[..CHUNK.min(left as usize)])?; if n == 0 { return Err(std::io::Error::other("a file ended early")); } l.send(&buf[..n])?; left -= n as u64; self.set(id, |j| j.got += n as u64); } }
        l.send_json(&json!({ "done": true }))?; let r = l.recv_json()?; if r["got"] != true { return Err(std::io::Error::other("the other phone did not keep it")); }
        self.set(id, |j| j.state = State::Done); Ok(())
    }
    /// Someone wants to give us something.
    fn take(self: Arc<Self>, s: TcpStream) {
        let peer_ip = s.peer_addr().ok(); let mut id = 0;
        let r = (|| -> std::io::Result<()> {
            s.set_read_timeout(Some(Duration::from_secs(30)))?; let mut l = Line::open(s, false)?; let h = l.recv_json()?; let name = self.lock().name.clone(); l.send_json(&json!({ "name": name }))?;
            let o = l.recv_json()?; let items: Vec<Item> = o["items"].as_array().into_iter().flatten().take(500).map(|i| Item { name: safe_name(i["name"].as_str().unwrap_or("")), size: i["size"].as_u64().unwrap_or(0), mime: i["mime"].as_str().unwrap_or("").chars().take(80).collect() }).collect();
            let text = o["text"].as_str().map(|t| t.chars().take(100_000).collect::<String>()); if items.is_empty() && text.is_none() { return Ok(()); }
            let total = items.iter().map(|i| i.size).sum(); let peer = h["name"].as_str().map(|n| n.chars().take(40).collect()).unwrap_or_else(|| peer_ip.map(|a| a.ip().to_string()).unwrap_or_default());
            let check = l.check.clone(); id = self.add(|id| Job { id, out: false, peer, items: items.clone(), text, got: 0, total, state: State::Asking, check, saved: vec![], answer: None });
            let end = Instant::now() + Duration::from_secs(120);
            let yes = { let mut g = self.lock(); loop { let a = g.jobs.iter().find(|j| j.id == id).and_then(|j| j.answer); if let Some(a) = a { break a; } let now = Instant::now(); if now >= end { break false; } g = self.cv.wait_timeout(g, end - now).unwrap_or_else(|x| x.into_inner()).0; } };
            l.send_json(&json!({ "ok": yes }))?; if !yes { self.set(id, |j| j.state = State::Declined); return Ok(()); }
            self.set(id, |j| j.state = State::Going); let inbox = self.lock().inbox.clone();
            for it in &items {
                let p = unique(&inbox, &it.name); let mut f = File::create(&p)?; let mut left = it.size;
                while left > 0 { let b = l.recv()?; if b.len() as u64 > left { return Err(std::io::Error::other("more than was offered")); } f.write_all(&b)?; left -= b.len() as u64; self.set(id, |j| j.got += b.len() as u64); }
                self.set(id, |j| j.saved.push(p));
            }
            if l.recv_json()?["done"] != true { return Err(std::io::Error::other("it did not finish")); }
            l.send_json(&json!({ "got": true }))?; self.set(id, |j| j.state = State::Done); Ok(())
        })();
        if let Err(e) = r { if id > 0 { self.set(id, |j| { for p in j.saved.drain(..) { let _ = std::fs::remove_file(p); } j.state = State::Failed(e.to_string()) }); } }
    }
    /// A file that came from the computer: it is kept at once, because only someone with the secret address can send.
    pub fn arrived(&self, p: PathBuf, size: u64) { let name = p.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default(); self.add(|id| Job { id, out: false, peer: "Computer".into(), items: vec![Item { name, size, mime: String::new() }], text: None, got: size, total: size, state: State::Done, check: String::new(), saved: vec![p], answer: None }); }
    /// Text the computer sent, each piece once. Only the service asks, so the screen cannot take it away.
    pub fn clips(&self) -> Vec<String> { std::mem::take(&mut self.lock().clips_in) }
    pub fn clip_in(&self, t: String) { let mut g = self.lock(); g.clips_in.push(t); g.clips_in.truncate(20); }
    pub fn inbox(&self) -> PathBuf { self.lock().inbox.clone() }
}

/// Every IPv4 network of this phone with its broadcast address, such as Wi-Fi and a direct Wi-Fi link.
fn broadcasts() -> Vec<Ipv4Addr> {
    let mut out = vec![Ipv4Addr::BROADCAST];
    #[cfg(unix)] unsafe {
        let mut a: *mut libc::ifaddrs = std::ptr::null_mut(); if libc::getifaddrs(&mut a) != 0 { return out; } let mut p = a;
        while !p.is_null() { let i = &*p; if !i.ifa_addr.is_null() && (*i.ifa_addr).sa_family as i32 == libc::AF_INET && i.ifa_flags & libc::IFF_BROADCAST as u32 != 0 && i.ifa_flags & libc::IFF_LOOPBACK as u32 == 0 {
            let (ad, nm) = (&*(i.ifa_addr as *const libc::sockaddr_in), i.ifa_netmask); if !nm.is_null() { let m = u32::from_be((*(nm as *const libc::sockaddr_in)).sin_addr.s_addr); let ip = u32::from_be(ad.sin_addr.s_addr); out.push(Ipv4Addr::from(ip | !m)); } }
            p = i.ifa_next; }
        libc::freeifaddrs(a);
    }
    out.sort(); out.dedup(); out
}
/// Says hello every two seconds while AtlaDrop is on, and listens for others.
fn hello(f: std::sync::Weak<Ferry>) {
    let Ok(u) = UdpSocket::bind((Ipv4Addr::UNSPECIFIED, HELLO_PORT)).or_else(|_| UdpSocket::bind((Ipv4Addr::UNSPECIFIED, 0))) else { return }; let _ = u.set_broadcast(true); let _ = u.set_read_timeout(Some(Duration::from_millis(500)));
    let mut last = Instant::now() - Duration::from_secs(10); let mut buf = [0u8; 512];
    loop {
        let Some(f) = f.upgrade() else { return }; let (seen, msg, me) = { let g = f.lock(); (g.seen, format!("ATLADROP1\t{}\t{}\t{}", g.id, g.port, g.name), g.id) };
        if seen && last.elapsed() > Duration::from_secs(2) { for b in broadcasts() { let _ = u.send_to(msg.as_bytes(), (b, HELLO_PORT)); } last = Instant::now(); }
        if let Ok((n, from)) = u.recv_from(&mut buf) { if seen { if let Some(p) = read_hello(&buf[..n], from.ip()) { if p.0 != me { let mut g = f.lock(); let new = !g.peers.contains_key(&p.0); g.peers.insert(p.0, Peer { name: p.2, addr: p.1, seen: Instant::now() }); drop(g); if new { let _ = u.send_to(msg.as_bytes(), from); } } } } }
        drop(f);
    }
}
fn read_hello(b: &[u8], ip: IpAddr) -> Option<(u64, SocketAddr, String)> { let s = std::str::from_utf8(b).ok()?; let mut p = s.splitn(4, '\t'); if p.next()? != "ATLADROP1" { return None; } let id = p.next()?.parse().ok()?; let port: u16 = p.next()?.parse().ok()?; let name: String = p.next()?.chars().filter(|c| !c.is_control()).take(40).collect(); Some((id, SocketAddr::new(ip, port), name)) }

#[cfg(test)]
mod tests;
