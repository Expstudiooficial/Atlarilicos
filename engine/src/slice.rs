//! From a body to the lines a printer draws.
use crate::flat::{self, Ring, Shapes, P2};
use crate::mesh::Mesh;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize)]
#[repr(u8)]
pub enum Kind { Outer, Inner, Thin, Solid, Top, Bridge, Fill, Support, Brim }

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct Settings {
    pub layer: f64, pub first: f64, pub line: f64, pub walls: usize, pub top: usize, pub bottom: usize,
    pub fill: f64, pub pattern: String, pub support: bool, pub angle: f64, pub brim: f64, pub foot: f64, pub seam: String,
}
impl Default for Settings { fn default() -> Self { Settings { layer: 0.2, first: 0.2, line: 0.42, walls: 2, top: 5, bottom: 3, fill: 15.0, pattern: "gyroid".into(), support: false, angle: 45.0, brim: 0.0, foot: 0.1, seam: "back".into() } } }

pub struct Path { pub kind: Kind, pub width: f64, pub closed: bool, pub p: Ring }
pub struct Layer { pub z: f64, pub h: f64, pub paths: Vec<Path> }
#[derive(Default, Debug, Serialize, Clone)]
pub struct Found { pub overhang: f64, pub lost: f64, pub contact: f64, pub height: f64 }

/// Cuts a body at a height and returns its outlines.
pub struct Cutter<'a> { m: &'a Mesh, rows: Vec<Vec<u32>>, z0: f64, step: f64 }
impl<'a> Cutter<'a> {
    pub fn new(m: &'a Mesh, step: f64) -> Self {
        let (z0, z1) = m.bounds().map(|b| (b[0][2], b[1][2])).unwrap_or((0.0, 0.0)); let n = ((z1 - z0) / step) as usize + 2; let mut rows = vec![vec![]; n];
        for (i, t) in m.t.iter().enumerate() { let z = t.map(|i| m.v[i as usize][2]); let (a, b) = (z[0].min(z[1]).min(z[2]), z[0].max(z[1]).max(z[2])); for r in ((a - z0) / step) as usize..=((b - z0) / step) as usize { rows[r.min(n - 1)].push(i as u32); } }
        Cutter { m, rows, z0, step }
    }
    pub fn at(&self, z: f64) -> Shapes {
        let z = z + 1.3e-7; let k = ((z - self.z0) / self.step).floor(); if k < 0.0 || k as usize >= self.rows.len() { return vec![]; }
        let mut next: HashMap<(u32, u32), ((u32, u32), P2)> = HashMap::new(); let mut spare: Vec<((u32, u32), (u32, u32), P2)> = vec![];
        for &i in &self.rows[k as usize] {
            let t = self.m.t[i as usize]; let up = t.map(|i| self.m.v[i as usize][2] > z); if up[0] == up[1] && up[1] == up[2] { continue; }
            // Seen from outside, the cut runs from the edge that goes down to the edge that goes up.
            let (mut a, mut b) = (None, None);
            for j in 0..3 { let (p, q) = (j, (j + 1) % 3); if up[p] == up[q] { continue; } let key = (t[p].min(t[q]), t[p].max(t[q])); let (u, w) = (self.m.v[key.0 as usize], self.m.v[key.1 as usize]); let f = (z - u[2]) / (w[2] - u[2]); let at = [u[0] + (w[0] - u[0]) * f, u[1] + (w[1] - u[1]) * f]; if up[p] { a = Some((key, at)); } else { b = Some((key, at)); } }
            if let (Some(a), Some(b)) = (a, b) { if let Some(old) = next.insert(a.0, (b.0, a.1)) { spare.push((a.0, old.0, old.1)); } }
        }
        let mut rings: Vec<Ring> = vec![];
        loop {
            let Some(&s) = next.keys().min() else { if let Some((a, b, p)) = spare.pop() { next.insert(a, (b, p)); continue; } break };
            let (mut r, mut at) = (vec![], s); while let Some((n, p)) = next.remove(&at) { r.push(p); at = n; if at == s { break; } }
            if r.len() > 2 { rings.push(flat::thin(&r, 0.012, true)); }
        }
        // Rings run clockwise or not depending on the side; the sum tells.
        if rings.iter().map(|r| flat::area(r)).sum::<f64>() < 0.0 { for r in &mut rings { r.reverse(); } }
        flat::clean(&rings)
    }
}

