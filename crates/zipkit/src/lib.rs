//! ZIP and TAR, sized for a phone. Shared by Reef (looks inside APKs) and Harbor (archives).
//! Archives are untrusted input: every size is checked and no entry can escape its folder.
use flate2::{read::{DeflateDecoder, GzDecoder}, write::{DeflateEncoder, GzEncoder}, Compression, Crc};
use std::{fs::{self, File}, io::{self, BufReader, BufWriter, Read, Seek, SeekFrom, Take, Write}, path::{Component, Path, PathBuf}};

fn bad<T>(m: impl Into<String>) -> io::Result<T> { Err(io::Error::new(io::ErrorKind::InvalidData, m.into())) }
fn u16le(b: &[u8], i: usize) -> u64 { u16::from_le_bytes([b[i], b[i + 1]]) as u64 }
fn u32le(b: &[u8], i: usize) -> u64 { u32::from_le_bytes(b[i..i + 4].try_into().unwrap()) as u64 }
fn u64le(b: &[u8], i: usize) -> u64 { u64::from_le_bytes(b[i..i + 8].try_into().unwrap()) }

#[derive(Clone, Debug)]
pub struct Entry { pub name: String, pub size: u64, pub packed: u64, pub method: u16, pub crc: u32, pub time: u32, pub encrypted: bool, at: u64 }
impl Entry { pub fn is_dir(&self) -> bool { self.name.ends_with('/') } }

pub struct Zip { f: File, pub entries: Vec<Entry>, /// Bytes in front of the first entry. Normal archives have none.
    pub prefix: u64 }

impl Zip {
    pub fn open(path: &Path) -> io::Result<Zip> { Zip::new(File::open(path)?) }
    pub fn new(mut f: File) -> io::Result<Zip> {
        let len = f.metadata()?.len();
        let tail = len.min(65_557);
        f.seek(SeekFrom::Start(len - tail))?;
        let mut b = vec![0; tail as usize];
        f.read_exact(&mut b)?;
        let Some(e) = (0..b.len().saturating_sub(21)).rev().find(|&i| b[i..].starts_with(b"PK\x05\x06")) else { return bad("not a ZIP archive") };
        let (mut n, mut csize, mut coff) = (u16le(&b, e + 10), u32le(&b, e + 12), u32le(&b, e + 16));
        let mut end = len - tail + e as u64;
        if (n == 0xffff || csize == 0xffff_ffff || coff == 0xffff_ffff) && e >= 20 && b[e - 20..].starts_with(b"PK\x06\x07") {
            let at = u64le(&b, e - 12);
            if at.checked_add(56).is_none_or(|x| x > len) { return bad("damaged ZIP64 record"); }
            let mut z = [0; 56];
            f.seek(SeekFrom::Start(at))?; f.read_exact(&mut z)?;
            if &z[..4] != b"PK\x06\x06" { return bad("damaged ZIP64 record"); }
            (n, csize, coff, end) = (u64le(&z, 32), u64le(&z, 40), u64le(&z, 48), at);
        }
        if csize > end || coff > end { return bad("damaged ZIP directory"); }
        // Tolerate junk in front of the archive, as Android and most tools do.
        let shift = end - csize - coff.min(end - csize);
        f.seek(SeekFrom::Start(end - csize))?;
        let mut c = vec![0; csize as usize];
        f.read_exact(&mut c)?;
        let (mut entries, mut i, mut first) = (vec![], 0usize, u64::MAX);
        for _ in 0..n {
            if i + 46 > c.len() || &c[i..i + 4] != b"PK\x01\x02" { return bad("damaged ZIP directory"); }
            let (nl, xl, cl) = (u16le(&c, i + 28) as usize, u16le(&c, i + 30) as usize, u16le(&c, i + 32) as usize);
            if i + 46 + nl + xl + cl > c.len() { return bad("damaged ZIP directory"); }
            let (mut packed, mut size, mut at) = (u32le(&c, i + 20), u32le(&c, i + 24), u32le(&c, i + 42));
            let x = &c[i + 46 + nl..i + 46 + nl + xl];
            let mut k = 0;
            while k + 4 <= x.len() {
                let l = u16le(x, k + 2) as usize;
                if k + 4 + l > x.len() { break; }
                if u16le(x, k) == 1 {
                    let mut p = k + 4;
                    for v in [&mut size, &mut packed, &mut at] { if *v == 0xffff_ffff && p + 8 <= k + 4 + l { *v = u64le(x, p); p += 8; } }
                }
                k += 4 + l;
            }
            let at = at.saturating_add(shift);
            first = first.min(at);
            entries.push(Entry { name: String::from_utf8_lossy(&c[i + 46..i + 46 + nl]).into_owned(), size, packed, method: u16le(&c, i + 10) as u16, crc: u32le(&c, i + 16) as u32, time: u32le(&c, i + 12) as u32, encrypted: u16le(&c, i + 8) & 1 == 1, at });
            i += 46 + nl + xl + cl;
        }
        Ok(Zip { f, entries, prefix: if first == u64::MAX { 0 } else { first } })
    }
    /// Decompressed bytes of an entry, never more than it declares.
    pub fn reader(&mut self, e: &Entry) -> io::Result<Take<Box<dyn Read + '_>>> {
        if e.encrypted { return bad(format!("{} is password protected", e.name)); }
        let mut h = [0; 30];
        self.f.seek(SeekFrom::Start(e.at))?; self.f.read_exact(&mut h)?;
        if &h[..4] != b"PK\x03\x04" { return bad("damaged ZIP entry"); }
        self.f.seek(SeekFrom::Current((u16le(&h, 26) + u16le(&h, 28)) as i64))?;
        let raw = BufReader::new(&mut self.f).take(e.packed);
        let r: Box<dyn Read> = match e.method { 0 => Box::new(raw), 8 => Box::new(DeflateDecoder::new(raw)), m => return bad(format!("{} uses compression method {m}, which is not supported", e.name)) };
        Ok(r.take(e.size))
    }
    pub fn read(&mut self, e: &Entry, limit: u64) -> io::Result<Vec<u8>> {
        let mut v = Vec::new();
        self.reader(e)?.take(limit).read_to_end(&mut v)?;
        Ok(v)
    }
    pub fn find(&self, name: &str) -> Option<Entry> { self.entries.iter().find(|e| e.name == name).cloned() }
}

