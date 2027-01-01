//! The Gemma 4 family (E2B, E4B): two kinds of attention, layers that borrow another layer's memory,
//! and a small extra vector for every token and layer that is read from storage when it is needed.
use crate::{engine::*, gguf::{bad, Gguf, Tensor, Ty, Val}, pool::{Out, Pool}, quant::*, store::*, vision::Eye};
use std::{collections::HashMap, fs::File, io, path::Path, sync::{atomic::Ordering::Relaxed, Arc}};

struct Layer {
    an: Vec<f32>, apn: Vec<f32>, fnorm: Vec<f32>, fpn: Vec<f32>, pn: Vec<f32>, qn: Vec<f32>, kn: Vec<f32>,
    q: Mat, kv: Option<(Mat, Mat)>, o: Mat, gate: Mat, up: Mat, down: Mat, pgate: Mat, pproj: Mat,
    scale: f32, hd: usize, near: bool, src: usize,
}
pub struct Gem { layers: Vec<Layer>, ple: Tensor, ple_proj: Mat, ple_norm: Vec<f32>, pd: usize, far: Vec<f32>, window: usize, cap: f32, pub eye: Option<Eye>, pics: HashMap<u32, Vec<f32>>, next: u32 }

/// Places in a picture travel through the conversation as token numbers above this one.
pub const PIC: u32 = 1 << 31;
/// Most places one picture may take.
pub const PLACES: usize = 1024;

pub fn open(path: &Path, c: &Config, g: Gguf) -> io::Result<Engine> {
    let num = |k: &str| g.meta.get(&format!("gemma4.{k}")).and_then(Val::u).map(|v| v as usize);
    let need = |k: &str| match num(k) { Some(v) if v > 0 => Ok(v), _ => bad(format!("model is missing {k}")) };
    let flt = |k: &str, d: f64| g.meta.get(&format!("gemma4.{k}")).and_then(Val::f).unwrap_or(d) as f32;
    let (dim, heads, nl) = (need("embedding_length")?, need("attention.head_count")?, need("block_count")?);
    let (kv, ff) = (num("attention.head_count_kv").unwrap_or(heads), need("feed_forward_length")?);
    let (far, close) = (need("attention.key_length")?, need("attention.key_length_swa")?);
    let pd = num("embedding_length_per_layer_input").unwrap_or(0);
    if g.tensors.keys().any(|k| k.contains("ffn_gate_inp")) || pd == 0 { return bad("this size of Gemma 4 is not supported yet (E2B and E4B are)"); }
    let near: Vec<bool> = g.meta.get("gemma4.attention.sliding_window_pattern").and_then(Val::a).map(|a| a.iter().map(|v| v.b().unwrap_or(false)).collect()).unwrap_or_default();
    let own = nl.saturating_sub(num("attention.shared_kv_layers").unwrap_or(0));
    let embd = g.tensor("token_embd.weight")?.clone();
    if near.len() != nl || own < 2 || kv == 0 || heads % kv != 0 || far % 2 != 0 || close % 2 != 0 || embd.cols != dim || near[own - 2] == near[own - 1] && own < nl { return bad("model dimensions do not add up"); }
    let disk = Arc::new(Disk { file: File::open(path)?, read: Default::default(), drop_cache: c.drop_cache });
    let small = |name: &str, n: usize| small(&g, &disk, name, n);
    let mut plan = Plan::new(&g, &disk, c);
    let ple = g.tensor("per_layer_token_embd.weight")?.clone();
    if ple.cols != pd * nl || ple.rows != embd.rows { return bad("model dimensions do not add up"); }
    let ple_proj = plan.mat("per_layer_model_proj.weight", dim, pd * nl, true)?;
    let mut layers = Vec::new();
    for i in 0..nl {
        let n = |s: &str| format!("blk.{i}.{s}.weight");
        let hd = if near[i] { close } else { far };
        layers.push(Layer {
            an: small(&n("attn_norm"), dim)?, apn: small(&n("post_attention_norm"), dim)?, fnorm: small(&n("ffn_norm"), dim)?, fpn: small(&n("post_ffw_norm"), dim)?, pn: small(&n("post_norm"), dim)?,
            qn: small(&n("attn_q_norm"), hd)?, kn: if i < own { small(&n("attn_k_norm"), hd)? } else { vec![] },
            q: plan.mat(&n("attn_q"), dim, heads * hd, false)?,
            kv: if i < own { Some((plan.mat(&n("attn_k"), dim, kv * hd, false)?, plan.mat(&n("attn_v"), dim, kv * hd, false)?)) } else { None },
            o: plan.mat(&n("attn_output"), heads * hd, dim, false)?,
            gate: plan.mat(&n("ffn_gate"), dim, ff, false)?, up: plan.mat(&n("ffn_up"), dim, ff, false)?, down: plan.mat(&n("ffn_down"), ff, dim, false)?,
            pgate: plan.mat(&n("inp_gate"), dim, pd, false)?, pproj: plan.mat(&n("proj"), pd, dim, false)?,
            scale: if g.tensors.contains_key(&n("layer_output_scale")) { small(&n("layer_output_scale"), 1)?[0] } else { 1.0 },
            hd, near: near[i], src: if i < own { i } else { (own - 2..own).find(|&j| near[j] == near[i]).unwrap_or(own - 1) },
        });
    }
    let oname = if g.tensors.contains_key("output.weight") { "output.weight" } else { "token_embd.weight" };
    let output = plan.mat(oname, dim, embd.rows, false)?;
    let inv = |hd: usize, base: f32| -> Vec<f32> { (0..hd / 2).map(|i| (base as f64).powf(-2.0 * i as f64 / hd as f64) as f32).collect() };
    let mut wide = inv(far, flt("rope.freq_base", 1e6));
    if g.tensors.contains_key("rope_freqs.weight") { for (a, b) in wide.iter_mut().zip(small("rope_freqs.weight", far / 2)?) { *a /= b; } }
    let d = Dims { dim, heads, kv, hd: close, vocab: embd.rows, eps: flt("attention.layer_norm_rms_epsilon", 1e-6), neox: true };
    let gem = Gem { ple, ple_proj, ple_norm: small("per_layer_proj_norm.weight", pd)?, pd, far: wide, window: need("attention.sliding_window")?, cap: flt("final_logit_softcapping", 0.0), eye: None, pics: HashMap::new(), next: 0, layers };
    let strides = (0..nl).map(|i| if i < own { kv * Ty::Q8_0.row_bytes(gem.layers[i].hd.next_multiple_of(32)) } else { 0 }).collect();
    let (onorm, ctx) = (small("output_norm.weight", dim)?, c.ctx.min(num("context_length").unwrap_or(c.ctx)).max(16));
    Engine::assemble(&g, c, plan, d, vec![], onorm, output, embd, inv(close, flt("rope.freq_base_swa", 1e4)), ctx, oname != "output.weight", strides, Some(Box::new(gem)))
}

