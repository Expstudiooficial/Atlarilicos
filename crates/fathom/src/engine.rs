//! The transformer itself. One code path serves both modes: with a small budget weights stream
//! from storage, with a large one they are all pinned in RAM.
use crate::{gguf::{bad, Gguf, Tensor, Ty, Val}, pool::{Out, Pool}, quant::*, store::*, token::Tokenizer};
use std::{fs::File, io, path::Path, sync::{atomic::{AtomicBool, Ordering::Relaxed}, Arc, Mutex}};

#[derive(Clone, Debug)]
pub struct Config {
    /// RAM allowed for keeping weights loaded, beyond the fixed streaming buffers.
    pub budget: u64,
    pub threads: usize,
    pub ctx: usize,
    /// Largest single read, in bytes.
    pub piece: usize,
    /// Do not leave model data in the system's file cache.
    pub drop_cache: bool,
}
impl Default for Config { fn default() -> Self { Config { budget: 0, threads: std::thread::available_parallelism().map_or(4, |n| n.get()), ctx: 4096, piece: 4 << 20, drop_cache: false } } }

pub(crate) enum Place { Pinned(Vec<u8>), Streamed(usize) }
pub(crate) struct Mat { pub ty: Ty, pub rows: usize, pub place: Place }
struct Bias(Option<Vec<f32>>);
pub(crate) struct Layer { an: Vec<f32>, fnorm: Vec<f32>, q: Mat, k: Mat, v: Mat, o: Mat, qb: Bias, kb: Bias, vb: Bias, qn: Bias, kn: Bias, ffn: Ffn }
enum Ffn { Dense { gate: Mat, up: Mat, down: Mat }, Moe { route: Mat, exps: [Tensor; 3], used: usize } }

pub(crate) struct Dims { pub dim: usize, pub heads: usize, pub kv: usize, pub hd: usize, pub vocab: usize, pub eps: f32, pub neox: bool }

pub struct Engine {
    pub tok: Tokenizer, pub name: String, pub file_len: u64, pub ctx: usize,
    pub(crate) d: Dims, layers: Vec<Layer>, pub(crate) onorm: Vec<f32>, pub(crate) output: Mat, pub(crate) embd: Tensor, pub(crate) inv: Vec<f32>,
    pub(crate) pool: Pool, pub(crate) ring: Ring, pieces: Vec<Piece>, pub(crate) disk: Arc<Disk>, experts: Experts, pub(crate) cpu: Cpu, pub(crate) acts: Vec<Act>, pub(crate) keep_raw: bool, pinned: usize,
    pub(crate) kv: Vec<(Vec<u8>, Vec<u8>)>,
    /// Bytes one place in the text takes in each layer's memory.
    pub(crate) strides: Vec<usize>, pub(crate) gem: Option<Box<crate::gemma::Gem>>,
    /// Tokens whose keys and values are cached.
    pub seen: Vec<u32>,
    pub cancel: Arc<AtomicBool>, dirty: bool, pub(crate) tied: bool,
}
const SLOTS: usize = 6;