/// Where an archive entry may be written, or None if its name tries to leave `root`.
pub fn safe_join(root: &Path, name: &str) -> Option<PathBuf> {
    let mut p = root.to_path_buf();
    for c in Path::new(&name.replace('\\', "/")).components() {
        match c { Component::Normal(s) => p.push(s), Component::CurDir => {} , _ => return None }
    }
    (p != root).then_some(p)
}
/// Refuse to write through a symlink planted inside the destination.
fn no_links(root: &Path, p: &Path) -> io::Result<()> {
    let mut q = root.to_path_buf();
    for c in p.strip_prefix(root).unwrap_or(p).components() {
        q.push(c);
        if fs::symlink_metadata(&q).is_ok_and(|m| m.file_type().is_symlink()) { return bad("archive tries to write through a link"); }
    }
    Ok(())
}
fn write_entry(root: &Path, p: &Path, r: &mut dyn Read, crc: Option<(u32, u64)>, on: &mut dyn FnMut(u64) -> bool) -> io::Result<()> {
    no_links(root, p)?;
    if let Some(d) = p.parent() { fs::create_dir_all(d)?; }
    let mut out = File::options().write(true).create_new(true).open(p).map_err(|e| io::Error::new(e.kind(), format!("{}: {e}", p.display())))?;
    let (mut b, mut c, mut n) = (vec![0; 128 << 10], Crc::new(), 0u64);
    let res = loop {
        match r.read(&mut b) {
            Ok(0) => break Ok(()),
            Ok(k) => { c.update(&b[..k]); n += k as u64; if let Err(e) = out.write_all(&b[..k]) { break Err(e); } if !on(k as u64) { break Err(io::Error::new(io::ErrorKind::Interrupted, "stopped")); } }
            Err(e) => break Err(e),
        }
    };
    let res = res.and_then(|_| match crc { Some((want, size)) if want != c.sum() || n != size => bad(format!("{} is damaged in the archive", p.display())), _ => Ok(()) });
    if res.is_err() { let _ = fs::remove_file(p); }
    res
}

