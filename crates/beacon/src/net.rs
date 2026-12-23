//! Network tools. They only touch the local network or one host the user names.
use serde_json::{json, Value};
use std::{io, net::{IpAddr, Ipv4Addr, SocketAddr, TcpStream, ToSocketAddrs, UdpSocket}, sync::{atomic::{AtomicUsize, Ordering::Relaxed}, Mutex}, time::{Duration, Instant}};

pub fn interfaces() -> Vec<(String, IpAddr, u8)> {
    let mut v = vec![];
    // SAFETY: the list from getifaddrs is walked once and freed.
    unsafe {
        let mut l = std::ptr::null_mut();
        if libc::getifaddrs(&mut l) != 0 { return v; }
        let mut p = l;
        while let Some(i) = p.as_ref() {
            p = i.ifa_next;
            if i.ifa_addr.is_null() || i.ifa_flags & libc::IFF_UP as u32 == 0 { continue; }
            let name = std::ffi::CStr::from_ptr(i.ifa_name).to_string_lossy().into_owned();
            match (*i.ifa_addr).sa_family as i32 {
                libc::AF_INET => { let ip = |a: *const libc::sockaddr| Ipv4Addr::from(u32::from_be((*(a as *const libc::sockaddr_in)).sin_addr.s_addr)); let bits = if i.ifa_netmask.is_null() { 32 } else { u32::from(ip(i.ifa_netmask)).count_ones() as u8 }; v.push((name, ip(i.ifa_addr).into(), bits)); }
                libc::AF_INET6 => v.push((name, std::net::Ipv6Addr::from((*(i.ifa_addr as *const libc::sockaddr_in6)).sin6_addr.s6_addr).into(), 64)),
                _ => {}
            }
        }
        libc::freeifaddrs(l);
    }
    v
}
/// This device's address on the local network.
pub fn lan_ip() -> Option<Ipv4Addr> { interfaces().into_iter().filter(|i| !i.0.starts_with("rmnet") && !i.0.starts_with("tun")).find_map(|i| match i.1 { IpAddr::V4(a) if a.is_private() => Some(a), _ => None }) }
pub fn ping(host: &str, port: u16) -> io::Result<f64> {
    let a = (host, port).to_socket_addrs()?.next().ok_or_else(|| io::Error::other("no address"))?;
    let t = Instant::now();
    match TcpStream::connect_timeout(&a, Duration::from_secs(3)) { Ok(_) => {} Err(e) if e.kind() == io::ErrorKind::ConnectionRefused => {} Err(e) => return Err(e) }
    Ok(t.elapsed().as_secs_f64() * 1000.0)
}
pub fn lookup(host: &str) -> io::Result<Vec<IpAddr>> { let mut v: Vec<IpAddr> = (host, 0).to_socket_addrs()?.map(|a| a.ip()).collect(); v.dedup(); Ok(v) }
fn each<T: Sync, R: Send>(items: &[T], threads: usize, f: impl Fn(&T) -> Option<R> + Sync) -> Vec<R> {
    let (n, out) = (AtomicUsize::new(0), Mutex::new(vec![]));
    std::thread::scope(|s| for _ in 0..threads.min(items.len()) { s.spawn(|| while let Some(i) = items.get(n.fetch_add(1, Relaxed)) { if let Some(r) = f(i) { out.lock().unwrap().push(r); } }); });
    out.into_inner().unwrap()
}
const COMMON: &[(u16, &str)] = &[(21, "FTP"), (22, "SSH"), (23, "Telnet"), (53, "DNS"), (80, "Web"), (139, "Windows"), (443, "Secure web"), (445, "Windows files"), (554, "Camera"), (631, "Printer"), (1883, "Smart home"), (3000, "Web app"), (3306, "MySQL"), (3389, "Remote desktop"), (5432, "Postgres"), (5555, "Android debug"), (5900, "Screen sharing"), (6379, "Redis"), (8000, "Web app"), (8080, "Web app"), (8123, "Home Assistant"), (8443, "Secure web"), (9100, "Printer"), (32400, "Plex")];
/// Open ports on one machine of the local network.
pub fn ports(host: IpAddr) -> io::Result<Vec<Value>> {
    if !crate::guard::covers("lan", host) { return Err(io::Error::other("only devices on your own network can be checked")); }
    let mut v = each(COMMON, 24, |(p, n)| TcpStream::connect_timeout(&SocketAddr::new(host, *p), Duration::from_millis(700)).ok().map(|_| (*p, *n)));
    v.sort();
    Ok(v.into_iter().map(|(p, n)| json!({ "port": p, "name": n })).collect())
}
/// Devices that answer on this device's own network.
pub fn devices() -> io::Result<Vec<Value>> {
    let me = lan_ip().ok_or_else(|| io::Error::other("not connected to a local network"))?;
    let base = u32::from(me) & 0xffff_ff00;
    let ips: Vec<Ipv4Addr> = (1..255).map(|i| Ipv4Addr::from(base | i)).collect();
    let mut v = each(&ips, 64, |ip| {
        if *ip == me { return Some((*ip, true)); }
        [80, 443, 22, 445, 8080, 62078].iter().any(|p| match TcpStream::connect_timeout(&(*ip, *p).into(), Duration::from_millis(250)) { Ok(_) => true, Err(e) => e.kind() == io::ErrorKind::ConnectionRefused }).then_some((*ip, false))
    });
    v.sort();
    Ok(v.into_iter().map(|(ip, me)| json!({ "ip": ip.to_string(), "me": me })).collect())
}
/// Wake a sleeping computer.
pub fn wake(mac: &str) -> io::Result<()> {
    let b: Vec<u8> = mac.split([':', '-']).filter_map(|x| u8::from_str_radix(x, 16).ok()).collect();
    if b.len() != 6 { return Err(io::Error::other("that is not a MAC address, it should look like AA:BB:CC:DD:EE:FF")); }
    let mut p = vec![255; 6]; for _ in 0..16 { p.extend(&b); }
    let s = UdpSocket::bind("0.0.0.0:0")?; s.set_broadcast(true)?; s.send_to(&p, "255.255.255.255:9")?; Ok(())
}
