//! One part of a project: a shape, what was done to it, and where it stands.
use crate::flat::{self, Ring, Shapes, P2};
use crate::mesh::*;
use crate::text;
use serde::{Deserialize, Serialize};
use serde_json::{json, Map, Value};
use std::f64::consts::TAU;

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct Part {
    #[serde(default)] pub id: u32,
    #[serde(default)] pub name: String,
    pub kind: String,
    #[serde(default)] pub p: Map<String, Value>,
    /// Takes away instead of adding.
    #[serde(default)] pub hole: bool,
    #[serde(default)] pub hidden: bool,
    #[serde(default = "white")] pub color: String,
    #[serde(default)] pub pos: V3,
    #[serde(default)] pub rot: V3,
    #[serde(default = "one")] pub scale: V3,
    #[serde(default)] pub mods: Vec<Map<String, Value>>,
    /// Parts with the same number are one thing. 0 stands alone.
    #[serde(default)] pub group: u32,
}
fn white() -> String { "#f4f4f2".into() }
fn one() -> V3 { [1.0; 3] }

pub fn num(p: &Map<String, Value>, k: &str, d: f64) -> f64 { p.get(k).and_then(|v| v.as_f64()).filter(|v| v.is_finite()).unwrap_or(d) }
pub fn word<'a>(p: &'a Map<String, Value>, k: &str, d: &'a str) -> &'a str { p.get(k).and_then(|v| v.as_str()).unwrap_or(d) }
pub fn yes(p: &Map<String, Value>, k: &str) -> bool { p.get(k).and_then(|v| v.as_bool()).unwrap_or(false) }

