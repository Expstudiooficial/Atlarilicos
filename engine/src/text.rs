//! Letters and QR codes as flat shapes.
use crate::flat::{self, Ring, Shapes, P2};
use ttf_parser::{Face, OutlineBuilder};

pub const FONTS: [(&str, &str); 4] = [("round", "Round"), ("block", "Block"), ("serif", "Serif"), ("script", "Script")];
fn files(font: &str) -> [&'static [u8]; 2] {
    match font {
        "block" => [include_bytes!("../fonts/block.ttf"), include_bytes!("../fonts/block-ext.ttf")],
        "serif" => [include_bytes!("../fonts/serif.ttf"), include_bytes!("../fonts/serif-ext.ttf")],
        "script" => [include_bytes!("../fonts/script.ttf"), include_bytes!("../fonts/script-ext.ttf")],
        _ => [include_bytes!("../fonts/round.ttf"), include_bytes!("../fonts/round-ext.ttf")],
    }
}

struct Pen { rings: Vec<Ring>, k: f64, x: f64, y: f64, steps: usize }
impl Pen { fn p(&self, x: f32, y: f32) -> P2 { [x as f64 * self.k + self.x, y as f64 * self.k + self.y] } fn last(&self) -> P2 { *self.rings.last().unwrap().last().unwrap() } }
impl OutlineBuilder for Pen {
    fn move_to(&mut self, x: f32, y: f32) { let p = self.p(x, y); self.rings.push(vec![p]); }
    fn line_to(&mut self, x: f32, y: f32) { let p = self.p(x, y); self.rings.last_mut().unwrap().push(p); }
    fn quad_to(&mut self, x1: f32, y1: f32, x: f32, y: f32) {
        let (a, b, c) = (self.last(), self.p(x1, y1), self.p(x, y));
        for i in 1..=self.steps { let t = i as f64 / self.steps as f64; let u = 1.0 - t; self.rings.last_mut().unwrap().push([0, 1].map(|k| u * u * a[k] + 2.0 * u * t * b[k] + t * t * c[k])); }
    }
    fn curve_to(&mut self, x1: f32, y1: f32, x2: f32, y2: f32, x: f32, y: f32) {
        let (a, b, c, d) = (self.last(), self.p(x1, y1), self.p(x2, y2), self.p(x, y));
        for i in 1..=self.steps { let t = i as f64 / self.steps as f64; let u = 1.0 - t; self.rings.last_mut().unwrap().push([0, 1].map(|k| u * u * u * a[k] + 3.0 * u * u * t * b[k] + 3.0 * u * t * t * c[k] + t * t * t * d[k])); }
    }
    fn close(&mut self) { let r = self.rings.last_mut().unwrap(); if r.len() > 1 && flat::dist(r[0], *r.last().unwrap()) < 1e-6 { r.pop(); } }
}

/// Text with its middle at 0, 0. `size` is the height of a capital letter in mm.
pub fn text(s: &str, font: &str, size: f64) -> Shapes {
    let faces: Vec<Face> = files(font).iter().filter_map(|f| Face::parse(f, 0).ok()).collect();
    if faces.is_empty() { return vec![]; }
    let mut cap = [0.0, 1.0];
    if let Some(b) = faces[0].glyph_index('H').and_then(|g| faces[0].glyph_bounding_box(g)) { cap = [0.0, b.y_max as f64]; }
    let k = size / (cap[1] - cap[0]);
    let steps = ((size / 3.0) as usize).clamp(3, 12);
    let mut all: Shapes = vec![]; let lines: Vec<&str> = s.split('\n').collect(); let gap = size * 1.5;
    for (row, line) in lines.iter().enumerate() {
        let mut pen = Pen { rings: vec![], k, x: 0.0, y: 0.0, steps };
        for c in line.chars() {
            let hit = faces.iter().find_map(|f| f.glyph_index(c).map(|g| (f, g)));
            let Some((f, g)) = hit else { pen.x += size * 0.5; continue };
            f.outline_glyph(g, &mut pen);
            pen.x += f.glyph_hor_advance(g).unwrap_or(0) as f64 * k;
        }
        let mut shape = flat::clean(&pen.rings);
        if let Some(b) = flat::bounds(shape.iter().flatten().flatten()) {
            let (dx, dy) = (-(b[0] + b[2]) / 2.0, gap * ((lines.len() - 1) as f64 / 2.0 - row as f64) - size / 2.0);
            for p in shape.iter_mut().flatten().flatten() { p[0] += dx; p[1] += dy; }
        }
        all.extend(shape);
    }
    for r in all.iter_mut().flatten() { *r = flat::thin(r, 0.012, true); }
    all
}

/// The dark squares of a QR code, `size` mm wide.
pub fn qr(s: &str, size: f64) -> Shapes {
    let Ok(q) = qrcodegen::QrCode::encode_text(s, qrcodegen::QrCodeEcc::Medium) else { return vec![] };
    let n = q.size(); let c = size / n as f64; let mut rings = vec![];
    // Rows of dark squares, a hair larger so that squares touching at a corner join.
    for y in 0..n { let mut x = 0; while x < n {
        if !q.get_module(x, y) { x += 1; continue; }
        let a = x; while x < n && q.get_module(x, y) { x += 1; }
        let e = c * 0.03; let (x0, x1) = (a as f64 * c - size / 2.0 - e, x as f64 * c - size / 2.0 + e); let (y1, y0) = (size / 2.0 - y as f64 * c + e, size / 2.0 - (y + 1) as f64 * c - e);
        rings.push(vec![[x0, y0], [x1, y0], [x1, y1], [x0, y1]]);
    } }
    flat::clean(&rings)
}
