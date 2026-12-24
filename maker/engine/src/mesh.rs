//! Solid bodies made of triangles.
use crate::flat::{self, Ring, Shape, Shapes, P2};
use std::collections::HashMap;

pub type V3 = [f64; 3];
pub fn add(a: V3, b: V3) -> V3 { [a[0] + b[0], a[1] + b[1], a[2] + b[2]] }
pub fn sub(a: V3, b: V3) -> V3 { [a[0] - b[0], a[1] - b[1], a[2] - b[2]] }
pub fn mul(a: V3, k: f64) -> V3 { [a[0] * k, a[1] * k, a[2] * k] }
pub fn dot(a: V3, b: V3) -> f64 { a[0] * b[0] + a[1] * b[1] + a[2] * b[2] }
pub fn cross(a: V3, b: V3) -> V3 { [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]] }
pub fn len(a: V3) -> f64 { dot(a, a).sqrt() }
pub fn unit(a: V3) -> V3 { let l = len(a); if l < 1e-15 { [0.0, 0.0, 1.0] } else { mul(a, 1.0 / l) } }

/// Row-major 3 x 4: turn and stretch, then move.
#[derive(Clone, Copy, Debug)]
pub struct Place(pub [[f64; 4]; 3]);
impl Place {
    /// Turns around x, then y, then z (degrees), after stretching.
    pub fn new(pos: V3, rot: V3, scale: V3) -> Self {
        let [(sx, cx), (sy, cy), (sz, cz)] = rot.map(|d| d.to_radians().sin_cos());
        let r = [
            [cy * cz, sx * sy * cz - cx * sz, cx * sy * cz + sx * sz],
            [cy * sz, sx * sy * sz + cx * cz, cx * sy * sz - sx * cz],
            [-sy, sx * cy, cx * cy],
        ];
        let mut m = [[0.0; 4]; 3];
        for i in 0..3 { for j in 0..3 { m[i][j] = r[i][j] * scale[j]; } m[i][3] = pos[i]; }
        Place(m)
    }
    pub fn at(&self, p: V3) -> V3 { let m = &self.0; [0, 1, 2].map(|i| m[i][0] * p[0] + m[i][1] * p[1] + m[i][2] * p[2] + m[i][3]) }
    fn flips(&self) -> bool { let m = &self.0; let r = |i: usize| [m[i][0], m[i][1], m[i][2]]; dot(r(0), cross(r(1), r(2))) < 0.0 }
}

#[derive(Clone, Default, Debug)]
pub struct Mesh { pub v: Vec<V3>, pub t: Vec<[u32; 3]> }

