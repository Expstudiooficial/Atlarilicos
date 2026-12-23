//! Makes the kernel itself refuse to open flagged files, for every program and every user, root included.
//! Uses the BPF security hooks that Android's stock kernels (5.15 and newer, when built with BPF LSM) already have,
//! so no custom kernel is needed. The small program loaded into the kernel is dual licensed MIT/GPL, as the
//! kernel requires; the rest of this file is under the project's licence.
use std::{fs, io, os::{fd::{AsRawFd, FromRawFd, OwnedFd}, unix::fs::MetadataExt}, path::Path};

const MAP_CREATE: i32 = 0; const MAP_UPDATE: i32 = 2; const MAP_DELETE: i32 = 3; const PROG_LOAD: i32 = 5; const TP_OPEN: i32 = 17;

/// Keeps the block in place for as long as it lives. The kernel drops it if Keel stops.
pub struct Hook { map: OwnedFd, _prog: OwnedFd, _link: OwnedFd }

fn bpf(cmd: i32, attr: &mut [u8]) -> io::Result<i32> {
    // SAFETY: attr is a valid buffer of the given length and every pointer inside it outlives the call.
    let r = unsafe { libc::syscall(libc::SYS_bpf, cmd, attr.as_mut_ptr(), attr.len()) };
    if r < 0 { Err(io::Error::last_os_error()) } else { Ok(r as i32) }
}
fn fd(cmd: i32, attr: &mut [u8]) -> io::Result<OwnedFd> { let r = bpf(cmd, attr)?; /* SAFETY: a new descriptor that nobody else owns. */ Ok(unsafe { OwnedFd::from_raw_fd(r) }) }
fn set32(b: &mut [u8], o: usize, v: u32) { b[o..o + 4].copy_from_slice(&v.to_ne_bytes()) }
fn set64(b: &mut [u8], o: usize, v: u64) { b[o..o + 8].copy_from_slice(&v.to_ne_bytes()) }

/// The kernel's own description of its structures, so the offsets are right on every build.
struct Types { data: Vec<u8>, at: Vec<usize>, names: usize }
impl Types {
    fn load() -> io::Result<Types> { Self::parse(fs::read("/sys/kernel/btf/vmlinux")?).ok_or_else(|| io::Error::other("the kernel's type information is not readable")) }
    fn parse(data: Vec<u8>) -> Option<Types> {
        let g = |o: usize| data.get(o..o + 4).map(|v| u32::from_ne_bytes(v.try_into().unwrap()) as usize);
        if data.get(..2)? != 0xeB9Fu16.to_ne_bytes() { return None; }
        let h = g(4)?; let (mut p, end, names) = (h + g(8)?, h + g(8)? + g(12)?, h + g(16)?); let mut at = vec![0];
        while p < end {
            at.push(p); let info = g(p + 4)?; let (kind, n) = (info >> 24 & 31, info & 0xffff);
            p += 12 + match kind { 1 | 14 | 17 => 4, 3 => 12, 4 | 5 | 15 | 19 => 12 * n, 6 | 13 => 8 * n, 2 | 7..=12 | 16 | 18 => 0, _ => return None };
        }
        Some(Types { data, at, names })
    }
    fn u(&self, o: usize) -> usize { u32::from_ne_bytes(self.data[o..o + 4].try_into().unwrap()) as usize }
    fn name(&self, off: usize) -> &[u8] { self.data[self.names + off..].split(|b| *b == 0).next().unwrap_or(&[]) }
    fn kind(&self, id: usize) -> usize { self.u(self.at[id] + 4) >> 24 & 31 }
    fn find(&self, name: &str, kind: usize) -> Option<usize> { (1..self.at.len()).find(|&i| self.kind(i) == kind && self.name(self.u(self.at[i])) == name.as_bytes()) }
    /// Byte offset of a member, looking through unnamed inner structures.
    fn member(&self, id: usize, name: &str) -> Option<usize> {
        let p = self.at[id]; let info = self.u(p + 4); if !matches!(info >> 24 & 31, 4 | 5) { return None; }
        for i in 0..info & 0xffff {
            let m = p + 12 + i * 12; let (n, t, o) = (self.u(m), self.u(m + 4), self.u(m + 8)); let o = if info >> 31 == 1 { o & 0xffffff } else { o };
            if self.name(n) == name.as_bytes() { return Some(o / 8); }
            if self.name(n).is_empty() { if let Some(x) = self.member(t, name) { return Some(o / 8 + x); } }
        }
        None
    }
}

fn ins(op: u8, dst: u8, src: u8, off: i16, imm: i32) -> u64 { op as u64 | (dst as u64 | (src as u64) << 4) << 8 | (off as u16 as u64) << 16 | (imm as u32 as u64) << 32 }

