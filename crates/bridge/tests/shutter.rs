//! The camera asks the way the phone does: sensor readings as lists, then where the frame goes.
#![cfg(feature = "shutter")]
use serde_json::{json, Value};

fn ask(q: Value) -> Value { let r: Value = serde_json::from_slice(&bridge::call(q.to_string().as_bytes())).unwrap(); assert!(r.get("error").is_none(), "{r}"); r["ok"].clone() }

#[test]
fn a_shaking_hand_moves_the_frame() {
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
