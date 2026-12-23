//! A DNS server that answers "nowhere" for ad and tracker domains.
use std::{collections::HashMap, hash::{Hash, Hasher}, net::{IpAddr, SocketAddr, UdpSocket}, sync::{atomic::{AtomicU64, Ordering::Relaxed}, Mutex, RwLock}, time::{Duration, Instant}};

type Answer = (Vec<u8>, Instant);
pub struct Dns { block: RwLock<Vec<u64>>, own: HashMap<String, IpAddr>, allow: Vec<String>, up: Vec<SocketAddr>, cache: Mutex<HashMap<Vec<u8>, Answer>>, pub asked: AtomicU64, pub blocked: AtomicU64, pub cached: AtomicU64, pub top: Mutex<HashMap<String, u64>> }

fn h(s: &str) -> u64 { let mut x = std::hash::DefaultHasher::new(); s.hash(&mut x); x.finish() }
/// Reads hosts files and plain domain lists. Eight bytes per domain.
pub fn parse_list(t: &str) -> Vec<u64> {
    let mut v: Vec<u64> = t.lines().filter_map(|l| { let l = l.split('#').next()?.trim(); let d = l.split_whitespace().last()?.trim_start_matches("||").trim_end_matches('^'); (d.contains('.') && d.parse::<IpAddr>().is_err()).then(|| h(&d.to_lowercase())) }).collect();
    v.sort_unstable(); v.dedup(); v
}
/// The question's name and the offset just past it.
fn question(q: &[u8]) -> Option<(String, usize)> {
    let (mut i, mut n) = (12, String::new());
    loop {
        let l = *q.get(i)? as usize; i += 1;
        if l == 0 { break; }
        if l > 63 || n.len() > 253 { return None; }
        if !n.is_empty() { n.push('.'); }
        n += &String::from_utf8_lossy(q.get(i..i + l)?).to_lowercase(); i += l;
    }
    q.get(i..i + 4)?;
    Some((n, i + 4))
}
impl Dns {
    pub fn new(up: Vec<SocketAddr>, own: HashMap<String, IpAddr>, allow: Vec<String>) -> Dns { Dns { block: Default::default(), own, allow, up, cache: Default::default(), asked: 0.into(), blocked: 0.into(), cached: 0.into(), top: Default::default() } }
    pub fn set_blocklist(&self, v: Vec<u64>) { *self.block.write().unwrap() = v; }
    pub fn size(&self) -> usize { self.block.read().unwrap().len() }
    pub fn is_blocked(&self, name: &str) -> bool {
        let covers = |a: &str| name == a || name.strip_suffix(a).is_some_and(|x| x.ends_with('.'));
        if self.allow.iter().any(|a| covers(a)) { return false; }
        let b = self.block.read().unwrap();
        let mut n = name;
        // ads.example.com is blocked when example.com is.
        loop { if b.binary_search(&h(n)).is_ok() { return true; } match n.split_once('.') { Some((_, r)) if r.contains('.') => n = r, _ => return false } }
    }
    fn local(q: &[u8], end: usize, ip: Option<IpAddr>) -> Vec<u8> {
        let ty = u16::from_be_bytes([q[end - 4], q[end - 3]]);
        let mut r = q[..end].to_vec();
        r[2] = 0x81 | q[2] & 1; r[3] = 0x80; r[6..12].fill(0); r[4] = 0; r[5] = 1;
        let data = match (ty, ip) { (1, Some(IpAddr::V4(a))) => a.octets().to_vec(), (28, Some(IpAddr::V6(a))) => a.octets().to_vec(), (1, None) => vec![0; 4], (28, None) => vec![0; 16], _ => return r };
        r[7] = 1;
        r.extend([0xc0, 12]); r.extend(ty.to_be_bytes()); r.extend([0, 1, 0, 0, 1, 44]); r.extend((data.len() as u16).to_be_bytes()); r.extend(data);
        r
    }
    pub fn answer(&self, q: &[u8]) -> Option<Vec<u8>> {
        if q.len() < 17 || q[2] & 0x80 != 0 || q[4..6] != [0, 1] { return None; }
        let (name, end) = question(q)?;
        self.asked.fetch_add(1, Relaxed);
        if let Some(ip) = self.own.get(&name) { return Some(Self::local(q, end, Some(*ip))); }
        if self.is_blocked(&name) {
            self.blocked.fetch_add(1, Relaxed);
            let mut t = self.top.lock().unwrap();
            if t.len() < 5000 || t.contains_key(&name) { *t.entry(name).or_default() += 1; }
            return Some(Self::local(q, end, None));
        }
        let key = q[12..end].to_ascii_lowercase();
        if let Some((a, t)) = self.cache.lock().unwrap().get(&key) { if *t > Instant::now() { self.cached.fetch_add(1, Relaxed); let mut a = a.clone(); a[..2].copy_from_slice(&q[..2]); return Some(a); } }
        for up in &self.up {
            let Ok(s) = UdpSocket::bind(if up.is_ipv4() { "0.0.0.0:0" } else { "[::]:0" }) else { continue };
            if s.connect(up).is_err() || s.set_read_timeout(Some(Duration::from_secs(2))).is_err() || s.send(q).is_err() { continue; }
            let mut b = [0; 4096];
            let Ok(n) = s.recv(&mut b) else { continue };
            if n < 12 || b[..2] != q[..2] || b[2] & 0x80 == 0 { continue; }
            if b[3] & 15 == 0 && b[2] & 2 == 0 { let mut c = self.cache.lock().unwrap(); if c.len() > 5000 { c.clear(); } c.insert(key, (b[..n].to_vec(), Instant::now() + Duration::from_secs(60))); }
            return Some(b[..n].to_vec());
        }
        let mut r = q[..end].to_vec(); r[2] |= 0x80; r[3] = 0x82; r[6..12].fill(0); Some(r)
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    pub fn ask(name: &str, ty: u8) -> Vec<u8> { let mut q = vec![7, 7, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0]; for l in name.split('.') { q.push(l.len() as u8); q.extend(l.bytes()); } q.extend([0, 0, ty, 0, 1]); q }
    #[test]
    fn blocks_and_answers_own_names() {
        let d = Dns::new(vec![], [("nas.home".to_string(), "10.0.0.9".parse().unwrap())].into(), vec!["good.ads.com".into()]);
        d.set_blocklist(parse_list("# c\n0.0.0.0 ads.com\n127.0.0.1 localhost\n||track.io^\n"));
        assert_eq!(d.size(), 2);
        assert!(d.is_blocked("x.y.ads.com") && d.is_blocked("track.io") && !d.is_blocked("good.ads.com") && !d.is_blocked("notads.com"));
        assert!(d.answer(&ask("ads.com", 1)).unwrap().ends_with(&[0, 4, 0, 0, 0, 0])); assert!(d.answer(&ask("nas.home", 1)).unwrap().ends_with(&[10, 0, 0, 9]));
        assert_eq!(d.answer(&ask("else.org", 1)).unwrap()[3] & 15, 2, "no upstream means a clear failure");
        for i in 0..40 { let q = ask("ads.com", 1); let _ = d.answer(&q[..i.min(q.len())]); }
    }
}