impl Engine {
    /// Gives the model its eyes: the picture file that comes with it.
    pub fn open_eye(&mut self, path: &Path, keep: bool) -> io::Result<()> {
        let want = self.d.dim;
        let Some(g) = &mut self.gem else { return bad("this model cannot look at pictures") };
        g.eye = Some(Eye::open(path, want, keep)?);
        Ok(())
    }
    pub fn sees(&self) -> bool { self.gem.as_ref().is_some_and(|g| g.eye.is_some()) }
    /// Looks at a picture (rows of red, green, blue) and returns the numbers that stand for it in a prompt.
    pub fn look(&mut self, rgb: &[u8], w: usize, h: usize, detail: usize) -> io::Result<Vec<u32>> {
        let (pool, cpu, cancel) = (&mut self.pool, self.cpu, self.cancel.clone());
        let Some(g) = &mut self.gem else { return bad("this model cannot look at pictures") };
        let Some(eye) = &mut g.eye else { return bad("the picture part of this model is missing") };
        let v = eye.see(pool, cpu, &cancel, rgb, w, h, detail.min(PLACES))?;
        let (id, n) = (g.next, v.len() / self.d.dim);
        g.next = (g.next + 1) % (1 << 20);
        g.pics.insert(id, v);
        Ok((0..n as u32).map(|i| PIC | id << 10 | i).collect())
    }
    /// Forgets pictures that no longer stand in the conversation.
    pub fn keep_pics(&mut self, prompt: &[u32]) {
        let seen = &self.seen;
        if let Some(g) = &mut self.gem { let used: std::collections::HashSet<u32> = prompt.iter().chain(seen).filter(|t| **t >= PIC).map(|t| (t & !PIC) >> 10).collect(); g.pics.retain(|k, _| used.contains(k)); }
    }
    pub fn has(&self, t: &[u32]) -> bool { t.iter().all(|&t| self.known(t)) }
    pub(crate) fn known(&self, t: u32) -> bool { (t as usize) < self.d.vocab || t >= PIC && self.gem.as_ref().is_some_and(|g| g.pics.get(&((t & !PIC) >> 10)).is_some_and(|p| ((t & 1023) as usize) < p.len() / self.d.dim)) }