impl Engine {
    pub fn open(path: &Path, c: &Config) -> io::Result<Engine> {
        let g = Gguf::open(path)?;
        let arch = g.meta.get("general.architecture").and_then(Val::s).unwrap_or("").to_string();
        if arch == "gemma4" { return crate::gemma::open(path, c, g); }
        let neox = match &arch[..] { "llama" => false, "qwen2" | "qwen3" | "qwen3moe" => true, a => return bad(format!("model family '{a}' is not supported yet (Gemma 4, Llama, Mistral, Mixtral, Qwen 2, 2.5 and 3 are)")) };
        let num = |k: &str| g.meta.get(&format!("{arch}.{k}")).and_then(Val::u).map(|v| v as usize);
        let need = |k: &str| match num(k) { Some(v) if v > 0 => Ok(v), _ => bad(format!("model is missing {k}")) };
        let flt = |k: &str, d: f64| g.meta.get(&format!("{arch}.{k}")).and_then(Val::f).unwrap_or(d) as f32;
        let (dim, heads, nl) = (need("embedding_length")?, need("attention.head_count")?, need("block_count")?);
        let kv = num("attention.head_count_kv").unwrap_or(heads);
        let hd = num("attention.key_length").unwrap_or(dim / heads);
        let embd = g.tensor("token_embd.weight")?.clone();
        if kv == 0 || heads % kv != 0 || hd % 2 != 0 || embd.cols != dim { return bad("model dimensions do not add up"); }
        let d = Dims { dim, heads, kv, hd, vocab: embd.rows, eps: flt("attention.layer_norm_rms_epsilon", 1e-5), neox };
        let disk = Arc::new(Disk { file: File::open(path)?, read: Default::default(), drop_cache: c.drop_cache });

        let small = |name: &str, n: usize| small(&g, &disk, name, n);
        let opt = |name: String, n: usize| -> io::Result<Bias> { Ok(Bias(if g.tensors.contains_key(&name) { Some(small(&name, n)?) } else { None })) };
        let mut plan = Plan::new(&g, &disk, c);
        let mut mat = |name: &str, cols: usize, rows: usize, force: bool| plan.mat(name, cols, rows, force);
        let ff = num("feed_forward_length").unwrap_or(0);
        let (nexp, used) = (num("expert_count").unwrap_or(0), num("expert_used_count").unwrap_or(0));
        let mut layers = Vec::new();
        for i in 0..nl {
            let n = |s: &str| format!("blk.{i}.{s}");
            layers.push(Layer {
                an: small(&n("attn_norm.weight"), dim)?, fnorm: small(&n("ffn_norm.weight"), dim)?,
                q: mat(&n("attn_q.weight"), dim, heads * hd, false)?, k: mat(&n("attn_k.weight"), dim, kv * hd, false)?,
                v: mat(&n("attn_v.weight"), dim, kv * hd, false)?, o: mat(&n("attn_output.weight"), heads * hd, dim, false)?,
                qb: opt(n("attn_q.bias"), heads * hd)?, kb: opt(n("attn_k.bias"), kv * hd)?, vb: opt(n("attn_v.bias"), kv * hd)?,
                qn: opt(n("attn_q_norm.weight"), hd)?, kn: opt(n("attn_k_norm.weight"), hd)?,
                ffn: if nexp > 0 {
                    let e = |s: &str| g.tensor(&n(s)).cloned();
                    let exps = [e("ffn_gate_exps.weight")?, e("ffn_up_exps.weight")?, e("ffn_down_exps.weight")?];
                    if used == 0 || used > nexp || exps.iter().any(|t| t.depth != nexp || matches!(t.ty, Ty::F16 | Ty::F32)) || exps[0].cols != dim || exps[1].cols != dim || exps[2].rows != dim || exps[0].rows != exps[2].cols || exps[1].rows != exps[2].cols { return bad("unsupported expert layout"); }
                    Ffn::Moe { route: mat(&n("ffn_gate_inp.weight"), dim, nexp, true)?, exps, used }
                } else {
                    Ffn::Dense { gate: mat(&n("ffn_gate.weight"), dim, ff, false)?, up: mat(&n("ffn_up.weight"), dim, ff, false)?, down: mat(&n("ffn_down.weight"), ff, dim, false)? }
                },
            });
        }
        let oname = if g.tensors.contains_key("output.weight") { "output.weight" } else { "token_embd.weight" };
        let output = mat(oname, dim, embd.rows, false)?;
        let onorm = small("output_norm.weight", dim)?;
        let base = flt("rope.freq_base", 10000.0) as f64;
        let mut inv: Vec<f32> = (0..hd / 2).map(|i| base.powf(-2.0 * i as f64 / hd as f64) as f32).collect();
        if let Some(f) = opt("rope_freqs.weight".into(), hd / 2)?.0 { for (a, b) in inv.iter_mut().zip(f) { *a /= b; } }
        let ctx = c.ctx.min(num("context_length").unwrap_or(c.ctx)).max(16);
        let strides = vec![kv * Ty::Q8_0.row_bytes(hd.next_multiple_of(32)); nl];
        Engine::assemble(&g, c, plan, d, layers, onorm, output, embd, inv, ctx, oname != "output.weight", strides, None)
    }
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn assemble(g: &Gguf, c: &Config, p: Plan, d: Dims, layers: Vec<Layer>, onorm: Vec<f32>, output: Mat, embd: Tensor, inv: Vec<f32>, ctx: usize, tied: bool, strides: Vec<usize>, gem: Option<Box<crate::gemma::Gem>>) -> io::Result<Engine> {
        let Plan { disk, pieces, pinned, keep_raw, .. } = p;
        Ok(Engine {
            tok: Tokenizer::load(g)?, name: g.meta.get("general.name").and_then(Val::s).unwrap_or("model").into(), file_len: g.file_len,
            ctx, d, kv: vec![Default::default(); strides.len()], strides, gem, layers, onorm, output, embd, inv,
            pool: Pool::new(c.threads.clamp(1, 64)), ring: Ring::new(disk.clone(), pieces.clone(), SLOTS, 3), pieces, experts: Experts::new((c.budget as usize).saturating_sub(pinned)),
            disk: disk.clone(), cpu: Cpu::detect(), acts: vec![], keep_raw, pinned, seen: vec![], cancel: Default::default(), dirty: false, tied,
        })
    }
    /// True when any weights come from storage while generating.
    pub fn streaming(&self) -> bool { !self.pieces.is_empty() || self.layers.iter().any(|l| matches!(l.ffn, Ffn::Moe { .. })) && self.experts.bytes() + self.pinned + (64 << 20) < self.file_len as usize }
    /// Bytes of model weights held in RAM right now.
    pub fn weight_ram(&self) -> usize { self.pinned + self.ring.bytes() + self.experts.bytes() }
    pub fn kv_ram(&self) -> usize { self.kv.iter().map(|k| k.0.capacity() + k.1.capacity()).sum() }
    pub fn bytes_read(&self) -> u64 { self.disk.read.load(Relaxed) }
    pub fn io_wait(&self) -> std::time::Duration { self.ring.waited }
    pub fn expert_hits(&self) -> (u64, u64) { (self.experts.hits.load(Relaxed), self.experts.misses.load(Relaxed)) }
    pub fn vocab(&self) -> usize { self.d.vocab }

