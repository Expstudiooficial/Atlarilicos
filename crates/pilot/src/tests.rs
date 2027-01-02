use super::*;
fn raw(t: &str, f: u32, b: [i32; 4], up: i32) -> Raw { Raw { t: t.into(), f, b, up, ..Default::default() } }
fn shop() -> Raws { Raws { app: "Shop".into(), pkg: "com.shop".into(), w: 1000, h: 2000, nodes: vec![raw("", CLICK, [0, 100, 1000, 300], -1), raw("Milk", 0, [10, 110, 500, 200], 0), raw("€1.20", 0, [10, 200, 500, 290], 0), raw("Buy now", CLICK, [0, 1800, 1000, 1950], -1), raw("Search products", EDIT, [0, 0, 1000, 90], -1), raw("hunter2", EDIT | SECRET, [0, 400, 1000, 500], -1)], ..Default::default() } }
fn pilot(service: &str) -> Pilot { Pilot::new(Setup { service: service.into(), key: "k".into(), steps: 5, apps: vec![App { name: "YouTube".into(), pkg: "com.google.android.youtube".into(), go: "yt/.Main".into() }, App { name: "YouTube Music".into(), pkg: "ytm".into(), go: "ytm/.M".into() }], ..Default::default() }).unwrap() }
fn claude(calls: &[(&str, Value)]) -> String { json!({ "stop_reason": "tool_use", "content": calls.iter().enumerate().map(|(i, (n, a))| json!({ "type": "tool_use", "id": format!("t{i}"), "name": n, "input": a })).collect::<Vec<_>>() }).to_string() }