    pub(crate) fn gemma(&mut self, tokens: &[u32], all: bool, mut progress: impl FnMut(usize, usize)) -> io::Result<Vec<f32>> {
        let (n, p0) = (tokens.len(), self.seen.len());
        let Engine { d, pool, ring, acts, kv, cpu, inv, disk, embd, output, keep_raw, onorm, gem, strides, tied, cancel, .. } = self;
        let g = gem.as_deref_mut().unwrap();
        let (cpu, raw, dim, nh, nkv, eps) = (*cpu, *keep_raw, d.dim, d.heads, d.kv, d.eps);
        let nl = g.layers.len();
        // What each token is, and its extra vector for every layer.
        let mut x = vec![0f32; n * dim];
        let mut per = vec![0f32; n * nl * g.pd];
        {
            let (ox, op, err) = (Out::new(&mut x), Out::new(&mut per), std::sync::Mutex::new(None));
            let (root, pscale, w) = ((dim as f32).sqrt(), (g.pd as f32).sqrt() / 2f32.sqrt(), nl * g.pd);
            let (pics, ple, embd) = (&g.pics, &g.ple, &*embd);
            pool.run(n, |i| {
                let t = tokens[i];
                // SAFETY: one task per token.
                let (o, p) = unsafe { (ox.part(i * dim, dim), op.part(i * w, w)) };
                let mut go = || -> io::Result<()> {
                    let id = if t >= PIC { o.copy_from_slice(&pics[&((t & !PIC) >> 10)][(t & 1023) as usize * dim..][..dim]); 0 } else {
                        let rb = embd.row_bytes();
                        match &output.place {
                            Place::Pinned(w) if *tied => decode(embd.ty, &w[t as usize * rb..][..rb], o),
                            _ => { let mut b = vec![0; rb]; disk.read(embd.offset + t as u64 * rb as u64, &mut b)?; decode(embd.ty, &b, o) }
                        }
                        o.iter_mut().for_each(|v| *v *= root);
                        t
                    };
                    let mut b = vec![0; ple.row_bytes()];
                    disk.read(ple.offset + id as u64 * ple.row_bytes() as u64, &mut b)?;
                    decode(ple.ty, &b, p);
                    p.iter_mut().for_each(|v| *v *= pscale);
                    Ok(())
                };
                if let Err(e) = go() { *err.lock().unwrap() = Some(e); }
            });
            if let Some(e) = err.into_inner().unwrap() { return Err(e); }
        }
        activate(pool, acts, &x, dim, raw);
        let mut pp = vec![0f32; per.len()];
        mul(pool, ring, cpu, &g.ple_proj, &acts[..n], &mut pp)?;
        let half = 1.0 / 2f32.sqrt();
        for (v, o) in pp.chunks_exact_mut(g.pd).zip(per.chunks_exact_mut(g.pd)) { rms(v, &g.ple_norm, eps * dim as f32); for (o, v) in o.iter_mut().zip(v) { *o += *v * half; } }
        drop(pp);

        // Layers that borrow their memory only matter for the places whose answer is wanted.
        let mut from = 0;
        let want = if all { 0 } else { n - 1 };
        for (li, l) in g.layers.iter().enumerate() {
            if cancel.load(Relaxed) { return Err(io::Error::new(io::ErrorKind::Interrupted, "stopped")); }
            progress(li, nl);
            if l.kv.is_none() && from < want { x.drain(..(want - from) * dim); from = want; }
            let m = n - from;
            let (hd, rope_inv) = (l.hd, if l.near { &*inv } else { &g.far });
            let h = normed(&x, &l.an, eps);
            activate(pool, acts, &h, dim, raw);
            let mut q = vec![0f32; m * nh * hd]; mul(pool, ring, cpu, &l.q, &acts[..m], &mut q)?;
            spin(pool, &mut q, hd, nh, Some(&l.qn), eps, rope_inv, p0 + from);
            if let Some((mk, mv)) = &l.kv {
                let mut k = vec![0f32; m * nkv * hd]; mul(pool, ring, cpu, mk, &acts[..m], &mut k)?;
                let mut v = vec![0f32; m * nkv * hd]; mul(pool, ring, cpu, mv, &acts[..m], &mut v)?;
                spin(pool, &mut k, hd, nkv, Some(&l.kn), eps, rope_inv, p0 + from);
                let ones = vec![1f32; hd];
                v.chunks_exact_mut(hd).for_each(|v| rms(v, &ones, eps));
                remember(&mut kv[li], &k, &v, hd, p0 + n, strides[li]);
            }
            let a = attend(pool, cpu, &q, &kv[l.src], hd, nh, nkv, p0 + from, strides[l.src], 1.0, if l.near { g.window } else { usize::MAX });
            activate(pool, acts, &a, nh * hd, raw);
            let mut o = vec![0f32; m * dim]; mul(pool, ring, cpu, &l.o, &acts[..m], &mut o)?;
            add(&mut x, &normed(&o, &l.apn, eps));

            let h = normed(&x, &l.fnorm, eps);
            activate(pool, acts, &h, dim, raw);
            let ff = l.gate.rows;
            let mut gt = vec![0f32; m * ff]; mul(pool, ring, cpu, &l.gate, &acts[..m], &mut gt)?;
            let mut u = vec![0f32; m * ff]; mul(pool, ring, cpu, &l.up, &acts[..m], &mut u)?;
            gelu_gate(pool, &mut gt, &u);
            activate(pool, acts, &gt, ff, raw);
            mul(pool, ring, cpu, &l.down, &acts[..m], &mut o)?;
            add(&mut x, &normed(&o, &l.fpn, eps));

            activate(pool, acts, &x, dim, raw);
            let mut pg = vec![0f32; m * g.pd]; mul(pool, ring, cpu, &l.pgate, &acts[..m], &mut pg)?;
            let mut mine = vec![0f32; m * g.pd];
            for (i, o) in mine.chunks_exact_mut(g.pd).enumerate() { o.copy_from_slice(&per[((from + i) * nl + li) * g.pd..][..g.pd]); }
            gelu_gate(pool, &mut pg, &mine);
            activate(pool, acts, &pg, g.pd, raw);
            mul(pool, ring, cpu, &l.pproj, &acts[..m], &mut o)?;
            add(&mut x, &normed(&o, &l.pn, eps));
            if l.scale != 1.0 { x.iter_mut().for_each(|v| *v *= l.scale); }
        }
        if from < want { x.drain(..(want - from) * dim); }
        let h = normed(&x, onorm, eps);
        let m = h.len() / dim;
        activate(pool, acts, &h, dim, raw);
        let mut logits = vec![0f32; m * d.vocab];
        mul(pool, ring, cpu, output, &acts[..m], &mut logits)?;
        if g.cap > 0.0 { let c = g.cap; logits.iter_mut().for_each(|l| *l = (*l / c).tanh() * c); }
        progress(nl, nl);
        Ok(logits)
    }
}
fn add(x: &mut [f32], o: &[f32]) { x.iter_mut().zip(o).for_each(|(a, b)| *a += b); }
/// Evens out each head and turns it to its place in the text.
fn spin(pool: &mut Pool, m: &mut [f32], hd: usize, heads: usize, norm: Option<&[f32]>, eps: f32, inv: &[f32], p0: usize) {
    let (n, o) = (m.len() / hd, Out::new(m));
    // SAFETY: one task per head.
    pool.run(n, |i| { let h = unsafe { o.part(i * hd, hd) }; if let Some(w) = norm { rms(h, w, eps); } rope(h, inv, (p0 + i / heads) as f32, true); });
}
/// g = gelu(g) * u, with the same curve the model was trained with.
pub(crate) fn gelu_gate(pool: &mut Pool, g: &mut [f32], u: &[f32]) {
    const C: usize = 4096;
    let (n, o) = (g.len(), Out::new(g));
    // SAFETY: each task owns its own stretch.
    pool.run(n.div_ceil(C), |i| { let (a, z) = (i * C, (i * C + C).min(n)); for (g, u) in unsafe { o.part(a, z - a) }.iter_mut().zip(&u[a..z]) { *g = gelu(*g) * u; } });
}
fn gelu(x: f32) -> f32 { if x <= -10.0 { 0.0 } else if x >= 10.0 { x } else { 0.5 * x * (1.0 + (0.797_884_6 * (x + 0.044715 * x * x * x)).tanh()) } }