    /// Forget everything after the first `n` tokens.
    pub fn rewind(&mut self, n: usize) {
        self.seen.truncate(n);
        for ((k, v), stride) in self.kv.iter_mut().zip(&self.strides) { k.truncate(n * stride); v.truncate(n * stride); }
    }

    /// Run `tokens` through the whole model in one pass over the weights. Returns next-token
    /// scores for every token, or for the last one only.
    pub fn forward(&mut self, tokens: &[u32], all: bool, mut progress: impl FnMut(usize, usize)) -> io::Result<Vec<f32>> {
        let (n, p0) = (tokens.len(), self.seen.len());
        if n == 0 || p0 + n > self.ctx { return bad("the conversation no longer fits in the context window"); }
        if tokens.iter().any(|&t| !self.known(t)) { return bad("token out of range"); }
        if self.dirty { self.ring = Ring::new(self.disk.clone(), self.pieces.clone(), SLOTS, 3); self.rewind(p0); }
        self.dirty = true;
        if self.acts.len() < n { self.acts.resize(n, Act::default()); }
        if self.gem.is_some() { let l = self.gemma(tokens, all, progress)?; self.seen.extend_from_slice(tokens); self.dirty = false; return Ok(l); }
        let Engine { d, layers, pool, ring, acts, kv, cpu, inv, experts, disk, embd, output, keep_raw, strides, .. } = self;
        let (cpu, raw, dim, hd, nh, nkv) = (*cpu, *keep_raw, d.dim, d.hd, d.heads, d.kv);

        let mut x = vec![0f32; n * dim];
        for (t, o) in tokens.iter().zip(x.chunks_exact_mut(dim)) {
            let rb = embd.row_bytes();
            match &output.place {
                Place::Pinned(w) if self.tied => decode(embd.ty, &w[*t as usize * rb..][..rb], o),
                _ => { let mut b = vec![0; rb]; disk.read(embd.offset + *t as u64 * rb as u64, &mut b)?; decode(embd.ty, &b, o) }
            }
        }
        let total = layers.len();
        for (li, l) in layers.iter().enumerate() {
            if self.cancel.load(Relaxed) { return Err(io::Error::new(io::ErrorKind::Interrupted, "stopped")); }
            progress(li, total);
            let h = normed(&x, &l.an, d.eps);
            activate(pool, acts, &h, dim, raw);
            let mut q = vec![0f32; n * nh * hd]; mul(pool, ring, cpu, &l.q, &acts[..n], &mut q)?; l.qb.add(&mut q);
            let mut k = vec![0f32; n * nkv * hd]; mul(pool, ring, cpu, &l.k, &acts[..n], &mut k)?; l.kb.add(&mut k);
            let mut v = vec![0f32; n * nkv * hd]; mul(pool, ring, cpu, &l.v, &acts[..n], &mut v)?; l.vb.add(&mut v);
            for (m, nrm) in [(&mut q, &l.qn), (&mut k, &l.kn)] {
                let per = m.len() / n;
                for (i, head) in m.chunks_exact_mut(hd).enumerate() {
                    if let Some(w) = &nrm.0 { rms(head, w, d.eps); }
                    rope(head, inv, (p0 + i / (per / hd)) as f32, d.neox);
                }
            }
            remember(&mut kv[li], &k, &v, hd, p0 + n, strides[li]);
            let a = attend(pool, cpu, &q, &kv[li], hd, nh, nkv, p0, strides[li], 1.0 / (hd as f32).sqrt(), usize::MAX);
            activate(pool, acts, &a, nh * hd, raw);
            let mut o = vec![0f32; n * dim]; mul(pool, ring, cpu, &l.o, &acts[..n], &mut o)?;
            x.iter_mut().zip(&o).for_each(|(a, b)| *a += b);

            let h = normed(&x, &l.fnorm, d.eps);
            activate(pool, acts, &h, dim, raw);
            match &l.ffn {
                Ffn::Dense { gate, up, down } => {
                    let ff = gate.rows;
                    let mut g = vec![0f32; n * ff]; mul(pool, ring, cpu, gate, &acts[..n], &mut g)?;
                    let mut u = vec![0f32; n * ff]; mul(pool, ring, cpu, up, &acts[..n], &mut u)?;
                    gated(&mut g, &u);
                    activate(pool, acts, &g, ff, raw);
                    mul(pool, ring, cpu, down, &acts[..n], &mut o)?;
                    x.iter_mut().zip(&o).for_each(|(a, b)| *a += b);
                }
                Ffn::Moe { route, exps, used } => {
                    let ne = route.rows;
                    let mut r = vec![0f32; n * ne]; mul(pool, ring, cpu, route, &acts[..n], &mut r)?;
                    let mut jobs: Vec<Vec<(usize, f32)>> = vec![vec![]; ne];
                    for (t, r) in r.chunks_exact(ne).enumerate() {
                        let mut idx: Vec<usize> = (0..ne).collect();
                        idx.select_nth_unstable_by(used - 1, |a, b| r[*b].total_cmp(&r[*a]));
                        let mut w: Vec<f32> = idx[..*used].iter().map(|&e| r[e]).collect();
                        softmax(&mut w);
                        for (e, w) in idx.iter().zip(w) { jobs[*e].push((t, w)); }
                    }
                    let jobs: Vec<(usize, Vec<(usize, f32)>)> = jobs.into_iter().enumerate().filter(|j| !j.1.is_empty()).collect();
                    let sink: Vec<Mutex<&mut [f32]>> = x.chunks_exact_mut(dim).map(Mutex::new).collect();
                    let (err, acts, cancel) = (Mutex::new(None), &acts[..n], &self.cancel);
                    pool.run(jobs.len(), |j| {
                        if cancel.load(Relaxed) { return; }
                        let (e, toks) = &jobs[j];
                        let [gt, ut, dt] = exps;
                        let (gb, ub, db, ff) = (gt.slice_bytes(), ut.slice_bytes(), dt.slice_bytes(), gt.rows);
                        let w = match experts.get((li as u32, *e as u32), || {
                            let mut b = vec![0; gb + ub + db];
                            disk.read(gt.offset + (e * gb) as u64, &mut b[..gb])?;
                            disk.read(ut.offset + (e * ub) as u64, &mut b[gb..gb + ub])?;
                            disk.read(dt.offset + (e * db) as u64, &mut b[gb + ub..])?;
                            Ok(b)
                        }) { Ok(w) => w, Err(e) => { *err.lock().unwrap() = Some(e); return } };
                        let row = |t: &Tensor, b: &[u8], a: ActRef, o: &mut [f32]| for (o, w) in o.iter_mut().zip(b.chunks_exact(t.row_bytes())) { *o = cpu.dot(t.ty, w, a); };
                        let (mut g, mut u, mut o, mut act) = (vec![0f32; ff], vec![0f32; ff], vec![0f32; dim], Act::default());
                        for &(t, wt) in toks {
                            row(gt, &w[..gb], acts[t].view(), &mut g);
                            row(ut, &w[gb..gb + ub], acts[t].view(), &mut u);
                            gated(&mut g, &u);
                            act.set(&g, false);
                            row(dt, &w[gb + ub..], act.view(), &mut o);
                            sink[t].lock().unwrap().iter_mut().zip(&o).for_each(|(a, b)| *a += wt * b);
                        }
                    });
                    if let Some(e) = err.into_inner().unwrap() { return Err(e); }
                }
            }
        }
        let from = if all { 0 } else { n - 1 };
        let h = normed(&x[from * dim..], &self.onorm, d.eps);
        activate(pool, acts, &h, dim, raw);
        let mut logits = vec![0f32; (n - from) * d.vocab];
        mul(pool, ring, cpu, output, &acts[..n - from], &mut logits)?;
        progress(total, total);
        self.seen.extend_from_slice(tokens);
        self.dirty = false;
        Ok(logits)
    }
}

