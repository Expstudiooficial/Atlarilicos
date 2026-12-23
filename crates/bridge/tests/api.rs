//! Talks to the model server the way another app would. Needs a real model:
//! FATHOM_MODEL=/path/to/model.gguf cargo test --release -p bridge --test api
use serde_json::{json, Value};
use std::process::Command;
fn ask(v: Value) -> Value { serde_json::from_slice(&bridge::call(v.to_string().as_bytes())).unwrap() }
fn curl(a: &[&str]) -> String { String::from_utf8(Command::new("curl").args(["-s", "--noproxy", "*", "--max-time", "50"]).args(a).output().unwrap().stdout).unwrap() }
#[test]
fn speaks_like_the_usual_api() {
    let Ok(m) = std::env::var("FATHOM_MODEL") else { eprintln!("skipped: FATHOM_MODEL is not set"); return };
    let u = "http://127.0.0.1:18090/v1/";
    assert!(ask(json!({ "m": "fathom.serve", "port": 18090, "lan": true, "key": "" }))["error"].is_string());
    assert!(ask(json!({ "m": "fathom.serve", "port": 18090, "key": "open sesame" }))["error"].is_null());
    let (chat, models) = (format!("{u}chat/completions"), format!("{u}models"));
    let k = ["-H", "Authorization: Bearer open sesame"];
    assert!(curl(&[&models]).contains("access key"));
    assert!(curl(&[&k[..], &[&models]].concat()).contains("no model"));
    let l = ask(json!({ "m": "fathom.load", "path": m, "full": true })); assert!(l["error"].is_null(), "{l}");
    assert!(curl(&[&k[..], &[&models]].concat()).contains("\"object\":\"list\""));
    let q = |s: bool| json!({ "messages": [{ "role": "user", "content": [{ "type": "text", "text": "What is the capital of France? One word." }] }], "max_tokens": 12, "temperature": 0, "stream": s }).to_string();
    let one: Value = serde_json::from_str(&curl(&[&k[..], &["-d", &q(false), &chat]].concat())).unwrap();
    let text = one["choices"][0]["message"]["content"].as_str().unwrap().to_string();
    assert!(text.contains("Paris"), "{one}"); assert!(one["usage"]["completion_tokens"].as_u64().unwrap() > 0);
    let s = curl(&[&k[..], &["-N", "-d", &q(true), &chat]].concat());
    let joined: String = s.lines().filter_map(|l| serde_json::from_str::<Value>(l.strip_prefix("data: ")?).ok()).filter_map(|v| v["choices"][0]["delta"]["content"].as_str().map(str::to_string)).collect();
    assert_eq!(joined, text); assert!(s.trim_end().ends_with("[DONE]"));
    assert!(curl(&[&k[..], &["-d", "nonsense", &chat]].concat()).contains("not JSON"));
    // Without a key, web pages are kept out while apps still get in.
    ask(json!({ "m": "fathom.serve", "port": 18090, "key": "" })); assert!(curl(&["-H", "Origin: https://evil.example", &models]).contains("web pages")); assert!(curl(&[&models]).contains("list"));
    ask(json!({ "m": "fathom.unserve" }));
}
