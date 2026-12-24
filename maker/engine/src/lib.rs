//! The engine of Maker: shapes, cutting, slicing and files. The screens talk to it through `api`.
pub mod api;
pub mod csg;
pub mod flat;
pub mod gcode;
pub mod io;
pub mod mesh;
pub mod part;
pub mod project;
pub mod ready;
pub mod slice;
pub mod text;
/// The way in from JavaScript: space for text and files, one call, and where the answer lies.
#[cfg(target_arch = "wasm32")]
pub mod door {
    use crate::api::Engine;
    use std::cell::RefCell;
    thread_local! { static E: RefCell<Engine> = RefCell::default(); static OUT: RefCell<Vec<u8>> = RefCell::default(); static WHY: RefCell<String> = RefCell::default(); }
    #[no_mangle] pub extern "C" fn space(n: usize) -> *mut u8 { Box::into_raw(vec![0u8; n].into_boxed_slice()) as *mut u8 }
    fn take(p: *mut u8, n: usize) -> Vec<u8> { unsafe { Box::from_raw(std::ptr::slice_from_raw_parts_mut(p, n)) }.into_vec() }
    /// Hands over the bytes of a file for the next call.
    #[no_mangle] pub extern "C" fn give(p: *mut u8, n: usize) { E.with(|e| e.borrow_mut().input = take(p, n)); }
    /// Takes `{"call": name, "with": …}` and returns the length of the answer.
    #[no_mangle] pub extern "C" fn call(p: *mut u8, n: usize) -> usize {
        std::panic::set_hook(Box::new(|i| WHY.with(|w| *w.borrow_mut() = i.to_string())));
        let a = match serde_json::from_slice::<serde_json::Value>(&take(p, n)) { Ok(mut v) => { let name = v["call"].as_str().unwrap_or("").to_string(); let w = v["with"].take(); match E.with(|e| e.borrow_mut().call(&name, w)) { Ok(v) => serde_json::json!({"ok": v}), Err(e) => serde_json::json!({"error": e}) } } Err(e) => serde_json::json!({"error": e.to_string()}) };
        OUT.with(|o| { *o.borrow_mut() = a.to_string().into_bytes(); o.borrow().len() })
    }
    #[no_mangle] pub extern "C" fn answer() -> *const u8 { OUT.with(|o| o.borrow().as_ptr()) }
    #[no_mangle] pub extern "C" fn bytes() -> *const u8 { E.with(|e| e.borrow().bytes.as_ptr()) }
    #[no_mangle] pub extern "C" fn bytes_len() -> usize { E.with(|e| e.borrow().bytes.len()) }
    #[no_mangle] pub extern "C" fn why() -> *const u8 { WHY.with(|w| w.borrow().as_ptr()) }
    #[no_mangle] pub extern "C" fn why_len() -> usize { WHY.with(|w| w.borrow().len()) }
}

#[cfg(test)]
mod first {
    use super::*;
    #[test]
    fn bodies_are_closed() {
        let t = text::text("Ačž Bo8", "round", 10.0);
        let m = mesh::pull(&t, &mesh::side(3.0, 0.0, 0.6, true));
        assert_eq!(m.open_edges(), 0); let v = m.volume(); println!("text {v} area {}", flat::total(&t)); assert!(v > 0.9 * 2.4 * flat::total(&t));
        let b = mesh::pull(&vec![vec![flat::rect(60.0, 20.0, 5.0)]], &mesh::side(4.0, 1.0, 1.0, true)); assert_eq!(b.open_edges(), 0);
        let r = csg::join(&b.moved([0.0, 0.0, -3.0]), &m).unwrap(); println!("join {} {} open {}", r.volume(), b.volume() + v, r.open_edges()); assert_eq!(r.open_edges(), 0);
        let c = csg::cut(&b, &m).unwrap(); println!("cut {} open {}", c.volume(), c.open_edges()); assert!(c.volume() < b.volume());
        let s = mesh::spin(&[[0.0, 0.0], [10.0, 0.0], [10.0, 5.0], [0.0, 5.0]], 64); assert_eq!(s.open_edges(), 0); println!("spin {}", s.volume());
        let q = mesh::pull(&text::qr("WIFI:T:WPA;S:home;P:12345678;;", 40.0), &mesh::side(1.0, 0.0, 0.0, false)); println!("qr {} open {}", q.t.len(), q.open_edges());
        let c = csg::cut(&b, &q).unwrap(); println!("qr cut open {}", c.open_edges());
    }
}