/// Reads a small tensor as plain numbers.
pub(crate) fn small(g: &Gguf, disk: &Disk, name: &str, n: usize) -> io::Result<Vec<f32>> {
    let t = g.tensor(name)?;
    if t.cols * t.rows * t.depth != n { return bad(format!("{name} has the wrong size")); }
    let mut b = vec![0; t.bytes()];
    disk.read(t.offset, &mut b)?;
    let mut o = vec![0.0; n];
    decode(t.ty, &b, &mut o);
    Ok(o)
}
/// Decides, in the order the model will want them, which weights stay in RAM and which stream.
pub(crate) struct Plan<'a> { g: &'a Gguf, disk: &'a Arc<Disk>, budget: u64, piece: usize, pieces: Vec<Piece>, pinned: usize, keep_raw: bool }
impl<'a> Plan<'a> {
    pub fn new(g: &'a Gguf, disk: &'a Arc<Disk>, c: &Config) -> Self { Plan { g, disk, budget: c.budget, piece: c.piece, pieces: vec![], pinned: 0, keep_raw: false } }
    pub fn mat(&mut self, name: &str, cols: usize, rows: usize, force: bool) -> io::Result<Mat> {
        let t = self.g.tensor(name)?;
        if (t.cols, t.rows, t.depth) != (cols, rows, 1) { return bad(format!("{name} has the wrong shape")); }
        self.keep_raw |= matches!(t.ty, Ty::F16 | Ty::F32);
        let place = if force || (self.pinned + t.bytes()) as u64 <= self.budget {
            let mut b = vec![0; t.bytes()];
            self.disk.read(t.offset, &mut b)?;
            self.pinned += b.len();
            Place::Pinned(b)
        } else {
            let (rb, from) = (t.row_bytes(), self.pieces.len());
            let per = (self.piece / rb).max(1);
            for r in (0..rows).step_by(per) { let n = per.min(rows - r); self.pieces.push(Piece { off: t.offset + (r * rb) as u64, len: n * rb, row0: r, rows: n }); }
            Place::Streamed(self.pieces.len() - from)
        };
        Ok(Mat { ty: t.ty, rows, place })
    }
}
/// Adds new keys and values to a layer's memory. `total` is how many places it holds afterwards.
pub(crate) fn remember(c: &mut (Vec<u8>, Vec<u8>), k: &[f32], v: &[f32], hd: usize, total: usize, stride: usize) {
    let mut pad = vec![0f32; hd.next_multiple_of(32)];
    for (c, src) in [(&mut c.0, k), (&mut c.1, v)] {
        // Grow in steps: memory follows the conversation, not the maximum context.
        if c.capacity() < total * stride { c.reserve_exact(total.next_multiple_of(128) * stride - c.len()); }
        for head in src.chunks_exact(hd) { pad[..hd].copy_from_slice(head); pack_q8(&pad, c); }
    }
}
/// Each new place looks back over everything remembered, at most `window` places far.
#[allow(clippy::too_many_arguments)]
pub(crate) fn attend(pool: &mut Pool, cpu: Cpu, q: &[f32], mem: &(Vec<u8>, Vec<u8>), hd: usize, nh: usize, nkv: usize, p0: usize, stride: usize, scale: f32, window: usize) -> Vec<f32> {
    let hp = hd.next_multiple_of(32);
    let mut a = vec![0f32; q.len()];
    let (out, (ck, cv), share, kb) = (Out::new(&mut a), mem, nh / nkv, Ty::Q8_0.row_bytes(hp));
    pool.run(q.len() / hd, |j| {
        let (t, hh) = (j / nh, j % nh);
        let mut act = Act::default();
        act.set(&q[j * hd..][..hd], false);
        let np = p0 + t + 1;
        let first = np.saturating_sub(window);
        let at = |p: usize| p * stride + hh / share * kb;
        let mut s: Vec<f32> = (first..np).map(|p| cpu.dot(Ty::Q8_0, &ck[at(p)..][..kb], act.view()) * scale).collect();
        softmax(&mut s);
        let mut acc = vec![0f32; hp];
        for (p, &w) in s.iter().enumerate() { if w > 1e-9 { add_q8(&cv[at(first + p)..][..kb], w, &mut acc); } }
        // SAFETY: each (token, head) owns its own range.
        unsafe { out.part(j * hd, hd) }.copy_from_slice(&acc[..hd]);
    });
    a
}
impl Bias { fn add(&self, m: &mut [f32]) { if let Some(b) = &self.0 { for r in m.chunks_exact_mut(b.len()) { r.iter_mut().zip(b).for_each(|(a, b)| *a += b); } } } }

