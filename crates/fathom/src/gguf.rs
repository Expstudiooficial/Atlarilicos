//! GGUF model file parsing. Only the header is read; tensor data stays on disk.
use std::{collections::HashMap, fs::File, io::{self, BufReader, Read, Seek}, path::Path};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Ty { F32, F16, Q4_0, Q4_1, Q8_0, Q4K, Q5K, Q6K }

impl Ty {
    fn from_id(id: u32) -> Option<Ty> {
        Some(match id { 0 => Ty::F32, 1 => Ty::F16, 2 => Ty::Q4_0, 3 => Ty::Q4_1, 8 => Ty::Q8_0, 12 => Ty::Q4K, 13 => Ty::Q5K, 14 => Ty::Q6K, _ => return None })
    }
    /// (elements per block, bytes per block)
    pub fn block(self) -> (usize, usize) {
        match self { Ty::F32 => (1, 4), Ty::F16 => (1, 2), Ty::Q4_0 => (32, 18), Ty::Q4_1 => (32, 20), Ty::Q8_0 => (32, 34), Ty::Q4K => (256, 144), Ty::Q5K => (256, 176), Ty::Q6K => (256, 210) }
    }
    pub fn row_bytes(self, n: usize) -> usize { let (e, b) = self.block(); n / e * b }
}

#[derive(Clone, Debug)]
pub enum Val { U(u64), I(i64), F(f64), B(bool), S(String), A(Vec<Val>) }

impl Val {
    pub fn u(&self) -> Option<u64> { match self { Val::U(v) => Some(*v), Val::I(v) => u64::try_from(*v).ok(), _ => None } }
    pub fn f(&self) -> Option<f64> { match self { Val::F(v) => Some(*v), Val::U(v) => Some(*v as f64), Val::I(v) => Some(*v as f64), _ => None } }
    pub fn s(&self) -> Option<&str> { match self { Val::S(v) => Some(v), _ => None } }
    pub fn b(&self) -> Option<bool> { match self { Val::B(v) => Some(*v), _ => None } }
    pub fn a(&self) -> Option<&[Val]> { match self { Val::A(v) => Some(v), _ => None } }
}

/// A tensor's shape and where its bytes live in the file.
#[derive(Clone, Debug)]
pub struct Tensor { pub ty: Ty, pub cols: usize, pub rows: usize, pub depth: usize, pub offset: u64 }

impl Tensor {
    pub fn row_bytes(&self) -> usize { self.ty.row_bytes(self.cols) }
    pub fn slice_bytes(&self) -> usize { self.row_bytes() * self.rows }
    pub fn bytes(&self) -> usize { self.slice_bytes() * self.depth }
}

pub struct Gguf { pub meta: HashMap<String, Val>, pub tensors: HashMap<String, Tensor>, pub file_len: u64 }

pub fn bad<T>(m: impl Into<String>) -> io::Result<T> { Err(io::Error::new(io::ErrorKind::InvalidData, m.into())) }

