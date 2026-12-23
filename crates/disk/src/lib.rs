//! Puts a system image into a bootable Android disk: a GPT disk holding a "super" partition, which holds the
//! real partitions (system, vendor and so on) described by Android's logical partition metadata.
use sha2::{Digest, Sha256};
use std::fs::File;
use std::io::{self, Read, Seek, SeekFrom, Write};

const SECTOR: u64 = 512;
const GEOMETRY: u32 = 0x616c4467;
const HEADER: u32 = 0x414C5030;

fn bad(m: impl Into<String>) -> io::Error { io::Error::new(io::ErrorKind::InvalidData, m.into()) }
fn u32_at(b: &[u8], o: usize) -> io::Result<u32> { b.get(o..o + 4).map(|v| u32::from_le_bytes(v.try_into().unwrap())).ok_or_else(|| bad("The disk ends too early")) }
fn u64_at(b: &[u8], o: usize) -> io::Result<u64> { b.get(o..o + 8).map(|v| u64::from_le_bytes(v.try_into().unwrap())).ok_or_else(|| bad("The disk ends too early")) }
fn text(b: &[u8]) -> String { b.iter().take_while(|c| **c != 0).map(|c| *c as char).collect() }
fn read<R: Read + Seek>(f: &mut R, at: u64, len: usize) -> io::Result<Vec<u8>> { let mut b = vec![0; len]; f.seek(SeekFrom::Start(at))?; f.read_exact(&mut b)?; Ok(b) }
const fn up(v: u64, to: u64) -> u64 { v.div_ceil(to) * to }

/// The partitions of a GPT disk: name, first byte, length.
pub fn gpt<R: Read + Seek>(f: &mut R) -> io::Result<Vec<(String, u64, u64)>> {
    let h = read(f, SECTOR, 512)?;
    if &h[..8] != b"EFI PART" { return Err(bad("Not a GPT disk")); }
    let (at, n, size) = (u64_at(&h, 72)? * SECTOR, u32_at(&h, 80)? as usize, u32_at(&h, 84)? as usize);
    if n > 1024 || !(128..=4096).contains(&size) { return Err(bad("The partition table is damaged")); }
    let t = read(f, at, n * size)?;
    t.chunks(size).filter(|e| e[..16] != [0; 16]).map(|e| {
        let (a, b) = (u64_at(e, 32)?, u64_at(e, 40)?);
        if b < a { return Err(bad("The partition table is damaged")); }
        Ok((e[56..128].chunks(2).map(|c| c[0]).take_while(|c| *c != 0).map(char::from).collect(), a * SECTOR, (b - a + 1) * SECTOR))
    }).collect()
}

#[derive(Clone, Debug)]
pub struct Partition { pub name: String, pub attributes: u32, pub group: u32, /** Where the pieces lie inside super: first byte, length. */ pub pieces: Vec<(u64, u64)> }
impl Partition { pub fn len(&self) -> u64 { self.pieces.iter().map(|p| p.1).sum() } pub fn is_empty(&self) -> bool { self.len() == 0 } }

pub struct Super { pub base: u64, pub size: u64, pub partitions: Vec<Partition>, first: u64, align: u64, meta_max: u64, slots: u64, header: Vec<u8>, groups: Vec<u8>, devices: Vec<u8>, counts: (u32, u32) }

impl Super {
    pub fn open<R: Read + Seek>(f: &mut R, base: u64, size: u64) -> io::Result<Super> {
        let g = read(f, base + 4096, 4096)?;
        if u32_at(&g, 0)? != GEOMETRY { return Err(bad("No Android partitions found")); }
        let (meta_max, slots) = (u32_at(&g, 40)? as u64, u32_at(&g, 44)? as u64);
        if meta_max > 1 << 20 || slots == 0 || slots > 8 { return Err(bad("The partition details are damaged")); }
        let m = read(f, base + 12288, meta_max as usize)?;
        let hs = u32_at(&m, 8)? as usize;
        if u32_at(&m, 0)? != HEADER || !(128..=4096).contains(&hs) { return Err(bad("The partition details are damaged")); }
        let mut h = m[..hs].to_vec(); let sum = h[12..44].to_vec(); h[12..44].fill(0);
        if Sha256::digest(&h)[..] != sum[..] { return Err(bad("The partition details fail their check")); }
        let ts = u32_at(&m, 44)? as usize; let t = m.get(hs..hs + ts).ok_or_else(|| bad("The partition details are damaged"))?;
        if Sha256::digest(t)[..] != m[48..80] { return Err(bad("The partition tables fail their check")); }
        let table = |i: usize| -> io::Result<(Vec<u8>, usize, u32)> { let (o, n, s) = (u32_at(&m, 80 + i * 12)? as usize, u32_at(&m, 84 + i * 12)?, u32_at(&m, 88 + i * 12)? as usize); Ok((t.get(o..o + n as usize * s).ok_or_else(|| bad("The partition tables are damaged"))?.to_vec(), s, n)) };
        let (parts, ps, _) = table(0)?; let (extents, es, en) = table(1)?; let (groups, _, gn) = table(2)?; let (devices, _, dn) = table(3)?;
        if dn != 1 || ps < 52 || es < 24 { return Err(bad("This partition layout is not supported")); }
        let mut partitions = vec![];
        for p in parts.chunks(ps) {
            let (a, n) = (u32_at(p, 40)?, u32_at(p, 44)?); let mut pieces = vec![];
            if a as u64 + n as u64 > en as u64 { return Err(bad("The partition tables are damaged")); }
            for i in a..a + n { let e = &extents[i as usize * es..]; if u32_at(e, 8)? != 0 { return Err(bad("This partition layout is not supported")); } pieces.push((u64_at(e, 12)? * SECTOR, u64_at(e, 0)? * SECTOR)); }
            partitions.push(Partition { name: text(&p[..36]), attributes: u32_at(p, 36)?, group: u32_at(p, 48)?, pieces });
        }
        Ok(Super { base, size, partitions, first: u64_at(&devices, 0)? * SECTOR, align: (u32_at(&devices, 8)? as u64).max(4096), meta_max, slots, header: m[..hs].to_vec(), groups, devices, counts: (gn, dn) })
    }

