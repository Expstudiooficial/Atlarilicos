//! Ready-made things: a few questions, and a finished project comes out.
use crate::flat;
use crate::part::{num, word, yes, Part};
use crate::text;
use serde_json::{json, Map, Value};

type P = Map<String, Value>;
fn mm(k: &str, t: &str, a: f64, b: f64, s: f64, d: f64) -> Value { json!({"key": k, "label": t, "type": "mm", "min": a, "max": b, "step": s, "default": d}) }
fn count(k: &str, t: &str, a: i32, b: i32, d: i32) -> Value { json!({"key": k, "label": t, "type": "count", "min": a, "max": b, "step": 1, "default": d}) }
fn txt(k: &str, t: &str, d: &str) -> Value { json!({"key": k, "label": t, "type": "text", "default": d}) }
fn pick(k: &str, t: &str, o: &[(&str, &str)], d: &str) -> Value { json!({"key": k, "label": t, "type": "choice", "options": o, "default": d}) }
fn switch(k: &str, t: &str, d: bool) -> Value { json!({"key": k, "label": t, "type": "switch", "default": d}) }
fn color(k: &str, t: &str, d: &str) -> Value { json!({"key": k, "label": t, "type": "color", "default": d}) }
fn fonts(d: &str) -> Value { pick("font", "Letters", &text::FONTS, d) }