fn inside(s: &Shapes, p: P2) -> bool {
    let mut c = false;
    for r in s.iter().flatten() { let n = r.len(); for i in 0..n { let (a, b) = (r[i], r[(i + 1) % n]); if (a[1] > p[1]) != (b[1] > p[1]) && p[0] < (b[0] - a[0]) * (p[1] - a[1]) / (b[1] - a[1]) + a[0] { c = !c; } } }
    c
}
/// Straight lines through an area, joined at the ends where they are neighbours.
pub fn hatch(area: &Shapes, gap: f64, deg: f64, link: bool) -> Vec<Ring> {
    let (s, c) = deg.to_radians().sin_cos(); let turn = |p: &P2| [p[0] * c + p[1] * s, -p[0] * s + p[1] * c]; let back = |p: P2| [p[0] * c - p[1] * s, p[0] * s + p[1] * c];
    let a: Shapes = area.iter().map(|s| s.iter().map(|r| r.iter().map(turn).collect()).collect()).collect(); let Some(b) = flat::bounds(a.iter().flatten().flatten()) else { return vec![] };
    let (k0, k1) = ((b[1] / gap).ceil() as i64, (b[3] / gap).floor() as i64); if k1 < k0 { let y = (b[1] + b[3]) / 2.0; return if b[2] - b[0] > gap { vec![vec![back([b[0], y]), back([b[2], y])]] } else { vec![] }; }
    let mut xs: Vec<Vec<f64>> = vec![vec![]; (k1 - k0 + 1) as usize];
    for r in a.iter().flatten() { let n = r.len(); for i in 0..n { let (p, q) = (r[i], r[(i + 1) % n]); let (lo, hi) = if p[1] < q[1] { (p, q) } else { (q, p) }; let mut k = (lo[1] / gap).floor() as i64 + 1; while (k as f64) * gap <= hi[1] { if k >= k0 && k <= k1 { let y = k as f64 * gap; xs[(k - k0) as usize].push(lo[0] + (hi[0] - lo[0]) * (y - lo[1]) / (hi[1] - lo[1])); } k += 1; } } }
    let mut done: Vec<Ring> = vec![]; let mut live: Vec<Ring> = vec![];
    for (i, x) in xs.iter_mut().enumerate() {
        x.sort_by(f64::total_cmp); let y = (i as i64 + k0) as f64 * gap; let mut segs: Vec<[f64; 2]> = x.chunks_exact(2).filter(|c| c[1] - c[0] > 0.05).map(|c| [c[0], c[1]]).collect(); let mut now = vec![];
        for mut l in std::mem::take(&mut live) {
            let e = *l.last().unwrap(); let right = i % 2 == 0;
            let hit = if link { segs.iter().position(|s| { let t = [if right { s[0] } else { s[1] }, y]; (t[0] - e[0]).abs() < gap * 2.0 && inside(&a, [(t[0] + e[0]) / 2.0, (t[1] + e[1]) / 2.0]) }) } else { None };
            match hit { Some(j) => { let s = segs.remove(j); if right { l.push([s[0], y]); l.push([s[1], y]); } else { l.push([s[1], y]); l.push([s[0], y]); } now.push(l); } None => done.push(l) }
        }
        for s in segs { now.push(if i % 2 == 0 { vec![[s[0], y], [s[1], y]] } else { vec![[s[1], y], [s[0], y]] }); } live = now;
    }
    done.extend(live); done.into_iter().map(|l| l.into_iter().map(back).collect()).collect()
}
/// The wavy sheet that is about equally strong in every direction, cut at height `z`.
fn gyroid(b: [f64; 4], size: f64, z: f64) -> Vec<Ring> {
    let w = std::f64::consts::TAU / size; let step = size / 14.0; let (nx, ny) = (((b[2] - b[0]) / step) as usize + 2, ((b[3] - b[1]) / step) as usize + 2); let (sz, cz) = (z * w).sin_cos();
    // Bound to a fixed grid, so that the waves of neighbouring islands and layers agree.
    let (i0, j0) = ((b[0] / step).floor(), (b[1] / step).floor()); let x: Vec<(f64, f64)> = (0..=nx).map(|i| ((i0 + i as f64) * step * w).sin_cos()).collect(); let y: Vec<(f64, f64)> = (0..=ny).map(|j| ((j0 + j as f64) * step * w).sin_cos()).collect();
    let f = |i: usize, j: usize| x[i].0 * y[j].1 + y[j].0 * cz + sz * x[i].1; let mut next: HashMap<u64, Vec<(u64, P2, P2)>> = HashMap::new(); let key = |i: usize, j: usize, up: bool| (i as u64) << 33 | (j as u64) << 1 | up as u64;
    let mut segs: Vec<(u64, u64, P2, P2)> = vec![];
    for j in 0..ny { for i in 0..nx {
        let v = [f(i, j), f(i + 1, j), f(i + 1, j + 1), f(i, j + 1)]; let mut hit: [(u64, P2); 4] = [(0, [0.0; 2]); 4]; let mut n = 0;
        for (k, (a, c, id)) in [((i, j), (i + 1, j), key(i, j, false)), ((i + 1, j), (i + 1, j + 1), key(i + 1, j, true)), ((i + 1, j + 1), (i, j + 1), key(i, j + 1, false)), ((i, j + 1), (i, j), key(i, j, true))].into_iter().enumerate() {
            let (p, q) = (v[k], v[(k + 1) % 4]); if (p > 0.0) == (q > 0.0) { continue; } let t = p / (p - q); hit[n] = (id, [(i0 + a.0 as f64 + (c.0 as f64 - a.0 as f64) * t) * step, (j0 + a.1 as f64 + (c.1 as f64 - a.1 as f64) * t) * step]); n += 1;
        }
        if n >= 2 { segs.push((hit[0].0, hit[1].0, hit[0].1, hit[1].1)); } if n == 4 { segs.push((hit[2].0, hit[3].0, hit[2].1, hit[3].1)); }
    } }
    for (a, b, p, q) in &segs { next.entry(*a).or_default().push((*b, *p, *q)); next.entry(*b).or_default().push((*a, *q, *p)); }
    let mut take = |at: u64| -> Option<(u64, P2, P2)> { let l = next.get_mut(&at)?; let (to, p, q) = l.pop()?; if let Some(o) = next.get_mut(&to) { if let Some(k) = o.iter().position(|x| x.0 == at && x.1 == q) { o.remove(k); } } Some((to, p, q)) };
    let mut out = vec![];
    for (a, _, _, _) in &segs {
        let Some((mut at, p, q)) = take(*a) else { continue }; let mut l = vec![p, q]; while let Some((to, _, q)) = take(at) { l.push(q); at = to; }
        let mut h = vec![]; let mut at = *a; while let Some((to, _, q)) = take(at) { h.push(q); at = to; } h.reverse(); h.extend(l); out.push(flat::thin(&h, 0.03, false));
    }
    out
}

