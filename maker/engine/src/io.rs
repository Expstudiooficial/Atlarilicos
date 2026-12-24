//! Files: STL, OBJ, 3MF, and the small zip archives 3MF is made of.
use crate::mesh::Mesh;
use std::io::{Read, Write};

const B64: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
pub fn to_base64(d: &[u8]) -> String {
    let mut o = String::with_capacity(d.len() * 4 / 3 + 4);
    for c in d.chunks(3) { let n = (c[0] as u32) << 16 | (*c.get(1).unwrap_or(&0) as u32) << 8 | *c.get(2).unwrap_or(&0) as u32; for i in 0..4 { o.push(if i <= c.len() { B64[(n >> (18 - 6 * i) & 63) as usize] as char } else { '=' }); } }
    o
}
pub fn from_base64(s: &str) -> Vec<u8> {
    let (mut o, mut n, mut b) = (vec![], 0u32, 0);
    for c in s.bytes() { let v = match c { b'A'..=b'Z' => c - 65, b'a'..=b'z' => c - 71, b'0'..=b'9' => c + 4, b'+' => 62, b'/' => 63, _ => continue }; n = n << 6 | v as u32; b += 6; if b >= 8 { b -= 8; o.push((n >> b) as u8); n &= (1 << b) - 1; } }
    o
}
pub fn floats(s: &str) -> Vec<f32> { from_base64(s).chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect() }
pub fn ints(s: &str) -> Vec<u32> { from_base64(s).chunks_exact(4).map(|c| u32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect() }

pub fn stl(m: &Mesh) -> Vec<u8> {
    let mut o = vec![0u8; 80]; o[..13].copy_from_slice(b"Made in Maker"); o.extend((m.t.len() as u32).to_le_bytes());
    for t in &m.t { let [a, b, c] = t.map(|i| m.v[i as usize]); let n = crate::mesh::unit(crate::mesh::cross(crate::mesh::sub(b, a), crate::mesh::sub(c, a))); for p in [n, a, b, c] { for x in p { o.extend((x as f32).to_le_bytes()); } } o.extend([0, 0]); }
    o
}
pub fn obj(m: &Mesh) -> Vec<u8> {
    let mut s = String::from("# Made in Maker\n");
    for v in &m.v { s += &format!("v {:.5} {:.5} {:.5}\n", v[0], v[1], v[2]); } for t in &m.t { s += &format!("f {} {} {}\n", t[0] + 1, t[1] + 1, t[2] + 1); }
    s.into_bytes()
}

/// Reads a file into separate bodies: name, colour, triangles.
pub fn read(name: &str, d: &[u8]) -> Result<Vec<(String, Option<String>, Mesh)>, String> {
    let ext = name.rsplit('.').next().unwrap_or("").to_lowercase(); let base = name.rsplit(['/', '\\']).next().unwrap_or(name).to_string(); let base = base.rsplit_once('.').map(|x| x.0.to_string()).unwrap_or(base);
    let one = |m: Mesh| if m.t.is_empty() { Err("There is no shape in this file.".to_string()) } else { Ok(vec![(base.clone(), None, m)]) };
    match ext.as_str() {
        "stl" => one(read_stl(d)?), "obj" => one(read_obj(&String::from_utf8_lossy(d))), "3mf" => read_3mf(d),
        _ => Err("Maker opens STL, OBJ and 3MF files.".into()),
    }
}
fn read_stl(d: &[u8]) -> Result<Mesh, String> {
    let mut m = Mesh::default(); let n = if d.len() >= 84 { u32::from_le_bytes([d[80], d[81], d[82], d[83]]) as usize } else { 0 };
    if d.len() >= 84 && n > 0 && n.checked_mul(50).is_some_and(|l| d.len() >= 84 + l) {
        for i in 0..n { let r = &d[84 + i * 50 + 12..]; let k = m.v.len() as u32; for j in 0..3 { m.v.push([0, 1, 2].map(|a| { let o = (j * 3 + a) * 4; f32::from_le_bytes([r[o], r[o + 1], r[o + 2], r[o + 3]]) as f64 })); } m.t.push([k, k + 1, k + 2]); }
    } else {
        let s = String::from_utf8_lossy(d); if !s.contains("vertex") { return Err("This STL file is damaged.".into()); }
        for l in s.lines() { let l = l.trim(); if let Some(r) = l.strip_prefix("vertex") { let v: Vec<f64> = r.split_whitespace().filter_map(|x| x.parse().ok()).collect(); if v.len() == 3 { m.v.push([v[0], v[1], v[2]]); if m.v.len() % 3 == 0 { let k = m.v.len() as u32; m.t.push([k - 3, k - 2, k - 1]); } } } }
    }
    if m.v.iter().flatten().any(|x| !x.is_finite()) { return Err("This STL file is damaged.".into()); }
    Ok(m)
}
fn read_obj(s: &str) -> Mesh {
    let mut m = Mesh::default();
    for l in s.lines() {
        let mut w = l.split_whitespace();
        match w.next() {
            Some("v") => { let v: Vec<f64> = w.take(3).filter_map(|x| x.parse().ok()).collect(); if v.len() == 3 { m.v.push([v[0], v[1], v[2]]); } }
            Some("f") => { let f: Vec<u32> = w.filter_map(|x| x.split('/').next()?.parse::<i64>().ok()).filter_map(|i| { let k = if i < 0 { m.v.len() as i64 + i } else { i - 1 }; (k >= 0 && (k as usize) < m.v.len()).then_some(k as u32) }).collect(); for i in 1..f.len().saturating_sub(1) { m.t.push([f[0], f[i], f[i + 1]]); } }
            _ => {}
        }
    }
    m
}

fn attr<'a>(tag: &'a str, k: &str) -> Option<&'a str> {
    let mut at = 0;
    while let Some(i) = tag[at..].find(k) { let i = at + i; let e = i + k.len(); if (i == 0 || tag.as_bytes()[i - 1].is_ascii_whitespace()) && tag[e..].starts_with("=\"") { let r = &tag[e + 2..]; return r.find('"').map(|j| &r[..j]); } at = e; }
    None
}
fn tags(x: &str) -> impl Iterator<Item = &str> { x.split('<').skip(1).filter_map(|t| t.split_once('>').map(|t| t.0)) }