impl Mesh {
    pub fn is_empty(&self) -> bool { self.t.is_empty() }
    pub fn bounds(&self) -> Option<[V3; 2]> {
        if self.v.is_empty() { return None; }
        let (mut a, mut b) = ([f64::MAX; 3], [f64::MIN; 3]);
        for p in &self.v { for i in 0..3 { a[i] = a[i].min(p[i]); b[i] = b[i].max(p[i]); } }
        Some([a, b])
    }
    pub fn volume(&self) -> f64 { self.t.iter().map(|t| { let [a, b, c] = t.map(|i| self.v[i as usize]); dot(a, cross(b, c)) }).sum::<f64>() / 6.0 }
    pub fn placed(&self, m: &Place) -> Mesh {
        let v = self.v.iter().map(|&p| m.at(p)).collect();
        let t = if m.flips() { self.t.iter().map(|t| [t[0], t[2], t[1]]).collect() } else { self.t.clone() };
        Mesh { v, t }
    }
    pub fn moved(&self, d: V3) -> Mesh { Mesh { v: self.v.iter().map(|&p| add(p, d)).collect(), t: self.t.clone() } }
    pub fn append(&mut self, o: &Mesh) {
        let n = self.v.len() as u32;
        self.v.extend_from_slice(&o.v); self.t.extend(o.t.iter().map(|t| t.map(|i| i + n)));
    }
    /// Joins points that lie in the same place and drops triangles without a surface.
    pub fn weld(&self, tol: f64) -> Mesh {
        let mut seen: HashMap<[i64; 3], u32> = HashMap::with_capacity(self.v.len());
        let mut o = Mesh::default();
        let map: Vec<u32> = self.v.iter().map(|p| {
            *seen.entry(p.map(|x| (x / tol).round() as i64)).or_insert_with(|| { o.v.push(*p); o.v.len() as u32 - 1 })
        }).collect();
        let mut have = std::collections::HashSet::new();
        for t in &self.t {
            let t = t.map(|i| map[i as usize]);
            if t[0] == t[1] || t[1] == t[2] || t[0] == t[2] { continue; }
            let k = (0..3).min_by_key(|&i| t[i]).unwrap(); let t = [t[k], t[(k + 1) % 3], t[(k + 2) % 3]];
            if have.insert(t) { o.t.push(t); }
        }
        o
    }
    /// Edges that do not have exactly one neighbour. 0 means watertight.
    pub fn open_edges(&self) -> usize {
        let mut e: HashMap<(u32, u32), i32> = HashMap::with_capacity(self.t.len() * 3);
        for t in &self.t { for i in 0..3 { let (a, b) = (t[i], t[(i + 1) % 3]); *e.entry((a.min(b), a.max(b))).or_default() += if a < b { 1 } else { 1000 }; } }
        e.values().filter(|&&c| c % 1000 != c / 1000).count()
    }
    /// Closes simple holes with a fan and turns a body inside out if it is the wrong way round.
    pub fn repaired(&self) -> Mesh {
        let mut m = self.weld(1e-4);
        let mut e: HashMap<(u32, u32), i32> = HashMap::new();
        for t in &m.t { for i in 0..3 { *e.entry((t[i], t[(i + 1) % 3])).or_default() += 1; } }
        let mut next: HashMap<u32, Vec<u32>> = HashMap::new();
        for (&(a, b), &n) in &e { for _ in 0..n - e.get(&(b, a)).copied().unwrap_or(0) { next.entry(b).or_default().push(a); } }
        let starts: Vec<u32> = next.keys().copied().collect();
        for s in starts {
            while let Some(first) = next.get_mut(&s).and_then(|v| v.pop()) {
                let (mut ring, mut at) = (vec![s], first);
                while at != s && ring.len() < 100_000 { ring.push(at); match next.get_mut(&at).and_then(|v| v.pop()) { Some(n) => at = n, None => break } }
                if at != s || ring.len() < 3 { continue; }
                let c = mul(ring.iter().fold([0.0; 3], |a, &i| add(a, m.v[i as usize])), 1.0 / ring.len() as f64);
                if ring.len() == 3 { m.t.push([ring[0], ring[1], ring[2]]); continue; }
                m.v.push(c); let k = m.v.len() as u32 - 1;
                for i in 0..ring.len() { m.t.push([ring[i], ring[(i + 1) % ring.len()], k]); }
            }
        }
        if m.volume() < 0.0 { for t in &mut m.t { t.swap(1, 2); } }
        m
    }
    /// Separate bodies.
    pub fn bodies(&self) -> Vec<Mesh> {
        let mut up: Vec<u32> = (0..self.v.len() as u32).collect();
        fn root(up: &mut [u32], mut i: u32) -> u32 { while up[i as usize] != i { up[i as usize] = up[up[i as usize] as usize]; i = up[i as usize]; } i }
        for t in &self.t { let a = root(&mut up, t[0]); for k in 1..3 { let b = root(&mut up, t[k]); up[b as usize] = a; } }
        let mut out: Vec<Mesh> = vec![]; let mut idx: HashMap<u32, usize> = HashMap::new(); let mut map = vec![u32::MAX; self.v.len()];
        for t in &self.t {
            let r = root(&mut up, t[0]); let k = *idx.entry(r).or_insert_with(|| { out.push(Mesh::default()); out.len() - 1 });
            let o = &mut out[k];
            o.t.push(t.map(|i| { if map[i as usize] == u32::MAX { map[i as usize] = o.v.len() as u32; o.v.push(self.v[i as usize]); } map[i as usize] }));
        }
        out
    }
    /// Three corners with their own direction for each triangle, soft where the bend is small.
    pub fn for_screen(&self) -> Vec<f32> {
        let fn_: Vec<V3> = self.t.iter().map(|t| { let [a, b, c] = t.map(|i| self.v[i as usize]); cross(sub(b, a), sub(c, a)) }).collect();
        let mut at: Vec<Vec<u32>> = vec![vec![]; self.v.len()];
        for (k, t) in self.t.iter().enumerate() { for &i in t { at[i as usize].push(k as u32); } }
        let mut o = Vec::with_capacity(self.t.len() * 18);
        for (k, t) in self.t.iter().enumerate() {
            let me = unit(fn_[k]);
            for &i in t {
                let mut n = [0.0; 3];
                for &j in &at[i as usize] { let f = fn_[j as usize]; if dot(unit(f), me) > 0.82 { n = add(n, f); } }
                let (p, n) = (self.v[i as usize], unit(n));
                o.extend(p.iter().chain(&n).map(|x| *x as f32));
            }
        }
        o
    }
}

