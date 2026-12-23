//! Beacon: turns a phone into a server that stays up. Each service runs on its own port with its
//! own rules. Services listen on this device only until the owner opens them to the network.
pub mod db;
pub mod dns;
pub mod guard;
pub mod http;
pub mod net;
pub mod site;
use guard::{Guard, Rules, Say};
use http::*;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{collections::{BTreeMap, HashMap, VecDeque}, io::{self, BufReader, Read, Write}, net::{IpAddr, SocketAddr, TcpListener, TcpStream, ToSocketAddrs, UdpSocket}, path::PathBuf, sync::{atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering::Relaxed}, Arc, Mutex}, time::{Duration, Instant, SystemTime, UNIX_EPOCH}};

pub(crate) const CSS: &str = "body{margin:0;background:#f3f4f2;color:#10243a;font:16px/1.5 system-ui}main{max-width:720px;margin:0 auto;padding:24px 16px}h1{font-size:22px;word-break:break-word}a,.up,.c{display:flex;justify-content:space-between;gap:16px;background:#fff;color:inherit;text-decoration:none;padding:14px 18px;margin:8px 0;border-radius:18px;box-shadow:0 1px 2px #10243a14}a span{word-break:break-word}small{color:#5b6b7a;white-space:nowrap}.up{background:#0b6e78;color:#fff;cursor:pointer}.up input{display:none}@media(prefers-color-scheme:dark){body{background:#07131d;color:#e8f0f2}a,.c{background:#102331}small{color:#93a7b3}}";
const MAX_CONN: usize = 256;
fn now() -> u64 { SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs()) }

#[derive(Serialize, Deserialize, Clone, Default, Debug)]
#[serde(default)]
pub struct Service {
    pub id: String, pub name: String, /// site, proxy, tcp, dns, db, inbox, redirect, dashboard
    pub kind: String, pub port: u16, pub on: bool, pub lan: bool, pub rules: Rules,
    pub root: PathBuf, pub write: bool, pub browse: bool, pub spa: bool, pub cors: bool,
    pub to: Vec<String>, pub routes: Vec<Route>, pub hosts: HashMap<String, IpAddr>, pub allow: Vec<String>,
}
#[derive(Serialize, Deserialize, Clone, Default, Debug)]
#[serde(default)]
pub struct Route { pub host: String, pub path: String, pub to: Vec<String>, pub strip: bool }
#[derive(Serialize, Deserialize, Clone, Default, Debug)]
#[serde(default)]
pub struct Watch { pub name: String, pub host: String, pub port: u16, pub every: u64 }
#[derive(Serialize, Deserialize, Clone, Default, Debug)]
#[serde(default)]
pub struct Backup { pub name: String, pub from: PathBuf, pub to: PathBuf, pub every: u64, pub keep: usize }
#[derive(Serialize, Deserialize, Clone, Default, Debug)]
#[serde(default)]
pub struct Config { pub services: Vec<Service>, pub watches: Vec<Watch>, pub backups: Vec<Backup> }

#[derive(Default)]
struct Stat { hits: AtomicU64, sent: AtomicU64, errors: AtomicU64, open: AtomicUsize, turn: AtomicUsize }
struct Running { cfg: Service, stop: Arc<AtomicBool>, stat: Arc<Stat>, guard: Arc<Guard>, since: u64, dns: Option<Arc<dns::Dns>> }
#[derive(Default)]
pub struct Beacon { me: Mutex<BTreeMap<String, Running>>, log: Mutex<VecDeque<Value>>, inbox: Mutex<VecDeque<Value>>, up: Mutex<HashMap<String, Value>>, dir: PathBuf, chores: Mutex<Arc<AtomicBool>>, started: AtomicU64 }

impl Beacon {
    pub fn new(dir: PathBuf) -> Arc<Beacon> { let _ = std::fs::create_dir_all(&dir); Arc::new(Beacon { dir, started: now().into(), ..Default::default() }) }
    fn note(&self, v: Value) { let mut l = self.log.lock().unwrap(); if l.len() >= 500 { l.pop_front(); } l.push_back(v); }