    /// The metadata block for a new set of partitions.
    fn describe(&self, parts: &[Partition]) -> io::Result<Vec<u8>> {
        let (mut p, mut e, mut n) = (vec![], vec![], 0u32);
        for x in parts {
            let mut name = [0u8; 36]; name[..x.name.len()].copy_from_slice(x.name.as_bytes()); p.extend(name);
            for v in [x.attributes, n, x.pieces.len() as u32, x.group] { p.extend(v.to_le_bytes()); }
            for (at, len) in &x.pieces { e.extend((len / SECTOR).to_le_bytes()); e.extend(0u32.to_le_bytes()); e.extend((at / SECTOR).to_le_bytes()); e.extend(0u32.to_le_bytes()); n += 1; }
        }
        let mut h = self.header.clone(); let mut tables = vec![];
        for (i, (t, count, size)) in [(&p, parts.len() as u32, 52), (&e, n, 24), (&self.groups, self.counts.0, 48u32), (&self.devices, self.counts.1, 64)].into_iter().enumerate() {
            for (j, v) in [tables.len() as u32, count, size].into_iter().enumerate() { h[80 + i * 12 + j * 4..][..4].copy_from_slice(&v.to_le_bytes()); }
            tables.extend(t);
        }
        h[44..48].copy_from_slice(&(tables.len() as u32).to_le_bytes()); h[48..80].copy_from_slice(&Sha256::digest(&tables)); h[12..44].fill(0);
        let sum = Sha256::digest(&h); h[12..44].copy_from_slice(&sum);
        h.extend(tables);
        if h.len() as u64 > self.meta_max { return Err(bad("Too many partitions")); }
        h.resize(self.meta_max as usize, 0); Ok(h)
    }
}

/// Copies, leaving holes where the source is empty so the result takes less room.
fn copy<R: Read + Seek>(from: &mut R, at: u64, len: u64, to: &mut File, dest: u64, step: &mut dyn FnMut(u64)) -> io::Result<()> {
    let mut buf = vec![0u8; 1 << 20]; let mut done = 0; from.seek(SeekFrom::Start(at))?;
    while done < len {
        let n = (len - done).min(buf.len() as u64) as usize; from.read_exact(&mut buf[..n])?;
        if buf[..n].iter().any(|b| *b != 0) { to.seek(SeekFrom::Start(dest + done))?; to.write_all(&buf[..n])?; }
        done += n as u64; step(n as u64);
    }
    Ok(())
}

/// Writes `out`: the disk `base` with its system replaced by `system`. `drop` names partitions the new system
/// already contains. `step` gets (bytes done, bytes in total).
pub fn install<S: Read + Seek>(base: &mut File, system: &mut S, drop: &[&str], out: &mut File, step: &mut dyn FnMut(u64, u64)) -> io::Result<()> {
    let table = gpt(base)?; let total = base.metadata()?.len();
    let (_, at, size) = table.iter().find(|p| p.0 == "super").ok_or_else(|| bad("This disk has no super partition"))?.clone();
    let old = Super::open(base, at, size)?; let len = system.seek(SeekFrom::End(0))?;
    if !old.partitions.iter().any(|p| p.name == "system") { return Err(bad("This disk has no system partition")); }
    let mut next = old.first; let mut new = vec![];
    for p in &old.partitions {
        let mut q = p.clone(); let l = if p.name == "system" { up(len, 4096) } else if drop.contains(&p.name.as_str()) { 0 } else { p.len() };
        q.pieces = if l == 0 { vec![] } else { vec![(next, l)] }; next = up(next + l, old.align); new.push(q);
    }
    if next > old.size { return Err(bad(format!("The system is too big for this disk by {} MB", (next - old.size) >> 20))); }
    let meta = old.describe(&new)?;
    out.set_len(total)?;
    let whole = at + (total - at - size) + new.iter().map(|p| p.len()).sum::<u64>(); let mut done = 0; let mut tick = |n: u64| { done += n; step(done, whole) };
    copy(base, 0, at, out, 0, &mut tick)?;
    copy(base, at + size, total - at - size, out, at + size, &mut tick)?;
    let geometry = read(base, at, 12288)?; out.seek(SeekFrom::Start(at))?; out.write_all(&geometry)?;
    for _ in 0..old.slots * 2 { out.write_all(&meta)?; }
    for (p, q) in old.partitions.iter().zip(&new) {
        let Some(&(to, l)) = q.pieces.first() else { continue };
        if p.name == "system" { copy(system, 0, len, out, at + to, &mut tick)?; tick(l - len); continue; }
        let mut o = 0; for (from, n) in &p.pieces { copy(base, at + from, *n, out, at + to + o, &mut tick)?; o += n; }
    }
    // The signature belongs to the system that was replaced, so tell the boot check to skip it, as any custom system does.
    if let Some((_, v, _)) = table.iter().find(|p| p.0 == "vbmeta") { let h = read(base, *v, 4)?; if h == b"AVB0" { out.seek(SeekFrom::Start(v + 120))?; out.write_all(&3u32.to_be_bytes())?; } }
    out.sync_all()
}