/// Extract .zip, .tar or .tar.gz into `dest`, which must not contain clashing files.
/// `on` gets the number of bytes just written and returns false to stop.
pub fn extract(archive: &Path, dest: &Path, mut on: impl FnMut(u64) -> bool) -> io::Result<u64> {
    fs::create_dir_all(dest)?;
    let mut magic = [0; 4];
    let got = File::open(archive)?.read(&mut magic)?;
    if magic[..got].starts_with(&[0x1f, 0x8b]) { return untar(BufReader::new(GzDecoder::new(BufReader::new(File::open(archive)?))), dest, &mut on); }
    if !magic.starts_with(b"PK") { return untar(BufReader::new(File::open(archive)?), dest, &mut on); }
    let mut z = Zip::open(archive)?;
    let mut n = 0;
    for e in z.entries.clone() {
        let Some(p) = safe_join(dest, &e.name) else { return bad(format!("unsafe path in archive: {}", e.name)) };
        if e.is_dir() { no_links(dest, &p)?; fs::create_dir_all(&p)?; continue; }
        write_entry(dest, &p, &mut z.reader(&e)?, Some((e.crc, e.size)), &mut on)?;
        n += 1;
    }
    Ok(n)
}
fn untar(mut r: impl Read, dest: &Path, on: &mut dyn FnMut(u64) -> bool) -> io::Result<u64> {
    let (mut n, mut long, mut seen) = (0, None::<String>, false);
    loop {
        let mut h = [0u8; 512];
        match r.read_exact(&mut h) { Err(e) if e.kind() == io::ErrorKind::UnexpectedEof && seen => return Ok(n), x => x? }
        if h.iter().all(|&b| b == 0) { return if seen { Ok(n) } else { bad("not an archive") }; }
        let text = |a: usize, l: usize| String::from_utf8_lossy(h[a..a + l].split(|&b| b == 0).next().unwrap_or(&[])).trim().to_string();
        let sum: u32 = h.iter().enumerate().map(|(i, &b)| if (148..156).contains(&i) { 32 } else { b as u32 }).sum();
        if u32::from_str_radix(text(148, 8).trim_matches(['\0', ' ']), 8) != Ok(sum) { return bad("not an archive, or damaged"); }
        seen = true;
        let size = if h[124] & 0x80 != 0 { h[128..136].iter().fold(0u64, |a, &b| a << 8 | b as u64) } else { u64::from_str_radix(&text(124, 12), 8).or_else(|_| bad("damaged TAR size"))? };
        let mut body = (&mut r).take(size);
        let name = long.take().unwrap_or_else(|| { let pre = if &h[257..262] == b"ustar" { text(345, 155) } else { String::new() }; if pre.is_empty() { text(0, 100) } else { format!("{pre}/{}", text(0, 100)) } });
        match h[156] {
            b'L' => { let mut v = vec![]; (&mut body).take(65536).read_to_end(&mut v)?; long = Some(String::from_utf8_lossy(&v).trim_end_matches('\0').to_string()); }
            b'x' => {
                let mut v = vec![]; (&mut body).take(65536).read_to_end(&mut v)?;
                long = String::from_utf8_lossy(&v).lines().find_map(|l| l.split_once(" path=").map(|x| x.1.to_string()));
            }
            t => {
                let p = safe_join(dest, &name);
                match (t, p) {
                    (b'5', Some(p)) => { no_links(dest, &p)?; fs::create_dir_all(p)?; }
                    (0 | b'0' | b'7', Some(p)) => { write_entry(dest, &p, &mut body, None, on)?; if fs::metadata(&p)?.len() != size { return bad("archive ends too early"); } n += 1; }
                    (0 | b'0' | b'7', None) => return bad(format!("unsafe path in archive: {name}")),
                    _ => {} // links and devices are skipped on purpose
                }
            }
        }
        io::copy(&mut body, &mut io::sink())?;
        io::copy(&mut (&mut r).take((512 - size % 512) % 512), &mut io::sink())?;
    }
}