    /// Make what is running match `c`. Unchanged services are not interrupted.
    /// Returns the problems, one per service that could not start.
    pub fn apply(self: &Arc<Self>, c: &Config) -> Vec<(String, String)> {
        let mut bad = vec![];
        let mut me = self.me.lock().unwrap();
        let same = |r: &Running, s: &Service| json!(r.cfg) == json!(s);
        let gone: Vec<String> = me.iter().filter(|(id, r)| !c.services.iter().any(|s| s.on && s.id == **id && same(r, s))).map(|x| x.0.clone()).collect();
        for id in &gone { if let Some(r) = me.remove(id) { r.stop.store(true, Relaxed); } }
        for s in c.services.iter().filter(|s| s.on) {
            if me.contains_key(&s.id) { continue; }
            match self.start(s) { Ok(r) => { me.insert(s.id.clone(), r); } Err(e) => { let m = match e.kind() { io::ErrorKind::AddrInUse => format!("port {} is already used by another app", s.port), io::ErrorKind::PermissionDenied => format!("port {} is reserved by Android. Use one above 1023", s.port), _ => e.to_string() }; bad.push((s.id.clone(), m)); } }
        }
        let stop = Arc::new(AtomicBool::new(false));
        std::mem::replace(&mut *self.chores.lock().unwrap(), stop.clone()).store(true, Relaxed);
        if !c.watches.is_empty() || !c.backups.is_empty() { let (b, c) = (self.clone(), c.clone()); std::thread::spawn(move || b.tend(&c, &stop)); }
        bad
    }
    fn start(self: &Arc<Self>, s: &Service) -> io::Result<Running> {
        let no = |m: &str| Err(io::Error::other(m.to_string()));
        if s.lan && s.rules.password.is_empty() && (s.write || matches!(&s.kind[..], "db" | "dashboard")) { return no("set a password before opening this to the network"); }
        let mut s = s.clone();
        if s.kind == "site" { s.root = std::fs::canonicalize(&s.root).map_err(|_| io::Error::other("the folder does not exist"))?; }
        if matches!(&s.kind[..], "tcp" | "redirect") && s.to.is_empty() || s.kind == "proxy" && s.to.is_empty() && s.routes.is_empty() { return no("say where it should lead to"); }
        let at = SocketAddr::new(if s.lan { IpAddr::from([0, 0, 0, 0]) } else { IpAddr::from([127, 0, 0, 1]) }, s.port);
        let mut r = Running { cfg: s.clone(), stop: Default::default(), stat: Default::default(), guard: Default::default(), since: now(), dns: None };
        if s.kind == "dns" {
            let up = s.to.iter().filter_map(|u| u.parse().ok().or_else(|| u.parse::<IpAddr>().ok().map(|i| (i, 53).into()))).collect();
            let d = Arc::new(dns::Dns::new(up, s.hosts.clone(), s.allow.clone()));
            if let Ok(t) = std::fs::read_to_string(self.dir.join("blocklist.txt")) { d.set_blocklist(dns::parse_list(&t)); }
            let sock = Arc::new(bind_again(|| UdpSocket::bind(at))?);
            sock.set_read_timeout(Some(Duration::from_millis(500)))?;
            for _ in 0..8 {
                let (d, sock, stop, g, rules) = (d.clone(), sock.clone(), r.stop.clone(), r.guard.clone(), s.rules.clone());
                std::thread::spawn(move || { let mut b = [0; 1500]; while !stop.load(Relaxed) { if let Ok((n, from)) = sock.recv_from(&mut b) {
                    // Answering strangers would let them bounce attacks off this phone.
                    if !guard::covers("lan", from.ip()) || !g.door(&rules, from.ip()) || rules.rate > 0 && g.check(&Rules { password: String::new(), ..rules.clone() }, from.ip(), None) == Say::Slow { continue; }
                    if let Some(a) = d.answer(&b[..n]) { let _ = sock.send_to(&a, from); }
                } } });
            }
            r.dns = Some(d);
            return Ok(r);
        }
        let db = if s.kind == "db" { Some(db::Db::open(&self.dir.join(format!("{}.db", s.id.replace(['/', '.'], "_"))))?) } else { None };
        if !["site", "proxy", "tcp", "db", "inbox", "redirect", "dashboard"].contains(&&s.kind[..]) { return no("unknown kind of service"); }
        let l = bind_again(|| TcpListener::bind(at))?;
        l.set_nonblocking(true)?;
        let (b, stop, stat, g, s, db) = (self.clone(), r.stop.clone(), r.stat.clone(), r.guard.clone(), Arc::new(s), Arc::new(db));
        std::thread::spawn(move || {
            while !stop.load(Relaxed) {
                match l.accept() {
                    Ok((c, from)) => {
                        let ip = from.ip().to_canonical();
                        if stat.open.load(Relaxed) >= MAX_CONN || !g.door(&s.rules, ip) || c.set_nonblocking(false).is_err() { continue; }
                        stat.open.fetch_add(1, Relaxed);
                        let (b, s, st, g, db, stop) = (b.clone(), s.clone(), stat.clone(), g.clone(), db.clone(), stop.clone());
                        let r = std::thread::Builder::new().stack_size(256 << 10).spawn(move || {
                            struct Leave(Arc<Stat>); impl Drop for Leave { fn drop(&mut self) { self.0.open.fetch_sub(1, Relaxed); } }
                            let _l = Leave(st.clone());
                            let _ = b.serve(c, ip, &s, &st, &g, (*db).as_ref(), &stop);
                        });
                        if r.is_err() { stat.open.fetch_sub(1, Relaxed); }
                    }
                    Err(e) if e.kind() == io::ErrorKind::WouldBlock => std::thread::sleep(Duration::from_millis(15)),
                    // Out of file handles or similar: wait it out instead of dying.
                    Err(_) => std::thread::sleep(Duration::from_millis(200)),
                }
            }
        });
        Ok(r)
    }
    #[allow(clippy::too_many_arguments)]
    fn serve(&self, c: TcpStream, ip: IpAddr, s: &Service, st: &Stat, g: &Guard, db: Option<&db::Db>, stop: &AtomicBool) -> io::Result<()> {
        setup(&c);
        if s.kind == "tcp" { st.hits.fetch_add(1, Relaxed); let up = pick(&s.to, &st.turn)?; return tunnel(c, up, &st.sent); }
        let mut w = c.try_clone()?;
        let mut r = BufReader::with_capacity(16 << 10, c);
        loop {
            let q = match read(&mut r) { Ok(q) => q, Err(e) if e.kind() == io::ErrorKind::InvalidData => { let _ = send(&mut w, fail(400), false, true); return Ok(()); } Err(e) => return Err(e) };
            let t = Instant::now();
            let mut close = q.close || stop.load(Relaxed);
            let head = q.method == "HEAD";
            let out = match g.check(&s.rules, ip, q.header("authorization")) {
                Say::Slow => fail(429).with("Retry-After", "60"), Say::No => { close = true; fail(403) }
                Say::NeedPassword => fail(401).with("WWW-Authenticate", "Basic realm=\"Atlarilic\", charset=\"UTF-8\""),
                Say::Yes if s.kind == "proxy" => { let r = proxy(&q, r, &mut w, s, st); st.hits.fetch_add(1, Relaxed); if r.is_err() { st.errors.fetch_add(1, Relaxed); } self.note(json!({ "time": now(), "id": s.id, "from": ip.to_string(), "what": format!("{} {}", q.method, q.path), "code": if r.is_ok() { 200 } else { 502 }, "ms": t.elapsed().as_millis() as u64 })); return r; }
                Say::Yes => {
                    if q.header("expect").is_some_and(|e| e.eq_ignore_ascii_case("100-continue")) { w.write_all(b"HTTP/1.1 100 Continue\r\n\r\n")?; }
                    let mut p = Payload::new(&mut r, q.len);
                    self.route(s, &q, &mut p, db).unwrap_or_else(|_| { st.errors.fetch_add(1, Relaxed); fail(500) })
                }
            };
            st.hits.fetch_add(1, Relaxed); st.sent.fetch_add(out.size(), Relaxed);
            let code = out.code;
            // Unread body bytes would be mistaken for the next request.
            if q.len != Body::None && !close { close = !(code < 400 && Payload::drained(&mut r, &q)); }
            let res = send(&mut w, out, head, close);
            self.note(json!({ "time": now(), "id": s.id, "from": ip.to_string(), "what": format!("{} {}", q.method, q.path), "code": code, "ms": t.elapsed().as_millis() as u64 }));
            if close || res.is_err() { return res; }
        }
    }
    fn route(&self, s: &Service, q: &Request, body: &mut Payload, db: Option<&db::Db>) -> io::Result<Reply> {
        // A web page elsewhere must not be able to change things here using the owner's saved password.
        if !matches!(&q.method[..], "GET" | "HEAD" | "OPTIONS" | "PROPFIND") && !s.cors && s.kind != "inbox" {
            if let Some(o) = q.header("origin") { if o.split_once("://").map(|x| x.1) != q.header("host") { return Ok(fail(403)); } }
        }
        Ok(match &s.kind[..] {
            "site" => site::Site { root: s.root.clone(), write: s.write, browse: s.browse, spa: s.spa, cors: s.cors }.handle(q, body)?,
            "redirect" => fail(302).with("Location", format!("{}{}", s.to[0].trim_end_matches('/'), q.target)),
            "inbox" => {
                let b = body.text(1 << 20)?;
                let mut i = self.inbox.lock().unwrap();
                if i.len() >= 200 { i.pop_front(); }
                i.push_back(json!({ "time": now(), "from": q.peer.to_string(), "method": q.method, "path": q.target, "headers": q.headers, "body": String::from_utf8_lossy(&b) }));
                json(&json!({ "ok": true }))
            }
            "db" => {
                let (d, k) = (db.unwrap(), q.path.trim_start_matches('/').to_string());
                match &q.method[..] {
                    "GET" if k.is_empty() || k.ends_with('/') => json(&json!(d.list(&k, q.arg("limit").and_then(|l| l.parse().ok()).unwrap_or(1000)).into_iter().collect::<BTreeMap<_, _>>())),
                    "GET" => match d.get(&k) { Some(v) => json(&v), None => fail(404) },
                    "PUT" | "POST" if k.is_empty() || k.len() > 512 => fail(400),
                    "POST" if q.arg("add").is_some() => match q.arg("add").and_then(|n| n.parse().ok()).filter(|n: &f64| n.is_finite()) { Some(n) => match d.add(&k, n)? { Some(v) => json(&json!(v)), None => fail(409) }, None => fail(400) },
                    "PUT" | "POST" => match serde_json::from_slice(&body.text(1 << 20)?) { Ok(v) => { let had = d.put(&k, v)?; reply(if had { 200 } else { 201 }, "application/json", "{\"ok\":true}") } Err(_) => fail(400) },
                    "DELETE" => if d.delete(&k)? { json(&json!({ "ok": true })) } else { fail(404) },
                    _ => fail(405),
                }
            }
            "dashboard" => match &q.path[..] {
                "/status.json" => json(&self.status()),
                "/metrics" => { let v = self.status(); reply(200, "text/plain; version=0.0.4", v["services"].as_array().into_iter().flatten().map(|s| { let i = s["id"].as_str().unwrap_or("").replace(['"', '\\', '\n'], ""); format!("beacon_requests_total{{service=\"{i}\"}} {}\nbeacon_sent_bytes_total{{service=\"{i}\"}} {}\nbeacon_open_connections{{service=\"{i}\"}} {}\n", s["hits"], s["sent"], s["open"]) }).collect::<String>()) }
                "/" => { let v = self.status(); let rows: String = v["services"].as_array().into_iter().flatten().map(|s| format!("<div class=c><span><b>{}</b><br><small>{} on port {}</small></span><small>{} requests<br>{} connected</small></div>", html(s["name"].as_str().unwrap_or("")), html(s["kind"].as_str().unwrap_or("")), s["port"], s["hits"], s["open"])).collect(); reply(200, "text/html; charset=utf-8", format!("<!doctype html><meta charset=utf-8><meta http-equiv=refresh content=5><meta name=viewport content='width=device-width'><title>Beacon</title><style>{CSS}</style><main><h1>Beacon has been up for {}</h1>{rows}</main>", human(v["uptime"].as_u64().unwrap_or(0)))) }
                _ => fail(404),
            },
            _ => fail(404),
        })
    }
    /// Uptime checks and scheduled backups.
    fn tend(&self, c: &Config, stop: &AtomicBool) {
        let mut next: Vec<Instant> = vec![Instant::now(); c.watches.len() + c.backups.len()];
        while !stop.load(Relaxed) {
            for (i, w) in c.watches.iter().enumerate() {
                if next[i] > Instant::now() { continue; }
                next[i] = Instant::now() + Duration::from_secs(w.every.max(10));
                let r = net::ping(&w.host, w.port);
                let mut m = self.up.lock().unwrap();
                let was = m.get(&w.name).and_then(|v| v["up"].as_bool());
                if was.is_some() && was != Some(r.is_ok()) || was.is_none() && r.is_err() { self.note(json!({ "time": now(), "id": "watch", "from": "", "what": format!("{} is {}", w.name, if r.is_ok() { "back" } else { "down" }), "code": if r.is_ok() { 200 } else { 503 }, "ms": 0 })); }
                m.insert(w.name.clone(), json!({ "up": r.is_ok(), "ms": r.as_ref().ok(), "error": r.err().map(|e| e.to_string()), "time": now() }));
            }
            for (i, b) in c.backups.iter().enumerate() {
                let i = i + c.watches.len();
                if next[i] > Instant::now() { continue; }
                next[i] = Instant::now() + Duration::from_secs(b.every.max(60));
                let r = self.backup(b);
                self.note(json!({ "time": now(), "id": "backup", "from": "", "what": match &r { Ok(p) => format!("{} saved to {}", b.name, p.display()), Err(e) => format!("{} failed: {e}", b.name) }, "code": if r.is_ok() { 200 } else { 500 }, "ms": 0 }));
            }
            std::thread::sleep(Duration::from_millis(500));
        }
    }
    pub fn backup(&self, b: &Backup) -> io::Result<PathBuf> {
        if b.to.starts_with(&b.from) { return Err(io::Error::other("a backup cannot be saved inside the folder it copies")); }
        std::fs::create_dir_all(&b.to)?;
        let safe = b.name.replace(['/', '\0'], "_");
        let Some(p) = (now()..).map(|t| b.to.join(format!("{safe}-{t}.tar.gz"))).find(|p| !p.exists()) else { return Err(io::ErrorKind::AlreadyExists.into()) };
        zipkit::create(&p, std::slice::from_ref(&b.from), |_| true)?;
        let mut old: Vec<PathBuf> = std::fs::read_dir(&b.to)?.flatten().map(|e| e.path()).filter(|p| p.file_name().and_then(|n| n.to_str()).and_then(|n| n.strip_prefix(&format!("{safe}-"))).and_then(|n| n.strip_suffix(".tar.gz")).is_some_and(|n| n.starts_with(|c: char| c.is_ascii_digit()))).collect();
        old.sort_by(|a, b| harbor::natural(&a.to_string_lossy(), &b.to_string_lossy()));
        while old.len() > b.keep.max(1) { let _ = std::fs::remove_file(old.remove(0)); }
        Ok(p)
    }
    pub fn status(&self) -> Value {
        let ip = net::lan_ip().map(|i| i.to_string());
        let s: Vec<Value> = self.me.lock().unwrap().values().map(|r| json!({
            "id": r.cfg.id, "name": r.cfg.name, "kind": r.cfg.kind, "port": r.cfg.port, "lan": r.cfg.lan, "since": r.since,
            "address": if r.cfg.lan { ip.as_ref().map(|i| format!("{i}:{}", r.cfg.port)) } else { Some(format!("127.0.0.1:{}", r.cfg.port)) },
            "hits": r.dns.as_ref().map_or(r.stat.hits.load(Relaxed), |d| d.asked.load(Relaxed)), "sent": r.stat.sent.load(Relaxed), "errors": r.stat.errors.load(Relaxed), "open": r.stat.open.load(Relaxed), "banned": r.guard.banned(),
            "dns": r.dns.as_ref().map(|d| json!({ "blocked": d.blocked.load(Relaxed), "cached": d.cached.load(Relaxed), "list": d.size() })),
        })).collect();
        json!({ "uptime": now() - self.started.load(Relaxed), "services": s, "watches": *self.up.lock().unwrap(), "ip": ip })
    }
    pub fn log(&self) -> Vec<Value> { self.log.lock().unwrap().iter().rev().cloned().collect() }
    pub fn inbox(&self) -> Vec<Value> { self.inbox.lock().unwrap().iter().rev().cloned().collect() }
    pub fn pardon(&self, ip: IpAddr) { for r in self.me.lock().unwrap().values() { r.guard.pardon(ip); } }
}
impl Payload<'_> {
    /// Handlers read the whole body or fail, so what is left is only checked for stray bytes.
    fn drained(r: &mut In, _q: &Request) -> bool { r.buffer().is_empty() }
}
fn human(s: u64) -> String { if s < 120 { format!("{s} seconds") } else if s < 7200 { format!("{} minutes", s / 60) } else if s < 172_800 { format!("{} hours", s / 3600) } else { format!("{} days", s / 86400) } }
/// A service that was just stopped may need a moment to let go of its port.
fn bind_again<T>(f: impl Fn() -> io::Result<T>) -> io::Result<T> { for _ in 0..12 { match f() { Err(e) if e.kind() == io::ErrorKind::AddrInUse => std::thread::sleep(Duration::from_millis(60)), r => return r } } f() }
/// Next target in turn, skipping ones that do not answer.
fn pick(to: &[String], turn: &AtomicUsize) -> io::Result<TcpStream> {
    let n = turn.fetch_add(1, Relaxed);
    let mut last = io::Error::other("no target");
    for i in 0..to.len() {
        match to[(n + i) % to.len()].to_socket_addrs().and_then(|mut a| a.next().ok_or_else(|| io::Error::other("no address"))).and_then(|a| TcpStream::connect_timeout(&a, Duration::from_secs(4))) { Ok(s) => { setup(&s); return Ok(s) } Err(e) => last = e }
    }
    Err(last)
}
fn tunnel(a: TcpStream, b: TcpStream, sent: &AtomicU64) -> io::Result<()> {
    for s in [&a, &b] { s.set_read_timeout(Some(Duration::from_secs(3600)))?; }
    let (mut ar, mut bw) = (a.try_clone()?, b.try_clone()?);
    let t = std::thread::Builder::new().stack_size(128 << 10).spawn(move || { let _ = io::copy(&mut ar, &mut bw); let _ = bw.shutdown(std::net::Shutdown::Write); })?;
    let n = io::copy(&mut &b, &mut &a);
    let _ = a.shutdown(std::net::Shutdown::Both); let _ = b.shutdown(std::net::Shutdown::Both);
    let _ = t.join();
    sent.fetch_add(n?, Relaxed);
    Ok(())
}
/// Pass one request on. WebSockets turn into a plain tunnel after the handshake.
fn proxy(q: &Request, mut r: In, w: &mut TcpStream, s: &Service, st: &Stat) -> io::Result<()> {
    let host = q.header("host").unwrap_or("").split(':').next().unwrap_or("").to_lowercase();
    let hit = s.routes.iter().filter(|t| (t.host.is_empty() || t.host.eq_ignore_ascii_case(&host)) && (q.path == t.path || q.path.starts_with(&format!("{}/", t.path.trim_end_matches('/'))) || t.path.is_empty())).max_by_key(|t| (t.path.len(), t.host.len()));
    let to = hit.map_or(&s.to, |t| &t.to);
    let Ok(mut up) = pick(to, &st.turn) else { send(w, fail(502), false, true)?; return Err(io::ErrorKind::ConnectionRefused.into()) };
    let mut target = q.target.clone();
    if let Some(t) = hit.filter(|t| t.strip && !t.path.is_empty()) { if let Some(x) = target.strip_prefix(t.path.trim_end_matches('/')) { target = if x.starts_with('/') { x.into() } else { format!("/{x}") }; } }
    let ws = q.header("upgrade").is_some();
    let mut h = format!("{} {target} HTTP/1.1\r\n", q.method);
    // Set by us, never taken from the caller, or anyone could pretend to be another address.
    const DROP: &[&str] = &["connection", "keep-alive", "proxy-authorization", "x-forwarded-for", "x-real-ip", "x-forwarded-proto", "te", "trailer"];
    for (k, v) in &q.headers { if !DROP.iter().any(|d| k.eq_ignore_ascii_case(d)) && !(k.eq_ignore_ascii_case("authorization") && !s.rules.password.is_empty()) { h += &format!("{k}: {v}\r\n"); } }
    h += &format!("X-Forwarded-For: {}\r\nX-Forwarded-Proto: http\r\nConnection: {}\r\n\r\n", q.peer, if ws { "Upgrade" } else { "close" });
    up.write_all(h.as_bytes())?;
    if ws { up.write_all(r.buffer())?; return tunnel(w.try_clone()?, up, &st.sent); }
    if q.len == Body::Chunked {
        let (mut p, mut b) = (Payload::new(&mut r, q.len), [0; 16 << 10]);
        loop { let n = p.read(&mut b)?; up.write_all(format!("{n:x}\r\n").as_bytes())?; up.write_all(&b[..n])?; up.write_all(b"\r\n")?; if n == 0 { break; } }
    } else { io::copy(&mut Payload::new(&mut r, q.len), &mut up)?; }
    up.set_read_timeout(Some(Duration::from_secs(300)))?;
    st.sent.fetch_add(io::copy(&mut up, w)?, Relaxed);
    let _ = w.shutdown(std::net::Shutdown::Both);
    Ok(())
}