/// Everything that can be added, with its sliders: key, text, lowest, highest, step, start.
pub fn catalog() -> Value {
    let s = |k: &str, t: &str, a: f64, b: f64, st: f64, d: f64| json!({"key": k, "label": t, "type": "mm", "min": a, "max": b, "step": st, "default": d});
    let n = |k: &str, t: &str, a: f64, b: f64, d: f64| json!({"key": k, "label": t, "type": "count", "min": a, "max": b, "step": 1, "default": d});
    let h = || s("h", "Height", 0.4, 250.0, 0.2, 20.0);
    let soft = || s("round", "Soft edges", 0.0, 20.0, 0.2, 0.0);
    let cup = || s("wall", "Hollow, wall", 0.0, 10.0, 0.2, 0.0);
    let font = json!({"key": "font", "label": "Letters", "type": "choice", "options": text::FONTS, "default": "round"});
    json!([
        {"kind": "box", "name": "Box", "p": [s("w", "Width", 0.4, 250.0, 0.5, 20.0), s("d", "Depth", 0.4, 250.0, 0.5, 20.0), h(), s("corner", "Round corners", 0.0, 50.0, 0.5, 0.0), soft(), cup()]},
        {"kind": "cylinder", "name": "Cylinder", "p": [s("d", "Across", 0.4, 250.0, 0.5, 20.0), h(), s("top", "Across at the top", 0.0, 250.0, 0.5, 20.0), soft(), cup()]},
        {"kind": "ball", "name": "Ball", "p": [s("d", "Across", 0.4, 250.0, 0.5, 20.0), s("flat", "Cut off below", 0.0, 100.0, 0.5, 0.0)]},
        {"kind": "text", "name": "Text", "p": [{"key": "text", "label": "Text", "type": "text", "default": "Hello"}, font, s("size", "Letter height", 2.0, 150.0, 0.5, 12.0), s("h", "Thickness", 0.4, 100.0, 0.2, 3.0), soft(), s("arc", "Bend into a circle", -300.0, 300.0, 5.0, 0.0)]},
        {"kind": "cone", "name": "Cone", "p": [s("d", "Across", 0.4, 250.0, 0.5, 20.0), h()]},
        {"kind": "tube", "name": "Tube", "p": [s("d", "Across", 1.0, 250.0, 0.5, 20.0), s("wall", "Wall", 0.4, 100.0, 0.2, 3.0), h()]},
        {"kind": "ring", "name": "Ring", "p": [s("d", "Across", 2.0, 250.0, 0.5, 30.0), s("t", "Thickness", 0.4, 100.0, 0.5, 5.0)]},
        {"kind": "prism", "name": "Prism", "p": [n("n", "Sides", 3.0, 24.0, 6.0), s("d", "Across", 0.4, 250.0, 0.5, 20.0), h(), soft(), cup()]},
        {"kind": "pyramid", "name": "Pyramid", "p": [n("n", "Sides", 3.0, 24.0, 4.0), s("d", "Across", 0.4, 250.0, 0.5, 25.0), h()]},
        {"kind": "wedge", "name": "Ramp", "p": [s("w", "Width", 0.4, 250.0, 0.5, 20.0), s("d", "Depth", 0.4, 250.0, 0.5, 20.0), h()]},
        {"kind": "star", "name": "Star", "p": [n("n", "Points", 3.0, 30.0, 5.0), s("d", "Across", 1.0, 250.0, 0.5, 30.0), s("inner", "How deep (%)", 10.0, 95.0, 1.0, 45.0), s("h", "Thickness", 0.4, 250.0, 0.2, 5.0), soft(), cup()]},
        {"kind": "heart", "name": "Heart", "p": [s("d", "Across", 1.0, 250.0, 0.5, 30.0), s("h", "Thickness", 0.4, 250.0, 0.2, 5.0), soft(), cup()]},
        {"kind": "gear", "name": "Gear", "p": [n("n", "Teeth", 6.0, 120.0, 20.0), s("m", "Tooth size", 0.5, 6.0, 0.1, 2.0), s("h", "Thickness", 0.4, 100.0, 0.2, 6.0), s("bore", "Hole", 0.0, 100.0, 0.1, 5.0)]},
        {"kind": "screw", "name": "Screw thread", "p": [s("d", "Across", 3.0, 150.0, 0.5, 12.0), s("pitch", "Step", 0.7, 12.0, 0.1, 2.5), s("h", "Length", 1.0, 250.0, 0.5, 25.0)]},
        {"kind": "qr", "name": "QR code", "p": [{"key": "text", "label": "Link or text", "type": "text", "default": "https://"}, s("size", "Size", 15.0, 200.0, 1.0, 40.0), s("h", "Thickness", 0.2, 20.0, 0.2, 0.8)]},
        {"kind": "draw", "name": "Drawing", "p": [s("h", "Thickness", 0.4, 250.0, 0.2, 5.0), soft(), cup(), {"key": "spin", "label": "Turn it around like a potter", "type": "switch", "default": false}]},
        {"kind": "photo", "name": "Photo", "p": [s("w", "Width", 20.0, 250.0, 1.0, 100.0), s("thin", "Thinnest", 0.4, 2.0, 0.1, 0.8), s("thick", "Thickest", 1.0, 8.0, 0.1, 3.0)]}
    ])
}
/// What can be done to any part.
pub fn mods() -> Value {
    let s = |k: &str, t: &str, a: f64, b: f64, st: f64, d: f64| json!({"key": k, "label": t, "type": "mm", "min": a, "max": b, "step": st, "default": d});
    json!([
        {"kind": "twist", "name": "Twist", "p": [s("a", "Degrees", -720.0, 720.0, 5.0, 90.0)]},
        {"kind": "taper", "name": "Narrow the top", "p": [s("k", "Size at the top (%)", 0.0, 300.0, 1.0, 60.0)]},
        {"kind": "bend", "name": "Bend", "p": [s("a", "Degrees", -350.0, 350.0, 5.0, 60.0)]},
        {"kind": "lean", "name": "Lean", "p": [s("x", "Sideways", -100.0, 100.0, 0.5, 10.0), s("y", "Back", -100.0, 100.0, 0.5, 0.0)]},
        {"kind": "line", "name": "Copies in a row", "p": [s("n", "How many", 2.0, 60.0, 1.0, 3.0), s("x", "Step sideways", -250.0, 250.0, 0.5, 25.0), s("y", "Step back", -250.0, 250.0, 0.5, 0.0), s("z", "Step up", -250.0, 250.0, 0.5, 0.0)]},
        {"kind": "circle", "name": "Copies in a circle", "p": [s("n", "How many", 2.0, 90.0, 1.0, 6.0), s("r", "From the middle", 0.0, 200.0, 0.5, 25.0)]},
        {"kind": "mirror", "name": "Mirror", "p": [s("gap", "Gap", 0.0, 200.0, 0.5, 5.0), {"key": "keep", "label": "Keep the first one", "type": "switch", "default": true}]},
        {"kind": "smooth", "name": "Smooth", "p": [s("n", "How much", 1.0, 20.0, 1.0, 4.0)]},
        {"kind": "waves", "name": "Waves", "p": [s("n", "Waves around", 1.0, 60.0, 1.0, 8.0), s("a", "How deep", 0.1, 20.0, 0.1, 1.5), s("up", "Waves upwards", 0.0, 30.0, 1.0, 0.0)]},
        {"kind": "rough", "name": "Rough skin", "p": [s("a", "How deep", 0.05, 5.0, 0.05, 0.5), s("s", "Size of the bumps", 0.5, 30.0, 0.5, 3.0)]},
        {"kind": "slice", "name": "Cut off", "p": [s("z", "At this height", 0.0, 250.0, 0.2, 10.0), {"key": "low", "label": "Keep the lower part", "type": "switch", "default": true}]}
    ])
}