fn walk(p: &Path, name: String, out: &mut Vec<(PathBuf, String, bool)>) -> io::Result<()> {
    let m = fs::symlink_metadata(p)?;
    if m.is_dir() {
        let mut kids: Vec<_> = fs::read_dir(p)?.collect::<Result<_, _>>()?;
        kids.sort_by_key(|k| k.file_name());
        out.push((p.into(), format!("{name}/"), true));
        for k in kids { walk(&k.path(), format!("{name}/{}", k.file_name().to_string_lossy()), out)?; }
    } else if m.is_file() { out.push((p.into(), name, false)); }
    Ok(())
}
/// Pack files and folders into a .zip or .tar.gz, chosen by `dest`'s name.
pub fn create(dest: &Path, sources: &[PathBuf], mut on: impl FnMut(u64) -> bool) -> io::Result<()> {
    let mut list = vec![];
    for s in sources { walk(s, s.file_name().unwrap_or_default().to_string_lossy().into_owned(), &mut list)?; }
    let part = dest.with_extension("part");
    let gz = dest.to_string_lossy().ends_with("gz");
    let r = if gz { make_tgz(&part, dest, &list, &mut on) } else { make_zip(&part, dest, &list, &mut on) };
    match r { Ok(()) => fs::rename(&part, dest), Err(e) => { let _ = fs::remove_file(&part); Err(e) } }
}
fn pump(p: &Path, mut w: impl FnMut(&[u8]) -> io::Result<()>, on: &mut dyn FnMut(u64) -> bool) -> io::Result<()> {
    let (mut f, mut b) = (File::open(p)?, vec![0; 128 << 10]);
    loop { let k = f.read(&mut b)?; if k == 0 { return Ok(()); } w(&b[..k])?; if !on(k as u64) { return Err(io::Error::new(io::ErrorKind::Interrupted, "stopped")); } }
}
fn make_zip(part: &Path, dest: &Path, list: &[(PathBuf, String, bool)], on: &mut dyn FnMut(u64) -> bool) -> io::Result<()> {
    let mut w = BufWriter::new(File::create(part)?);
    let (mut dir, mut at) = (vec![], 0u64);
    let mut count = 0u64;
    for (p, name, is_dir) in list {
        if p == dest || p == part { continue; }
        let mut crc = Crc::new();
        let head = |crc: u32, packed: u32, size: u32, m: u16| { let mut h = vec![]; h.extend(20u16.to_le_bytes()); h.extend(0x800u16.to_le_bytes()); h.extend(m.to_le_bytes()); h.extend(0x0021_0000u32.to_le_bytes()); h.extend(crc.to_le_bytes()); h.extend(packed.to_le_bytes()); h.extend(size.to_le_bytes()); h.extend((name.len() as u16).to_le_bytes()); h.extend(0u16.to_le_bytes()); h };
        let m: u16 = if *is_dir { 0 } else { 8 };
        w.write_all(b"PK\x03\x04")?; w.write_all(&head(0, 0, 0, m))?; w.write_all(name.as_bytes())?;
        let mut packed = 0;
        if !is_dir {
            let mut z = DeflateEncoder::new(&mut w, Compression::new(6));
            pump(p, |b| { crc.update(b); z.write_all(b) }, on)?;
            z.try_finish()?; packed = z.total_out();
        }
        let size = crc.amount() as u64;
        let size = if *is_dir { 0 } else { size.max(fs::metadata(p)?.len()) };
        if size >= u32::MAX as u64 || packed >= u32::MAX as u64 || at >= u32::MAX as u64 { return bad("ZIP files from Harbor are limited to 4 GB. Use .tar.gz for this one"); }
        let h = head(crc.sum(), packed as u32, size as u32, m);
        w.flush()?;
        let f = w.get_mut();
        f.seek(SeekFrom::Start(at + 4))?; f.write_all(&h)?; f.seek(SeekFrom::End(0))?;
        dir.extend(b"PK\x01\x02"); dir.extend(20u16.to_le_bytes()); dir.extend(&h); dir.extend([0; 10]); dir.extend((at as u32).to_le_bytes()); dir.extend(name.as_bytes());
        at += 30 + name.len() as u64 + packed; count += 1;
    }
    if count >= 0xffff { return bad("too many files for a ZIP. Use .tar.gz for this one"); }
    w.write_all(&dir)?; w.write_all(b"PK\x05\x06\0\0\0\0")?;
    for _ in 0..2 { w.write_all(&(count as u16).to_le_bytes())?; }
    w.write_all(&(dir.len() as u32).to_le_bytes())?; w.write_all(&(at as u32).to_le_bytes())?; w.write_all(&[0, 0])?;
    w.flush()
}
fn make_tgz(part: &Path, dest: &Path, list: &[(PathBuf, String, bool)], on: &mut dyn FnMut(u64) -> bool) -> io::Result<()> {
    let mut w = GzEncoder::new(BufWriter::new(File::create(part)?), Compression::new(6));
    let head = |name: &[u8], size: u64, t: u8| {
        let mut h = [0u8; 512];
        let k = name.len().min(100);
        h[..k].copy_from_slice(&name[..k]);
        h[100..108].copy_from_slice(b"0000644\0"); h[108..116].copy_from_slice(b"0000000\0"); h[116..124].copy_from_slice(b"0000000\0");
        if size < 1 << 33 { h[124..136].copy_from_slice(format!("{size:011o}\0").as_bytes()); } else { h[124] = 0x80; h[128..136].copy_from_slice(&size.to_be_bytes()); }
        h[136..148].copy_from_slice(b"00000000000\0"); h[148..156].fill(b' '); h[156] = t; h[257..265].copy_from_slice(b"ustar\x0000");
        let s: u32 = h.iter().map(|&b| b as u32).sum();
        h[148..156].copy_from_slice(format!("{s:06o}\0 ").as_bytes());
        h
    };
    for (p, name, is_dir) in list {
        if p == dest || p == part { continue; }
        let nb = name.as_bytes();
        if nb.len() > 100 { w.write_all(&head(b"././@LongLink", nb.len() as u64 + 1, b'L'))?; w.write_all(nb)?; w.write_all(&vec![0; 512 - nb.len() % 512])?; }
        let size = if *is_dir { 0 } else { fs::metadata(p)?.len() };
        w.write_all(&head(nb, size, if *is_dir { b'5' } else { b'0' }))?;
        if !is_dir {
            // A file that changes while being packed must not shift everything after it.
            let mut left = size;
            pump(p, |b| { let k = left.min(b.len() as u64) as usize; left -= k as u64; w.write_all(&b[..k]) }, on)?;
            io::copy(&mut io::repeat(0).take(left + (512 - size % 512) % 512), &mut w)?;
        }
    }
    w.write_all(&[0; 1024])?;
    w.finish()?.flush()
}

