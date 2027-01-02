//! The camera asks the way the phone does: sensor readings as lists, then where the frame goes.
#![cfg(feature = "shutter")]
use serde_json::{json, Value};

/// The camera has one state for the whole app, so the tests take turns.
static TURN: std::sync::Mutex<()> = std::sync::Mutex::new(());
fn ask(q: Value) -> Value { let r: Value = serde_json::from_slice(&bridge::call(q.to_string().as_bytes())).unwrap(); assert!(r.get("error").is_none(), "{r}"); r["ok"].clone() }

#[test]
fn a_shaking_hand_moves_the_frame() {
    let _turn = TURN.lock().unwrap_or_else(|e| e.into_inner());
    ask(json!({"m": "shutter.forget"})); let mut t = 0i64; let mut most: f64 = 0.0;
    for frame in 0..90 {
        // About six gyroscope readings a picture: the phone nods up and down 5 times a second, a degree or so.
        let mut s = vec![]; for _ in 0..6 { t += 5_555_555; let sec = t as f64 / 1e9; s.push(json!([t, 1, 0.3 * (sec * 31.4).cos(), 0.0, 0.0])); } s.push(json!([t, 0, 0.0, 9.81, 0.0]));
        let tilt = ask(json!({"m": "shutter.tilt", "s": s, "t": t})); assert!(tilt.is_number());
        let p = ask(json!({"m": "shutter.steady", "t": t, "angle": 0.0, "fa": 80.0, "fb": 140.0, "lens": 1400.0, "front": false}));
        let (x, y) = (p[0].as_f64().unwrap(), p[1].as_f64().unwrap()); assert!(x.abs() < 1e-6 && y.abs() <= 140.0 + 1e-9, "{x} {y}"); if frame > 30 { most = most.max(y.abs()); }
    }
    assert!(most > 5.0, "the frame hardly moved: {most}");
}

#[test]
fn the_helper_is_kept_and_read_back() {
    let _turn = TURN.lock().unwrap_or_else(|e| e.into_inner());
    ask(json!({"m": "shutter.forget", "known": {"gain": [-1.1, 0.9], "late": 15000000, "sure": 0.9}}));
    let k = ask(json!({"m": "shutter.known"})); assert_eq!(k["gain"][0], -1.1); assert_eq!(k["late"], 15000000);
    let img: String = (0..64 * 64).map(|i| format!("{:02x}", (i * 7 % 251) as u8)).collect(); let k = ask(json!({"m": "shutter.look", "t": 1, "img": img, "scale": 8.0, "lens": 1400.0, "front": false})); assert_eq!(k["gain"][1], 0.9);
}
