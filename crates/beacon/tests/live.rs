//! Real sockets, real curl.
use beacon::{guard, Backup, Beacon, Config, Route, Service, Watch};
use std::{fs, path::PathBuf, process::Command, time::Duration};

fn tmp(n: &str) -> PathBuf { let p = std::env::temp_dir().join(format!("beacon-{n}-{}", std::process::id())); let _ = fs::remove_dir_all(&p); fs::create_dir_all(&p).unwrap(); fs::canonicalize(p).unwrap() }
fn curl(a: &[&str]) -> String { let o = Command::new("curl").args(["-s", "--noproxy", "*", "-m", "8", "--path-as-is"]).args(a).output().unwrap(); String::from_utf8_lossy(&o.stdout).into_owned() }
fn code(a: &[&str]) -> String { curl(&[&["-o", "/dev/null", "-w", "%{http_code}"], a].concat()) }
fn svc(id: &str, kind: &str, port: u16) -> Service { Service { id: id.into(), name: id.into(), kind: kind.into(), port, on: true, ..Default::default() } }

#[test]
fn everything_live() {
    let d = tmp("live"); let root = d.join("www"); fs::create_dir_all(root.join("sub")).unwrap();
    fs::write(root.join("a b.txt"), "0123456789").unwrap(); fs::write(root.join(".secret"), "no").unwrap(); fs::write(d.join("outside"), "no").unwrap();
    std::os::unix::fs::symlink(d.join("outside"), root.join("link")).unwrap();
    let b = Beacon::new(d.join("state"));
    let site = Service { root: root.clone(), browse: true, write: true, ..svc("files", "site", 18080) };
    let lock = Service { root: root.clone(), rules: guard::Rules { user: "me".into(), password: guard::hash("pw"), ..Default::default() }, ..svc("locked", "site", 18081) };
    let px = Service { routes: vec![Route { path: "/files".into(), to: vec!["127.0.0.1:1".into(), "127.0.0.1:18080".into()], strip: true, ..Default::default() }], to: vec!["127.0.0.1:18083".into()], ..svc("px", "proxy", 18082) };
    let mut c = Config { services: vec![site, lock, px, svc("db", "db", 18083), svc("in", "inbox", 18084), Service { to: vec!["127.0.0.1:18080".into()], ..svc("tcp", "tcp", 18085) }, svc("dash", "dashboard", 18086), Service { lan: true, ..svc("open-db", "db", 18087) }, svc("clash", "inbox", 18080)], watches: vec![Watch { name: "site".into(), host: "127.0.0.1".into(), port: 18080, every: 60 }], ..Default::default() };
    let bad = b.apply(&c);
    assert_eq!(bad.iter().map(|x| &x.0[..]).collect::<Vec<_>>(), ["open-db", "clash"], "{bad:?}");
    let u = "http://127.0.0.1:18080";
    assert_eq!(curl(&[&format!("{u}/a%20b.txt")]), "0123456789");
    assert_eq!(curl(&["-r", "2-4", &format!("{u}/a%20b.txt")]), "234"); assert_eq!(curl(&["-r", "-3", &format!("{u}/a%20b.txt")]), "789"); assert_eq!(code(&["-r", "50-", &format!("{u}/a%20b.txt")]), "416");
    for p in ["/.secret", "/link", "/../outside", "/%2e%2e/outside", "/sub/..%2f..%2foutside", "/nope"] { assert_eq!(code(&[&format!("{u}{p}")]), "404", "{p}"); }
    assert!(curl(&[&format!("{u}/")]).contains("a%20b.txt"));
    // WebDAV: create, move, delete with undo.
    let big = d.join("big"); fs::write(&big, vec![5u8; 3 << 20]).unwrap();
    assert_eq!(code(&["-T", big.to_str().unwrap(), &format!("{u}/sub/up.bin")]), "201"); assert_eq!(fs::metadata(root.join("sub/up.bin")).unwrap().len(), 3 << 20);
    assert_eq!(code(&["-T", "-", "-H", "Transfer-Encoding: chunked", &format!("{u}/c.txt")]), "201");
    assert_eq!(code(&["-X", "MOVE", "-H", "Destination: /sub/moved", &format!("{u}/c.txt")]), "201"); assert!(root.join("sub/moved").exists());
    assert_eq!(code(&["-X", "MOVE", "-H", "Destination: /../esc", &format!("{u}/sub/moved")]), "403");
    assert!(curl(&["-X", "PROPFIND", "-H", "Depth: 1", &format!("{u}/sub/")]).contains("up.bin"));
    assert_eq!(code(&["-X", "DELETE", &format!("{u}/sub/moved")]), "204"); assert!(!root.join("sub/moved").exists() && root.join(harbor::trash::DIR).exists());
    assert_eq!(code(&["-X", "DELETE", "-H", "Origin: http://evil.example", &format!("{u}/sub/up.bin")]), "403", "other sites cannot write");
    let l = "http://127.0.0.1:18081/a%20b.txt";
    assert_eq!((code(&[l]), code(&["-u", "me:no", l]), code(&["-u", "me:pw", l])), ("401".into(), "401".into(), "200".into()));
    assert_eq!(code(&["-u", "me:pw", "-X", "DELETE", l]), "403", "read only");
    let p = "http://127.0.0.1:18082";
    for _ in 0..3 { assert_eq!(curl(&[&format!("{p}/files/a%20b.txt")]), "0123456789", "skips the dead target"); }
    assert_eq!(code(&["-X", "PUT", "-d", "{\"x\":1}", &format!("{p}/users/1")]), "201"); assert_eq!(curl(&[&format!("{p}/users/1")]), "{\"x\":1}");
    assert_eq!(curl(&["-X", "POST", "http://127.0.0.1:18083/n?add=2"]), "2.0"); assert_eq!(curl(&["http://127.0.0.1:18083/users/"]), "{\"users/1\":{\"x\":1}}");
    assert_eq!(curl(&["-d", "hook!", "http://127.0.0.1:18084/gh"]), "{\"ok\":true}"); assert_eq!(b.inbox()[0]["body"], "hook!");
    assert_eq!(curl(&["http://127.0.0.1:18085/a%20b.txt"]), "0123456789");
    assert!(curl(&["http://127.0.0.1:18086/metrics"]).contains("beacon_requests_total{service=\"files\"}"));
    // Malformed requests get an answer, not a crash.
    use std::io::{Read, Write};
    for bad in ["GET / HTTP/1.1\r\nContent-Length: 5\r\nTransfer-Encoding: chunked\r\n\r\n", "x\r\n\r\n", "GET /%zz HTTP/1.1\r\n\r\n", &format!("GET / HTTP/1.1\r\nA: {}\r\n\r\n", "x".repeat(40000))] {
        let mut s = std::net::TcpStream::connect("127.0.0.1:18080").unwrap(); s.write_all(bad.as_bytes()).unwrap(); let mut o = [0; 12]; s.read_exact(&mut o).unwrap(); assert_eq!(&o, b"HTTP/1.1 400");
    }
    assert_eq!(b.status()["watches"]["site"]["up"], true);
    // Turning one service off leaves the rest running and frees its port.
    c.services[0].on = false; c.services.truncate(7); assert!(b.apply(&c).is_empty()); std::thread::sleep(Duration::from_millis(80));
    assert_eq!(code(&[&format!("{u}/")]), "000"); assert_eq!(code(&["http://127.0.0.1:18086/"]), "200");
    let bk = Backup { name: "w".into(), from: root, to: d.join("bk"), every: 60, keep: 2 };
    for _ in 0..4 { b.backup(&bk).unwrap(); } assert_eq!(fs::read_dir(d.join("bk")).unwrap().count(), 2);
    assert!(b.backup(&Backup { to: bk.from.join("in"), ..bk }).is_err());
    b.apply(&Config::default());
    fs::remove_dir_all(d).unwrap();
}