#[cfg(test)]
mod parts {
    use super::*;
    use serde_json::{json, Map, Value};
    fn start(v: &Value) -> Map<String, Value> { v["p"].as_array().unwrap().iter().map(|c| (c["key"].as_str().unwrap().to_string(), c["default"].clone())).collect() }
    #[test]
    fn every_shape_and_change_is_a_closed_body() {
        let mut bad = vec![];
        for k in part::catalog().as_array().unwrap() {
            let mut p = start(k); let kind = k["kind"].as_str().unwrap();
            if kind == "draw" { p.insert("rings".into(), json!([[[0, 0], [30, 0], [30, 20], [15, 8], [0, 20]]])); }
            if kind == "photo" { p.insert("nx".into(), json!(20)); p.insert("ny".into(), json!(10)); p.insert("data".into(), json!(io::to_base64(&(0..200).map(|i| (i * 7 % 255) as u8).collect::<Vec<_>>()))); }
            for (name, extra) in [("plain", vec![]), ("round", vec![("round", 1.5)]), ("wall", vec![("wall", 2.0)]), ("top", vec![("top", 8.0), ("wall", 1.0)]), ("arc", vec![("arc", 180.0)])] {
                if extra.iter().any(|(k, _)| !p.contains_key(*k)) { continue; }
                let mut q = p.clone(); for (k, v) in extra { q.insert(k.into(), json!(v)); }
                match part::shape(kind, &q, &|_| None) { Ok(m) => { let (o, v) = (m.open_edges(), m.volume()); if o > 0 || v <= 0.0 { bad.push(format!("{kind} {name}: {o} open, volume {v:.1}")); } } Err(e) => bad.push(format!("{kind} {name}: {e}")) }
            }
        }
        for (kind, extra) in [("box", json!({"w": 20, "d": 12, "h": 30, "round": 2})), ("text", json!({"text": "Bo", "h": 8})), ("ball", json!({"d": 25}))] {
            let m = part::shape(kind, extra.as_object().unwrap(), &|_| None).unwrap();
            for c in part::mods().as_array().unwrap() { let mut p = start(c); p.insert("kind".into(), c["kind"].clone());
                match part::change(m.clone(), &p) { Ok(r) => { let (o, v) = (r.open_edges(), r.volume()); if o > 0 || v <= 0.0 { bad.push(format!("{kind} {}: {o} open, volume {v:.1}", c["kind"])); } } Err(e) => bad.push(format!("{kind} {}: {e}", c["kind"])) } }
        }
        assert!(bad.is_empty(), "{}", bad.join("\n"));
    }
}