pub fn catalog() -> Value {
    json!([
        {"id": "tag", "name": "Name tag", "about": "For keys, bags and gifts", "p": [txt("text", "Name", "Anna"), fonts("round"), pick("style", "Shape", &[("around", "Follows the letters"), ("pill", "Pill"), ("card", "Card")], "around"), mm("size", "Letter height", 6.0, 40.0, 0.5, 14.0), switch("ring", "Hole for a ring", true), color("back", "Colour", "#1d8a99"), color("front", "Letters", "#ffffff")]},
        {"id": "box", "name": "Box with lid", "about": "Any size, with compartments", "p": [mm("w", "Width", 20.0, 240.0, 1.0, 80.0), mm("d", "Depth", 20.0, 240.0, 1.0, 60.0), mm("h", "Height", 10.0, 200.0, 1.0, 35.0), count("nx", "Compartments across", 1, 8, 2), count("ny", "Compartments deep", 1, 8, 1), switch("lid", "Lid", true), txt("text", "Text on the lid", ""), mm("corner", "Round corners", 0.0, 30.0, 0.5, 6.0), color("back", "Colour", "#e9ecef"), color("front", "Lid", "#1d8a99")]},
        {"id": "stand", "name": "Phone stand", "about": "Holds it upright or sideways", "p": [mm("w", "Width", 40.0, 160.0, 1.0, 70.0), mm("thick", "Room for the phone", 8.0, 25.0, 0.5, 13.0), mm("angle", "Lean back (degrees)", 10.0, 40.0, 1.0, 20.0), switch("cable", "Gap for the cable", true), color("back", "Colour", "#f08a5d")]},
        {"id": "hook", "name": "Wall hook", "about": "With holes for two screws", "p": [mm("w", "Width", 12.0, 80.0, 1.0, 24.0), mm("reach", "Reach", 15.0, 90.0, 1.0, 35.0), mm("thick", "Strength", 4.0, 14.0, 0.5, 7.0), mm("screw", "Screw", 2.5, 7.0, 0.5, 4.0), color("back", "Colour", "#2f3e46")]},
        {"id": "vase", "name": "Vase", "about": "Waves, twists or edges", "p": [mm("h", "Height", 40.0, 240.0, 1.0, 130.0), mm("d", "Width", 30.0, 200.0, 1.0, 75.0), mm("top", "Width at the top", 30.0, 200.0, 1.0, 95.0), pick("style", "Skin", &[("waves", "Waves"), ("edges", "Edges"), ("plain", "Smooth")], "waves"), count("n", "Waves or edges", 3, 30, 9), mm("twist", "Twist", -360.0, 360.0, 5.0, 60.0), color("back", "Colour", "#7b6cf6")]},
        {"id": "pot", "name": "Plant pot", "about": "With a saucer that catches water", "p": [mm("d", "Width", 40.0, 220.0, 1.0, 100.0), mm("h", "Height", 30.0, 220.0, 1.0, 90.0), count("n", "Sides (3 to 12, more is round)", 3, 40, 40), switch("saucer", "Saucer", true), color("back", "Colour", "#c8553d")]},
        {"id": "sign", "name": "Name for the desk", "about": "Letters that stand by themselves", "p": [txt("text", "Text", "Maker"), fonts("round"), mm("size", "Letter height", 15.0, 120.0, 1.0, 35.0), mm("depth", "Depth", 4.0, 50.0, 1.0, 14.0), color("front", "Colour", "#f2b134"), color("back", "Foot", "#2f3e46")]},
        {"id": "wifi", "name": "Wi-Fi card", "about": "Guests scan it and are online", "p": [txt("net", "Name of the Wi-Fi", "Home"), txt("pass", "Password", ""), txt("title", "Title", "Free Wi-Fi"), mm("size", "Size of the code", 25.0, 120.0, 1.0, 50.0), color("back", "Card", "#ffffff"), color("front", "Code", "#111111")]},
        {"id": "photo", "name": "Photo lamp", "about": "A photo that appears when light shines through", "p": [{"key": "photo", "label": "Photo", "type": "photo"}, mm("w", "Width", 40.0, 240.0, 1.0, 110.0), mm("thick", "Thickest part", 1.6, 5.0, 0.1, 3.0), switch("frame", "Frame", true), switch("stand", "Print it standing (sharper)", true), color("back", "Colour", "#ffffff")]},
        {"id": "clip", "name": "Cable holder", "about": "Keeps cables at the edge of the desk", "p": [count("n", "Cables", 1, 12, 4), mm("cable", "Cable", 2.0, 12.0, 0.5, 5.0), switch("screws", "Holes for screws", false), color("back", "Colour", "#495057")]},
        {"id": "cutter", "name": "Cookie cutter", "about": "Hearts, stars or your own drawing", "p": [pick("style", "Shape", &[("heart", "Heart"), ("star", "Star"), ("circle", "Circle"), ("flower", "Flower"), ("own", "My drawing")], "heart"), {"key": "rings", "label": "Drawing", "type": "drawing", "when": {"style": "own"}}, mm("size", "Size", 30.0, 180.0, 1.0, 70.0), mm("h", "Height", 8.0, 30.0, 0.5, 14.0), color("back", "Colour", "#e85d75")]},
        {"id": "ornament", "name": "Tree ornament", "about": "A snowflake or star with a name", "p": [txt("text", "Name", "2026"), pick("style", "Shape", &[("snow", "Snowflake"), ("star", "Star"), ("ball", "Ball")], "snow"), mm("size", "Size", 40.0, 160.0, 1.0, 80.0), color("back", "Colour", "#4aa3df"), color("front", "Name", "#ffffff")]},
        {"id": "pens", "name": "Pen holder", "about": "Round or with corners, with a pattern", "p": [mm("d", "Width", 40.0, 160.0, 1.0, 80.0), mm("h", "Height", 40.0, 200.0, 1.0, 100.0), count("n", "Sides (more is round)", 3, 40, 6), mm("twist", "Twist", -180.0, 180.0, 5.0, 45.0), txt("text", "Text", ""), color("back", "Colour", "#1d8a99"), color("front", "Letters", "#ffffff")]},
        {"id": "bolt", "name": "Bolt and nut", "about": "Large threads that really turn", "p": [mm("d", "Thread", 8.0, 50.0, 0.5, 16.0), mm("h", "Length", 10.0, 150.0, 1.0, 35.0), mm("play", "Play", 0.1, 0.8, 0.05, 0.35), color("back", "Bolt", "#adb5bd"), color("front", "Nut", "#f2b134")]},
        {"id": "gears", "name": "Two gears", "about": "They fit together", "p": [count("a", "Teeth, large", 10, 80, 32), count("b", "Teeth, small", 8, 80, 14), mm("m", "Tooth size", 1.0, 5.0, 0.1, 2.0), mm("h", "Thickness", 3.0, 30.0, 0.5, 7.0), mm("bore", "Hole", 0.0, 20.0, 0.1, 5.2), color("back", "Large", "#1d8a99"), color("front", "Small", "#f08a5d")]},
        {"id": "stamp", "name": "Stamp", "about": "Mirrored by itself. Best in TPU", "p": [txt("text", "Text", "Thank you"), fonts("round"), mm("size", "Letter height", 5.0, 30.0, 0.5, 10.0), color("back", "Colour", "#e85d75")]},
        {"id": "spacer", "name": "Washer or spacer", "about": "The small part that is always missing", "p": [mm("hole", "Hole", 1.0, 80.0, 0.1, 5.3), mm("d", "Outside", 3.0, 120.0, 0.1, 12.0), mm("h", "Height", 0.4, 100.0, 0.2, 6.0), count("n", "How many", 1, 30, 4), color("back", "Colour", "#adb5bd")]},
        {"id": "coaster", "name": "Coaster", "about": "With a rim, a pattern and your text", "p": [txt("text", "Text", "Cheers"), fonts("script"), mm("d", "Width", 70.0, 140.0, 1.0, 95.0), color("back", "Colour", "#2f3e46"), color("front", "Text", "#f2b134")]}
    ])
}

