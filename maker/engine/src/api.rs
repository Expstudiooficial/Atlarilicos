//! One door for the screens: a name and JSON in, JSON and a block of bytes out.
use crate::mesh::Mesh;
use crate::part::Part;
use crate::project::{self, Project};
use crate::slice::{self, Settings};
use crate::{gcode, io, part, ready};
use serde_json::{json, Map, Value};
use std::collections::HashMap;

#[derive(Default)]
pub struct Engine { made: HashMap<String, Mesh>, things: Vec<project::Thing>, layers: Vec<slice::Layer>, set: Settings, machine: gcode::Machine, cost: gcode::Cost, code: String, pub bytes: Vec<u8>, pub input: Vec<u8> }

fn key(p: &Part) -> String { serde_json::to_string(&(&p.kind, &p.p, &p.mods)).unwrap_or_default() }

impl Engine {
    fn local(&mut self, p: &Part) -> Result<Mesh, String> {
        let k = key(p); if let Some(m) = self.made.get(&k) { return Ok(m.clone()); }
        let m = p.local(&|_| None)?; if self.made.len() > 160 { self.made.clear(); } self.made.insert(k, m.clone()); Ok(m)
    }
    fn screen(&mut self, m: &Mesh) { self.bytes = m.for_screen().iter().flat_map(|f| f.to_le_bytes()).collect(); }
    fn build(&mut self, p: &Project) -> Vec<project::Note> { let mut me = std::mem::take(self); let (t, n) = project::build(p, &mut |q| me.local(q)); *self = me; self.things = t; n }