/// out[token][row] = weights[row] . activation[token]
pub(crate) fn mul(pool: &mut Pool, ring: &mut Ring, cpu: Cpu, m: &Mat, acts: &[Act], out: &mut [f32]) -> io::Result<()> {
    let rows = m.rows;
    let o = Out::new(out);
    let mut part = |w: &[u8], row0: usize, nr: usize| {
        let rb = w.len() / nr;
        let step = (nr / (pool.size() * 4)).max(8);
        pool.run(nr.div_ceil(step), |i| for r in i * step..((i + 1) * step).min(nr) {
            let wr = &w[r * rb..][..rb];
            for (t, a) in acts.iter().enumerate() {
                // SAFETY: each task owns its rows in every token's output.
                unsafe { o.part(t * rows + row0 + r, 1)[0] = cpu.dot(m.ty, wr, a.view()); }
            }
        });
    };
    match &m.place {
        Place::Pinned(w) => part(w, 0, rows),
        Place::Streamed(k) => for _ in 0..*k { ring.next(|p, w| part(w, p.row0, p.rows))?; },
    }
    Ok(())
}
pub(crate) fn activate(pool: &mut Pool, acts: &mut [Act], x: &[f32], w: usize, raw: bool) {
    struct P(*mut Act);
    unsafe impl Sync for P {}
    let n = x.len() / w;
    assert!(n <= acts.len());
    let p = &P(acts.as_mut_ptr());
    // SAFETY: one task per element.
    pool.run(n, |i| unsafe { (*{ p }.0.add(i)).set(&x[i * w..][..w], raw) });
}
pub(crate) fn normed(x: &[f32], w: &[f32], eps: f32) -> Vec<f32> { let mut o = x.to_vec(); for r in o.chunks_exact_mut(w.len()) { rms(r, w, eps); } o }
pub(crate) fn rms(r: &mut [f32], w: &[f32], eps: f32) {
    let s = 1.0 / (r.iter().map(|v| v * v).sum::<f32>() / r.len() as f32 + eps).sqrt();
    r.iter_mut().zip(w).for_each(|(a, b)| *a *= s * b);
}
pub(crate) fn rope(h: &mut [f32], inv: &[f32], pos: f32, neox: bool) {
    let half = h.len() / 2;
    for (i, f) in inv.iter().enumerate() {
        let (a, b) = if neox { (i, i + half) } else { (2 * i, 2 * i + 1) };
        let (s, c) = (pos * f).sin_cos();
        (h[a], h[b]) = (h[a] * c - h[b] * s, h[a] * s + h[b] * c);
    }
}
fn gated(g: &mut [f32], u: &[f32]) { g.iter_mut().zip(u).for_each(|(g, u)| *g = *g / (1.0 + (-*g).exp()) * u); }
pub fn softmax(s: &mut [f32]) {
    let m = s.iter().fold(f32::NEG_INFINITY, |a, &b| a.max(b));
    let mut t = 0.0;
    for v in s.iter_mut() { *v = (*v - m).exp(); t += *v; }
    s.iter_mut().for_each(|v| *v /= t);
}
pub(crate) fn pack_q8(x: &[f32], out: &mut Vec<u8>) {
    let mut q = [0i8; 32];
    for b in x.chunks_exact(32) { let s = quant32(b, &mut q); out.extend(f32_to_f16(s).to_le_bytes()); out.extend(q.iter().map(|&v| v as u8)); }
}
fn add_q8(w: &[u8], c: f32, out: &mut [f32]) {
    for (o, b) in out.chunks_exact_mut(32).zip(w.chunks_exact(34)) {
        let s = c * f16_to_f32(u16::from_le_bytes([b[0], b[1]]));
        for i in 0..32 { o[i] += s * b[2 + i] as i8 as f32; }
    }
}