struct Set { parts: Vec<Part>, group: u32 }
impl Set {
    fn add(&mut self, name: &str, kind: &str, p: Value, color: &str, pos: [f64; 3]) -> &mut Part {
        self.parts.push(Part { id: self.parts.len() as u32 + 1, name: name.into(), kind: kind.into(), p: p.as_object().cloned().unwrap_or_default(), hole: false, hidden: false, color: color.into(), pos, rot: [0.0; 3], scale: [1.0; 3], mods: vec![], group: self.group }); self.parts.last_mut().unwrap()
    }
    fn cut(&mut self, name: &str, kind: &str, p: Value, pos: [f64; 3]) -> &mut Part { let q = self.add(name, kind, p, "#ff6b6b", pos); q.hole = true; q }
}
fn m(v: Value) -> P { v.as_object().cloned().unwrap_or_default() }
fn own(s: &flat::Shapes) -> Value { json!(s.iter().flatten().map(|r| r.iter().map(|p| [(p[0] * 1000.0).round() / 1000.0, (p[1] * 1000.0).round() / 1000.0]).collect::<Vec<_>>()).collect::<Vec<_>>()) }

pub fn make(id: &str, p: &P) -> Result<Vec<Part>, String> {
    let g = |k: &str, d: f64| num(p, k, d); let back = word(p, "back", "#1d8a99"); let front = word(p, "front", "#ffffff"); let words = |d: &'static str| -> String { p.get("text").and_then(|v| v.as_str()).map(|s| s.trim().to_string()).unwrap_or(d.into()) }; let font = word(p, "font", "round");
    let mut s = Set { parts: vec![], group: 1 };
    match id {
        "tag" => {
            let (t, z) = (words("Anna"), g("size", 14.0)); if t.is_empty() { return Err("Type a name first.".into()); } let letters = text::text(&t, font, z); let Some(b) = flat::bounds(letters.iter().flatten().flatten()) else { return Err("These letters are not in this font. Choose another one.".into()) }; let pad = z * 0.28; let (w, h) = (b[2] - b[0] + pad * 2.0, b[3] - b[1] + pad * 2.0); let c = (b[1] + b[3]) / 2.0; let r = 2.6; let hx = b[0] - pad - r * 0.4;
            let mut base = match word(p, "style", "around") { "around" => { let g = flat::grow(&flat::grow_round(&letters, pad + 1.2), -1.2); g.into_iter().map(|s| vec![s[0].clone()]).collect() } "pill" => vec![vec![flat::moved(&flat::rect(w + h * 0.5, h, h / 2.0), 0.0, c)]], _ => vec![vec![flat::moved(&flat::rect(w, h, 3.0), 0.0, c)]] };
            let hx = if word(p, "style", "around") == "pill" { hx - h * 0.25 + r } else { hx };
            if base.len() > 1 { base = flat::join(&base, &vec![vec![flat::moved(&flat::rect(w - pad * 2.0, z * 0.3, z * 0.15), 0.0, -z * 0.05)]]); }
            if yes(p, "ring") { base = flat::join(&base, &vec![vec![flat::moved(&flat::circle(r + 2.4, 40), hx, 0.0)]]); base = flat::cut(&base, &vec![vec![flat::moved(&flat::circle(r, 32), hx, 0.0)]]); }
            s.add("Plate", "draw", json!({"rings": own(&base), "h": 2.4, "round": 0.4}), back, [0.0; 3]); s.add("Letters", "text", json!({"text": t, "font": font, "size": z, "h": 1.4, "round": 0.0}), front, [0.0, 0.0, 2.2]);
        }
        "box" => {
            let (w, d, h) = (g("w", 80.0), g("d", 60.0), g("h", 35.0)); let wall = 1.8; let corner = g("corner", 6.0).min(w.min(d) / 2.0 - 0.5); let lid = yes(p, "lid");
            s.add("Box", "box", json!({"w": w, "d": d, "h": h, "corner": corner, "wall": wall}), back, [0.0; 3]); let (nx, ny) = (g("nx", 1.0) as i32, g("ny", 1.0) as i32); let low = h - if lid { 4.2 } else { 1.0 };
            for i in 1..nx { s.add("Divider", "box", json!({"w": 1.6, "d": d - wall, "h": low}), back, [-w / 2.0 + w * i as f64 / nx as f64, 0.0, 0.0]); } for i in 1..ny { s.add("Divider", "box", json!({"w": w - wall, "d": 1.6, "h": low}), back, [0.0, -d / 2.0 + d * i as f64 / ny as f64, 0.0]); }
            if lid { s.group = 2; let x = w + 6.0; s.add("Lid", "box", json!({"w": w, "d": d, "h": 2.4, "corner": corner}), front, [x, 0.0, 0.0]); let gap = 0.25; let (iw, id) = (w - 2.0 * (wall + gap), d - 2.0 * (wall + gap)); s.add("Rim", "box", json!({"w": iw, "d": id, "h": 5.6, "corner": (corner - wall - gap).max(0.0)}), front, [x, 0.0, 0.0]); s.cut("Inside of the rim", "box", json!({"w": iw - 3.2, "d": id - 3.2, "h": 5.0, "corner": (corner - wall - gap - 1.6).max(0.0)}), [x, 0.0, 2.4]);
                let t = words(""); if !t.is_empty() { let b = text::text(&t, "round", 10.0); let b = flat::bounds(b.iter().flatten().flatten()).unwrap_or([0.0, 0.0, 1.0, 1.0]); let z = (10.0 * (w - 12.0) / (b[2] - b[0]).max(1.0)).min(d * 0.45).max(3.0); let q = s.cut("Text", "text", json!({"text": t, "size": z, "h": 0.8}), [x, 0.0, 0.6]); q.rot = [0.0, 180.0, 0.0]; } }
        }
        "stand" => {
            // One side view, pulled to the width.
            let (w, t, a) = (g("w", 70.0), g("thick", 13.0), g("angle", 20.0).to_radians()); let k = 5.0; let (len, lip) = (88.0, 14.0); let (sn, cs) = a.sin_cos(); let along = |u: f64, v: f64| [t + k + u * sn + v * cs, 12.0 + u * cs - v * sn]; let foot = (t + k + len * sn * 1.05).max(70.0);
            let line = [vec![[0.0, 0.0], [foot + 8.0, 0.0], [foot + 8.0, k], [t + 2.0 * k + 12.0 * sn, k], [t + 2.0 * k + 3.0, k + 2.0]], vec![along(6.0, k), along(len, k), along(len, 0.0), along(0.0, 0.0)], vec![[t + k - 1.0, 11.0], [k, 11.0], [k, 11.0 + lip - 5.0], [0.0, 11.0 + lip - 5.0]]].concat();
            let c = foot / 2.0; let r = flat::clean_even(&[line.iter().map(|q| [q[0] - c, q[1]]).collect()]); let q = s.add("Stand", "draw", json!({"rings": own(&r), "h": w, "round": 0.8}), back, [0.0; 3]); q.name = "Stand".into();
            if yes(p, "cable") { let q = s.cut("Cable gap", "box", json!({"w": t + 30.0, "d": 60.0, "h": 16.0}), [k + t / 2.0 - c - 3.0, 14.0, w / 2.0 - 8.0]); q.name = "Cable gap".into(); }
        }
        "hook" => {
            let (w, r, t, sc) = (g("w", 24.0), g("reach", 35.0), g("thick", 7.0), g("screw", 4.0)); let plate = r + 38.0; let rr = r / 2.0;
            let mut line: Vec<[f64; 2]> = vec![[0.0, 0.0], [0.0, plate], [5.0, plate], [5.0, rr + t]]; let n = 24; let c = [5.0 + rr, rr + t]; for i in 0..=n { let a = std::f64::consts::PI * (1.0 + i as f64 / n as f64); line.push([c[0] + rr * a.cos() - 0.0, c[1] + rr * a.sin()]); } line.push([5.0 + r, rr + t + 9.0]); line.push([5.0 + r + t, rr + t + 9.0]); for i in 0..=n { let a = std::f64::consts::TAU - std::f64::consts::FRAC_PI_2 * i as f64 / n as f64; line.push([c[0] + (rr + t) * a.cos(), c[1] + (rr + t) * a.sin()]); }
            let (cx, cy) = ((r + t) / 2.0, plate / 2.0); let rings = flat::clean_even(&[line.iter().map(|q| [q[0] - cx, q[1] - cy]).collect()]); s.add("Hook", "draw", json!({"rings": own(&rings), "h": w, "round": 1.0}), back, [0.0; 3]);
            for y in [plate - 8.0, plate - 24.0] { let q = s.cut("Screw hole", "cylinder", json!({"d": sc + 0.4, "h": 40.0, "top": sc + 0.4}), [-cx - 10.0, y - cy, w / 2.0]); q.rot = [0.0, 90.0, 0.0]; let q = s.cut("Screw head", "cylinder", json!({"d": sc + 0.4, "h": 3.0, "top": sc * 2.1}), [-cx + 2.1, y - cy, w / 2.0]); q.rot = [0.0, 90.0, 0.0]; }
        }
        "vase" => {
            let (h, d, t) = (g("h", 130.0), g("d", 75.0), g("top", 95.0)); let n = g("n", 9.0); let style = word(p, "style", "waves"); let wall = 1.6;
            let q = if style == "edges" { let q = s.add("Vase", "prism", json!({"n": n, "d": d, "h": h, "wall": wall}), back, [0.0; 3]); q.mods.push(m(json!({"kind": "taper", "k": t / d * 100.0}))); q } else { s.add("Vase", "cylinder", json!({"d": d, "top": t, "h": h, "wall": wall}), back, [0.0; 3]) };
            if style == "waves" { q.mods.push(m(json!({"kind": "waves", "n": n, "a": (d * 0.045).min(5.0), "up": 0}))); } if g("twist", 60.0).abs() > 1.0 && style != "plain" { q.mods.push(m(json!({"kind": "twist", "a": g("twist", 60.0)}))); }
        }
        "pot" => {
            let (d, h) = (g("d", 100.0), g("h", 90.0)); let n = g("n", 40.0); let n = if n > 12.0 { 96.0 } else { n }; let wall = 2.4; let low = d * 0.72;
            let q = s.add("Pot", "prism", json!({"n": n, "d": low, "h": h, "wall": wall}), back, [0.0; 3]); q.mods.push(m(json!({"kind": "taper", "k": d / low * 100.0}))); for i in 0..5 { let a = i as f64 / 5.0 * std::f64::consts::TAU; s.cut("Drain hole", "cylinder", json!({"d": 6, "top": 6, "h": 12}), [a.cos() * low * 0.25, a.sin() * low * 0.25, -4.0]); }
            if yes(p, "saucer") { s.group = 2; let q = s.add("Saucer", "prism", json!({"n": n, "d": d * 0.92, "h": 14, "wall": 2.0}), back, [d + 8.0, 0.0, 0.0]); q.mods.push(m(json!({"kind": "taper", "k": 112}))); for i in 0..3 { let q = s.add("Rib", "box", json!({"w": low * 0.5, "d": 2.4, "h": 3.4}), back, [d + 8.0, 0.0, 0.8]); q.rot = [0.0, 0.0, 60.0 * i as f64]; } }
        }
        "sign" => {
            let (t, z, dp) = (words("Maker"), g("size", 35.0), g("depth", 14.0)); let l = text::text(&t, font, z); let Some(b) = flat::bounds(l.iter().flatten().flatten()) else { return Err("Type a text first.".into()) }; let foot = (z * 0.1).max(3.0);
            // Printed lying on its back, so it needs no supports.
            s.add("Letters", "text", json!({"text": t, "font": font, "size": z, "h": dp}), front, [0.0; 3]); s.add("Foot", "box", json!({"w": b[2] - b[0] + z * 0.3, "d": foot, "h": dp + z * 0.25, "round": 0.0}), back, [(b[0] + b[2]) / 2.0, b[1] - foot / 2.0 + z * 0.06, 0.0]);
        }
        "wifi" => {
            let (n, pw, z) = (word(p, "net", "Home"), word(p, "pass", ""), g("size", 50.0)); let e = |s: &str| s.chars().flat_map(|c| if "\\;,:\"".contains(c) { vec!['\\', c] } else { vec![c] }).collect::<String>(); let code = if pw.is_empty() { format!("WIFI:T:nopass;S:{};;", e(n)) } else { format!("WIFI:T:WPA;S:{};P:{};;", e(n), e(pw)) }; let title = word(p, "title", "");
            let up = if title.is_empty() { 0.0 } else { z * 0.24 }; let (w, h) = (z + 10.0, z + 10.0 + up); s.add("Card", "box", json!({"w": w, "d": h, "h": 2.0, "corner": 4}), back, [0.0; 3]); s.add("Code", "qr", json!({"text": code, "size": z, "h": 1.0}), front, [0.0, -up / 2.0, 1.8]);
            if up > 0.0 { let b = text::text(title, "round", 10.0); let b = flat::bounds(b.iter().flatten().flatten()).unwrap_or([0.0, 0.0, 1.0, 1.0]); let q = (10.0 * z / (b[2] - b[0]).max(1.0)).min(z * 0.13); s.add("Title", "text", json!({"text": title, "size": q, "h": 1.0}), front, [0.0, h / 2.0 - up / 2.0 - 2.5, 1.8]); }
        }
        "photo" => {
            let Some(f) = p.get("photo").and_then(|f| f.as_object()) else { return Err("Choose a photo first.".into()) }; let w = g("w", 110.0); let (nx, ny) = (num(f, "nx", 0.0), num(f, "ny", 0.0)); if nx < 2.0 { return Err("Choose a photo first.".into()); } let h = w * ny / nx; let t = g("thick", 3.0);
            s.add("Photo", "photo", json!({"nx": nx, "ny": ny, "data": f.get("data"), "w": w, "thin": 0.6, "thick": t}), back, [0.0; 3]);
            if yes(p, "frame") { let e = 4.0; for (a, b, x, y) in [(w + e * 2.0, e + 0.4, 0.0, h / 2.0 + e / 2.0 - 0.2), (w + e * 2.0, e + 0.4, 0.0, -h / 2.0 - e / 2.0 + 0.2), (e + 0.4, h + 1.0, w / 2.0 + e / 2.0 - 0.2, 0.0), (e + 0.4, h + 1.0, -w / 2.0 - e / 2.0 + 0.2, 0.0)] { s.add("Frame", "box", json!({"w": a, "d": b, "h": t + 1.5}), back, [x, y, 0.0]); } }
            if yes(p, "stand") { let e = if yes(p, "frame") { 4.0 } else { 0.0 }; let foot = 12.0f64.min(w / 6.0); for q in &mut s.parts { let y = q.pos[1]; q.rot = [90.0, 0.0, 0.0]; q.pos = [q.pos[0], 0.0, y + h / 2.0 + e]; } for x in [-w * 0.38, w * 0.38] { s.add("Foot", "box", json!({"w": foot, "d": (h * 0.35).clamp(20.0, 60.0), "h": 2.4, "corner": 2}), back, [x, -t / 2.0, 0.0]); } }
        }
        "clip" => {
            let (n, c) = (g("n", 4.0), g("cable", 5.0)); let step = c + 4.0; let w = n * step + 4.0; let h = c + 6.0; s.add("Holder", "box", json!({"w": w, "d": 18, "h": h, "round": 1.6, "corner": 3}), back, [0.0; 3]);
            for i in 0..n as i32 { let x = (i as f64 - (n - 1.0) / 2.0) * step; let q = s.cut("Cable", "cylinder", json!({"d": c + 0.4, "top": c + 0.4, "h": 40}), [x, 20.0, 3.0 + c / 2.0]); q.rot = [90.0, 0.0, 0.0]; s.cut("Opening", "box", json!({"w": c * 0.72, "d": 40, "h": 20}), [x, 0.0, 3.0 + c / 2.0]); }
            if yes(p, "screws") { for x in [-1.0, 1.0] { s.add("Ear", "box", json!({"w": 16, "d": 18, "h": 3, "corner": 3}), back, [x * (w / 2.0 + 5.0), 0.0, 0.0]); s.cut("Screw hole", "cylinder", json!({"d": 4.2, "top": 4.2, "h": 20}), [x * (w / 2.0 + 7.0), 0.0, -5.0]); } }
        }
        "cutter" => {
            let z = g("size", 70.0); let shape: flat::Shapes = match word(p, "style", "heart") { "star" => vec![vec![crate::part::star(5, z, 0.5)]], "circle" => vec![vec![flat::circle(z / 2.0, 120)]], "flower" => { let mut a: flat::Shapes = vec![vec![flat::circle(z * 0.22, 48)]]; for i in 0..6 { let q = i as f64 / 6.0 * std::f64::consts::TAU; a = flat::join(&a, &vec![vec![flat::moved(&flat::circle(z * 0.165, 48), z * 0.335 * q.cos(), z * 0.335 * q.sin())]]); } a }
                "own" => { let r: Vec<flat::Ring> = serde_json::from_value(p.get("rings").cloned().unwrap_or(json!([]))).unwrap_or_default(); let c = flat::clean_even(&r); let Some(b) = flat::bounds(c.iter().flatten().flatten()) else { return Err("Draw a shape first.".into()) }; let k = z / (b[2] - b[0]).max(b[3] - b[1]).max(0.1); c.iter().map(|s| vec![s[0].iter().map(|p| [(p[0] - (b[0] + b[2]) / 2.0) * k, (p[1] - (b[1] + b[3]) / 2.0) * k]).collect()]).collect() } _ => vec![vec![crate::part::heart(z)]] };
            let solid = flat::grow_round(&flat::grow(&shape, -0.6), 0.6); let shape = if solid.is_empty() { shape } else { solid }; let ring = |o: f64| flat::cut(&flat::grow_round(&shape, o), &shape); let h = g("h", 14.0);
            s.add("Blade", "draw", json!({"rings": own(&ring(0.86)), "h": h}), back, [0.0; 3]); s.add("Wall", "draw", json!({"rings": own(&ring(1.7)), "h": h * 0.6}), back, [0.0; 3]); s.add("Grip", "draw", json!({"rings": own(&ring(5.0)), "h": 2.4}), back, [0.0; 3]);
        }
        "ornament" => {
            let z = g("size", 80.0); let t = words("2026"); let base: flat::Shapes = match word(p, "style", "snow") { "star" => flat::grow_round(&vec![vec![crate::part::star(6, z * 0.92, 0.55)]], 1.5), "ball" => vec![vec![flat::circle(z / 2.0, 140)]], _ => {
                let bar = |w: f64, l: f64, x: f64, y: f64, a: f64| -> flat::Ring { let (s, c) = a.to_radians().sin_cos(); flat::rect(l, w, w / 2.0).iter().map(|p| { let q = p[0] + l / 2.0; [x + q * c - p[1] * s, y + q * s + p[1] * c] }).collect() }; let mut a: flat::Shapes = vec![vec![flat::circle(z * 0.2, 60)]]; let w = z * 0.055;
                for i in 0..6 { let q = 60.0 * i as f64 + 30.0; let (sn, cs) = q.to_radians().sin_cos(); a = flat::join(&a, &vec![vec![bar(w, z * 0.48, 0.0, 0.0, q)]]); for (at, l) in [(0.27, 0.15), (0.36, 0.1)] { for e in [-1.0, 1.0] { a = flat::join(&a, &vec![vec![bar(w * 0.85, z * l, z * at * cs, z * at * sn, q + 52.0 * e)]]); } } } a } };
            let y = flat::bounds(base.iter().flatten().flatten()).map(|b| b[3]).unwrap_or(z / 2.0); let hole = vec![vec![flat::moved(&flat::circle(1.8, 32), 0.0, y + 1.4)]]; let base = flat::cut(&flat::join(&base, &vec![vec![flat::moved(&flat::circle(4.0, 40), 0.0, y + 1.4)]]), &hole); s.add("Shape", "draw", json!({"rings": own(&base), "h": 3.0, "round": 0.5}), back, [0.0; 3]);
            if !t.is_empty() { let b = text::text(&t, "round", 10.0); let b = flat::bounds(b.iter().flatten().flatten()).unwrap_or([0.0, 0.0, 1.0, 1.0]); let k = if word(p, "style", "snow") == "snow" { 0.34 } else { 0.62 }; let q = (10.0 * z * k / (b[2] - b[0]).max(1.0)).min(z * 0.2); s.add("Name", "text", json!({"text": t, "size": q, "h": 1.2}), front, [0.0, 0.0, 2.8]); }
        }
        "pens" => {
            let (d, h) = (g("d", 80.0), g("h", 100.0)); let n = g("n", 6.0); let n = if n > 12.0 { 96.0 } else { n }; let q = s.add("Holder", "prism", json!({"n": n, "d": d, "h": h, "wall": 2.0}), back, [0.0; 3]); if g("twist", 45.0).abs() > 1.0 { q.mods.push(m(json!({"kind": "twist", "a": g("twist", 45.0)}))); }
            let t = words(""); if !t.is_empty() { let b = text::text(&t, "round", 10.0); let b = flat::bounds(b.iter().flatten().flatten()).unwrap_or([0.0, 0.0, 1.0, 1.0]); let q = (10.0 * d * 0.95 / (b[2] - b[0]).max(1.0)).min(h * 0.3); let z = q * 1.7; s.add("Label", "box", json!({"w": d * 1.08, "d": 3.2, "h": z, "corner": 1}), back, [0.0, -d / 2.0, 0.0]); let e = s.add("Text", "text", json!({"text": t, "size": q, "h": 1.0}), front, [0.0, -d / 2.0 - 1.5, z / 2.0]); e.rot = [90.0, 0.0, 0.0]; }
        }
        "bolt" => {
            let (d, h) = (g("d", 16.0), g("h", 35.0)); let pitch = (d * 0.17).clamp(1.5, 5.0); let play = g("play", 0.35); let head = d * 0.6; let key = d * 1.75;
            s.add("Head", "prism", json!({"n": 6, "d": key, "h": head, "round": 0.8}), back, [0.0; 3]); s.add("Thread", "screw", json!({"d": d, "pitch": pitch, "h": h + 0.4}), back, [0.0, 0.0, head - 0.4]); s.group = 2; let x = key + 8.0; let nut = d * 0.8; s.add("Nut", "prism", json!({"n": 6, "d": key, "h": nut, "round": 0.8}), front, [x, 0.0, 0.0]); s.cut("Inner thread", "screw", json!({"d": d, "pitch": pitch, "h": nut + pitch * 8.0, "play": play}), [x, 0.0, -pitch * 4.0]);
            for (z, r) in [(-0.02, 180.0), (nut + 0.02, 0.0)] { let e = pitch * 0.75; let q = s.cut("Way in", "cone", json!({"d": d + 2.0 * play + 0.4, "h": (d / 2.0 + play + 0.2)}), [x, 0.0, if r == 0.0 { z - 0.0 } else { z }]); q.rot = [if r == 0.0 { 180.0 } else { 0.0 }, 0.0, 0.0]; let _ = e; }
        }
        "gears" => { let (a, b, k, h, bore) = (g("a", 32.0), g("b", 14.0), g("m", 2.0), g("h", 7.0), g("bore", 5.2)); let far = (a + b) * k / 2.0 + 2.0 * k + 4.0; s.add("Large gear", "gear", json!({"n": a, "m": k, "h": h, "bore": bore}), back, [0.0; 3]); s.group = 2; s.add("Small gear", "gear", json!({"n": b, "m": k, "h": h, "bore": bore}), front, [far, 0.0, 0.0]); }
        "stamp" => {
            let (t, z) = (words("Thank you"), g("size", 10.0)); let l = text::text(&t, font, z); let Some(b) = flat::bounds(l.iter().flatten().flatten()) else { return Err("Type a text first.".into()) }; let (w, h) = (b[2] - b[0] + z * 0.8, b[3] - b[1] + z * 0.8); let c = (b[1] + b[3]) / 2.0;
            s.add("Block", "box", json!({"w": w, "d": h, "h": 5, "corner": 2}), back, [0.0, c, 0.0]); let q = s.add("Letters", "text", json!({"text": t, "font": font, "size": z, "h": 2.2}), back, [0.0, 0.0, 4.8]); q.scale = [-1.0, 1.0, 1.0]; s.group = 2; s.add("Handle", "box", json!({"w": (w * 0.6).max(20.0), "d": 10, "h": 24, "round": 3}), back, [0.0, h + 14.0 + c, 0.0]);
        }
        "spacer" => { let (o, i, h) = (g("d", 12.0), g("hole", 5.3), g("h", 6.0)); if o <= i + 0.8 { return Err("The outside has to be larger than the hole.".into()); } let n = g("n", 4.0) as i32; let c = (n as f64).sqrt().ceil() as i32; for k in 0..n { s.group = k as u32 + 1; s.add("Spacer", "tube", json!({"d": o, "wall": (o - i) / 2.0, "h": h}), back, [(k % c) as f64 * (o + 4.0), -((k / c) as f64) * (o + 4.0), 0.0]); } }
        "coaster" => {
            let (d, t) = (g("d", 95.0), words("Cheers")); s.add("Plate", "cylinder", json!({"d": d, "top": d, "h": 3}), back, [0.0; 3]); s.add("Rim", "tube", json!({"d": d, "wall": 3, "h": 6}), back, [0.0; 3]);
            for i in 0..24 { let a = i as f64 / 24.0 * std::f64::consts::TAU; s.add("Pattern", "cylinder", json!({"d": d * 0.05, "top": d * 0.05, "h": 0.8}), front, [a.cos() * d * 0.41, a.sin() * d * 0.41, 2.8]); }
            if !t.is_empty() { let b = text::text(&t, font, 10.0); let b = flat::bounds(b.iter().flatten().flatten()).unwrap_or([0.0, 0.0, 1.0, 1.0]); let q = (10.0 * d * 0.66 / (b[2] - b[0]).max(1.0)).min(d * 0.25); s.add("Text", "text", json!({"text": t, "font": font, "size": q, "h": 0.8}), front, [0.0, 0.0, 2.8]); }
        }
        _ => return Err("This idea does not exist.".into()),
    }
    if s.parts.is_empty() { return Err("There is nothing to make yet.".into()); }
    Ok(s.parts)
}