pub fn star(n: usize, d: f64, inner: f64) -> Ring { (0..n * 2).map(|i| { let a = i as f64 / (n * 2) as f64 * TAU + TAU / 4.0; let r = if i % 2 == 0 { d / 2.0 } else { d / 2.0 * inner }; [r * a.cos(), r * a.sin()] }).collect() }
pub fn heart(d: f64) -> Ring {
    let n = 96; let k = d / 32.0;
    let r: Ring = (0..n).map(|i| { let t = i as f64 / n as f64 * TAU; [-16.0 * t.sin().powi(3) * k, (13.0 * t.cos() - 5.0 * (2.0 * t).cos() - 2.0 * (3.0 * t).cos() - (4.0 * t).cos() + 2.5) * k] }).collect();
    if flat::area(&r) < 0.0 { r.into_iter().rev().collect() } else { r }
}
pub fn gear(n: usize, m: f64) -> Ring {
    // Involute teeth, 20 degrees, with a little play so that two of them run together.
    let (rp, ra) = (n as f64 * m / 2.0, n as f64 * m / 2.0 + m); let (rb, rf) = (rp * 20f64.to_radians().cos(), (rp - 1.25 * m).max(m * 0.5));
    let inv = |r: f64| if r <= rb { 0.0 } else { let t = ((r / rb).powi(2) - 1.0).sqrt(); t - t.atan() };
    let half = TAU / 4.0 / n as f64 + inv(rp) - 0.04 * m / rp; let mut o = vec![];
    for i in 0..n {
        let c = i as f64 / n as f64 * TAU; let r0 = rb.max(rf);
        let at = |r: f64, a: f64| [r * (c + a).cos(), r * (c + a).sin()];
        if rf < r0 { o.push(at(rf, -half)); }
        for k in 0..=6 { let r = r0 + (ra - r0) * k as f64 / 6.0; o.push(at(r, -(half - inv(r)).max(0.004))); }
        for k in (0..=6).rev() { let r = r0 + (ra - r0) * k as f64 / 6.0; o.push(at(r, (half - inv(r)).max(0.004))); }
        if rf < r0 { o.push(at(rf, half)); }
    }
    o
}
/// A round body whose skin follows `r(turn from 0 to 1, height)`.
pub fn column(h: f64, around: usize, up: usize, r: impl Fn(f64, f64) -> f64) -> Mesh {
    let mut m = Mesh::default();
    for j in 0..=up { let z = h * j as f64 / up as f64; for i in 0..around { let t = i as f64 / around as f64; let q = r(t, z); m.v.push([q * (t * TAU).cos(), q * (t * TAU).sin(), z]); } }
    let n = around as u32;
    for j in 0..up as u32 { for i in 0..n { let (a, b) = (j * n + i, j * n + (i + 1) % n); m.t.push([a, b, b + n]); m.t.push([a, b + n, a + n]); } }
    let (lo, hi) = (m.v.len() as u32, m.v.len() as u32 + 1); m.v.push([0.0, 0.0, 0.0]); m.v.push([0.0, 0.0, h]);
    for i in 0..n { let b = (i + 1) % n; m.t.push([b, i, lo]); let k = up as u32 * n; m.t.push([k + i, k + b, hi]); }
    m
}
pub fn screw(d: f64, pitch: f64, h: f64, grow: f64) -> Mesh {
    let depth = 0.54 * pitch; let (outer, core) = (d / 2.0 + grow, d / 2.0 + grow - depth);
    column(h, 96, ((h / pitch * 12.0) as usize).clamp(4, 900), |t, z| {
        let f = (z / pitch - t).rem_euclid(1.0); let up = 1.0 - ((f - 0.5).abs() * 2.0); // 0 in the valley, 1 on the tip
        let r = core + depth * ((up - 0.12) / 0.7).clamp(0.0, 1.0);
        // The ends narrow so that a nut finds its way.
        r.min(core + (z / pitch).min((h - z) / pitch).max(0.0) * depth * 1.4 + depth * 0.05).min(outer)
    })
}
/// Bends a flat shape so that its middle line follows a circle.
fn arc(s: &Shapes, turn: f64) -> Shapes {
    let Some(b) = flat::bounds(s.iter().flatten().flatten()) else { return vec![] };
    let w = (b[2] - b[0]).max(0.1); let r = w / turn.to_radians();
    s.iter().map(|sh| sh.iter().map(|ring| {
        let mut o = vec![];
        for i in 0..ring.len() { let (p, q) = (ring[i], ring[(i + 1) % ring.len()]); let n = ((flat::dist(p, q) / 1.0) as usize).max(1); for k in 0..n { let t = k as f64 / n as f64; o.push([p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t]); } }
        o.iter().map(|p: &P2| { let a = p[0] / r; let q = r + p[1]; [q * a.sin(), q * a.cos() - r] }).collect::<Ring>()
    }).collect()).collect()
}