#[cfg(test)]
mod tests {
    use super::*;
    fn tmp(n: &str) -> PathBuf { let p = std::env::temp_dir().join(format!("zipkit-{n}-{}", std::process::id())); let _ = fs::remove_dir_all(&p); fs::create_dir_all(&p).unwrap(); p }

    #[test]
    fn round_trips_and_other_tools_agree() {
        let d = tmp("rt");
        let src = d.join("src/deep/er"); fs::create_dir_all(&src).unwrap();
        fs::write(src.join("a.txt"), "hello ".repeat(9000)).unwrap(); fs::write(d.join("src/empty"), "").unwrap();
        fs::write(d.join("src").join(format!("{}.bin", "x".repeat(140))), [7u8; 1500]).unwrap();
        for (n, tool) in [("o.zip", "unzip -tq"), ("o.tar.gz", "tar tzf")] {
            let z = d.join(n);
            create(&z, &[d.join("src")], |_| true).unwrap();
            let mut a = tool.split(' ');
            assert!(std::process::Command::new(a.next().unwrap()).args(a).arg(&z).output().unwrap().status.success(), "{tool}");
            let o = d.join(format!("out-{n}"));
            assert_eq!(extract(&z, &o, |_| true).unwrap(), 3);
            assert_eq!(fs::read(o.join("src/deep/er/a.txt")).unwrap(), fs::read(src.join("a.txt")).unwrap());
            assert!(extract(&z, &o, |_| true).is_err(), "never overwrites");
            assert_eq!(extract(&z, &d.join("stop"), |_| false).unwrap_err().kind(), io::ErrorKind::Interrupted);
            fs::remove_dir_all(d.join("stop")).unwrap();
        }
        fs::remove_dir_all(d).unwrap();
    }
    #[test]
    fn hostile_names_stay_inside() {
        let r = Path::new("/r");
        for n in ["../x", "a/../../x", "/etc/passwd", "..\\x", "", "."] { assert!(safe_join(r, n).is_none(), "{n}"); }
        assert_eq!(safe_join(r, "a/./b").unwrap(), Path::new("/r/a/b"));
        let d = tmp("ln");
        std::os::unix::fs::symlink("/tmp", d.join("link")).unwrap();
        assert!(write_entry(&d, &d.join("link/x"), &mut &b"x"[..], None, &mut |_| true).is_err());
        fs::remove_dir_all(d).unwrap();
    }
    #[test]
    fn garbage_is_an_error_not_a_crash() {
        let d = tmp("bad");
        let mut s = 1u64;
        for i in 0..300 {
            let mut b: Vec<u8> = (0..200).map(|_| { s = s.wrapping_mul(6364136223846793005).wrapping_add(99); (s >> 33) as u8 }).collect();
            b[..4].copy_from_slice(b"PK\x03\x04"); b[150..154].copy_from_slice(b"PK\x05\x06");
            if i % 2 == 0 { b[160] = 1; b[161] = 0; b[162..166].copy_from_slice(&60u32.to_le_bytes()); b[166..170].copy_from_slice(&90u32.to_le_bytes()); b[90..94].copy_from_slice(b"PK\x01\x02"); }
            let p = d.join("f"); fs::write(&p, b).unwrap();
            let _ = extract(&p, &d.join(format!("o{i}")), |_| true);
        }
        fs::remove_dir_all(d).unwrap();
    }
}
