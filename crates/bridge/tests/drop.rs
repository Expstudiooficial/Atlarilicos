//! AtlaDrop through the bridge, the way the phone calls it.
use serde_json::{json, Value};
use std::os::fd::IntoRawFd;
fn ask(v: Value) -> Value { serde_json::from_slice(&bridge::call(v.to_string().as_bytes())).unwrap() }

#[test]
fn a_file_goes_to_ourselves_and_the_computer_page_opens() {
    let d = std::env::temp_dir().join(format!("drop-{}", std::process::id())); std::fs::create_dir_all(&d).unwrap();
    assert!(ask(json!({ "m": "drop.state" }))["error"].is_string());
    assert_eq!(ask(json!({ "m": "drop.start", "name": "Test phone", "inbox": d.join("in") })), json!({ "ok": null }));
    let port = ask(json!({ "m": "drop.state" }))["ok"]["port"].as_u64().unwrap();
    std::fs::write(d.join("a.txt"), "hello").unwrap(); let fd = std::fs::File::open(d.join("a.txt")).unwrap().into_raw_fd();
    let id = ask(json!({ "m": "drop.send", "addr": format!("127.0.0.1:{port}"), "files": [{ "name": "a.txt", "fd": fd, "mime": "text/plain" }], "text": "" }))["ok"].as_u64().unwrap();
    let mut inc = Value::Null; for _ in 0..300 { let s = ask(json!({ "m": "drop.state" }))["ok"].clone(); if let Some(j) = s["jobs"].as_array().unwrap().iter().find(|j| j["out"] == false) { inc = j.clone(); break; } std::thread::sleep(std::time::Duration::from_millis(10)); }
    assert_eq!(inc["items"][0]["size"], 5);
    ask(json!({ "m": "drop.answer", "id": inc["id"], "yes": true }));
    for i in 0.. { let s = ask(json!({ "m": "drop.state" }))["ok"].clone(); let j = s["jobs"].as_array().unwrap(); if j.iter().all(|j| j["state"] == "done") { break; } assert!(i < 300, "{s}"); std::thread::sleep(std::time::Duration::from_millis(10)); }
    let _ = id; let b = ask(json!({ "m": "drop.beam", "on": true }))["ok"].clone(); assert_eq!(b["code"].as_str().unwrap().len(), 10);
    ask(json!({ "m": "drop.beam", "on": false })); assert!(ask(json!({ "m": "drop.state" }))["ok"]["web"].is_null());
}