fn solid(s: &Shapes, p: &Map<String, Value>, h: f64) -> Result<Mesh, String> {
    let round = num(p, "round", 0.0).min(h / 2.0);
    let body = pull(s, &side(h, round, round, true)); let wall = num(p, "wall", 0.0);
    if wall < 0.3 || h <= wall { return Ok(body); }
    let inner = flat::grow(s, -wall); if inner.is_empty() { return Ok(body); }
    crate::csg::cut(&body, &pull(&inner, &side(h, 0.0, 0.0, false)).moved([0.0, 0.0, wall]))
}
fn rings(p: &Map<String, Value>) -> Vec<Ring> {
    p.get("rings").and_then(|r| r.as_array()).map(|a| a.iter().map(|r| r.as_array().map(|r| r.iter().filter_map(|q| Some([q.get(0)?.as_f64()?, q.get(1)?.as_f64()?])).collect()).unwrap_or_default()).collect()).unwrap_or_default()
}

/// The shape itself, standing on 0 with its middle at 0, 0.
pub fn shape(k: &str, p: &Map<String, Value>, files: &dyn Fn(u32) -> Option<Mesh>) -> Result<Mesh, String> {
    let g = |k: &str, d: f64| num(p, k, d); let h = g("h", 20.0).clamp(0.05, 1000.0); let d = g("d", 20.0).clamp(0.05, 1000.0);
    let around = |d: f64| ((d * 2.5) as usize).clamp(32, 160) / 4 * 4;
    Ok(match k {
        "box" => solid(&vec![vec![flat::rect(g("w", 20.0).max(0.05), d, g("corner", 0.0).max(if g("round", 0.0) > 0.1 { g("round", 0.0) } else { 0.0 }))]], p, h)?,
        "cylinder" => { let t = g("top", d).max(0.0);
            if (t - d).abs() < 0.01 { solid(&vec![vec![flat::circle(d / 2.0, around(d))]], p, h)? }
            else { let w = g("wall", 0.0); let (a, b) = (d / 2.0, t / 2.0); let n = around(d.max(t));
                let out = spin(&[[0.0, 0.0], [a, 0.0], [b, h], [0.0, h]], n);
                if w < 0.3 || h <= w || a <= w || b <= w { out } else { let f = a + (b - a) * w / h; crate::csg::cut(&out, &spin(&[[0.0, w], [f - w, w], [b - w + (b - a) / h, h + 1.0], [0.0, h + 1.0]], n))? } } }
        "cone" => spin(&[[0.0, 0.0], [d / 2.0, 0.0], [0.0, h]], around(d)),
        "ball" => { let r = d / 2.0; let c = g("flat", 0.0).clamp(0.0, d * 0.9); let n = around(d) / 2; let a0 = ((c - r) / r).clamp(-1.0, 1.0).asin();
            let mut q = vec![[0.0, c]]; for i in 0..=n { let a = a0 + (TAU / 4.0 - a0) * i as f64 / n as f64; q.push([r * a.cos(), r + r * a.sin()]); }
            q.dedup_by(|a, b| flat::dist(*a, *b) < 1e-6); spin(&q, n * 2).moved([0.0, 0.0, -c]) }
        "tube" => { let w = g("wall", 3.0).clamp(0.2, d / 2.0 - 0.05); spin(&[[d / 2.0 - w, 0.0], [d / 2.0, 0.0], [d / 2.0, h], [d / 2.0 - w, h]], around(d)) }
        "ring" => { let t = g("t", 5.0).clamp(0.2, d / 2.0); let r = d / 2.0 - t / 2.0; let q: Ring = flat::circle(t / 2.0, ((t * 5.0) as usize).clamp(16, 64)).iter().map(|c| [r + c[0], c[1] + t / 2.0]).collect(); spin(&q, around(d)) }
        "prism" => solid(&vec![vec![flat::circle(d / 2.0, g("n", 6.0).clamp(3.0, 200.0) as usize)]], p, h)?,
        "pyramid" => spin(&[[0.0, 0.0], [d / 2.0, 0.0], [0.0, h]], g("n", 4.0).clamp(3.0, 200.0) as usize),
        "wedge" => { let w = g("w", 20.0).max(0.05); let r = vec![[-d / 2.0, 0.0], [d / 2.0, 0.0], [d / 2.0, h]]; pull(&vec![vec![r]], &side(w, 0.0, 0.0, false)).placed(&Place([[0.0, 0.0, 1.0, -w / 2.0], [1.0, 0.0, 0.0, 0.0], [0.0, 1.0, 0.0, 0.0]])) }
        "star" => solid(&vec![vec![star(g("n", 5.0).clamp(3.0, 60.0) as usize, d, g("inner", 45.0).clamp(5.0, 98.0) / 100.0)]], p, h)?,
        "heart" => solid(&vec![vec![heart(d)]], p, h)?,
        "gear" => { let n = g("n", 20.0).clamp(4.0, 200.0) as usize; let m = g("m", 2.0).clamp(0.2, 20.0); let b = g("bore", 5.0); let mut s = vec![gear(n, m)]; if b > 0.2 && b < (n as f64 - 3.0) * m { s.push(flat::circle(b / 2.0, 48).into_iter().rev().collect()); } pull(&vec![s], &side(h, 0.0, 0.0, false)) }
        "screw" => screw(d.max(1.0), g("pitch", 2.5).clamp(0.3, 30.0), h, g("play", 0.0)),
        "text" => { let mut s = text::text(word(p, "text", "Hello"), word(p, "font", "round"), g("size", 12.0).clamp(0.5, 500.0)); let a = g("arc", 0.0); if a.abs() > 1.0 { s = arc(&s, a); } let r = g("round", 0.0).min(h / 2.0).min(g("size", 12.0) * 0.06); pull(&s, &side(h, 0.0, r, true)) }
        "qr" => pull(&text::qr(word(p, "text", "https://"), g("size", 40.0)), &side(h, 0.0, 0.0, false)),
        "draw" => { let r = rings(p);
            if yes(p, "spin") { let q: Ring = r.into_iter().next().unwrap_or_default(); if q.len() < 3 { return Err("Draw a shape first.".into()); } let b = flat::bounds(q.iter()).unwrap(); let s = flat::clean_even(&[q.iter().map(|c| [c[0].max(0.0), c[1] - b[1]]).collect()]); let mut m = Mesh::default(); for s in s { m.append(&spin(&s[0], around(b[2] * 2.0))); } m }
            else { let s = flat::clean_even(&r).iter().map(|s| s.iter().map(|r| flat::thin(r, 0.02, true)).collect()).collect(); solid(&s, p, h)? } }
        "photo" => { let (nx, ny) = (g("nx", 0.0) as usize, g("ny", 0.0) as usize); let data = word(p, "data", "");
            let px = crate::io::from_base64(data); if nx < 2 || ny < 2 || px.len() < nx * ny { return Err("Choose a photo first.".into()); }
            let (a, b) = (g("thin", 0.8), g("thick", 3.0)); let w = g("w", 100.0); let dd = w * ny as f64 / nx as f64;
            relief(w, dd, nx - 1, ny - 1, |x, y| b - (b - a) * px[(ny - 1 - y) * nx + x] as f64 / 255.0) }
        "file" => files(g("file", 0.0) as u32).ok_or("The file of this part is missing.")?,
        "mesh" => { let v = crate::io::floats(word(p, "v", "")); let t = crate::io::ints(word(p, "t", "")); Mesh { v: v.chunks_exact(3).map(|c| [c[0] as f64, c[1] as f64, c[2] as f64]).collect(), t: t.chunks_exact(3).map(|c| [c[0], c[1], c[2]]).filter(|t| t.iter().all(|&i| (i as usize) < v.len() / 3)).collect() } }
        _ => return Err(format!("There is no shape called {k}.")),
    })
}