struct Rd<R> { r: R, left: u64 }
impl<R: Read> Rd<R> {
    fn bytes(&mut self, n: u64) -> io::Result<Vec<u8>> {
        // A hostile header cannot make us allocate more than the file holds.
        if n > self.left { return bad("truncated or corrupt GGUF header"); }
        self.left -= n;
        let mut v = vec![0; n as usize];
        self.r.read_exact(&mut v)?;
        Ok(v)
    }
    fn arr<const N: usize>(&mut self) -> io::Result<[u8; N]> {
        if N as u64 > self.left { return bad("truncated GGUF header"); }
        self.left -= N as u64;
        let mut b = [0; N];
        self.r.read_exact(&mut b)?;
        Ok(b)
    }
    fn u32(&mut self) -> io::Result<u32> { Ok(u32::from_le_bytes(self.arr()?)) }
    fn u64(&mut self) -> io::Result<u64> { Ok(u64::from_le_bytes(self.arr()?)) }
    fn str(&mut self) -> io::Result<String> { let n = self.u64()?; Ok(String::from_utf8_lossy(&self.bytes(n)?).into_owned()) }
    fn val(&mut self, t: u32, nest: u8) -> io::Result<Val> {
        Ok(match t {
            0 => Val::U(self.arr::<1>()?[0] as u64),
            1 => Val::I(self.arr::<1>()?[0] as i8 as i64),
            2 => Val::U(u16::from_le_bytes(self.arr()?) as u64),
            3 => Val::I(i16::from_le_bytes(self.arr()?) as i64),
            4 => Val::U(self.u32()? as u64),
            5 => Val::I(self.u32()? as i32 as i64),
            6 => Val::F(f32::from_le_bytes(self.arr()?) as f64),
            7 => Val::B(self.arr::<1>()?[0] != 0),
            8 => Val::S(self.str()?),
            9 if nest < 4 => {
                let et = self.u32()?;
                let n = self.u64()?;
                if n > self.left { return bad("corrupt GGUF array"); }
                let mut v = Vec::with_capacity(n.min(1 << 20) as usize);
                for _ in 0..n { v.push(self.val(et, nest + 1)?); }
                Val::A(v)
            }
            10 => Val::U(self.u64()?),
            11 => Val::I(self.u64()? as i64),
            12 => Val::F(f64::from_le_bytes(self.arr()?)),
            _ => return bad(format!("unknown GGUF value type {t}")),
        })
    }
}

impl Gguf {
    pub fn open(path: &Path) -> io::Result<Gguf> {
        let f = File::open(path)?;
        let file_len = f.metadata()?.len();
        let mut r = Rd { r: BufReader::with_capacity(1 << 20, f), left: file_len };
        if &r.arr::<4>()? != b"GGUF" { return bad("not a GGUF model file"); }
        let ver = r.u32()?;
        if !(2..=3).contains(&ver) { return bad(format!("unsupported GGUF version {ver}")); }
        let (nt, nkv) = (r.u64()?, r.u64()?);
        let mut meta = HashMap::new();
        for _ in 0..nkv { let k = r.str()?; let t = r.u32()?; meta.insert(k, r.val(t, 0)?); }
        let mut infos = Vec::new();
        for _ in 0..nt {
            let name = r.str()?;
            let nd = r.u32()?;
            if nd == 0 || nd > 4 { return bad("bad tensor rank"); }
            let mut d = [1u64; 4];
            for x in d.iter_mut().take(nd as usize) { *x = r.u64()?; }
            let (tid, off) = (r.u32()?, r.u64()?);
            infos.push((name, d, tid, off));
        }
        let align = meta.get("general.alignment").and_then(Val::u).unwrap_or(32).max(1);
        let base = r.r.stream_position()?.div_ceil(align) * align;
        let mut tensors = HashMap::new();
        for (name, d, tid, off) in infos {
            let Some(ty) = Ty::from_id(tid) else { return bad(format!("tensor {name} uses quantisation type {tid}, which AI Chat does not support. Use a Q4_0, Q4_1, Q4_K, Q5_K, Q6_K, Q8_0 or F16 file")) };
            let (e, b) = ty.block();
            let total = d.iter().try_fold(1u64, |a, &x| a.checked_mul(x)).filter(|n| n % e as u64 == 0 && d[0] % e as u64 == 0);
            let end = total.and_then(|n| (n / e as u64).checked_mul(b as u64)).and_then(|n| n.checked_add(base)?.checked_add(off));
            if end.is_none_or(|e| e > file_len) { return bad(format!("tensor {name} runs past the end of the file (incomplete download?)")); }
            tensors.insert(name, Tensor { ty, cols: d[0] as usize, rows: d[1] as usize, depth: (d[2] * d[3]) as usize, offset: base + off });
        }
        Ok(Gguf { meta, tensors, file_len })
    }
    pub fn tensor(&self, name: &str) -> io::Result<&Tensor> {
        match self.tensors.get(name) { Some(t) => Ok(t), None => bad(format!("model is missing tensor {name}")) }
    }
}
