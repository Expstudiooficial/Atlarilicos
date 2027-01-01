//! The water look of the window: drops, a bowl that fills up and a river for progress. Only plain pixels.
use std::f32::consts::TAU;

pub fn mix(a: u32, b: u32, t: f32) -> u32 { let t = t.clamp(0.0, 1.0); [16, 8, 0].iter().fold(0, |o, s| { let (x, y) = ((a >> s & 255) as f32, (b >> s & 255) as f32); o | ((x + (y - x) * t) as u32) << s }) }
/// The colours of mother-of-pearl, going round.
fn pearl(t: f32) -> u32 { const C: [u32; 6] = [0xf3c9d6, 0xf6dfc0, 0xd6eac9, 0xb9e4e0, 0xc3d3f3, 0xdcc9ef]; let x = t.rem_euclid(1.0) * 6.0; mix(C[x as usize % 6], C[(x as usize + 1) % 6], x.fract()) }
/// Three swells on top of each other never look the same twice.
fn swell(x: f32, t: f32) -> f32 { (x * 0.055 + t * 2.1).sin() * 2.2 + (x * 0.031 - t * 1.3).sin() * 2.6 + (x * 0.11 + t * 3.3).sin() * 0.7 }

type Box = (f32, f32, f32, f32);
pub struct Canvas<'a> { pub px: &'a mut [u32], pub w: i32, pub h: i32, pub s: f32 }
impl Canvas<'_> {
    pub fn sky(&mut self) {
        for y in 0..self.h { for x in 0..self.w { let (u, q) = (x as f32 / self.w as f32, y as f32 / self.h as f32); let g = |cx: f32, cy: f32| (1.0 - ((u - cx) * 1.1).hypot(q - cy) * 1.3).max(0.0);
            self.px[(y * self.w + x) as usize] = mix(mix(mix(0xf8fcff, 0xdbe9f6, q * 0.9), 0xbfe3f7, g(0.0, 0.95) * 0.5), 0xefd9ee, g(1.0, 0.25) * 0.3); } }
    }
    /// Goes over a rounded box. `f` gets the place from its middle, how deep inside it is and where it stands from 0 (top) to 1, and gives the colour.
    fn shape(&mut self, (x, y, w, h): Box, r: f32, f: impl Fn(f32, f32, f32, f32, u32) -> u32) {
        let s = self.s; let (cx, cy, hw, hh, r) = ((x + w / 2.0) * s, (y + h / 2.0) * s, w * s / 2.0, h * s / 2.0, r * s);
        for py in ((cy - hh) as i32 - 1).max(0)..((cy + hh) as i32 + 2).min(self.h) { for px in ((cx - hw) as i32 - 1).max(0)..((cx + hw) as i32 + 2).min(self.w) {
            let (dx, dy) = (px as f32 + 0.5 - cx, py as f32 + 0.5 - cy); let (qx, qy) = (dx.abs() - hw + r, dy.abs() - hh + r);
            let d = qx.max(0.0).hypot(qy.max(0.0)) + qx.max(qy).min(0.0) - r; let a = (0.5 - d).clamp(0.0, 1.0); if a == 0.0 { continue; }
            let i = (py * self.w + px) as usize; let c = f(dx / s, dy / s, -d / s, (dy + hh) / (2.0 * hh), self.px[i]); self.px[i] = mix(self.px[i], c, a);
        } }
    }
    fn shade(&mut self, (x, y, w, h): Box, r: f32) { for (g, a) in [(5.0, 0.03), (3.0, 0.04), (1.0, 0.06)] { self.shape((x - g / 2.0, y + 4.0 - g / 2.0, w + g, h + g), r + g / 2.0, |_, _, _, _, under| mix(under, 0x0f3c64, a)); } }
    /// A button: glass on top, light from above, blue below, and a rim of pearl.
    pub fn drop(&mut self, b: Box, fill: u32, near: bool, chosen: bool, turn: f32) {
        self.shade(b, b.3 / 2.0); let deep = fill < 0x800000; let line = if chosen { 2.6 } else { 1.3 };
        self.shape(b, b.3 / 2.0, |dx, dy, d, q, _| {
            let body = if deep { mix(mix(fill, 0xffffff, 0.16), mix(fill, 0x38b0ff, 0.25), q) } else { mix(fill, 0xe3f0fa, (q - 0.45).max(0.0) * 1.5) }; let body = if near { mix(body, if deep { 0xffffff } else { 0x9ed4f5 }, 0.14) } else { body };
            let lit = mix(body, 0xffffff, ((1.0 - (d - 2.6).abs() / 1.8).max(0.0)) * (0.55 - q).max(0.0) * if deep { 1.1 } else { 1.8 });
            let edge = if deep && chosen { 0xffffff } else if chosen { 0x0f74bd } else { mix(pearl(dy.atan2(dx) / TAU + turn), if deep { fill } else { 0xffffff }, 0.35) };
            mix(lit, edge, (line + 0.5 - d).clamp(0.0, 1.0))
        });
    }
    /// A round bowl, `full` of water from 0 to 1.
    pub fn bowl(&mut self, (cx, cy): (f32, f32), r: f32, full: f32, t: f32, wild: f32) {
        let b = (cx - r, cy - r, r * 2.0, r * 2.0); self.shade(b, r); let top = r - 2.0 * r * full; let wild = wild * (1.0 - (full * 2.0 - 1.0).abs().powi(6));
        self.shape(b, r, |dx, dy, d, q, _| {
            let (back, front) = (top - 3.0 + swell(dx + 40.0, 0.7 - t * 0.8) * wild, top + swell(dx, t) * wild);
            let mut c = mix(0xfcfeff, 0xe6f1fa, q); let inside = |line: f32| (dy - line + 0.5).clamp(0.0, 1.0);
            c = mix(c, 0xa5d8f6, inside(back) * 0.75); let low = ((dy - front) / r).clamp(0.0, 1.0); c = mix(c, mix(0x3aa5e8, 0x0c62a8, low), inside(front));
            c = mix(c, 0xffffff, (1.0 - (dy - front).abs() / 1.2).max(0.0) * 0.55);
            // Light falls in from the top left and gathers at the bottom right.
            c = mix(c, 0xffffff, (1.0 - ((dx + r * 0.36) / (r * 0.34)).hypot((dy + r * 0.55) / (r * 0.2))).max(0.0) * 0.8); c = mix(c, 0xbfeaff, (1.0 - ((dx - r * 0.3) / (r * 0.6)).hypot((dy - r * 0.72) / (r * 0.25))).max(0.0) * 0.45);
            c = mix(c, 0x0b4f86, (1.0 - d / 9.0).max(0.0) * 0.16); mix(c, mix(pearl(dy.atan2(dx) / TAU + t * 0.1), 0xffffff, 0.3), (3.2 - d).clamp(0.0, 1.0))
        });
    }
    /// A bed with water from `a` to `z`, both from 0 to 1.
    pub fn river(&mut self, b: Box, (a, z): (f32, f32), t: f32) {
        self.shape(b, b.3 / 2.0, |_, _, d, _, under| mix(mix(under, 0xc9d9e7, 0.75), 0x3c6488, (1.0 - d / 4.0).max(0.0) * 0.16));
        let w = (b.2 * (z - a)).max(b.3); let x = b.0 + (b.2 * a).min(b.2 - w);
        self.shape((x, b.1, w, b.3), b.3 / 2.0, |dx, dy, d, q, _| { let c = mix(0x45aeea, 0x0f6ab2, q); let c = mix(c, 0x8fd6fa, (dy + 5.0 - swell(dx * 1.6, t) * 0.6 < 0.0) as u32 as f32 * 0.35); mix(c, 0xffffff, (1.0 - (d - 2.4).abs() / 1.5).max(0.0) * (0.6 - q).max(0.0) * 1.5) });
    }
}