/// Splits long edges until none is longer than `l`. The surface stays the same.
pub fn refine(m: &Mesh, l: f64) -> Mesh {
    let mut m = m.clone();
    for _ in 0..12 {
        if m.t.len() > 400_000 { break; }
        let mut mid: std::collections::HashMap<(u32, u32), u32> = Default::default();
        for t in &m.t { for i in 0..3 { let (a, b) = (t[i].min(t[(i + 1) % 3]), t[i].max(t[(i + 1) % 3])); let (p, q) = (m.v[a as usize], m.v[b as usize]);
            if len(sub(p, q)) > l { let n = m.v.len() as u32; if let std::collections::hash_map::Entry::Vacant(e) = mid.entry((a, b)) { e.insert(n); m.v.push(mul(add(p, q), 0.5)); } } } }
        if mid.is_empty() { break; }
        let mut t2 = Vec::with_capacity(m.t.len() * 2);
        for &t in &m.t {
            let e: Vec<Option<u32>> = (0..3).map(|i| mid.get(&(t[i].min(t[(i + 1) % 3]), t[i].max(t[(i + 1) % 3]))).copied()).collect();
            match (e[0], e[1], e[2]) {
                (Some(a), Some(b), Some(c)) => t2.extend([[t[0], a, c], [a, t[1], b], [c, b, t[2]], [a, b, c]]),
                (None, None, None) => t2.push(t),
                _ => {
                    // Turn it so that the first edge is split and the last is not.
                    let k = (0..3).find(|&i| e[i].is_some() && e[(i + 2) % 3].is_none()).unwrap(); let (p, q, r) = (t[k], t[(k + 1) % 3], t[(k + 2) % 3]); let a = e[k].unwrap();
                    match e[(k + 1) % 3] { Some(b) => t2.extend([[p, a, r], [a, b, r], [a, q, b]]), None => t2.extend([[p, a, r], [a, q, r]]) }
                }
            }
        }
        m.t = t2;
    }
    m
}
fn neighbours(m: &Mesh) -> Vec<Vec<u32>> { let mut n = vec![vec![]; m.v.len()]; for t in &m.t { for i in 0..3 { n[t[i] as usize].push(t[(i + 1) % 3]); } } n }
pub fn normals(m: &Mesh) -> Vec<V3> { let mut n = vec![[0.0; 3]; m.v.len()]; for t in &m.t { let [a, b, c] = t.map(|i| m.v[i as usize]); let f = cross(sub(b, a), sub(c, a)); for &i in t { n[i as usize] = add(n[i as usize], f); } } n.into_iter().map(unit).collect() }
fn soften(m: &Mesh, n: usize) -> Mesh {
    // Forward and back (Taubin), so the body does not shrink.
    let near = neighbours(m); let mut v = m.v.clone();
    for i in 0..n * 2 { let k = if i % 2 == 0 { 0.5 } else { -0.52 }; let old = v.clone(); for (i, n) in near.iter().enumerate() { if n.is_empty() { continue; } let c = mul(n.iter().fold([0.0; 3], |a, &j| add(a, old[j as usize])), 1.0 / n.len() as f64); v[i] = add(old[i], mul(sub(c, old[i]), k)); } }
    Mesh { v, t: m.t.clone() }
}
fn noise(p: V3) -> f64 {
    let f = p.map(|x| x.floor()); let w = [0, 1, 2].map(|i| { let t = p[i] - f[i]; t * t * (3.0 - 2.0 * t) });
    let h = |x: f64, y: f64, z: f64| { let mut n = (x as i64).wrapping_mul(374761393) ^ (y as i64).wrapping_mul(668265263) ^ (z as i64).wrapping_mul(2147483647); n = (n ^ (n >> 13)).wrapping_mul(1274126177); ((n ^ (n >> 16)) & 0xffff) as f64 / 32767.5 - 1.0 };
    let mut s = 0.0; for i in 0..8 { let o = [i & 1, i >> 1 & 1, i >> 2 & 1]; let k: f64 = (0..3).map(|j| if o[j] == 1 { w[j] } else { 1.0 - w[j] }).product(); s += k * h(f[0] + o[0] as f64, f[1] + o[1] as f64, f[2] + o[2] as f64); } s
}