/// `deny` the open if (inode, device) is in the map, unless Keel itself is asking.
fn program(map: i32, me: u32, inode: i16, ino: i16, sb: i16, dev: i16) -> Vec<u64> {
    const LD8: u8 = 0x79; const LD4: u8 = 0x61; const ST8: u8 = 0x7b; const ST4: u8 = 0x63; const MOV: u8 = 0xbf; const CALL: u8 = 0x85; const EXIT: u8 = 0x95;
    vec![
        ins(LD8, 6, 1, 0, 0),                        // file = the hook's first argument
        ins(LD8, 2, 6, inode, 0), ins(LD8, 3, 2, ino, 0), ins(LD8, 4, 2, sb, 0), ins(LD4, 4, 4, dev, 0),
        ins(ST8, 10, 3, -16, 0), ins(ST4, 10, 4, -8, 0), ins(0x62, 10, 0, -4, 0), // the key on the stack
        ins(0x18, 1, 1, 0, map), ins(0, 0, 0, 0, 0), ins(MOV, 2, 10, 0, 0), ins(0x07, 2, 0, 0, -16),
        ins(CALL, 0, 0, 0, 1),                       // map lookup
        ins(0x15, 0, 0, 5, 0),                       // not listed: allow
        ins(CALL, 0, 0, 0, 14),                      // who is asking
        ins(0x77, 0, 0, 0, 32), ins(0x15, 0, 0, 2, me as i32),
        ins(0xb7, 0, 0, 0, -libc::EPERM), ins(EXIT, 0, 0, 0, 0),
        ins(0xb7, 0, 0, 0, 0), ins(EXIT, 0, 0, 0, 0),
    ]
}

impl Hook {
    pub fn new() -> io::Result<Hook> {
        let t = Types::load()?; let miss = |w: &str| io::Error::other(format!("this kernel has no {w}"));
        let at = |s: &str, m: &str| t.find(s, 4).and_then(|i| t.member(i, m)).and_then(|o| i16::try_from(o).ok()).ok_or_else(|| miss(&format!("{s}.{m}")));
        let target = t.find("bpf_lsm_file_open", 12).ok_or_else(|| miss("security hooks for BPF"))?;
        // A hash of (inode, device) to one byte-sized flag.
        let mut a = [0u8; 72]; for (o, v) in [(0, 1), (4, 16), (8, 4), (12, 16384), (16, 1)] { set32(&mut a, o, v); }
        let map = fd(MAP_CREATE, &mut a)?;
        let code = program(map.as_raw_fd(), std::process::id(), at("file", "f_inode")?, at("inode", "i_ino")?, at("inode", "i_sb")?, at("super_block", "s_dev")?);
        let mut log = vec![0u8; 1 << 16]; let licence = b"Dual MIT/GPL\0"; let mut a = [0u8; 128];
        for (o, v) in [(0, 29), (4, code.len() as u32), (24, 1), (28, log.len() as u32), (68, 27), (108, target as u32)] { set32(&mut a, o, v); }
        for (o, v) in [(8, code.as_ptr() as u64), (16, licence.as_ptr() as u64), (32, log.as_mut_ptr() as u64)] { set64(&mut a, o, v); }
        a[48..53].copy_from_slice(b"keel\0");
        let prog = fd(PROG_LOAD, &mut a).map_err(|e| { let l = String::from_utf8_lossy(&log); let l = l.trim_end_matches('\0').trim(); io::Error::new(e.kind(), format!("{e}: {}", l.lines().rev().take(4).collect::<Vec<_>>().join(" / "))) })?;
        let mut a = [0u8; 16]; set32(&mut a, 8, prog.as_raw_fd() as u32);
        let link = fd(TP_OPEN, &mut a)?;
        Ok(Hook { map, _prog: prog, _link: link })
    }
    fn key(p: &Path) -> io::Result<[u8; 16]> { let m = fs::symlink_metadata(p)?; Ok(Self::id(m.dev(), m.ino())) }
    /// The kernel numbers devices differently inside than it tells programs.
    fn id(dev: u64, ino: u64) -> [u8; 16] { let mut k = [0u8; 16]; set64(&mut k, 0, ino); set32(&mut k, 8, libc::major(dev as _) << 20 | libc::minor(dev as _)); k }
    fn ask(&self, cmd: i32, key: &[u8; 16]) -> io::Result<()> {
        let one = 1u32; let mut a = [0u8; 32]; set32(&mut a, 0, self.map.as_raw_fd() as u32); set64(&mut a, 8, key.as_ptr() as u64); set64(&mut a, 16, &one as *const u32 as u64); bpf(cmd, &mut a).map(|_| ())
    }
    pub fn block(&self, p: &Path) -> io::Result<[u8; 16]> { let k = Self::key(p)?; self.ask(MAP_UPDATE, &k)?; Ok(k) }
    pub fn free(&self, key: &[u8; 16]) { let _ = self.ask(MAP_DELETE, key); }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn reads_kernel_types() { let Ok(t) = Types::load() else { return }; let i = t.find("inode", 4).unwrap(); assert!(t.member(i, "i_ino").unwrap() > 0); assert!(t.member(t.find("file", 4).unwrap(), "f_inode").is_some()); assert!(t.member(i, "no_such").is_none()); }
    /// Needs root and a kernel with BPF security hooks; does nothing elsewhere.
    #[test]
    fn kernel_refuses_blocked_files() {
        let h = match Hook::new() { Ok(h) => h, Err(e) => { eprintln!("skipped: {e}"); return } };
        let f = std::env::temp_dir().join(format!("keel-hook-{}", std::process::id())); fs::write(&f, "x").unwrap();
        let read = || std::process::Command::new("cat").arg(&f).stderr(std::process::Stdio::null()).status().unwrap().success();
        assert!(read()); let k = h.block(&f).unwrap(); assert!(!read(), "another program could still open it"); assert!(fs::read(&f).is_ok(), "Keel itself must be able to"); h.free(&k); assert!(read()); fs::remove_file(f).unwrap();
        eprintln!("kernel hook works");
    }
}
