//! A whole project: parts become things, things become files.
use crate::mesh::*;
use crate::part::Part;
use crate::{csg, flat, io};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

#[derive(Clone, Default, Serialize, Deserialize)]
pub struct Project { #[serde(default)] pub name: String, #[serde(default)] pub parts: Vec<Part> }

/// One thing on the plate, with a body for each colour.
pub struct Thing { pub group: u32, pub name: String, pub bodies: Vec<(String, Mesh)> }
#[derive(Serialize, Clone, Debug)]
pub struct Note { pub kind: &'static str, pub part: u32, pub text: String, pub fix: &'static str }

/// Tries again a hair to the side when two surfaces lie exactly on each other in an awkward way.
fn careful(a: &Mesh, b: &Mesh, f: fn(&Mesh, &Mesh) -> Result<Mesh, String>) -> Option<Mesh> {
    for d in [[0.0; 3], [0.0007, 0.0011, 0.0009], [-0.0013, 0.0008, -0.0011]] {
        if let Ok(m) = f(a, &b.moved(d)) { if m.open_edges() == 0 { return Some(m); } }
    }
    None
}

pub fn build(p: &Project, local: &mut dyn FnMut(&Part) -> Result<Mesh, String>) -> (Vec<Thing>, Vec<Note>) {
    let mut notes = vec![]; let mut groups: BTreeMap<u32, (String, Vec<(String, Mesh)>, Vec<(u32, Mesh)>)> = BTreeMap::new();
    for q in p.parts.iter().filter(|q| !q.hidden) {
        let m = match local(q) { Ok(m) => m.placed(&q.place()), Err(e) => { notes.push(Note { kind: "broken", part: q.id, text: format!("{}: {e}", q.name), fix: "" }); continue } };
        let g = groups.entry(q.group).or_insert_with(|| (q.name.clone(), vec![], vec![]));
        if q.hole { g.2.push((q.id, m)); continue; }
        match g.1.iter_mut().find(|b| b.0 == q.color) {
            Some(b) => match careful(&b.1, &m, csg::join) { Some(r) => b.1 = r, None => b.1.append(&m) },
            None => g.1.push((q.color.clone(), m)),
        }
    }
    let all: Vec<(u32, Mesh)> = groups.get(&0).map(|g| g.2.clone()).unwrap_or_default(); let mut out = vec![];
    for (id, (name, mut bodies, holes)) in groups {
        for (hid, h) in holes.iter().chain(if id == 0 { [].iter() } else { all.iter() }) {
            for b in &mut bodies { match careful(&b.1, h, csg::cut) { Some(r) => b.1 = r, None => if !notes.iter().any(|n: &Note| n.part == *hid) { notes.push(Note { kind: "cut", part: *hid, text: "This hole could not be cut. Move or resize it a little.".into(), fix: "" }) } } }
        }
        bodies.retain(|b| !b.1.is_empty());
        if !bodies.is_empty() { out.push(Thing { group: id, name, bodies }); }
    }
    (out, notes)
}

pub fn merged(t: &[Thing]) -> Mesh { let mut m = Mesh::default(); for b in t.iter().flat_map(|t| &t.bodies) { m.append(&b.1); } m }

/// What would go wrong on this printer: `bed` is width, depth, height.
pub fn check(t: &[Thing], bed: V3) -> Vec<Note> {
    let mut n = vec![]; let add = |n: &mut Vec<Note>, kind, text: String, fix| n.push(Note { kind, part: 0, text, fix });
    let all = merged(t); let Some([a, b]) = all.bounds() else { add(&mut n, "empty", "The plate is empty.".into(), ""); return n };
    let s = sub(b, a);
    if s[0] > bed[0] || s[1] > bed[1] || s[2] > bed[2] { add(&mut n, "big", format!("Too large for this printer: {:.0} x {:.0} x {:.0} mm.", s[0], s[1], s[2]), "shrink"); }
    else if a[0] < -bed[0] / 2.0 || b[0] > bed[0] / 2.0 || a[1] < -bed[1] / 2.0 || b[1] > bed[1] / 2.0 { add(&mut n, "outside", "Something hangs over the edge of the plate.".into(), "arrange"); }
    let (mut float, mut sunk, mut open) = (0, 0, 0);
    for x in t { let mut m = Mesh::default(); for b in &x.bodies { m.append(&b.1); if b.1.open_edges() > 0 { open += 1; } }
        let bodies = m.bodies(); let low: Vec<[V3; 2]> = bodies.iter().filter_map(|b| b.bounds()).collect();
        for q in &low { if q[0][2] < -0.05 { sunk += 1; }
            // Something in the air is fine only when it touches another body of the plate.
            if q[0][2] > 0.05 && !low.iter().any(|o| o != q && o[0][2] < q[0][2] - 1e-6 && (0..3).all(|i| o[0][i] <= q[1][i] + 0.01 && q[0][i] <= o[1][i] + 0.01)) { float += 1; } }
    }
    if float > 0 { add(&mut n, "floating", "Something floats above the plate.".into(), "drop"); }
    if sunk > 0 { add(&mut n, "sunk", "Something is partly below the plate. That part will not be printed.".into(), "drop"); }
    if open > 0 { add(&mut n, "open", "A body has gaps in its skin.".into(), "repair"); }
    n
}

/// Where each group goes so that everything fits side by side: group, move x, move y.
pub fn arrange(boxes: &[(u32, [V3; 2])], bed: V3, gap: f64) -> Vec<(u32, f64, f64)> {
    let mut order: Vec<usize> = (0..boxes.len()).collect(); let size = |i: usize| { let b = &boxes[i].1; (b[1][0] - b[0][0], b[1][1] - b[0][1]) };
    order.sort_by(|&a, &b| size(b).1.total_cmp(&size(a).1)); let total: f64 = (0..boxes.len()).map(|i| (size(i).0 + gap) * (size(i).1 + gap)).sum();
    let wide = (total.sqrt() * 1.15).max(order.iter().map(|&i| size(i).0).fold(0.0, f64::max)).min(bed[0] - 4.0);
    let (mut x, mut y, mut row, mut put, mut w) = (0.0, 0.0, 0.0f64, vec![], 0.0f64);
    for i in order { let s = size(i); if x > 0.0 && x + s.0 > wide { x = 0.0; y += row + gap; row = 0.0; } put.push((i, x, y)); x += s.0 + gap; w = w.max(x - gap); row = row.max(s.1); }
    let h = y + row;
    put.into_iter().map(|(i, x, y)| (boxes[i].0, x - w / 2.0 - boxes[i].1[0][0], h / 2.0 - y - size(i).1 / 2.0 - (boxes[i].1[0][1] + boxes[i].1[1][1]) / 2.0)).collect()
}

fn esc(s: &str) -> String { s.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;") }
const TYPES: &str = r#"<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/><Default Extension="png" ContentType="image/png"/><Default Extension="gcode" ContentType="text/x.gcode"/></Types>"#;
const RELS: &str = r#"<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Target="/3D/3dmodel.model" Id="rel-1" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>"#;

/// A 3MF that slicers open with names and colours in place. `mid` is the middle of the plate.
pub fn threemf(t: &[Thing], mid: [f64; 2], extra: Vec<(&str, Vec<u8>)>) -> Vec<u8> {
    let mut colors: Vec<&str> = vec![]; for b in t.iter().flat_map(|t| &t.bodies) { if !colors.contains(&b.0.as_str()) { colors.push(&b.0); } }
    let (mut res, mut items, mut conf) = (String::new(), String::new(), String::from("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<config>\n")); let mut id = 1;
    res += "<basematerials id=\"1\">"; for c in &colors { res += &format!("<base name=\"{c}\" displaycolor=\"{}\"/>", c.to_uppercase()); } res += "</basematerials>";
    for x in t {
        let (mut comps, mut parts) = (String::new(), String::new());
        for (c, m) in &x.bodies {
            id += 1; let k = colors.iter().position(|q| q == c).unwrap_or(0);
            res += &format!("<object id=\"{id}\" type=\"model\" pid=\"1\" pindex=\"{k}\"><mesh><vertices>"); for v in &m.v { res += &format!("<vertex x=\"{:.5}\" y=\"{:.5}\" z=\"{:.5}\"/>", v[0], v[1], v[2]); } res += "</vertices><triangles>"; for t in &m.t { res += &format!("<triangle v1=\"{}\" v2=\"{}\" v3=\"{}\"/>", t[0], t[1], t[2]); } res += "</triangles></mesh></object>";
            comps += &format!("<component objectid=\"{id}\"/>"); parts += &format!("    <part id=\"{id}\" subtype=\"normal_part\"><metadata key=\"name\" value=\"{} {}\"/><metadata key=\"extruder\" value=\"{}\"/></part>\n", esc(&x.name), k + 1, k + 1);
        }
        id += 1; res += &format!("<object id=\"{id}\" type=\"model\"><components>{comps}</components></object>"); items += &format!("<item objectid=\"{id}\" transform=\"1 0 0 0 1 0 0 0 1 {} {} 0\"/>", mid[0], mid[1]);
        conf += &format!("  <object id=\"{id}\"><metadata key=\"name\" value=\"{}\"/><metadata key=\"extruder\" value=\"1\"/>\n{parts}  </object>\n", esc(&x.name));
    }
    conf += "</config>";
    let model = format!("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<model unit=\"millimeter\" xml:lang=\"en-US\" xmlns=\"http://schemas.microsoft.com/3dmanufacturing/core/2015/02\"><metadata name=\"Application\">Maker</metadata><resources>{res}</resources><build>{items}</build></model>");
    let mut f = vec![("[Content_Types].xml", TYPES.as_bytes().to_vec()), ("_rels/.rels", RELS.as_bytes().to_vec()), ("3D/3dmodel.model", model.into_bytes()), ("Metadata/model_settings.config", conf.into_bytes())];
    f.extend(extra); io::zip(&f)
}
/// Flat outline of a thing seen from above, for shadows and distances.
pub fn footprint(m: &Mesh) -> flat::Shapes { flat::clean(&m.t.iter().map(|t| t.map(|i| [m.v[i as usize][0], m.v[i as usize][1]]).to_vec()).filter(|r| flat::area(r) > 1e-9).collect::<Vec<_>>()) }