pub fn change(m: Mesh, c: &Map<String, Value>) -> Result<Mesh, String> {
    let g = |k: &str, d: f64| num(c, k, d); let Some([lo, hi]) = m.bounds() else { return Ok(m) }; let size = sub(hi, lo); let h = size[2].max(1e-6);
    let fine = |m: &Mesh, n: f64| refine(m, (size[0].max(size[1]).max(size[2]) / n).max(0.6));
    let each = |m: Mesh, f: &dyn Fn(V3) -> V3| Mesh { v: m.v.iter().map(|&p| f(p)).collect(), t: m.t };
    Ok(match word(c, "kind", "") {
        "twist" => { let a = g("a", 90.0).to_radians(); let n = (g("a", 90.0).abs() / 4.0).clamp(24.0, 90.0); each(fine(&m, n), &|p| { let (s, k) = (a * (p[2] - lo[2]) / h).sin_cos(); [p[0] * k - p[1] * s, p[0] * s + p[1] * k, p[2]] }) }
        "taper" => { let k = g("k", 60.0).max(1.0) / 100.0; each(fine(&m, 24.0), &|p| { let q = 1.0 + (k - 1.0) * (p[2] - lo[2]) / h; [p[0] * q, p[1] * q, p[2]] }) }
        "bend" => { let a = g("a", 60.0).to_radians(); if a.abs() < 0.01 { return Ok(m); } let r = h / a; each(fine(&m, 60.0), &|p| { let t = (p[2] - lo[2]) / r; let q = r - p[0]; [r - q * t.cos(), p[1], lo[2] + q * t.sin()] }) }
        "lean" => each(m, &|p| { let t = (p[2] - lo[2]) / h; [p[0] + g("x", 10.0) * t, p[1] + g("y", 0.0) * t, p[2]] }),
        "waves" => { let (n, a, up) = (g("n", 8.0).round(), g("a", 1.5), g("up", 0.0)); each(refine(&m, (size[0].max(size[1]) * 3.0 / n / 8.0).clamp(0.8, 10.0)), &|p| { let r = p[0].hypot(p[1]); if r < 1e-6 { return p; } let t = p[1].atan2(p[0]); let q = 1.0 + a * (n * t + up * TAU * (p[2] - lo[2]) / h).sin() * (r / (size[0].max(size[1]) / 2.0)).min(1.0) / r; [p[0] * q, p[1] * q, p[2]] }) }
        "rough" => { let (a, s) = (g("a", 0.5), g("s", 3.0).max(0.2)); let f = refine(&m, (s / 2.0).max(h.max(size[0]) / 160.0)); let n = normals(&f); let v = f.v.iter().zip(&n).map(|(&p, &q)| if (p[2] - lo[2]).abs() < 1e-3 { p } else { add(p, mul(q, a * (0.5 + 0.5 * noise(mul(p, 1.0 / s))))) }).collect(); Mesh { v, t: f.t } }
        "smooth" => soften(&fine(&m, 48.0), g("n", 4.0) as usize),
        "line" => { let mut o = Mesh::default(); for i in 0..g("n", 3.0).clamp(1.0, 200.0) as usize { let k = i as f64; o = crate::csg::join(&o, &m.moved([g("x", 25.0) * k, g("y", 0.0) * k, g("z", 0.0) * k]))?; } o }
        "circle" => { let n = g("n", 6.0).clamp(1.0, 200.0) as usize; let mut o = Mesh::default(); for i in 0..n { o = crate::csg::join(&o, &m.moved([g("r", 25.0), 0.0, 0.0]).placed(&Place::new([0.0; 3], [0.0, 0.0, 360.0 * i as f64 / n as f64], [1.0; 3])))?; } o }
        "mirror" => { let e = hi[0] + g("gap", 5.0) / 2.0; let f = m.placed(&Place([[-1.0, 0.0, 0.0, 2.0 * e], [0.0, 1.0, 0.0, 0.0], [0.0, 0.0, 1.0, 0.0]])); if c.get("keep").and_then(|k| k.as_bool()).unwrap_or(true) { crate::csg::join(&m, &f)? } else { f.moved([lo[0] + hi[0] - 2.0 * e, 0.0, 0.0]) } }
        "slice" => { let z = lo[2] + g("z", 10.0); let big = size[0].max(size[1]) * 2.0 + 20.0; let low = c.get("low").and_then(|k| k.as_bool()).unwrap_or(true);
            let b = pull(&vec![vec![flat::rect(big, big, 0.0)]], &side(h + 10.0, 0.0, 0.0, false)).moved([(lo[0] + hi[0]) / 2.0, (lo[1] + hi[1]) / 2.0, if low { z } else { z - h - 10.0 }]); let r = crate::csg::cut(&m, &b)?; if low { r } else { r.moved([0.0, 0.0, lo[2] - z]) } }
        "sculpt" => sculpt(&m, c),
        _ => m,
    })
}