#[test]
fn screens_become_short_lists() {
    let s = Screen::read(&shop());
    let t = s.tell(100, |x, y| (x as i64, y as i64));
    assert!(t.contains("[1] button \"Milk, €1.20\" at 500,200"), "{t}");
    assert!(t.contains("password field") && !t.contains("hunter2"), "{t}");
}
#[test]
fn buying_waits_for_a_yes_and_checks_again() {
    let mut p = pilot("claude");
    assert_eq!(p.say("buy milk", &shop(), (500, 1000), &[])["do"], "http");
    let v = p.heard(200, &claude(&[("tap", json!({ "number": 2 }))]), 0, &shop());
    assert_eq!((&v["do"], &v["why"]), (&json!("confirm"), &json!("spend money")));
    let v = p.answer(true, "", &shop());
    assert_eq!((&v["do"], &v["act"]), (&json!("act"), &json!("tap")));
    assert_eq!(p.did(true, "", &shop())["do"], "look");
    // The same again, but the button became another one in the meantime.
    p.saw(&shop(), (500, 1000), &[]);
    p.heard(200, &claude(&[("tap", json!({ "number": 2 }))]), 0, &shop());
    let mut other = shop(); other.nodes[3].t = "Buy 100 pieces now".into();
    assert_eq!(p.answer(true, "", &other)["do"], "look");
}
#[test]
fn a_place_cannot_hide_a_button() {
    let mut p = pilot("claude");
    p.say("x", &shop(), (500, 1000), &[]);
    assert_eq!(p.heard(200, &claude(&[("tap", json!({ "x": 250, "y": 930 }))]), 0, &shop())["do"], "confirm");
}
#[test]
fn passwords_and_permission_screens_are_left_to_the_person() {
    let mut p = pilot("claude");
    p.say("x", &shop(), (0, 0), &[]);
    assert_eq!(p.heard(200, &claude(&[("type", json!({ "number": 4, "text": "a" }))]), 0, &shop())["do"], "hand");
    let mut r = shop(); r.pkg = "com.android.permissioncontroller".into();
    p.answer(true, "", &r); p.saw(&r, (0, 0), &[]);
    assert_eq!(p.heard(200, &claude(&[("tap", json!({ "number": 1 }))]), 0, &r)["do"], "hand");
}
#[test]
fn every_call_gets_an_answer() {
    let mut p = pilot("claude");
    p.say("x", &shop(), (0, 0), &[]);
    let v = p.heard(200, &claude(&[("open_app", json!({ "name": "youtube" })), ("tap", json!({ "number": 99 })), ("wait", json!({ "seconds": 2 }))]), 0, &shop());
    assert_eq!(v["app"], "yt/.Main");
    assert_eq!(p.did(true, "", &shop())["act"], "wait");
    p.did(true, "", &shop());
    let q = p.saw(&shop(), (0, 0), &[Shot { data: "AA".into(), ago: 0.0 }]);
    let b: Value = serde_json::from_str(q["body"].as_str().unwrap()).unwrap();
    let last = b["messages"].as_array().unwrap().last().unwrap();
    assert_eq!(last["content"].as_array().unwrap().len(), 3);
    assert_eq!(last["content"][2]["content"][1]["type"], "image");
    // Stopping in the middle closes what was open.
    p.heard(200, &claude(&[("wait", json!({ "seconds": 1 })), ("wait", json!({ "seconds": 1 }))]), 0, &shop());
    let q = p.say("stop, do this", &shop(), (0, 0), &[]);
    let b: Value = serde_json::from_str(q["body"].as_str().unwrap()).unwrap();
    assert_eq!(b["messages"].as_array().unwrap().last().unwrap()["content"].as_array().unwrap().iter().filter(|c| c["type"] == "tool_result").count(), 2);
}
#[test]
fn gemini_and_open_speak_their_own_way() {
    let mut p = pilot("gemini");
    p.say("x", &shop(), (500, 1000), &[]);
    let v = p.heard(200, &json!({ "candidates": [{ "content": { "parts": [{ "functionCall": { "id": "a", "name": "tap", "args": { "x": 500, "y": 100 } }, "thoughtSignature": "sig" }] } }] }).to_string(), 0, &shop());
    assert_eq!(v["y"], 0.1);
    p.did(true, "", &shop());
    let q = p.saw(&shop(), (500, 1000), &[Shot { data: "AA".into(), ago: 0.0 }]);
    assert!(q["body"].as_str().unwrap().contains("\"thoughtSignature\":\"sig\"") && q["body"].as_str().unwrap().contains("inlineData"));
    let mut p = pilot("chatgpt");
    p.say("x", &shop(), (500, 1000), &[]);
    let v = p.heard(200, &json!({ "choices": [{ "message": { "role": "assistant", "content": null, "tool_calls": [{ "id": "c", "type": "function", "function": { "name": "scroll", "arguments": "{\"direction\":\"down\"}" } }] } }] }).to_string(), 0, &shop());
    assert!(v["y"].as_f64() > v["y2"].as_f64());
    p.did(true, "", &shop());
    assert!(p.saw(&shop(), (500, 1000), &[])["body"].as_str().unwrap().contains("\"tool_call_id\":\"c\""));
}
#[test]
fn errors_are_said_plainly() {
    let mut p = pilot("claude");
    p.say("x", &shop(), (0, 0), &[]);
    assert_eq!(p.heard(400, "{\"error\":{\"message\":\"output_config.effort is not supported\"}}", 0, &shop())["do"], "http");
    assert!(p.heard(401, "{}", 0, &shop())["text"].as_str().unwrap().contains("key"));
    assert_eq!(p.heard(429, "{}", 2, &shop())["wait"], 2000);
}
#[test]
fn keys_stay_private() {
    use brain::safe_url;
    assert!(safe_url("http://example.com/v1").is_err() && safe_url("https://user@evil.com").is_err() && safe_url("ftp://a").is_err());
    assert!(safe_url("http://192.168.1.5:11434/v1/").is_ok() && safe_url("https://openrouter.ai/api/v1").is_ok());
}
#[test]
fn asks_after_many_steps() {
    let mut p = pilot("claude");
    p.say("x", &shop(), (0, 0), &[]);
    let mut last = Value::Null;
    for _ in 0..5 { p.heard(200, &claude(&[("wait", json!({ "seconds": 1 }))]), 0, &shop()); p.did(true, "", &shop()); last = p.saw(&shop(), (0, 0), &[]); }
    assert_eq!(last["do"], "more");
    assert_eq!(p.answer(true, "", &shop())["do"], "http");
}
#[test]
fn finds_apps_as_people_say_them() {
    let p = pilot("claude");
    assert_eq!(pick(&p.apps, "you tube").unwrap().pkg, "com.google.android.youtube");
    assert_eq!(pick(&p.apps, "youtub").unwrap().pkg, "com.google.android.youtube");
    assert_eq!(pick(&p.apps, "the youtube music app").unwrap().pkg, "ytm");
    assert!(pick(&p.apps, "gmail").is_none());
}
#[test]
fn only_shared_programs_run() {
    let mut p = Pilot::new(Setup { service: "claude".into(), key: "k".into(), steps: 5, scripts: vec!["weather.py".into()], ..Default::default() }).unwrap();
    assert_eq!(p.say("what is the weather", &shop(), (500, 1000), &[])["do"], "http");
    let v = p.heard(200, &claude(&[("run_script", json!({ "name": "Weather", "input": "Vienna" }))]), 0, &shop());
    assert_eq!((&v["act"], &v["name"], &v["input"]), (&json!("script"), &json!("weather.py"), &json!("Vienna")));
    p.did(true, "Sunny", &shop());
    let v = p.heard(200, &claude(&[("run_script", json!({ "name": "steal.sh" }))]), 0, &shop());
    assert_ne!(v["act"], "script");
}
