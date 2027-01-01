//! Gemma 4's eyes: turns a picture into the same kind of vectors the model reads words as.
use crate::{engine::{rms, softmax}, gemma::gelu_gate, gguf::{bad, Gguf, Ty, Val}, pool::{Out, Pool}, quant::*, store::Disk};
use std::{fs::File, io, path::Path, sync::{atomic::{AtomicBool, Ordering::Relaxed}, Arc}};

/// A weight matrix in 8 bits, and the limits its numbers were trained to stay in.
struct Lin { w: Vec<u8>, cols: usize, rows: usize, lim: [f32; 4] }
struct Block { ln1: Vec<f32>, apn: Vec<f32>, ln2: Vec<f32>, fpn: Vec<f32>, qn: Vec<f32>, kn: Vec<f32>, q: Lin, k: Lin, v: Lin, o: Lin, gate: Lin, up: Lin, down: Lin }
pub struct Eye { g: Gguf, disk: Disk, dim: usize, heads: usize, ff: usize, nl: usize, patch: usize, out: usize, eps: f32, keep: bool, blocks: Vec<Block> }
const MERGE: usize = 3;

impl Eye {
    pub fn open(path: &Path, out: usize, keep: bool) -> io::Result<Eye> {
        let g = Gguf::open(path)?;
        if g.meta.get("clip.vision.projector_type").or(g.meta.get("clip.projector_type")).and_then(Val::s) != Some("gemma4v") { return bad("this is not the picture part of a Gemma 4 model"); }
        let need = |k: &str| match g.meta.get(&format!("clip.vision.{k}")).and_then(Val::u) { Some(v) if v > 0 => Ok(v as usize), _ => bad(format!("picture part is missing {k}")) };
        let (dim, heads, ff, nl, patch) = (need("embedding_length")?, need("attention.head_count")?, need("feed_forward_length")?, need("block_count")?, need("patch_size")?);
        let p = g.tensor("mm.input_projection.weight")?;
        if p.rows != out || p.cols != dim { return bad("the picture part belongs to another model"); }
        if dim % heads != 0 || dim / heads % 4 != 0 || dim % 32 != 0 || ff % 32 != 0 { return bad("model dimensions do not add up"); }
        let eps = g.meta.get("clip.vision.attention.layer_norm_epsilon").and_then(Val::f).unwrap_or(1e-6) as f32;
        let disk = Disk { file: File::open(path)?, read: Default::default(), drop_cache: !keep };
        Ok(Eye { disk, dim, heads, ff, nl, patch, out, eps, keep, blocks: vec![], g })
    }
    fn nums(&self, name: &str, n: usize) -> io::Result<Vec<f32>> { crate::engine::small(&self.g, &self.disk, name, n) }
    fn lin(&self, name: &str, cols: usize, rows: usize) -> io::Result<Lin> {
        let t = self.g.tensor(&format!("{name}.weight"))?;
        if (t.cols, t.rows, t.depth) != (cols, rows, 1) { return bad(format!("{name} has the wrong shape")); }
        let mut b = vec![0; t.bytes()];
        self.disk.read(t.offset, &mut b)?;
        let w = if t.ty == Ty::Q8_0 { b } else {
            let (mut w, mut f) = (Vec::with_capacity(rows * Ty::Q8_0.row_bytes(cols)), vec![0f32; cols]);
            for r in b.chunks_exact(t.row_bytes()) { decode(t.ty, r, &mut f); crate::engine::pack_q8(&f, &mut w); }
            w
        };
        let one = |s: &str, d: f32| if self.g.tensors.contains_key(&format!("{name}.{s}")) { self.nums(&format!("{name}.{s}"), 1).map(|v| v[0]) } else { Ok(d) };
        Ok(Lin { w, cols, rows, lim: [one("input_min", f32::MIN)?, one("input_max", f32::MAX)?, one("output_min", f32::MIN)?, one("output_max", f32::MAX)?] })
    }
    fn block(&self, i: usize) -> io::Result<Block> {
        let n = |s: &str| format!("v.blk.{i}.{s}");
        let (d, f, h) = (self.dim, self.ff, self.dim / self.heads);
        let v = |s: &str, l: usize| self.nums(&format!("v.blk.{i}.{s}.weight"), l);
        Ok(Block { ln1: v("ln1", d)?, apn: v("attn_post_norm", d)?, ln2: v("ln2", d)?, fpn: v("ffn_post_norm", d)?, qn: v("attn_q_norm", h)?, kn: v("attn_k_norm", h)?,
            q: self.lin(&n("attn_q"), d, d)?, k: self.lin(&n("attn_k"), d, d)?, v: self.lin(&n("attn_v"), d, d)?, o: self.lin(&n("attn_out"), d, d)?,
            gate: self.lin(&n("ffn_gate"), d, f)?, up: self.lin(&n("ffn_up"), d, f)?, down: self.lin(&n("ffn_down"), f, d)? })
    }
    /// One vector for every 48 by 48 pixels, at most `most` of them, row by row.
    pub fn see(&mut self, pool: &mut Pool, cpu: Cpu, stop: &Arc<AtomicBool>, rgb: &[u8], w: usize, h: usize, most: usize) -> io::Result<Vec<f32>> {
        if w == 0 || h == 0 || rgb.len() != w * h * 3 { return bad("that is not a picture"); }
        let (d, ps) = (self.dim, self.patch);
        let (tw, th) = fit(w, h, most.max(1), ps * MERGE);
        let px = resize(rgb, w, h, tw, th);
        let (cols, rows) = (tw / ps, th / ps);
        let n = cols * rows;
        // Patches, and where each one sits.
        let pw = self.nums("v.patch_embd.weight", ps * ps * 3 * d)?;
        let t = self.g.tensor("v.position_embd.weight")?;
        let places = t.rows;
        if t.cols != d || t.depth != 2 || cols > places || rows > places { return bad("the picture is too large"); }
        let pos = |axis: usize, n: usize| -> io::Result<Vec<f32>> { let mut b = vec![0; n * t.row_bytes()]; self.disk.read(t.offset + (axis * t.slice_bytes()) as u64, &mut b)?; let mut o = vec![0f32; n * d]; for (b, o) in b.chunks_exact(t.row_bytes()).zip(o.chunks_exact_mut(d)) { decode(t.ty, b, o); } Ok(o) };
        let (ex, ey) = (pos(0, cols)?, pos(1, rows)?);
        let mut x = vec![0f32; n * d];
        let o = Out::new(&mut x);
        pool.run(n, |i| {
            let (cx, cy) = (i % cols, i / cols);
            let mut p = Vec::with_capacity(ps * ps * 3);
            for c in 0..3 { for y in 0..ps { for x in 0..ps { p.push(px[((cy * ps + y) * tw + cx * ps + x) * 3 + c] * 2.0 - 1.0); } } }
            // SAFETY: one task per patch.
            for (j, o) in unsafe { o.part(i * d, d) }.iter_mut().enumerate() { *o = dot(&p, &pw[j * p.len()..][..p.len()]) + ex[cx * d + j] + ey[cy * d + j]; }
        });
        drop((pw, ex, ey));
        for i in 0..self.nl {
            if stop.load(Relaxed) { return Err(io::Error::new(io::ErrorKind::Interrupted, "stopped")); }
            if self.keep { if self.blocks.len() <= i { let b = self.block(i)?; self.blocks.push(b); } self.step(pool, cpu, &self.blocks[i], &mut x, cols); }
            else { let b = self.block(i)?; self.step(pool, cpu, &b, &mut x, cols); }
        }
        // Three by three patches become one place.
        let (ow, oh, root) = (cols / MERGE, rows / MERGE, (d as f32).sqrt() / (MERGE * MERGE) as f32);
        let mut m = vec![0f32; ow * oh * d];
        for (i, p) in x.chunks_exact(d).enumerate() { let at = (i / cols / MERGE * ow + i % cols / MERGE) * d; m[at..at + d].iter_mut().zip(p).for_each(|(a, b)| *a += b * root); }
        if self.g.tensors.contains_key("v.std_bias") { let (b, s) = (self.nums("v.std_bias", d)?, self.nums("v.std_scale", d)?); for r in m.chunks_exact_mut(d) { for i in 0..d { r[i] = (r[i] - b[i]) * s[i]; } } }
        let one = vec![1f32; d];
        m.chunks_exact_mut(d).for_each(|r| rms(r, &one, self.eps));
        let p = self.lin("mm.input_projection", d, self.out)?;
        Ok(p.run(pool, cpu, &mut m))
    }
    fn step(&self, pool: &mut Pool, cpu: Cpu, b: &Block, x: &mut [f32], cols: usize) {
        let (d, hd, nh, n, eps) = (self.dim, self.dim / self.heads, self.heads, x.len() / self.dim, self.eps);
        let normed = |x: &[f32], w: &[f32]| { let mut o = x.to_vec(); o.chunks_exact_mut(d).for_each(|r| rms(r, w, eps)); o };
        let mut h = normed(x, &b.ln1);
        let (mut q, mut k, mut v) = (b.q.run(pool, cpu, &mut h), b.k.run(pool, cpu, &mut h), b.v.run(pool, cpu, &mut h));
        let (ones, half) = (vec![1f32; hd], hd / 2);
        let inv: Vec<f32> = (0..half / 2).map(|i| 100f32.powf(-2.0 * i as f32 / half as f32)).collect();
        for (m, w) in [(&mut q, Some(&b.qn)), (&mut k, Some(&b.kn)), (&mut v, None)] {
            let o = Out::new(m);
            pool.run(n * nh, |i| {
                // SAFETY: one task per head.
                let r = unsafe { o.part(i * hd, hd) };
                rms(r, w.unwrap_or(&ones), eps);
                if w.is_some() { let p = i / nh; let (a, z) = r.split_at_mut(half); crate::engine::rope(a, &inv, (p % cols) as f32, true); crate::engine::rope(z, &inv, (p / cols) as f32, true); }
            });
        }
        // Every patch looks at every other one. Keys are kept in 8 bits, head by head.
        let kb = Ty::Q8_0.row_bytes(hd);
        let mut kq = Vec::with_capacity(n * nh * kb);
        for hh in 0..nh { for p in 0..n { crate::engine::pack_q8(&k[(p * nh + hh) * hd..][..hd], &mut kq); } }
        let mut a = vec![0f32; n * d];
        let o = Out::new(&mut a);
        pool.run(n * nh, |i| {
            let (p, hh) = (i / nh, i % nh);
            let mut act = Act::default();
            act.set(&q[i * hd..][..hd], false);
            let keys = &kq[hh * n * kb..][..n * kb];
            let mut s: Vec<f32> = keys.chunks_exact(kb).map(|k| cpu.dot(Ty::Q8_0, k, act.view())).collect();
            softmax(&mut s);
            // SAFETY: each (patch, head) owns its own range.
            let r = unsafe { o.part(p * d + hh * hd, hd) };
            for (t, &w) in s.iter().enumerate() { if w > 1e-7 { let v = &v[(t * nh + hh) * hd..][..hd]; r.iter_mut().zip(v).for_each(|(a, b)| *a += w * b); } }
        });
        let y = normed(&b.o.run(pool, cpu, &mut a), &b.apn);
        x.iter_mut().zip(&y).for_each(|(a, b)| *a += b);
        let mut h = normed(x, &b.ln2);
        let (mut g, u) = (b.gate.run(pool, cpu, &mut h), b.up.run(pool, cpu, &mut h));
        gelu_gate(pool, &mut g, &u);
        let y = normed(&b.down.run(pool, cpu, &mut g), &b.fpn);
        x.iter_mut().zip(&y).for_each(|(a, b)| *a += b);
    }
}
impl Lin {
    fn run(&self, pool: &mut Pool, cpu: Cpu, x: &mut [f32]) -> Vec<f32> {
        let [il, ih, ol, oh] = self.lim;
        let (n, rb) = (x.len() / self.cols, Ty::Q8_0.row_bytes(self.cols));
        let mut y = vec![0f32; n * self.rows];
        let (o, x) = (Out::new(&mut y), &*x);
        // A few patches at a time keeps both sides close to the processor.
        const STEP: usize = 16;
        pool.run(n.div_ceil(STEP), |i| {
            let (a, z) = (i * STEP, (i * STEP + STEP).min(n));
            let acts: Vec<Act> = (a..z).map(|t| { let mut v = Act::default(); let r: Vec<f32> = x[t * self.cols..][..self.cols].iter().map(|v| v.clamp(il, ih)).collect(); v.set(&r, false); v }).collect();
            // SAFETY: each task owns its patches.
            let out = unsafe { o.part(a * self.rows, (z - a) * self.rows) };
            for (r, w) in self.w.chunks_exact(rb).enumerate() { for (t, v) in acts.iter().enumerate() { out[t * self.rows + r] = cpu.dot(Ty::Q8_0, w, v.view()).clamp(ol, oh); } }
        });
        y
    }
}
fn dot(a: &[f32], b: &[f32]) -> f32 { let mut s = [0f32; 8]; for (a, b) in a.chunks_exact(8).zip(b.chunks_exact(8)) { for i in 0..8 { s[i] += a[i] * b[i]; } } s.iter().sum() }
/// The largest size of the same shape whose sides fit the grid and that makes at most `most` places.
fn fit(w: usize, h: usize, most: usize, side: usize) -> (usize, usize) {
    let f = ((most * side * side) as f64 / (w * h) as f64).sqrt();
    let go = |v: usize| (f * v as f64 / side as f64).floor() as usize;
    let (tw, th) = (go(w), go(h));
    let (tw, th) = if th == 0 { ((w / h).clamp(1, most), 1) } else if tw == 0 { (1, (h / w).clamp(1, most)) } else { (tw, th) };
    (tw * side, th * side)
}
/// Smooth resizing that averages when it shrinks. Colours come out from 0 to 1.
fn resize(s: &[u8], w: usize, h: usize, tw: usize, th: usize) -> Vec<f32> {
    fn cubic(x: f64) -> f64 { let (x, a) = (x.abs(), -0.5); if x < 1.0 { ((a + 2.0) * x - (a + 3.0)) * x * x + 1.0 } else if x < 2.0 { (((x - 5.0) * x + 8.0) * x - 4.0) * a } else { 0.0 } }
    let weights = |n: usize, t: usize| -> Vec<(usize, Vec<f32>)> {
        let (r, k) = (n as f64 / t as f64, (n as f64 / t as f64).max(1.0));
        (0..t).map(|i| {
            let c = (i as f64 + 0.5) * r;
            let (a, z) = ((c - 2.0 * k).floor().max(0.0) as usize, ((c + 2.0 * k).ceil() as usize).min(n));
            let v: Vec<f64> = (a..z).map(|p| cubic((p as f64 + 0.5 - c) / k)).collect();
            let t: f64 = v.iter().sum();
            (a, v.iter().map(|x| (x / t) as f32).collect())
        }).collect()
    };
    let mut m = vec![0f32; tw * h * 3];
    let wx = weights(w, tw);
    for y in 0..h { for (x, (a, ws)) in wx.iter().enumerate() { for c in 0..3 { m[(y * tw + x) * 3 + c] = ws.iter().enumerate().map(|(i, k)| s[(y * w + a + i) * 3 + c] as f32 * k).sum(); } } }
    let mut o = vec![0f32; tw * th * 3];
    for (y, (a, ws)) in weights(h, th).iter().enumerate() {
        let r = &mut o[y * tw * 3..][..tw * 3];
        for (i, k) in ws.iter().enumerate() { r.iter_mut().zip(&m[(a + i) * tw * 3..][..tw * 3]).for_each(|(o, v)| *o += v * k); }
        r.iter_mut().for_each(|v| *v = (v.clamp(0.0, 255.0).round()) / 255.0);
    }
    o
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn sizes_follow_the_reference() {
        assert_eq!(fit(1080, 2340, 280, 48), (528, 1152));
        assert_eq!(fit(4000, 10, 70, 48), (70 * 48, 48));
        let (w, h) = fit(1080, 2340, 140, 48);
        assert!(w * h / 48 / 48 <= 140 && w % 48 == 0 && h % 48 == 0);
    }
    #[test]
    fn resizing_keeps_a_flat_colour() {
        let p: Vec<u8> = [10u8, 200, 255].repeat(50 * 30);
        for v in resize(&p, 50, 30, 20, 40).chunks(3) { assert!((v[0] * 255.0 - 10.0).abs() < 1e-3 && (v[1] * 255.0 - 200.0).abs() < 1e-3 && v[2] == 1.0); }
    }
}