/// Points on a side view, from the bottom to the top: how far the outline moves out, and how high.
pub type Side = Vec<[f64; 2]>;

/// The side view of a block with softened or slanted edges.
pub fn side(h: f64, bottom: f64, top: f64, round: bool) -> Side {
    let (b, t) = (bottom.clamp(0.0, h / 2.0), top.clamp(0.0, h / 2.0));
    let n = |r: f64| if round { ((r * 3.0) as usize).clamp(3, 10) } else { 1 };
    let mut s = vec![];
    if b > 0.02 { for i in 0..=n(b) { let a = i as f64 / n(b) as f64; s.push(if round { let a = a * std::f64::consts::FRAC_PI_2; [-b * (1.0 - a.sin()), b * (1.0 - a.cos())] } else { [-b * (1.0 - a), b * a] }); } } else { s.push([0.0, 0.0]); }
    if t > 0.02 { for i in 0..=n(t) { let a = i as f64 / n(t) as f64; s.push(if round { let a = a * std::f64::consts::FRAC_PI_2; [-t * (1.0 - a.cos()), h - t * (1.0 - a.sin())] } else { [-t * a, h - t * (1.0 - a)] }); } } else { s.push([0.0, h]); }
    s.dedup_by(|a, b| (a[1] - b[1]).abs() < 1e-6 && (a[0] - b[0]).abs() < 1e-6);
    s
}

/// How each corner of a ring moves when its outline moves out by 1.
fn corners(r: &[P2]) -> Ring {
    let n = r.len();
    (0..n).map(|i| {
        let (a, b, c) = (r[(i + n - 1) % n], r[i], r[(i + 1) % n]);
        let e = |p: P2, q: P2| { let l = flat::dist(p, q).max(1e-12); [(q[1] - p[1]) / l, -(q[0] - p[0]) / l] };
        let (u, w) = (e(a, b), e(b, c)); let m = [u[0] + w[0], u[1] + w[1]]; let k = (m[0] * u[0] + m[1] * u[1]).max(0.5);
        [m[0] / k, m[1] / k]
    }).collect()
}

/// Pulls a flat shape up along a side view.
pub fn pull(shapes: &Shapes, side: &Side) -> Mesh {
    let mut m = Mesh::default();
    for s in shapes { m.append(&pull_one(s, side)); }
    m
}
fn pull_one(s: &Shape, side: &Side) -> Mesh {
    // Points on a straight line would be skipped by the top but not by the wall, which leaves a gap.
    let s = &s.iter().map(|r| flat::thin(r, 0.002, true)).collect::<Shape>();
    let mut m = Mesh::default();
    let per: u32 = s.iter().map(|r| r.len() as u32).sum();
    let out: Vec<Ring> = s.iter().map(|r| corners(r)).collect();
    for [d, z] in side { for (r, o) in s.iter().zip(&out) { for (p, q) in r.iter().zip(o) { m.v.push([p[0] + q[0] * d, p[1] + q[1] * d, *z]); } } }
    let top = per * (side.len() as u32 - 1);
    for t in flat::triangles(s) { m.t.push([t[0], t[2], t[1]]); m.t.push(t.map(|i| i + top)); }
    for l in 0..side.len() as u32 - 1 {
        let mut at = l * per;
        for r in s { let n = r.len() as u32; for i in 0..n { let (a, b) = (at + i, at + (i + 1) % n); m.t.push([a, b, b + per]); m.t.push([a, b + per, a + per]); } at += n; }
    }
    m
}

