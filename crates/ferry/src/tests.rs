use super::*;
use std::io::Seek;
use std::io::{Read, Write};

fn dir(n: &str) -> PathBuf { let d = std::env::temp_dir().join(format!("ferry-{n}-{}", rnd())); std::fs::create_dir_all(&d).unwrap(); d }
fn wait(f: &Ferry, id: u64, s: &str) -> Value { for _ in 0..400 { let v = f.state(); if let Some(j) = v["jobs"].as_array().unwrap().iter().find(|j| j["id"] == id && j["state"] == s) { return j.clone(); } thread::sleep(Duration::from_millis(10)); } panic!("never {s}: {}", f.state()) }
fn last_in(f: &Ferry) -> Value { for _ in 0..400 { if let Some(j) = f.state()["jobs"].as_array().unwrap().iter().find(|j| j["out"] == false).cloned() { return j; } thread::sleep(Duration::from_millis(10)); } panic!("nothing came") }

#[test]
fn a_photo_and_a_text_go_across_sealed() {
    let (a, b) = (Ferry::start("Anna's phone", &dir("a")).unwrap(), Ferry::start("Ben's phone", &dir("b")).unwrap());
    let photo: Vec<u8> = (0..700_000u32).map(|i| (i * 31 % 251) as u8).collect(); let src = dir("src").join("beach.jpg"); std::fs::write(&src, &photo).unwrap();
    let id = a.send(SocketAddr::from(([127, 0, 0, 1], b.port())), vec![(Item { name: "../../beach.jpg".into(), size: photo.len() as u64, mime: "image/jpeg".into() }, File::open(&src).unwrap())], Some("see you at 5".into()));
    let got = last_in(&b); assert_eq!(got["state"], "asking"); assert_eq!(got["peer"], "Anna's phone"); assert!(got["text"].is_null(), "text only after yes");
    let out = wait(&a, id, "asking"); assert_eq!(out["check"].as_str().unwrap().len(), 4); assert_eq!(out["check"], got["check"]);
    b.answer(got["id"].as_u64().unwrap(), true); wait(&a, id, "done"); let j = wait(&b, got["id"].as_u64().unwrap(), "done");
    assert_eq!(j["text"], "see you at 5"); let p = j["saved"][0].as_str().unwrap(); assert!(p.ends_with("beach.jpg") && !p.contains(".."), "{p}"); assert_eq!(std::fs::read(p).unwrap(), photo);
}
#[test]
fn saying_no_sends_nothing() {
    let (a, b) = (Ferry::start("A", &dir("c")).unwrap(), Ferry::start("B", &dir("d")).unwrap()); let src = dir("e").join("x.bin"); std::fs::write(&src, b"secret").unwrap();
    let id = a.send(SocketAddr::from(([127, 0, 0, 1], b.port())), vec![(Item { name: "x.bin".into(), size: 6, mime: String::new() }, File::open(&src).unwrap())], None);
    let got = last_in(&b); b.answer(got["id"].as_u64().unwrap(), false); wait(&a, id, "declined"); assert_eq!(std::fs::read_dir(b.inbox()).unwrap().count(), 0);
}
#[test]
fn names_stay_inside() { assert_eq!(safe_name("../../etc/passwd"), "passwd"); assert_eq!(safe_name(".hidden"), "hidden"); assert_eq!(safe_name("a\\b\\c:d.txt"), "cd.txt"); assert_eq!(safe_name(""), "file"); let d = dir("u"); std::fs::write(d.join("a.txt"), "").unwrap(); assert!(unique(&d, "a.txt").ends_with("a (2).txt")); }
#[test]
fn hellos_are_read_carefully() { let p = read_hello(b"ATLADROP1\t42\t5000\tPixel\n", "10.0.0.2".parse().unwrap()).unwrap(); assert_eq!((p.0, p.1.port(), p.2.as_str()), (42, 5000, "Pixel")); assert!(read_hello(b"HELLO\t1\t2\t3", "10.0.0.2".parse().unwrap()).is_none()); let _ = File::open("/dev/null").map(|mut f| f.rewind()); }

#[test]
fn a_computer_drops_a_file_and_text_with_the_secret_address_only() {
    let f = Ferry::start("Phone", &dir("w")).unwrap(); let (port, code) = web::start(&f).unwrap();
    let ask = |req: String| { let mut s = TcpStream::connect(("127.0.0.1", port)).unwrap(); s.write_all(req.as_bytes()).unwrap(); let mut o = String::new(); s.read_to_string(&mut o).unwrap(); o };
    assert!(ask(format!("GET /wrong HTTP/1.1\r\n\r\n")).starts_with("HTTP/1.1 404"));
    assert!(ask(format!("GET /{code} HTTP/1.1\r\n\r\n")).contains("Beam to Phone"));
    assert!(ask(format!("POST /{code}/up?name=..%2Fnotes.txt HTTP/1.1\r\nContent-Length: 5\r\n\r\nhello")).contains("200 OK"));
    let j = last_in(&f); assert_eq!(j["peer"], "Computer"); assert_eq!(std::fs::read_to_string(j["saved"][0].as_str().unwrap()).unwrap(), "hello"); assert!(j["saved"][0].as_str().unwrap().ends_with("notes.txt"));
    ask(format!("POST /{code}/clip HTTP/1.1\r\nContent-Length: 3\r\n\r\nabc")); assert_eq!(f.clips(), vec!["abc".to_string()]); assert!(f.clips().is_empty());
    f.lock().clip = "from phone".into(); assert!(ask(format!("GET /{code}/clip HTTP/1.1\r\n\r\n")).ends_with("from phone"));
    let src = dir("x").join("v.mp4"); std::fs::write(&src, b"video!").unwrap(); f.lock().shared.push(("v.mp4".into(), 6, Arc::new(File::open(&src).unwrap())));
    assert!(ask(format!("GET /{code}/get/0 HTTP/1.1\r\n\r\n")).ends_with("video!"));
}
