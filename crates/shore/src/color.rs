//! The Pearl palette. Any accent works, because lightness is moved until text is readable.
use serde::Serialize;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Rgb(pub f32, pub f32, pub f32);
impl Rgb {
    pub fn parse(s: &str) -> Option<Rgb> { let s = s.trim_start_matches('#'); if s.len() != 6 { return None; } let n = u32::from_str_radix(s, 16).ok()?; Some(Rgb((n >> 16) as f32 / 255.0, (n >> 8 & 255) as f32 / 255.0, (n & 255) as f32 / 255.0)) }
    pub fn hex(self) -> String { let c = |v: f32| (v.clamp(0.0, 1.0) * 255.0).round() as u8; format!("#{:02X}{:02X}{:02X}", c(self.0), c(self.1), c(self.2)) }
    fn lin(self) -> [f32; 3] { [self.0, self.1, self.2].map(|v| if v <= 0.04045 { v / 12.92 } else { ((v + 0.055) / 1.055).powf(2.4) }) }
    fn lum(self) -> f32 { let l = self.lin(); 0.2126 * l[0] + 0.7152 * l[1] + 0.0722 * l[2] }
}
/// WCAG contrast ratio, 1 to 21.
pub fn contrast(a: Rgb, b: Rgb) -> f32 { let (x, y) = (a.lum(), b.lum()); (x.max(y) + 0.05) / (x.min(y) + 0.05) }
fn to_lch(c: Rgb) -> (f32, f32, f32) {
    let [r, g, b] = c.lin();
    let l = (0.41222146 * r + 0.53633255 * g + 0.051445995 * b).cbrt(); let m = (0.2119035 * r + 0.6806995 * g + 0.10739696 * b).cbrt(); let s = (0.08830246 * r + 0.28171885 * g + 0.6299787 * b).cbrt();
    let (a, b) = (1.9779985 * l - 2.4285922 * m + 0.4505937 * s, 0.025904037 * l + 0.78277177 * m - 0.80867577 * s);
    (0.21045426 * l + 0.7936178 * m - 0.004072047 * s, a.hypot(b), b.atan2(a))
}
/// From OKLCH, reducing colourfulness until it fits the screen.
fn lch(l: f32, mut c: f32, h: f32) -> Rgb {
    loop {
        let (a, b) = (c * h.cos(), c * h.sin());
        let (x, y, z) = ((l + 0.39633778 * a + 0.21580376 * b).powi(3), (l - 0.105561346 * a - 0.06385417 * b).powi(3), (l - 0.08948418 * a - 1.2914855 * b).powi(3));
        let v = [4.0767417 * x - 3.3077116 * y + 0.23096993 * z, -1.268438 * x + 2.6097574 * y - 0.34131938 * z, -0.0041960863 * x - 0.7034186 * y + 1.7076147 * z];
        if c < 0.002 || v.iter().all(|v| (-0.0005..=1.0005).contains(v)) { let g = v.map(|v| { let v = v.clamp(0.0, 1.0); if v <= 0.0031308 { v * 12.92 } else { 1.055 * v.powf(1.0 / 2.4) - 0.055 } }); return Rgb(g[0], g[1], g[2]); }
        c *= 0.94;
    }
}
fn until(l: f32, c: f32, h: f32, on: &[Rgb], want: f32, darker: bool) -> Rgb {
    let mut l = l;
    loop { let x = lch(l, c, h); if on.iter().all(|o| contrast(x, *o) >= want) || !(0.02..=0.99).contains(&l) { return x; } l += if darker { -0.01 } else { 0.01 }; }
}
#[derive(Serialize, Debug)]
pub struct Palette { pub ground: String, pub surface: String, pub raised: String, pub pressed: String, pub line: String, pub ink: String, pub muted: String, pub accent: String, pub on_accent: String, pub soft: String, pub danger: String, pub good: String, pub warn: String, pub rim: Vec<String>, pub dark: bool }

/// `tint` 0..1 lets the accent colour the surfaces; `boost` 0..1 raises contrast.
pub fn palette(accent: Rgb, dark: bool, tint: f32, boost: f32) -> Palette {
    let (l, c, h) = to_lch(accent);
    let t = tint.clamp(0.0, 1.0) * 0.05;
    let s = |light: f32, night: f32| lch(if dark { night } else { light }, if dark { 0.022 + t * 0.7 } else { 0.002 + t }, if c > 0.02 && t > 0.0 { h } else { 4.2 });
    let (ground, surface, raised, pressed) = (s(0.973, 0.17), s(0.995 - t * 0.5, 0.225), s(1.0 - t * 0.6, 0.27), s(0.925, 0.20));
    let on = [ground, surface, raised, pressed];
    let b = boost.clamp(0.0, 1.0);
    let ink = until(if dark { 0.93 } else { 0.27 }, 0.035, 4.35, &on, 9.0 + 5.0 * b, !dark);
    let muted = until(if dark { 0.70 } else { 0.52 }, 0.025, 4.35, &on, 4.6 + 3.0 * b, !dark);
    let acc = until(l.clamp(0.35, 0.8), c, h, &on, 4.5 + 2.0 * b, !dark);
    let (w, k) = (Rgb(1.0, 1.0, 1.0), Rgb(0.03, 0.07, 0.11));
    let sig = |hue: f32| until(if dark { 0.75 } else { 0.55 }, 0.17, hue, &on, 4.5, !dark).hex();
    // Mother-of-pearl: pale, close in lightness, different in hue.
    let rim = [3.1, 3.9, 4.8, 5.9, 0.7, 1.7].map(|x| lch(if dark { 0.62 } else { 0.90 }, if dark { 0.07 } else { 0.05 }, x).hex()).to_vec();
    Palette { on_accent: if contrast(acc, w) >= contrast(acc, k) { w } else { k }.hex(), soft: lch(if dark { 0.32 } else { 0.93 }, c.min(0.05), h).hex(), line: s(0.90, 0.33).hex(), danger: sig(0.45), good: sig(2.6), warn: sig(1.05), ground: ground.hex(), surface: surface.hex(), raised: raised.hex(), pressed: pressed.hex(), ink: ink.hex(), muted: muted.hex(), accent: acc.hex(), rim, dark }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn every_accent_stays_readable() {
        let g = |s: &str| Rgb::parse(s).unwrap();
        assert!((contrast(g("#000000"), g("#ffffff")) - 21.0).abs() < 0.01);
        let (l, c, h) = to_lch(g("#0B6E78")); assert_eq!(lch(l, c, h).hex(), "#0B6E78");
        for a in ["#0B6E78", "#FFFF00", "#FF0000", "#000000", "#FFFFFF", "#7F7F7F", "#00FF00", "#0000FF", "#FFC0CB"] { for dark in [false, true] { for tint in [0.0, 1.0] { for boost in [0.0, 1.0] {
            let p = palette(g(a), dark, tint, boost);
            for bg in [&p.ground, &p.surface, &p.raised, &p.pressed] {
                for (t, want) in [(&p.ink, 8.9), (&p.muted, 4.5), (&p.accent, 4.4), (&p.danger, 4.4), (&p.good, 4.4), (&p.warn, 4.4)] { let k = contrast(g(t), g(bg)); assert!(k >= want, "{a} dark={dark} tint={tint}: {t} on {bg} is only {k}"); }
            }
            assert!(contrast(g(&p.accent), g(&p.on_accent)) >= 4.5);
        } } } }
    }
}