#[cfg(test)]
mod slicing {
    use super::*;
    use slice::*;
    fn used(l: &[Layer]) -> f64 { l.iter().map(|l| l.paths.iter().map(|p| { let n = if p.closed { flat::length(&p.p) } else { p.p.windows(2).map(|w| flat::dist(w[0], w[1])).sum() }; n * l.h * (p.width - l.h * (1.0 - std::f64::consts::FRAC_PI_4)) }).sum::<f64>()).sum() }
    #[test]
    fn a_full_block_uses_its_own_volume() {
        let shapes = [("block", mesh::pull(&vec![vec![flat::rect(30.0, 20.0, 3.0)]], &mesh::side(10.0, 0.0, 0.0, false))), ("text", mesh::pull(&text::text("Maker", "round", 14.0), &mesh::side(4.0, 0.0, 0.0, false))), ("ball", part::shape("ball", serde_json::json!({"d": 30, "flat": 5}).as_object().unwrap(), &|_| None).unwrap())];
        for (n, m) in shapes {
            let t = std::time::Instant::now(); let (l, f) = slice(&m, &Settings { fill: 100.0, foot: 0.0, ..Default::default() }); let k = used(&l) / m.volume(); println!("{n}: {} layers, {:.3} of the volume, {:?}, {f:?}", l.len(), k, t.elapsed());
            assert!((0.93..1.07).contains(&k), "{n} {k}");
            let (l, _) = slice(&m, &Settings { fill: 15.0, ..Default::default() }); let g: f64 = used(&l) / m.volume(); println!("   light: {g:.3}"); assert!(g < 0.95);
        }
    }
    #[test]
    fn sparse_fill_is_as_dense_as_asked() {
        for p in ["gyroid", "grid", "lines"] { for d in [10.0, 30.0] {
            let m = mesh::pull(&vec![vec![flat::rect(60.0, 60.0, 0.0)]], &mesh::side(20.0, 0.0, 0.0, false)); let (l, _) = slice(&m, &Settings { fill: d, pattern: p.into(), top: 0, bottom: 0, walls: 1, ..Default::default() });
            let v = l.iter().map(|l| l.paths.iter().filter(|p| p.kind == Kind::Fill).map(|p| p.p.windows(2).map(|w| flat::dist(w[0], w[1])).sum::<f64>() * l.h * (p.width - l.h * 0.2146)).sum::<f64>()).sum::<f64>() / (59.3 * 59.3 * 20.0) * 100.0; println!("{p} {d}: {v:.1}"); assert!((v / d - 1.0).abs() < 0.25, "{p} {d} {v}");
        } }
    }
    #[test]
    fn a_table_gets_supports_and_a_cube_does_not() {
        let leg = mesh::pull(&vec![vec![flat::rect(5.0, 5.0, 0.0)]], &mesh::side(15.0, 0.0, 0.0, false)); let top = mesh::pull(&vec![vec![flat::rect(40.0, 40.0, 0.0)]], &mesh::side(3.0, 0.0, 0.0, false)).moved([0.0, 0.0, 15.0]); let t = csg::join(&leg, &top).unwrap();
        let (l, f) = slice(&t, &Settings { support: true, ..Default::default() }); assert!(f.overhang > 1000.0); let n = l.iter().filter(|l| l.paths.iter().any(|p| p.kind == Kind::Support)).count(); println!("supported layers {n} of {}", l.len()); assert!((70..=75).contains(&n)); assert!(l.iter().any(|l| l.paths.iter().any(|p| p.kind == Kind::Bridge)));
        let (l, f) = slice(&leg, &Settings { support: true, ..Default::default() }); assert!(f.overhang < 1.0 && !l.iter().any(|l| l.paths.iter().any(|p| p.kind == Kind::Support)));
    }
}

