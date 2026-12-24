//! Printers call out in the home network every few seconds. This listens for a moment.
use serde_json::{Value, json};
use socket2::{Domain, Protocol, Socket, Type};
use std::net::{Ipv4Addr, SocketAddrV4, UdpSocket};
use std::time::{Duration, Instant};

pub(crate) fn read(b: &[u8], from: &str) -> Option<Value> {
    let t = String::from_utf8_lossy(b); let get = |k: &str| t.lines().find_map(|l| { let (a, v) = l.split_once(':')?; a.trim().eq_ignore_ascii_case(k).then(|| v.trim().chars().filter(|c| !c.is_control()).take(80).collect::<String>()) }).unwrap_or_default();
    let serial = get("USN"); if !t.contains("bambu") || serial.is_empty() || !serial.bytes().all(|c| c.is_ascii_alphanumeric()) { return None; }
    let code = get("DevModel.bambu.com"); let m = crate::model(&serial);
    Some(json!({"ip": from, "serial": serial, "name": get("DevName.bambu.com"), "model": m.map(|m| m.1.to_string()).unwrap_or(code), "id": m.map(|m| m.0)}))
}
fn ear(port: u16) -> Option<UdpSocket> {
    let s = Socket::new(Domain::IPV4, Type::DGRAM, Some(Protocol::UDP)).ok()?; let _ = s.set_reuse_address(true); let _ = s.set_broadcast(true);
    s.bind(&SocketAddrV4::new(Ipv4Addr::UNSPECIFIED, port).into()).ok()?; let _ = s.join_multicast_v4(&Ipv4Addr::new(239, 255, 255, 250), &Ipv4Addr::UNSPECIFIED); s.set_read_timeout(Some(Duration::from_millis(150))).ok()?; Some(s.into())
}
pub fn find(wait: Duration) -> Vec<Value> {
    let ears: Vec<_> = [2021, 1990].into_iter().filter_map(ear).collect(); let end = Instant::now() + wait; let mut out: Vec<Value> = vec![]; let mut b = [0u8; 2048];
    while Instant::now() < end && !ears.is_empty() { for e in &ears { while let Ok((n, a)) = e.recv_from(&mut b) { if let Some(p) = read(&b[..n], &a.ip().to_string()) && out.len() < 50 && !out.iter().any(|q| q["serial"] == p["serial"]) { out.push(p); } if Instant::now() > end { break; } } } }
    out
}
#[cfg(test)]
mod tests {
    #[test] fn reads_a_call() {
        let t = b"NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nLocation: 10.0.0.9\r\nUSN: 01P00A000000001\r\nDevModel.bambu.com: C12\r\nDevName.bambu.com: Kitchen\r\nDevConnect.bambu.com: lan\r\n\r\n";
        let p = super::read(t, "10.0.0.9").unwrap(); assert_eq!(p["model"], "P1S"); assert_eq!(p["name"], "Kitchen"); assert!(super::read(b"NOTIFY\r\nUSN: a\r\n", "").is_none()); assert!(super::read(b"bambu\r\nUSN: ../x\r\n", "").is_none());
    }
}