fn read_3mf(d: &[u8]) -> Result<Vec<(String, Option<String>, Mesh)>, String> {
    use std::collections::HashMap;
    type M = [f64; 12]; const ID: M = [1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0];
    let files = unzip(d)?; let mut objs: HashMap<(String, u32), (Mesh, Vec<(String, u32, M)>, String)> = HashMap::new(); let mut items: Vec<(String, u32, M)> = vec![];
    let mat = |t: Option<&str>| -> M { let v: Vec<f64> = t.unwrap_or("").split_whitespace().filter_map(|x| x.parse().ok()).collect(); v.try_into().unwrap_or(ID) };
    let mut unit = 1.0;
    for (f, data) in &files {
        if !f.ends_with(".model") { continue; } let x = String::from_utf8_lossy(data); let me = f.trim_start_matches('/').to_string(); let mut cur: Option<u32> = None; let root = !me.to_lowercase().contains("/objects/");
        for t in tags(&x) {
            let n = t.split([' ', '/', '\n', '\r', '\t']).next().unwrap_or(""); let id = |k| attr(t, k).and_then(|v| v.parse::<u32>().ok());
            match n {
                "model" if root => unit = match attr(t, "unit") { Some("inch") => 25.4, Some("centimeter") => 10.0, Some("meter") => 1000.0, Some("micron") => 0.001, Some("foot") => 304.8, _ => 1.0 },
                "object" => { cur = id("id"); if let Some(c) = cur { objs.insert((me.clone(), c), (Mesh::default(), vec![], attr(t, "name").unwrap_or("").to_string())); } }
                "vertex" => if let Some(o) = cur.and_then(|c| objs.get_mut(&(me.clone(), c))) { let g = |k| attr(t, k).and_then(|v| v.parse::<f64>().ok()).filter(|v| v.is_finite()).unwrap_or(0.0); o.0.v.push([g("x"), g("y"), g("z")]); },
                "triangle" => if let (Some(o), Some(a), Some(b), Some(c)) = (cur.and_then(|c| objs.get_mut(&(me.clone(), c))), id("v1"), id("v2"), id("v3")) { let n = o.0.v.len() as u32; if a < n && b < n && c < n { o.0.t.push([a, b, c]); } },
                "component" => if let (Some(o), Some(i)) = (cur.and_then(|c| objs.get_mut(&(me.clone(), c))), id("objectid")) { let p = attr(t, "p:path").map(|p| p.trim_start_matches('/').to_string()).unwrap_or(me.clone()); o.1.push((p, i, mat(attr(t, "transform")))); },
                "item" if root => if let Some(i) = id("objectid") { let p = attr(t, "p:path").map(|p| p.trim_start_matches('/').to_string()).unwrap_or(me.clone()); items.push((p, i, mat(attr(t, "transform")))); },
                _ => {}
            }
        }
    }
    let put = |m: &Mesh, t: &M| Mesh { v: m.v.iter().map(|p| [0, 1, 2].map(|i| p[0] * t[i] + p[1] * t[3 + i] + p[2] * t[6 + i] + t[9 + i])).collect(), t: m.t.clone() };
    fn flat(o: &HashMap<(String, u32), (Mesh, Vec<(String, u32, M)>, String)>, k: &(String, u32), put: &dyn Fn(&Mesh, &M) -> Mesh, deep: u32) -> Mesh { let Some((m, c, _)) = o.get(k) else { return Mesh::default() }; let mut r = m.clone(); if deep < 8 { for (p, i, t) in c { r.append(&put(&flat(o, &(p.clone(), *i), put, deep + 1), t)); } } r }
    let mut out = vec![];
    for (p, i, t) in items.iter().take(500) { let k = (p.clone(), *i); let mut m = put(&flat(&objs, &k, &put, 0), t); if unit != 1.0 { for v in m.v.iter_mut().flatten() { *v *= unit; } } if !m.t.is_empty() { out.push((objs.get(&k).map(|o| o.2.clone()).filter(|n| !n.is_empty()).unwrap_or("Part".into()), None, m)); } }
    if out.is_empty() { Err("There is no shape in this 3MF file.".into()) } else { Ok(out) }
}

