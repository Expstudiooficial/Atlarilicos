//! From lines to the commands a printer understands, with the time and the filament they take.
use crate::flat::{dist, P2};
use crate::slice::{Kind, Layer, Settings};
use serde::{Deserialize, Serialize};

/// Printers Maker can write commands for. Larger ones open the project in Bambu Studio instead.
#[derive(Clone, Copy, Serialize)]
pub struct Printer { pub id: &'static str, pub name: &'static str, pub bed: [f64; 3], pub direct: bool, pub moving_bed: bool, pub hot: f64, pub bed_hot: f64, pub closed: bool }
pub const PRINTERS: [Printer; 10] = [
    Printer { id: "a1mini", name: "A1 mini", bed: [180.0, 180.0, 180.0], direct: true, moving_bed: true, hot: 300.0, bed_hot: 80.0, closed: false },
    Printer { id: "a1", name: "A1", bed: [256.0, 256.0, 256.0], direct: true, moving_bed: true, hot: 300.0, bed_hot: 100.0, closed: false },
    Printer { id: "p1p", name: "P1P", bed: [256.0, 256.0, 256.0], direct: true, moving_bed: false, hot: 300.0, bed_hot: 100.0, closed: false },
    Printer { id: "p1s", name: "P1S", bed: [256.0, 256.0, 256.0], direct: true, moving_bed: false, hot: 300.0, bed_hot: 100.0, closed: true },
    Printer { id: "x1c", name: "X1 Carbon", bed: [256.0, 256.0, 256.0], direct: true, moving_bed: false, hot: 300.0, bed_hot: 110.0, closed: true },
    Printer { id: "x1e", name: "X1E", bed: [256.0, 256.0, 256.0], direct: false, moving_bed: false, hot: 320.0, bed_hot: 110.0, closed: true },
    Printer { id: "p2s", name: "P2S", bed: [256.0, 256.0, 256.0], direct: false, moving_bed: false, hot: 300.0, bed_hot: 110.0, closed: true },
    Printer { id: "h2s", name: "H2S", bed: [340.0, 320.0, 340.0], direct: false, moving_bed: false, hot: 350.0, bed_hot: 120.0, closed: true },
    Printer { id: "h2d", name: "H2D", bed: [325.0, 320.0, 325.0], direct: false, moving_bed: false, hot: 350.0, bed_hot: 120.0, closed: true },
    Printer { id: "h2c", name: "H2C", bed: [305.0, 320.0, 325.0], direct: false, moving_bed: false, hot: 350.0, bed_hot: 120.0, closed: true },
];
pub fn printer(id: &str) -> Printer { PRINTERS.iter().find(|p| p.id == id).copied().unwrap_or(PRINTERS[1]) }