/// Turns a ring so that it starts at the wanted seam.
fn seam(r: &Ring, at: P2, back: bool) -> Ring {
    let n = r.len(); let score = |i: usize| { let p = r[i]; if back { let (a, b) = (r[(i + n - 1) % n], r[(i + 1) % n]); let (u, v) = ([p[0] - a[0], p[1] - a[1]], [b[0] - p[0], b[1] - p[1]]); let turn = (u[0] * v[1] - u[1] * v[0]) / (u[0].hypot(u[1]) * v[0].hypot(v[1])).max(1e-9); -p[1] - turn.abs() * 3.0 } else { flat::dist(p, at) } };
    let k = (0..n).min_by(|&a, &b| score(a).total_cmp(&score(b))).unwrap_or(0); r[k..].iter().chain(&r[..k]).copied().collect()
}

pub fn slice(m: &Mesh, s: &Settings) -> (Vec<Layer>, Found) {
    let mut found = Found::default(); let Some([_, hi]) = m.bounds() else { return (vec![], found) }; found.height = hi[2];
    let (h, first) = (s.layer.clamp(0.04, 1.0), s.first.clamp(0.08, 1.0)); if hi[2] < first * 0.5 { return (vec![], found); }
    let n = (((hi[2] - first) / h + 0.499).floor().max(0.0) as usize + 1).min(6000); let zs: Vec<(f64, f64)> = (0..n).map(|i| if i == 0 { (first, first) } else { (first + i as f64 * h, h) }).collect();
    let cutter = Cutter::new(m, (h * 1.5).max(0.3)); let mut r: Vec<Shapes> = zs.iter().map(|(z, h)| cutter.at(z - h / 2.0)).collect();
    if s.foot > 0.0 && !r.is_empty() { let f = flat::grow(&r[0], -s.foot); if flat::total(&f) > flat::total(&r[0]) * 0.6 { r[0] = f; } }
    found.contact = flat::total(&r[0]); let w = s.line;
    let reach = h * s.angle.clamp(5.0, 85.0).to_radians().tan();
    // What is open to the air above and below each layer.
    // A slope that moves less than the walls are thick is closed by the walls already.
    let slope = s.walls.max(1) as f64 * w * 0.8 / s.top.max(s.bottom).max(1) as f64;
    let none: Shapes = vec![]; let above: Vec<Shapes> = (0..n).map(|i| flat::tidy(flat::cut(&r[i], r.get(i + 1).unwrap_or(&none)), 0.03, slope)).collect(); let below: Vec<Shapes> = (0..n).map(|i| if i == 0 { r[0].clone() } else { flat::tidy(flat::cut(&r[i], &r[i - 1]), 0.03, slope.min(reach * 0.9)) }).collect();
    // Supports grow from the overhangs down to the plate.
    let mut sup: Vec<Shapes> = vec![vec![]; n]; let mut face = vec![false; n]; let mut acc: Shapes = vec![];
    for i in (1..n).rev() {
        let over = if below[i].is_empty() { vec![] } else { flat::open(&flat::cut(&below[i], &flat::grow(&r[i - 1], reach)), 0.12) }; let a = flat::total(&over); if a > 0.4 { found.overhang += a; }
        if !s.support || i < 2 { continue; }
        if a > 0.4 { acc = flat::join(&acc, &flat::grow(&over, 0.8)); face[i - 2] = true; }
        if acc.is_empty() { continue; }
        // A gap of one layer above and below, and a gap at the sides, so that supports come off.
        let mut free = flat::cut(&acc, &flat::grow(&r[i - 2], w * 0.9)); if i >= 3 { free = flat::cut(&free, &r[i - 3]); } free = flat::open(&free, 0.4); acc = flat::cut(&acc, &r[i - 2]); sup[i - 2] = free;
    }
    let mut out = vec![]; let mut at: P2 = [0.0, -1e3];
    for i in 0..n {
        let (z, lh) = zs[i]; let lw = if i == 0 { w * 1.15 } else { w }; let sp = lw - lh * (1.0 - std::f64::consts::FRAC_PI_4); let mut paths: Vec<Path> = vec![];
        let push = |kind: Kind, width: f64, closed: bool, mut lines: Vec<Ring>, at: &mut P2, paths: &mut Vec<Path>| {
            lines.retain(|l| l.len() > 1 && (closed || flat::length(l) > 0.4));
            while !lines.is_empty() {
                let near = |l: &Ring| if closed { l.iter().map(|p| flat::dist(*p, *at)).fold(f64::MAX, f64::min) } else { flat::dist(l[0], *at).min(flat::dist(*l.last().unwrap(), *at)) };
                let k = if lines.len() > 1500 { lines.len() - 1 } else { (0..lines.len()).min_by(|&a, &b| near(&lines[a]).total_cmp(&near(&lines[b]))).unwrap() }; let mut l = lines.swap_remove(k);
                if closed { l = seam(&l, *at, kind == Kind::Outer && s.seam == "back"); *at = l[0]; } else { if flat::dist(*l.last().unwrap(), *at) < flat::dist(l[0], *at) { l.reverse(); } *at = *l.last().unwrap(); }
                paths.push(Path { kind, width, closed, p: l });
            }
        };
        if i == 0 && s.brim > 0.0 { let base = flat::join(&r[0], &sup[0]); let c = (s.brim / sp).ceil() as usize; for k in (0..c).rev() { let g = flat::grow_round(&base, lw / 2.0 + 0.06 + k as f64 * sp); push(Kind::Brim, lw, true, g.into_iter().map(|s| flat::thin(&s[0], 0.02, true)).collect(), &mut at, &mut paths); } }
        if !sup[i].is_empty() {
            let dense = i == 0 || face[i] || face.get(i + 1) == Some(&true); let gap = if i == 0 { sp * 1.6 } else if dense { sp * 1.9 } else { 2.6 }; push(Kind::Support, lw * 0.95, false, hatch(&flat::grow(&sup[i], -lw / 2.0), gap, if dense && i > 0 { 90.0 } else { 0.0 }, true), &mut at, &mut paths);
        }
        let skins = flat::join_all((0..if s.top > 0 { s.top } else { 0 }).filter_map(|k| above.get(i + k)).chain((0..s.bottom.min(i + 1)).map(|k| &below[i - k])));
        let mut shapes = r[i].clone();
        while !shapes.is_empty() {
            let k = (0..shapes.len()).min_by(|&a, &b| { let d = |s: &flat::Shape| s[0].iter().map(|p| flat::dist(*p, at)).fold(f64::MAX, f64::min); d(&shapes[a]).total_cmp(&d(&shapes[b])) }).unwrap(); let one: Shapes = vec![shapes.swap_remove(k)];
            let mut lines: Vec<Shapes> = vec![]; for k in 0..s.walls.max(1) { let g = flat::grow(&one, -(lw / 2.0 + k as f64 * sp)); if g.is_empty() { break; } lines.push(g); }
            for (k, g) in lines.iter().enumerate().rev() { let rings: Vec<Ring> = g.iter().flatten().map(|r| flat::thin(r, 0.01, true)).filter(|r| flat::length(r) > lw * 1.5).collect(); push(if k == 0 { Kind::Outer } else { Kind::Inner }, lw, true, rings, &mut at, &mut paths); }
            // Places too narrow for a full line get a slim one.
            let whole = lines.first().map(|g| g.iter().flatten().map(|r| flat::length(r)).sum::<f64>()).unwrap_or(0.0); let left = flat::total(&one) - lines.first().map(flat::total).unwrap_or(0.0) - whole * lw / 2.0;
            let slim = if left < 0.2 + whole * 0.002 { vec![] } else { flat::cut(&one, &lines.first().map(|g| flat::grow(g, lw / 2.0 + 0.04)).unwrap_or_default()) }; if flat::total(&slim) > 0.05 { let g: Shapes = flat::grow(&slim, -0.1).into_iter().filter(|s| flat::length(&s[0]) > 1.6).collect(); let ok = flat::total(&flat::grow(&g, 0.1)); found.lost += (flat::total(&slim) - ok).max(0.0) * lh; push(Kind::Thin, 0.22, true, g.into_iter().flatten().collect(), &mut at, &mut paths); }
            let inner = flat::grow(&one, -(s.walls.max(1) as f64 * sp + (lw - sp) / 2.0 - lw * 0.08)); if inner.is_empty() { continue; }
            let full = s.fill >= 99.0; let solid = if full { inner.clone() } else { flat::both(&flat::grow(&flat::open(&flat::both(&inner, &skins), lw * 0.35), lw * 0.8), &inner) };
            let bridge = if i > 0 { flat::open(&flat::both(&solid, &below[i]), 1.0) } else { vec![] }; let solid = if bridge.is_empty() { solid } else { flat::cut(&solid, &bridge) };
            for b in &bridge { let q = flat::bounds(b[0].iter()).unwrap(); let deg = if q[2] - q[0] < q[3] - q[1] { 0.0 } else { 90.0 }; push(Kind::Bridge, lw, false, hatch(&vec![b.clone()], sp * 1.02, deg, true), &mut at, &mut paths); }
            let deg = if i % 2 == 0 { 45.0 } else { 135.0 }; let topmost = !solid.is_empty() && !above[i].is_empty() && flat::total(&flat::both(&solid, &above[i])) > flat::total(&solid) * 0.5;
            push(if topmost { Kind::Top } else { Kind::Solid }, lw, false, hatch(&solid, sp, deg, true), &mut at, &mut paths);
            if s.fill > 0.5 && !full {
                let rest = flat::open(&if bridge.is_empty() { flat::cut(&inner, &solid) } else { flat::cut(&flat::cut(&inner, &solid), &bridge) }, lw * 0.6);
                if let Some(b) = flat::bounds(rest.iter().flatten().flatten()) {
                    let gap = sp / (s.fill / 100.0);
                    let l = match s.pattern.as_str() { "lines" => hatch(&rest, gap, deg, true), "grid" => { let mut l = hatch(&rest, gap * 2.0, 45.0, true); l.extend(hatch(&rest, gap * 2.0, 135.0, true)); l } _ => flat::clip(&gyroid(b, gap * 2.45, z), &rest) };
                    push(Kind::Fill, lw, false, l, &mut at, &mut paths);
                }
            }
        }
        out.push(Layer { z, h: lh, paths });
    }
    (out, found)
}