    pub fn call(&mut self, name: &str, v: Value) -> Result<Value, String> {
        self.bytes.clear(); let doc = |v: &Value| serde_json::from_value::<Project>(v["project"].clone()).map_err(|e| format!("This project is damaged. ({e})"));
        match name {
            "catalog" => Ok(json!({"shapes": part::catalog(), "mods": part::mods(), "ideas": ready::catalog(), "printers": gcode::PRINTERS, "materials": gcode::MATERIALS, "settings": Settings::default(), "machine": gcode::Machine::default(), "version": env!("CARGO_PKG_VERSION")})),
            "idea" => { let empty = Map::new(); Ok(json!({"parts": ready::make(v["id"].as_str().unwrap_or(""), v["p"].as_object().unwrap_or(&empty))?})) }
            // The skin of one part, for the screen.
            "part" => { let p: Part = serde_json::from_value(v["part"].clone()).map_err(|e| e.to_string())?; let m = self.local(&p)?; self.screen(&m); Ok(json!({"bounds": m.bounds(), "triangles": m.t.len()})) }
            // The finished things, with everything cut and joined.
            "build" => {
                let p = doc(&v)?; let mut n = self.build(&p); let bed = v["bed"].as_array().map(|b| [0, 1, 2].map(|i| b.get(i).and_then(|x| x.as_f64()).unwrap_or(256.0))).unwrap_or([256.0; 3]); n.extend(project::check(&self.things, bed));
                let (mut out, mut list) = (vec![], vec![]); for t in &self.things { for (c, m) in &t.bodies { let f = m.for_screen(); list.push(json!({"group": t.group, "name": t.name, "color": c, "at": out.len(), "size": f.len() * 4, "bounds": m.bounds(), "volume": m.volume(), "triangles": m.t.len()})); out.extend(f.iter().flat_map(|f| f.to_le_bytes())); } } self.bytes = out; Ok(json!({"bodies": list, "notes": n}))
            }
            "arrange" => {
                let p = doc(&v)?; self.build(&p); let bed = v["bed"].as_array().map(|b| [0, 1, 2].map(|i| b.get(i).and_then(|x| x.as_f64()).unwrap_or(256.0))).unwrap_or([256.0; 3]);
                let mut b = vec![]; for t in &self.things { let mut m = Mesh::default(); for (_, q) in &t.bodies { m.append(q); } if let Some(q) = m.bounds() { b.push((t.group, q)); } } Ok(json!({"moves": project::arrange(&b, bed, 6.0), "low": b.iter().map(|(g, q)| json!([g, q[0][2]])).collect::<Vec<_>>()}))
            }
            "open" => { let d = std::mem::take(&mut self.input); let l = io::read(v["name"].as_str().unwrap_or(""), &d)?; self.add(l) }
            "slice" => {
                let p = doc(&v)?; let n = self.build(&p); self.set = serde_json::from_value(v["settings"].clone()).unwrap_or_default(); self.machine = serde_json::from_value(v["machine"].clone()).unwrap_or_default(); let mut m = project::merged(&self.things);
                // Everything below the plate stays out of the print.
                if m.bounds().is_some_and(|b| b[0][2] < -0.001) { let b = m.bounds().unwrap(); let w = (b[1][0] - b[0][0]).max(b[1][1] - b[0][1]) * 2.0 + 20.0; let low = crate::mesh::pull(&vec![vec![crate::flat::rect(w, w, 0.0)]], &crate::mesh::side(1000.0, 0.0, 0.0, false)).moved([(b[0][0] + b[1][0]) / 2.0, (b[0][1] + b[1][1]) / 2.0, -1000.0]); if let Ok(q) = crate::csg::cut(&m, &low) { m = q; } }
                let (l, f) = slice::slice(&m, &self.set); if l.is_empty() { return Err("There is nothing to print.".into()); } self.layers = l;
                let mut o = vec![]; let mut idx = vec![]; let mut c = 0u32; for l in &self.layers { idx.push(c); for p in &l.paths { let k = p.p.len(); let e = if p.closed { k } else { k - 1 }; for i in 0..e { let (a, b) = (p.p[i], p.p[(i + 1) % k]); for x in [a[0], a[1], b[0], b[1], l.z, p.width, l.h, p.kind as u8 as f64] { o.extend((x as f32).to_le_bytes()); } c += 1; } } } idx.push(c); self.bytes = o;
                let (code, why) = match gcode::write(&self.layers, &self.set, &self.machine) { Ok((g, c)) => { self.code = g; self.cost = c; (true, String::new()) } Err(e) => { self.code.clear(); (false, e) } };
                Ok(json!({"layers": idx, "heights": self.layers.iter().map(|l| l.z).collect::<Vec<_>>(), "found": f, "cost": self.cost, "ready": code, "why": why, "notes": n}))
            }
            // Files. `kind` is stl, obj, 3mf, gcode or print.
            "file" => {
                let kind = v["kind"].as_str().unwrap_or(""); let name = v["name"].as_str().unwrap_or("Maker"); if matches!(kind, "stl" | "obj" | "3mf") { let p = doc(&v)?; self.build(&p); if self.things.is_empty() { return Err("The plate is empty.".into()); } }
                let bed = gcode::printer(v["printer"].as_str().unwrap_or(&self.machine.printer)).bed; let mid = [bed[0] / 2.0, bed[1] / 2.0]; let png = io::from_base64(v["png"].as_str().unwrap_or(""));
                self.bytes = match kind { "stl" => io::stl(&project::merged(&self.things)), "obj" => io::obj(&project::merged(&self.things)), "3mf" => project::threemf(&self.things, mid, if png.is_empty() { vec![] } else { vec![("Metadata/plate_1.png", png)] }), "gcode" | "print" if self.code.is_empty() => return Err("Prepare the print first.".into()), "gcode" => self.code.clone().into_bytes(),
                    "print" => gcode::pack(&self.code, &[], &self.cost, &self.machine, name, &png), _ => return Err("Maker does not know this kind of file.".into()) }; Ok(json!({"size": self.bytes.len()}))
            }
            // A body as it is, so that it can be saved inside a project.
            "freeze" => { let p: Part = serde_json::from_value(v["part"].clone()).map_err(|e| e.to_string())?; let m = self.local(&p)?; Ok(json!({"v": io::to_base64(&m.v.iter().flatten().flat_map(|x| (*x as f32).to_le_bytes()).collect::<Vec<_>>()), "t": io::to_base64(&m.t.iter().flatten().flat_map(|x| x.to_le_bytes()).collect::<Vec<_>>())})) }
            _ => Err(format!("The engine does not know {name}.")),
        }
    }
    fn add(&mut self, l: Vec<(String, Option<String>, Mesh)>) -> Result<Value, String> {
        let mut out = vec![]; let all = l.iter().filter_map(|x| x.2.bounds()).reduce(|a, b| [[0, 1, 2].map(|i| a[0][i].min(b[0][i])), [0, 1, 2].map(|i| a[1][i].max(b[1][i]))]).ok_or("There is no shape in this file.")?; let mid = [(all[0][0] + all[1][0]) / 2.0, (all[0][1] + all[1][1]) / 2.0, all[0][2]];
        for (name, color, m) in l {
            let mut m = m.weld(1e-5); if m.open_edges() > 0 || m.volume() < 0.0 { m = m.repaired(); } let Some(b) = m.bounds() else { continue }; let c = [(b[0][0] + b[1][0]) / 2.0, (b[0][1] + b[1][1]) / 2.0, b[0][2]]; let m = m.moved([-c[0], -c[1], -c[2]]); let gaps = m.open_edges();
            let e = |d: Vec<u8>| io::to_base64(&d); out.push(json!({"name": name, "kind": "mesh", "color": color, "p": {"v": e(m.v.iter().flatten().flat_map(|x| (*x as f32).to_le_bytes()).collect()), "t": e(m.t.iter().flatten().flat_map(|x| x.to_le_bytes()).collect())}, "pos": [c[0] - mid[0], c[1] - mid[1], c[2] - mid[2]], "gaps": gaps, "triangles": m.t.len()}));
        }
        Ok(json!({"parts": out}))
    }
}