fn crc(d: &[u8]) -> u32 { let mut c = flate2::Crc::new(); c.update(d); c.sum() }
pub fn zip(files: &[(&str, Vec<u8>)]) -> Vec<u8> {
    let (mut o, mut dir) = (vec![], vec![]);
    for (n, d) in files {
        let mut e = flate2::write::DeflateEncoder::new(vec![], flate2::Compression::new(6)); let _ = e.write_all(d); let z = e.finish().unwrap_or_default(); let at = o.len() as u32;
        let mut h = vec![]; for x in [20u16, 0, 8, 0, 0x5a21] { h.extend(x.to_le_bytes()); } for x in [crc(d), z.len() as u32, d.len() as u32] { h.extend(x.to_le_bytes()); } h.extend((n.len() as u16).to_le_bytes()); h.extend(0u16.to_le_bytes());
        o.extend(b"PK\x03\x04"); o.extend(&h); o.extend(n.as_bytes()); o.extend(&z);
        dir.extend(b"PK\x01\x02"); dir.extend(20u16.to_le_bytes()); dir.extend(&h); dir.extend([0u8; 10]); dir.extend(at.to_le_bytes()); dir.extend(n.as_bytes());
    }
    let at = o.len() as u32; o.extend(&dir); o.extend(b"PK\x05\x06"); o.extend([0u8; 4]); for _ in 0..2 { o.extend((files.len() as u16).to_le_bytes()); } o.extend((dir.len() as u32).to_le_bytes()); o.extend(at.to_le_bytes()); o.extend([0u8; 2]); o
}
pub fn unzip(d: &[u8]) -> Result<Vec<(String, Vec<u8>)>, String> {
    let bad = || "This file is damaged.".to_string(); let u16_ = |i: usize| d.get(i..i + 2).map(|b| u16::from_le_bytes([b[0], b[1]]) as usize).ok_or_else(bad); let u32_ = |i: usize| d.get(i..i + 4).map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]]) as usize).ok_or_else(bad);
    let end = (0..=d.len().saturating_sub(22)).rev().take(70_000).find(|&i| d[i..].starts_with(b"PK\x05\x06")).ok_or_else(bad)?; let (n, mut at) = (u16_(end + 10)?, u32_(end + 16)?); let mut out = vec![]; let mut sum = 0usize;
    for _ in 0..n {
        if !d.get(at..).is_some_and(|s| s.starts_with(b"PK\x01\x02")) { return Err(bad()); }
        let (how, z, nl, xl, cl, lo) = (u16_(at + 10)?, u32_(at + 20)?, u16_(at + 28)?, u16_(at + 30)?, u16_(at + 32)?, u32_(at + 42)?); let name = String::from_utf8_lossy(d.get(at + 46..at + 46 + nl).ok_or_else(bad)?).to_string(); at += 46 + nl + xl + cl;
        let s = lo + 30 + u16_(lo + 26)? + u16_(lo + 28)?; let raw = d.get(s..s + z).ok_or_else(bad)?; let mut v = vec![];
        if how == 0 { v.extend(raw); } else { flate2::read::DeflateDecoder::new(raw).take(600_000_000).read_to_end(&mut v).map_err(|_| bad())?; } sum += v.len(); if sum > 900_000_000 { return Err("This file is too large.".into()); } out.push((name, v));
    }
    Ok(out)
}
