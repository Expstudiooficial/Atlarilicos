//! What a Windows program says about itself. Files come from strangers, so every place in them is checked before it is read.
use serde::Serialize;
use std::{fs::File, io, os::unix::fs::FileExt};

#[derive(Serialize, Default, Debug, PartialEq)]
pub struct Info {
    /// "pc64", "pc32", "arm", "dos" or "" if this is no program.
    pub kind: &'static str, pub name: String, pub maker: String,
    /// Shows windows of its own, not just text.
    pub window: bool, pub dotnet: bool, pub installer: bool, pub library: bool, #[serde(skip)] pub icon: Vec<u8> }

struct Src<'a> { f: &'a File, size: u64 }
impl Src<'_> {
    fn get(&self, at: u64, n: usize) -> Option<Vec<u8>> { if n > 16 << 20 || at.checked_add(n as u64)? > self.size { return None; } let mut b = vec![0; n]; self.f.read_exact_at(&mut b, at).ok()?; Some(b) }
}
fn u16_(b: &[u8], i: usize) -> Option<u16> { Some(u16::from_le_bytes(b.get(i..i.checked_add(2)?)?.try_into().ok()?)) }
fn u32_(b: &[u8], i: usize) -> Option<u32> { Some(u32::from_le_bytes(b.get(i..i.checked_add(4)?)?.try_into().ok()?)) }

pub fn look(f: &File) -> io::Result<Info> { let s = Src { f, size: f.metadata()?.len() }; Ok(read(&s).unwrap_or_default()) }