#[derive(Clone, Copy, Serialize)]
pub struct Material { pub id: &'static str, pub name: &'static str, pub about: &'static str, pub nozzle: f64, pub bed: f64, pub fan: f64, pub flow: f64, pub density: f64, pub fast: f64 }
pub const MATERIALS: [Material; 5] = [
    Material { id: "PLA", name: "PLA", about: "Easiest. For nearly everything indoors.", nozzle: 220.0, bed: 60.0, fan: 100.0, flow: 12.0, density: 1.24, fast: 1.0 },
    Material { id: "PETG", name: "PETG", about: "Tougher, fine outdoors and near water.", nozzle: 250.0, bed: 75.0, fan: 40.0, flow: 8.0, density: 1.27, fast: 0.8 },
    Material { id: "TPU", name: "TPU", about: "Bends like rubber. Prints slowly.", nozzle: 230.0, bed: 45.0, fan: 100.0, flow: 3.0, density: 1.21, fast: 0.4 },
    Material { id: "ASA", name: "ASA", about: "For sun and rain. Needs a closed printer.", nozzle: 260.0, bed: 100.0, fan: 30.0, flow: 12.0, density: 1.05, fast: 0.9 },
    Material { id: "ABS", name: "ABS", about: "Heat-proof. Needs a closed printer and fresh air.", nozzle: 260.0, bed: 100.0, fan: 20.0, flow: 12.0, density: 1.05, fast: 0.9 },
];
pub fn material(id: &str) -> Material { MATERIALS.iter().find(|m| m.id == id).copied().unwrap_or(MATERIALS[0]) }

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct Machine { pub printer: String, pub material: String, pub nozzle: f64, pub nozzle_first: f64, pub bed: f64, pub fan: f64, pub speed: f64, pub flow: f64, pub retract: f64, pub hop: f64, pub level: bool, pub price: f64, pub plate: f64 }
impl Default for Machine { fn default() -> Self { Machine { printer: "a1".into(), material: "PLA".into(), nozzle: 0.0, nozzle_first: 0.0, bed: 0.0, fan: -1.0, speed: 100.0, flow: 98.0, retract: 0.8, hop: 0.2, level: true, price: 20.0, plate: 0.0 } } }

#[derive(Serialize, Default, Clone, Debug)]
pub struct Cost { pub seconds: f64, pub grams: f64, pub meters: f64, pub price: f64, pub layers: usize, pub height: f64 }

struct Out { s: String, at: P2, feed: f64, e: f64, time: f64, accel: f64, last: f64, dir: P2, pulled: bool }
impl Out {
    fn say(&mut self, l: &str) { self.s.push_str(l); self.s.push('\n'); }
    /// Time for a stretch that starts and ends as fast as the corner allows.
    fn spend(&mut self, to: P2, v: f64) {
        let l = dist(self.at, to); if l < 1e-9 { return; } let d = [(to[0] - self.at[0]) / l, (to[1] - self.at[1]) / l];
        let c = (d[0] * self.dir[0] + d[1] * self.dir[1]).max(0.0); let v0 = self.last.min(v) * c * c; let a = self.accel; let vm = v.min((a * l + v0 * v0 / 2.0).sqrt()).max(v0.max(1.0));
        let l1 = (vm * vm - v0 * v0) / (2.0 * a); self.time += (vm - v0) / a + ((l - l1.min(l)) / vm); self.last = vm; self.dir = d;
    }
    fn go(&mut self, to: P2, e: f64, v: f64) {
        if dist(self.at, to) < 1e-4 { return; } self.spend(to, v); use std::fmt::Write; let _ = write!(self.s, "G1 X{:.3} Y{:.3}", to[0], to[1]); if e != 0.0 { let _ = write!(self.s, " E{:.5}", e); self.e += e; }
        let f = (v * 60.0).round(); if f != self.feed { let _ = write!(self.s, " F{f}"); self.feed = f; } self.s.push('\n'); self.at = to;
    }
}

const TRAVEL: f64 = 350.0;

/// Writes the whole print. Positions come in with 0, 0 in the middle of the plate.
pub fn write(layers: &[Layer], s: &Settings, m: &Machine) -> Result<(String, Cost), String> {
    let p = printer(&m.printer); let mat = material(&m.material); if layers.is_empty() { return Err("There is nothing to print.".into()); }
    let pick = |v: f64, d: f64| if v > 0.0 { v } else { d }; let nozzle = pick(m.nozzle, mat.nozzle); let first = pick(m.nozzle_first, nozzle); let bed = pick(m.bed, mat.bed).min(p.bed_hot); let fan = if m.fan >= 0.0 { m.fan } else { mat.fan };
    for (what, v, lo, hi) in [("nozzle", nozzle, 170.0, p.hot), ("nozzle", first, 170.0, p.hot), ("plate", bed, 0.0, p.bed_hot)] { if !(lo..=hi).contains(&v) { return Err(format!("{v:.0} °C is not right for the {what} of the {}. It takes {lo:.0} to {hi:.0} °C.", p.name)); } }
    let mid = [p.bed[0] / 2.0, p.bed[1] / 2.0]; let top = layers.last().unwrap().z;
    for q in layers.iter().flat_map(|l| &l.paths).flat_map(|p| &p.p) { let (x, y) = (q[0] + mid[0], q[1] + mid[1]); if !(0.5..=p.bed[0] - 0.5).contains(&x) || !(0.5..=p.bed[1] - 0.5).contains(&y) { return Err("Something lies outside the plate. Move it, or let Maker arrange everything.".into()); } if !p.moving_bed && x < 18.0 && y < 28.0 { return Err("The front left corner of this printer has to stay free. Move things a little to the middle.".into()); } }
    if top > p.bed[2] { return Err(format!("{top:.0} mm is too high for the {}.", p.name)); }
    let k = (m.speed / 100.0).clamp(0.1, 2.0) * mat.fast; let flow = (m.flow / 100.0).clamp(0.5, 1.5); let wire = std::f64::consts::PI * 0.875 * 0.875;
    let speed = |kind: Kind, i: usize, area: f64| -> (f64, f64) {
        let (v, a): (f64, f64) = match kind { Kind::Outer => (120.0, 3000.0), Kind::Inner => (200.0, 5000.0), Kind::Thin => (60.0, 2000.0), Kind::Solid => (200.0, 5000.0), Kind::Top => (120.0, 2000.0), Kind::Bridge => (40.0, 3000.0), Kind::Fill => (220.0, 6000.0), Kind::Support => (140.0, 5000.0), Kind::Brim => (50.0, 500.0) };
        let v = if i == 0 { v.min(50.0) } else if i < 3 { v.min(120.0) } else { v }; ((v * if kind == Kind::Bridge || i == 0 { mat.fast.max(0.5) } else { k }).min(mat.flow / area.max(1e-6)), if i == 0 { 500.0 } else { a })
    };
    let mut o = Out { s: String::with_capacity(layers.len() * 20_000), at: [0.0; 2], feed: 0.0, e: 0.0, time: 0.0, accel: 1000.0, last: 0.0, dir: [0.0; 2], pulled: false };
    let warm = 140.0f64.min(nozzle); let slow = m.retract.clamp(0.0, 6.0); let hop = m.hop.clamp(0.0, 2.0);
    for l in ["; --- get ready".to_string(), "G21".into(), "G90".into(), "M83".into(), "M220 S100".into(), "M221 S100".into(), format!("M140 S{bed:.0}"), format!("M104 S{warm:.0}"), "M106 P1 S0".into(), "G28".into(), "M400".into(), format!("M190 S{bed:.0}"), format!("M109 S{warm:.0}")] { o.say(&l); }
    if m.level { o.say("G29"); o.say("M400"); }
    if m.plate != 0.0 { o.say(&format!("G29.1 Z{:.3}", m.plate.clamp(-0.1, 0.1))); }
    // Heat up over the front edge and draw a line there, so that the print starts with a clean nozzle.
    let (x0, y0) = (if p.moving_bed { 20.0 } else { 40.0 }, 2.0); for l in ["G90".to_string(), "M83".into(), "G1 Z8 F900".into(), format!("G1 X{x0:.1} Y{y0:.1} F9000"), format!("M109 S{first:.0}"), "G1 Z0.3 F900".into(), format!("G1 X{:.1} E9 F900", x0 + 60.0), format!("G1 X{:.1} E3 F900", x0 + 80.0), format!("G1 X{:.1} F9000", x0 + 90.0), format!("G1 E-{slow:.2} F1800"), "G1 Z1 F900".into()] { o.say(&l); }
    o.at = [x0 + 90.0, y0]; o.pulled = true; o.e = 12.0; let mut fans = 0i64; let mut cost = Cost { layers: layers.len(), height: top, ..Default::default() }; let mut marks: Vec<(usize, f64)> = vec![]; let mut old = f64::NAN;
    for (i, l) in layers.iter().enumerate() {
        o.say(&format!("; --- layer {} of {}, {:.2} mm", i + 1, layers.len(), l.z)); marks.push((o.s.len(), o.time)); o.say(&format!("M73 L{}", i + 1));
        if i == 1 { if (nozzle - first).abs() > 0.5 { o.say(&format!("M104 S{nozzle:.0}")); } }
        let want = if i == 0 { 0.0 } else if i < 3 { fan * i as f64 / 3.0 } else { fan }; let set = |o: &mut Out, f: f64, now: &mut i64| { let v = (f * 2.55).round() as i64; if v != *now { o.say(&format!("M106 P1 S{v}")); *now = v; } }; set(&mut o, want, &mut fans);
        // Small layers get time to cool down.
        let mut t = 0.0; for p in &l.paths { let a = l.h * (p.width - l.h * (1.0 - std::f64::consts::FRAC_PI_4)); let (v, _) = speed(p.kind, i, a); let n = crate::flat::length(&p.p); t += n / v + 0.05; } let ease = if i > 0 { (t / if mat.id == "PLA" || mat.id == "TPU" { 7.0 } else { 9.0 }).clamp(0.12, 1.0) } else { 1.0 };
        let mut risen = false; o.say(&format!("G1 Z{:.3} F900", l.z + if o.pulled { hop } else { 0.0 })); if o.pulled { risen = true; } o.feed = 0.0;
        for q in &l.paths {
            let area = l.h * (q.width - l.h * (1.0 - std::f64::consts::FRAC_PI_4)); let (v, a) = speed(q.kind, i, area); let v = if q.kind == Kind::Bridge { v } else { (v * ease).max(15.0f64.min(v)) }; let e = area / wire * flow; let to = |p: P2| [p[0] + mid[0], p[1] + mid[1]]; let start = to(q.p[0]); let far = dist(o.at, start);
            if far > 0.02 {
                if far > 1.6 && !o.pulled { o.say(&format!("G1 E-{slow:.2} F1800")); o.time += slow / 30.0; o.pulled = true; if hop > 0.0 { o.say(&format!("G1 Z{:.3} F1200", l.z + hop)); o.time += 0.03; risen = true; } o.feed = 0.0; }
                o.accel = 6000.0; if old != 6000.0 { o.say("M204 S6000"); old = 6000.0; } o.go(start, 0.0, TRAVEL);
            }
            if risen { o.say(&format!("G1 Z{:.3} F1200", l.z)); o.time += 0.03; risen = false; o.feed = 0.0; } if o.pulled { o.say(&format!("G1 E{slow:.2} F1800")); o.time += slow / 30.0; o.pulled = false; o.feed = 0.0; }
            o.say(match q.kind { Kind::Outer => "; outer wall", Kind::Inner => "; inner wall", Kind::Thin => "; thin wall", Kind::Solid => "; solid", Kind::Top => "; top", Kind::Bridge => "; bridge", Kind::Fill => "; infill", Kind::Support => "; support", Kind::Brim => "; brim" });
            if q.kind == Kind::Bridge { set(&mut o, fan.max(70.0), &mut fans); } else { set(&mut o, want, &mut fans); }
            if old != a { o.say(&format!("M204 S{a:.0}")); old = a; } o.accel = a;
            for w in q.p[1..].iter().chain(if q.closed { Some(&q.p[0]) } else { None }) { let t = to(*w); let d = dist(o.at, t); o.go(t, d * e, v); }
        }
    }
    let up = (top + 20.0).min(p.bed[2] - 1.0).max(top + 0.5);
    for l in ["; --- done".to_string(), format!("G1 E-{slow:.2} F1800"), format!("G1 Z{:.2} F900", (top + 0.6).min(p.bed[2])), "M106 P1 S0".into(), "M104 S0".into(), "M140 S0".into(), format!("G1 X{:.0} Y{:.0} F9000", if p.moving_bed { 10.0 } else { 60.0 }, p.bed[1] - 6.0), format!("G1 Z{up:.2} F900"), "M400".into(), "M73 P100 R0".into()] { o.say(&l); }
    // Heating, homing and measuring come on top.
    let ready = 210.0 + if m.level { 90.0 } else { 0.0 } + bed * 1.2; cost.seconds = o.time * 1.08 + ready; cost.meters = o.e / 1000.0; cost.grams = o.e * wire / 1000.0 * mat.density; cost.price = cost.grams / 1000.0 * m.price;
    // Tell the printer how far it is at every layer.
    let mut g = String::with_capacity(o.s.len() + layers.len() * 20 + 400); let left = |t: f64| ((cost.seconds - ready - t * 1.08).max(0.0) / 60.0).ceil();
    g += &format!("; HEADER_BLOCK_START\n; Made by Maker {}\n; total layer number: {}\n; total estimated time: {:.0}s\n; filament_density: {}\n; filament_diameter: 1.75\n; max_z_height: {top:.2}\n; HEADER_BLOCK_END\n; printer {}, {}, layer {} mm\n; EXECUTABLE_BLOCK_START\nM73 P0 R{:.0}\n", env!("CARGO_PKG_VERSION"), layers.len(), cost.seconds, mat.density, p.name, mat.name, s.layer, cost.seconds / 60.0);
    let mut from = 0; for (n, t) in marks { g.push_str(&o.s[from..n]); g += &format!("M73 P{:.0} R{:.0}\n", (t / o.time.max(1.0) * 99.0).floor(), left(t)); from = n; } g.push_str(&o.s[from..]); g += "; EXECUTABLE_BLOCK_END\n"; Ok((g, cost))
}

/// The file a Bambu printer starts from: commands, a picture and a short description in one archive.
pub fn pack(g: &str, model: &[(&'static str, Vec<u8>)], c: &Cost, m: &Machine, name: &str, png: &[u8]) -> Vec<u8> {
    use md5::{Digest, Md5}; let sum: String = Md5::digest(g.as_bytes()).iter().map(|b| format!("{b:02X}")).collect(); let safe: String = name.chars().filter(|c| !"<>&\"".contains(*c)).collect();
    let info = format!("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<config>\n  <header>\n    <header_item key=\"X-BBL-Client-Type\" value=\"slicer\"/>\n  </header>\n  <plate>\n    <metadata key=\"index\" value=\"1\"/>\n    <metadata key=\"prediction\" value=\"{:.0}\"/>\n    <metadata key=\"weight\" value=\"{:.2}\"/>\n    <metadata key=\"outside\" value=\"false\"/>\n    <metadata key=\"support_used\" value=\"false\"/>\n    <object identify_id=\"1\" name=\"{safe}\" skipped=\"false\"/>\n    <filament id=\"1\" type=\"{}\" color=\"#FFFFFF\" used_m=\"{:.2}\" used_g=\"{:.2}\"/>\n  </plate>\n</config>\n", c.seconds, c.grams, m.material, c.meters, c.grams);
    let mut f: Vec<(&str, Vec<u8>)> = model.to_vec(); f.push(("Metadata/plate_1.gcode", g.as_bytes().to_vec())); f.push(("Metadata/plate_1.gcode.md5", sum.into_bytes())); f.push(("Metadata/slice_info.config", info.into_bytes())); if !png.is_empty() { f.push(("Metadata/plate_1.png", png.to_vec())); } crate::io::zip(&f)
}
