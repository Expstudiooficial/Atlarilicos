//! Who may connect: passwords, address rules, rate limits and automatic bans.
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{collections::{HashMap, HashSet}, io::Read, net::IpAddr, sync::Mutex, time::{Duration, Instant}};

#[derive(Serialize, Deserialize, Clone, Default, Debug)]
#[serde(default)]
pub struct Rules { pub user: String, /// "salt$hash", made by [`hash`].
    pub password: String, pub allow: Vec<String>, pub deny: Vec<String>, /// Requests per minute per address; 0 means no limit.
    pub rate: u32 }

fn stretch(salt: &str, pw: &str) -> String { let mut h: [u8; 32] = Sha256::digest(format!("{salt}\0{pw}")).into(); for _ in 0..60_000 { h = Sha256::new().chain_update(h).chain_update(pw).finalize().into(); } h.iter().map(|b| format!("{b:02x}")).collect() }
pub fn hash(pw: &str) -> String { let mut s = [0u8; 12]; let _ = std::fs::File::open("/dev/urandom").and_then(|mut f| f.read_exact(&mut s)); let s: String = s.iter().map(|b| format!("{b:02x}")).collect(); format!("{s}${}", stretch(&s, pw)) }
fn same(a: &str, b: &str) -> bool { a.len() == b.len() && a.bytes().zip(b.bytes()).fold(0, |x, (a, b)| x | (a ^ b)) == 0 }
/// "10.0.0.0/8", "192.168.1.5" or "lan".
pub fn covers(rule: &str, ip: IpAddr) -> bool {
    if rule == "lan" { return match ip { IpAddr::V4(a) => a.is_private() || a.is_loopback() || a.is_link_local(), IpAddr::V6(a) => a.is_loopback() || a.segments()[0] & 0xfe00 == 0xfc00 || a.segments()[0] & 0xffc0 == 0xfe80 }; }
    let (net, bits) = rule.split_once('/').map_or((rule, None), |(a, b)| (a, b.parse::<u32>().ok()));
    match (net.parse(), ip) {
        (Ok(IpAddr::V4(n)), IpAddr::V4(i)) => { let b = bits.unwrap_or(32).min(32); b == 0 || (u32::from(n) ^ u32::from(i)) >> (32 - b) == 0 }
        (Ok(IpAddr::V6(n)), IpAddr::V6(i)) => { let b = bits.unwrap_or(128).min(128); b == 0 || (u128::from(n) ^ u128::from(i)) >> (128 - b) == 0 }
        _ => false,
    }
}
#[derive(PartialEq, Debug)]
pub enum Say { Yes, NeedPassword, No, Slow }
#[derive(Default)]
struct Seen { start: Option<Instant>, n: u32, wrong: u32, until: Option<Instant> }
#[derive(Default)]
pub struct Guard { seen: Mutex<HashMap<IpAddr, Seen>>, good: Mutex<HashSet<[u8; 32]>> }
impl Guard {
    /// Checked before a single byte is read from the connection.
    pub fn door(&self, r: &Rules, ip: IpAddr) -> bool {
        if r.deny.iter().any(|x| covers(x, ip)) || !r.allow.is_empty() && !r.allow.iter().any(|x| covers(x, ip)) { return false; }
        !self.seen.lock().unwrap().get(&ip).is_some_and(|s| s.until.is_some_and(|u| u > Instant::now()))
    }
    pub fn check(&self, r: &Rules, ip: IpAddr, auth: Option<&str>) -> Say {
        let mut m = self.seen.lock().unwrap();
        if m.len() > 10_000 { m.retain(|_, s| s.until.is_some_and(|u| u > Instant::now())); }
        let s = m.entry(ip).or_default();
        if s.start.is_none_or(|t| t.elapsed() > Duration::from_secs(60)) { s.start = Some(Instant::now()); s.n = 0; }
        s.n += 1;
        if r.rate > 0 && s.n > r.rate { return Say::Slow; }
        if r.password.is_empty() { return Say::Yes; }
        let Some(a) = auth else { return Say::NeedPassword };
        drop(m);
        let key: [u8; 32] = Sha256::new().chain_update(&r.password).chain_update(&r.user).chain_update(a).finalize().into();
        if self.good.lock().unwrap().contains(&key) { return Say::Yes; }
        let ok = a.strip_prefix("Basic ").and_then(unbase64).and_then(|v| String::from_utf8(v).ok()).is_some_and(|up| {
            let (u, p) = up.split_once(':').unwrap_or(("", &up));
            let (salt, want) = r.password.split_once('$').unwrap_or_default();
            same(&stretch(salt, p), want) & (r.user.is_empty() || same(u, &r.user))
        });
        let mut m = self.seen.lock().unwrap();
        let s = m.entry(ip).or_default();
        if ok { s.wrong = 0; let mut g = self.good.lock().unwrap(); if g.len() > 100 { g.clear(); } g.insert(key); return Say::Yes; }
        s.wrong += 1;
        // Ten wrong passwords: locked out for 15 minutes.
        if s.wrong >= 10 { s.until = Some(Instant::now() + Duration::from_secs(900)); s.wrong = 0; return Say::No; }
        Say::NeedPassword
    }
    pub fn banned(&self) -> Vec<IpAddr> { self.seen.lock().unwrap().iter().filter(|x| x.1.until.is_some_and(|u| u > Instant::now())).map(|x| *x.0).collect() }
    pub fn pardon(&self, ip: IpAddr) { self.seen.lock().unwrap().remove(&ip); }
}
fn unbase64(s: &str) -> Option<Vec<u8>> {
    let (mut o, mut acc, mut n) = (vec![], 0u32, 0);
    for c in s.trim_end_matches('=').bytes() {
        let v = match c { b'A'..=b'Z' => c - b'A', b'a'..=b'z' => c - b'a' + 26, b'0'..=b'9' => c - b'0' + 52, b'+' | b'-' => 62, b'/' | b'_' => 63, _ => return None };
        acc = acc << 6 | v as u32; n += 6;
        if n >= 8 { n -= 8; o.push((acc >> n) as u8); acc &= (1 << n) - 1; }
    }
    Some(o)
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn rules() {
        let ip = |s: &str| s.parse::<IpAddr>().unwrap();
        assert!(covers("10.0.0.0/8", ip("10.9.1.1")) && !covers("10.0.0.0/8", ip("11.0.0.1")) && covers("lan", ip("192.168.4.4")) && !covers("lan", ip("8.8.8.8")) && !covers("junk", ip("8.8.8.8")));
        let (g, r) = (Guard::default(), Rules { user: "me".into(), password: hash("hunter2"), rate: 1000, ..Default::default() });
        let a = ip("9.9.9.9");
        assert_eq!(g.check(&r, a, None), Say::NeedPassword);
        assert_eq!(g.check(&r, a, Some("Basic bWU6aHVudGVyMg==")), Say::Yes);
        for i in 0..10 { assert_eq!(g.check(&r, a, Some("Basic bWU6bm9wZQ==")), if i < 9 { Say::NeedPassword } else { Say::No }); }
        assert!(!g.door(&r, a) && g.banned() == [a]); g.pardon(a); assert!(g.door(&r, a));
        let r = Rules { rate: 3, ..Default::default() };
        assert_eq!((0..5).map(|_| g.check(&r, a, None)).filter(|s| *s == Say::Slow).count(), 2);
    }
}