fn read(s: &Src) -> Option<Info> {
    let dos = s.get(0, 64)?; if &dos[..2] != b"MZ" { return None; } let mut i = Info { kind: "dos", ..Default::default() };
    let at = u32_(&dos, 60)? as u64; let Some(h) = s.get(at, 24) else { return Some(i) }; if &h[..4] != b"PE\0\0" { return Some(i); }
    i.kind = match u16_(&h, 4)? { 0x8664 => "pc64", 0x14c => "pc32", 0xaa64 | 0x1c0 | 0x1c4 => "arm", _ => "dos" }; i.library = u16_(&h, 22)? & 0x2000 != 0;
    let (count, size) = (u16_(&h, 6)? as usize, u16_(&h, 20)? as usize); let o = s.get(at + 24, size)?; let big = u16_(&o, 0)? == 0x20b; i.window = u16_(&o, 68)? == 2;
    let dirs = if big { 112 } else { 96 }; let dir = |n: usize| Some((u32_(&o, dirs + n * 8)?, u32_(&o, dirs + n * 8 + 4)?)); i.dotnet = dir(14).is_some_and(|d| d.0 != 0);
    let t = s.get(at + 24 + size as u64, count.min(96) * 40)?; let parts: Vec<[u32; 4]> = t.chunks_exact(40).filter_map(|c| Some([u32_(c, 12)?, u32_(c, 8)?.max(u32_(c, 16)?), u32_(c, 20)?, u32_(c, 16)?])).collect();
    // Places in memory become places in the file.
    let place = |v: u32| parts.iter().find(|p| v >= p[0] && v - p[0] < p[1].min(p[3])).map(|p| p[2] as u64 + (v - p[0]) as u64);
    if let Some((v, n)) = dir(2).filter(|d| d.0 != 0) && let Some(at) = place(v) && let Some(r) = s.get(at, (n as usize).min(16 << 20)).or_else(|| s.get(at, s.size.saturating_sub(at).min(16 << 20) as usize)) {
        let blob = |e: usize| -> Option<Vec<u8>> { s.get(place(u32_(&r, e)?)?, u32_(&r, e + 4)? as usize) };
        if let Some(e) = find(&r, 16, None) && let Some(b) = blob(e) { let w = |k: &str| word(&b, k).unwrap_or_default(); i.name = Some(w("ProductName")).filter(|x| !x.is_empty()).unwrap_or_else(|| w("FileDescription")); i.maker = w("CompanyName"); let l = (w("FileDescription") + &w("OriginalFilename") + &i.name).to_lowercase(); i.installer = ["setup", "install"].iter().any(|x| l.contains(x)); }
        if let Some(g) = find(&r, 14, None).and_then(blob) { i.icon = icon(&g, |id| blob(find(&r, 3, Some(id as u32))?)).unwrap_or_default(); }
    }
    Some(i)
}
/// The place of the first entry of a kind in the tree of resources, or of the one with this number.
fn find(r: &[u8], kind: u32, id: Option<u32>) -> Option<usize> {
    let list = |at: usize| -> Option<Vec<(u32, u32)>> { let n = u16_(r, at + 12)? as usize + u16_(r, at + 14)? as usize; (0..n.min(4096)).map(|k| Some((u32_(r, at + 16 + k * 8)?, u32_(r, at + 20 + k * 8)?))).collect() }; const DOWN: u32 = 0x8000_0000;
    let a = list(0)?.into_iter().find(|e| e.0 == kind)?.1; let b = list((a & !DOWN) as usize)?.into_iter().find(|e| id.is_none_or(|i| e.0 == i))?.1; if b & DOWN == 0 { return Some(b as usize); }
    let c = list((b & !DOWN) as usize)?.first()?.1; if c & DOWN != 0 { None } else { Some(c as usize) }
}
/// A line from the block with the program's name and version.
fn word(b: &[u8], key: &str) -> Option<String> {
    let k: Vec<u8> = key.encode_utf16().chain([0]).flat_map(u16::to_le_bytes).collect(); let mut at = b.windows(k.len()).position(|w| w == k)? + k.len(); at = (at + 3) & !3;
    let v: Vec<u16> = b.get(at..)?.chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).take_while(|&c| c != 0).take(120).collect(); Some(String::from_utf16_lossy(&v).chars().filter(|c| !c.is_control()).collect::<String>().trim().to_string())
}
/// The biggest picture of an icon as an .ico file of its own.
fn icon(g: &[u8], get: impl Fn(u16) -> Option<Vec<u8>>) -> Option<Vec<u8>> {
    let n = u16_(g, 4)? as usize; let mut e: Vec<&[u8]> = g.get(6..)?.chunks_exact(14).take(n).collect(); e.sort_by_key(|c| std::cmp::Reverse((if c[0] == 0 { 256 } else { c[0] as u32 }, u16::from_le_bytes([c[6], c[7]]))));
    e.iter().find_map(|c| { let d = get(u16_(c, 12)?)?; if d.starts_with(b"\x89PNG") { return Some(d); } let mut o = vec![0, 0, 1, 0, 1, 0]; o.extend(&c[..8]); o.extend((d.len() as u32).to_le_bytes()); o.extend(22u32.to_le_bytes()); o.extend(d); Some(o) })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    fn of(b: &[u8]) -> Info { let p = std::env::temp_dir().join(format!("porthole-{}-{:p}", std::process::id(), b)); File::create(&p).unwrap().write_all(b).unwrap(); let i = look(&File::open(&p).unwrap()).unwrap(); std::fs::remove_file(p).unwrap(); i }
    /// The smallest file that still counts as a 64-bit program with a window, and holds a name and an icon.
    fn made() -> Vec<u8> {
        let mut b = vec![0; 0x200]; b[..2].copy_from_slice(b"MZ"); b[60] = 0x40; b[0x40..0x44].copy_from_slice(b"PE\0\0"); b[0x44..0x48].copy_from_slice(&[0x64, 0x86, 1, 0]); b[0x54] = 240; b[0x58..0x5a].copy_from_slice(&[0x0b, 2]); b[0x58 + 68] = 2;
        let d = 0x58 + 112 + 16; b[d + 1] = 0x10; b[d + 5] = 4; let s = 0x58 + 240; b[s + 8 + 1] = 4; b[s + 12 + 1] = 0x10; b[s + 16 + 1] = 4; b[s + 20 + 1] = 2;
        let mut r = vec![0u8; 0x400]; let w = |r: &mut Vec<u8>, at: usize, v: u32| r[at..at + 4].copy_from_slice(&v.to_le_bytes()); r[14] = 3;
        for (k, (kind, sub)) in [(3u32, 0x40u32), (14, 0x80), (16, 0xc0)].into_iter().enumerate() { w(&mut r, 16 + k * 8, kind); w(&mut r, 20 + k * 8, sub | 0x8000_0000); let (sub, leaf) = (sub as usize, 0x100 + k as u32 * 16); r[sub + 14] = 1; w(&mut r, sub + 16, 7); w(&mut r, sub + 20, (sub as u32 + 0x18) | 0x8000_0000); r[sub + 0x18 + 14] = 1; w(&mut r, sub + 0x18 + 20, leaf); w(&mut r, leaf as usize, 0x1000 + 0x200 + k as u32 * 0x80); w(&mut r, leaf as usize + 4, 0x80); }
        r[0x200..0x204].copy_from_slice(b"\x89PNG"); r[0x280 + 2] = 1; r[0x280 + 4] = 1; r[0x280 + 6 + 12] = 7; let t: Vec<u8> = "ProductName\0Tiny Setup\0".encode_utf16().flat_map(u16::to_le_bytes).collect(); r[0x300..0x300 + t.len()].copy_from_slice(&t); b.extend(r); b
    }
    #[test] fn a_program_is_understood() { let i = of(&made()); assert_eq!((i.kind, i.window, i.name.as_str(), i.installer, i.dotnet), ("pc64", true, "Tiny Setup", true, false)); assert!(i.icon.starts_with(b"\x89PNG")); }
    #[test] fn other_files_are_not_programs() { for b in [&b""[..], b"MZ", b"hello there, this is a text that is longer than the sixty four bytes it takes"] { assert_eq!(of(b).kind, ""); } }
    #[test] fn broken_files_do_no_harm() { let g = made(); for n in 0..g.len() { for v in [0xff, 0x80, 0x7f] { let mut b = g.clone(); b[n] = v; if n % 7 == 0 { b.truncate(n.max(64)); } let mut c = std::io::Cursor::new(b); let p = std::env::temp_dir().join(format!("porthole-x-{}", std::process::id())); let mut f = File::create(&p).unwrap(); std::io::copy(&mut c, &mut f).unwrap(); let _ = look(&File::open(&p).unwrap()); } } }
}