#[cfg(test)]
mod ideas {
    use super::*;
    use serde_json::{json, Value};
    /// Follows the commands like a printer would, and complains about anything a printer should never do.
    pub fn follow(g: &str, bed: [f64; 3], hot: f64) -> (f64, f64) {
        let (mut x, mut y, mut z, mut e, mut rel, mut t, mut lines) = (0.0, 0.0, 10.0, 0.0, false, 0.0, 0); let mut home = false; let mut low = f64::MAX; let mut top = 0.0f64;
        for l in g.lines() {
            let c = l.split(';').next().unwrap().trim(); let mut w = c.split_whitespace(); let Some(k) = w.next() else { continue }; let a: std::collections::HashMap<char, f64> = w.filter_map(|p| Some((p.chars().next()?, p[1..].parse().ok()?))).collect(); assert!(!c.contains("NaN") && !c.contains("inf"), "{l}");
            match k { "M83" => rel = true, "G28" => home = true, "M109" | "M104" => { t = a[&'S']; assert!(t <= hot); } "M190" | "M140" => assert!(a[&'S'] <= 120.0), "G1" => { assert!(home && rel, "moves before it is ready"); let (nx, ny, nz) = (*a.get(&'X').unwrap_or(&x), *a.get(&'Y').unwrap_or(&y), *a.get(&'Z').unwrap_or(&z)); assert!((0.0..=bed[0]).contains(&nx) && (0.0..=bed[1]).contains(&ny) && (0.05..=bed[2]).contains(&nz), "leaves the plate: {l}"); if let Some(q) = a.get(&'E') { assert!(t >= 170.0, "pushes cold filament"); e += q; assert!(*q < 60.0, "{l}"); if *q > 0.0 && (nx != x || ny != y) { low = low.min(nz); top = top.max(nz); lines += 1; } } (x, y, z) = (nx, ny, nz); } "G0" | "G2" | "G3" => panic!("{l}"), _ => {} }
        }
        assert!(t == 0.0, "stays hot at the end"); assert!(lines > 10 && low >= 0.1); (e, top)
    }
    #[test]
    fn every_idea_builds_fits_and_prints() {
        let cat = api::Engine::default().call("catalog", json!({})).unwrap(); let only = std::env::var("IDEA").unwrap_or_default();
        let work: Vec<_> = cat["ideas"].as_array().unwrap().iter().filter(|i| only.is_empty() || i["id"] == only.as_str()).cloned().map(|i| std::thread::spawn(move || one_idea(&i))).collect();
        let bad: Vec<String> = work.into_iter().flat_map(|w| w.join().unwrap()).collect(); assert!(bad.is_empty(), "\n{}", bad.join("\n"));
    }
    fn one_idea(i: &Value) -> Vec<String> {
        let mut bad = vec![]; let mut e = api::Engine::default();
        for i in [i] {
            let id = i["id"].as_str().unwrap(); let mut p: serde_json::Map<String, Value> = i["p"].as_array().unwrap().iter().map(|c| (c["key"].as_str().unwrap().to_string(), c["default"].clone())).collect();
            if id == "photo" { p.insert("photo".into(), json!({"nx": 90, "ny": 60, "data": io::to_base64(&(0..5400).map(|i| ((i % 90) * 2 + (i / 90)) as u8).collect::<Vec<_>>())})); }
            let t = std::time::Instant::now(); let parts = match e.call("idea", json!({"id": id, "p": p})) { Ok(v) => v["parts"].clone(), Err(x) => { bad.push(format!("{id}: {x}")); continue } };
            let mut pr = json!({"name": id, "parts": parts}); let a = e.call("arrange", json!({"project": pr, "bed": [256, 256, 256]})).unwrap();
            for q in pr["parts"].as_array_mut().unwrap() { for m in a["moves"].as_array().unwrap() { if m[0] == q["group"] { for k in 0..2 { q["pos"][k] = json!(q["pos"][k].as_f64().unwrap() + m[k + 1].as_f64().unwrap()); } } } }
            let b = e.call("build", json!({"project": pr, "bed": [256, 256, 256]})).unwrap(); let t1 = t.elapsed(); let notes = b["notes"].as_array().unwrap().clone(); if !notes.is_empty() { bad.push(format!("{id}: {notes:?}")); }
            let t = std::time::Instant::now(); let s = e.call("slice", json!({"project": pr, "settings": {"support": false}, "machine": {"printer": "a1"}})).unwrap(); if s["ready"] != json!(true) { bad.push(format!("{id}: {}", s["why"])); continue; }
            println!("{id}: built in {t1:?}, sliced in {:?}, {:.0} min, {:.1} g, overhang {:.0}, lost {:.1}, layers {}", t.elapsed(), s["cost"]["seconds"].as_f64().unwrap() / 60.0, s["cost"]["grams"].as_f64().unwrap(), s["found"]["overhang"].as_f64().unwrap(), s["found"]["lost"].as_f64().unwrap(), s["cost"]["layers"]);
            e.call("file", json!({"kind": "gcode"})).unwrap(); follow(&String::from_utf8(e.bytes.clone()).unwrap(), [256.0; 3], 300.0);
            e.call("file", json!({"kind": "3mf", "project": pr})).unwrap(); let back = io::read("x.3mf", &e.bytes).unwrap(); let v: f64 = back.iter().map(|b| b.2.volume()).sum(); let w: f64 = b["bodies"].as_array().unwrap().iter().map(|b| b["volume"].as_f64().unwrap()).sum(); if (v / w - 1.0).abs() > 0.01 { bad.push(format!("{id}: 3mf {v} {w}")); }
        }
        bad
    }
}