/// Brush strokes: each is [x, y, z, size, strength, kind] with kind 0 pull, 1 push, 2 smooth, 3 flatten.
fn sculpt(m: &Mesh, c: &Map<String, Value>) -> Mesh {
    let s = crate::io::floats(word(c, "s", "")); let size = m.bounds().map(|[a, b]| len(sub(b, a))).unwrap_or(1.0);
    let small = s.chunks_exact(6).map(|q| q[3] as f64).fold(f64::MAX, f64::min); let mut m = refine(m, (small / 3.5).max(size / 260.0).max(0.4));
    let near = neighbours(&m);
    for q in s.chunks_exact(6) {
        let (at, r, k) = ([q[0] as f64, q[1] as f64, q[2] as f64], q[3] as f64, q[4] as f64);
        let hit: Vec<(usize, f64)> = m.v.iter().enumerate().filter_map(|(i, p)| { let d = len(sub(*p, at)) / r; (d < 1.0).then(|| (i, (1.0 - d * d).powi(2))) }).collect();
        if hit.is_empty() { continue; }
        let mut n = [0.0; 3]; for t in &m.t { let [a, b, c] = t.map(|i| m.v[i as usize]); if len(sub(a, at)) < r { n = add(n, cross(sub(b, a), sub(c, a))); } } let n = unit(n);
        match q[5] as i32 {
            0 => for (i, w) in hit { m.v[i] = add(m.v[i], mul(n, k * w)); },
            1 => for (i, w) in hit { m.v[i] = add(m.v[i], mul(n, -k * w)); },
            2 => { let old = m.v.clone(); for (i, w) in hit { let e = &near[i]; if e.is_empty() { continue; } let c = mul(e.iter().fold([0.0; 3], |a, &j| add(a, old[j as usize])), 1.0 / e.len() as f64); m.v[i] = add(old[i], mul(sub(c, old[i]), w * k.min(1.0))); } }
            _ => for (i, w) in hit { let d = dot(sub(m.v[i], at), n); m.v[i] = add(m.v[i], mul(n, -d * w * k.min(1.0))); },
        }
    }
    m
}

impl Part {
    /// The part in its own space, before it is moved.
    pub fn local(&self, files: &dyn Fn(u32) -> Option<Mesh>) -> Result<Mesh, String> {
        let mut m = shape(&self.kind, &self.p, files)?;
        for c in &self.mods { if !yes(c, "off") { m = change(m, c)?; } }
        Ok(m)
    }
    pub fn place(&self) -> Place { Place::new(self.pos, self.rot, self.scale) }
}