/// Turns a side view (distance from the middle, height) around the z axis.
pub fn spin(profile: &[P2], n: usize) -> Mesh { spin_part(profile, n, 360.0) }
pub fn spin_part(profile: &[P2], n: usize, degrees: f64) -> Mesh {
    let mut p = profile.to_vec(); for q in &mut p { q[0] = q[0].max(0.0); if q[0] < 1e-6 { q[0] = 0.0; } }
    if flat::area(&p) < 0.0 { p.reverse(); }
    let full = degrees >= 359.9; let steps = if full { n } else { n + 1 }; let k = p.len();
    let mut m = Mesh::default();
    for i in 0..steps { let (s, c) = (degrees.min(360.0).to_radians() * i as f64 / n as f64).sin_cos(); for q in &p { m.v.push([q[0] * c, q[0] * s, q[1]]); } }
    let id = |i: usize, j: usize| ((i % steps) * k + j % k) as u32;
    for i in 0..n { for j in 0..k {
        let (a, b, c, d) = (id(i, j), id(i + 1, j), id(i + 1, j + 1), id(i, j + 1));
        if p[j][0] > 0.0 { m.t.push([a, b, c]); } if p[(j + 1) % k][0] > 0.0 { m.t.push([a, c, d]); }
    } }
    if !full { for t in flat::triangles(&vec![p.clone()]) { m.t.push(t.map(|x| x)); let e = (n * k) as u32; m.t.push([t[0] + e, t[2] + e, t[1] + e]); } }
    let m = m.weld(1e-6);
    if m.volume() < 0.0 { Mesh { t: m.t.iter().map(|t| [t[0], t[2], t[1]]).collect(), v: m.v } } else { m }
}

/// A grid of heights over a plate, closed below. `h(x, y)` with x and y from 0 to 1.
pub fn relief(w: f64, d: f64, nx: usize, ny: usize, h: impl Fn(usize, usize) -> f64) -> Mesh {
    let mut m = Mesh::default(); let id = |x: usize, y: usize, top: usize| (top * (nx + 1) * (ny + 1) + y * (nx + 1) + x) as u32;
    for top in 0..2 { for y in 0..=ny { for x in 0..=nx { m.v.push([(x as f64 / nx as f64 - 0.5) * w, (y as f64 / ny as f64 - 0.5) * d, if top == 1 { h(x, y) } else { 0.0 }]); } } }
    for y in 0..ny { for x in 0..nx {
        for top in 0..2 { let (a, b, c, e) = (id(x, y, top), id(x + 1, y, top), id(x + 1, y + 1, top), id(x, y + 1, top)); if top == 1 { m.t.push([a, b, c]); m.t.push([a, c, e]); } else { m.t.push([a, c, b]); m.t.push([a, e, c]); } }
    } }
    let mut wall = |a: (usize, usize), b: (usize, usize)| { let (p, q, r, s) = (id(a.0, a.1, 0), id(b.0, b.1, 0), id(b.0, b.1, 1), id(a.0, a.1, 1)); m.t.push([p, q, r]); m.t.push([p, r, s]); };
    for x in 0..nx { wall((x, 0), (x + 1, 0)); wall((x + 1, ny), (x, ny)); }
    for y in 0..ny { wall((nx, y), (nx, y + 1)); wall((0, y + 1), (0, y)); }
    m
}
