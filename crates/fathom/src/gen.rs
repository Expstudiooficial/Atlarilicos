//! Generation: sampling, and guessing ahead so one pass over storage can yield several tokens.
use crate::engine::{softmax, Engine};
use std::{io, time::{Duration, Instant}};

#[derive(Clone, Debug)]
pub struct Opts { pub max: usize, pub temp: f32, pub top_k: usize, pub top_p: f32, pub repeat: f32, pub seed: u64, /// Most tokens guessed per pass; 0 turns guessing off.
    pub guess: usize }
impl Default for Opts { fn default() -> Self { Opts { max: 256, temp: 0.7, top_k: 40, top_p: 0.9, repeat: 1.05, seed: 1, guess: 8 } } }

#[derive(Default, Clone, Debug)]
pub struct Stats { pub prompt: usize, pub tokens: usize, pub passes: usize, pub guessed: usize, pub accepted: usize, pub prompt_time: Duration, pub gen_time: Duration, pub stopped: bool }

struct Rng(u64);
impl Rng { fn f(&mut self) -> f32 { self.0 ^= self.0 << 13; self.0 ^= self.0 >> 7; self.0 ^= self.0 << 17; (self.0 >> 40) as f32 / (1u64 << 24) as f32 } }

fn sample(l: &mut [f32], hist: &[u32], o: &Opts, r: &mut Rng) -> u32 {
    if o.repeat != 1.0 {
        let (mut done, n) = (std::collections::HashSet::new(), l.len());
        for &t in hist.iter().rev().filter(|t| (**t as usize) < n).take(64) { if done.insert(t) { let v = &mut l[t as usize]; *v = if *v > 0.0 { *v / o.repeat } else { *v * o.repeat }; } }
    }
    if o.temp <= 0.0 { return argmax(l); }
    let k = o.top_k.clamp(1, l.len());
    let mut idx: Vec<u32> = (0..l.len() as u32).collect();
    let by = |a: &u32, b: &u32| l[*b as usize].total_cmp(&l[*a as usize]);
    if k < idx.len() { idx.select_nth_unstable_by(k - 1, by); idx.truncate(k); }
    idx.sort_unstable_by(by);
    let mut p: Vec<f32> = idx.iter().map(|&i| l[i as usize] / o.temp).collect();
    softmax(&mut p);
    let (mut c, mut keep) = (0.0, 0);
    for v in &p { c += v; keep += 1; if c >= o.top_p { break; } }
    let mut x = r.f() * c;
    for i in 0..keep { x -= p[i]; if x <= 0.0 { return idx[i]; } }
    idx[keep - 1]
}
fn argmax(l: &[f32]) -> u32 { l.iter().enumerate().max_by(|a, b| a.1.total_cmp(b.1)).map_or(0, |x| x.0 as u32) }

/// Guess from the text so far: if the last few tokens appeared before, assume the same follows.
fn lookup(h: &[u32], k: usize) -> Vec<u32> {
    for g in [4, 3, 2] {
        if h.len() <= g { continue; }
        let tail = &h[h.len() - g..];
        if let Some(i) = (0..h.len() - g).rev().find(|&i| &h[i..i + g] == tail) { return h[i + g..(i + g + k).min(h.len())].to_vec(); }
    }
    vec![]
}
impl Engine {
    /// Bring the cache in line with `want`, reusing the shared prefix. Leaves at least one token to run.
    fn sync(&mut self, want: &[u32]) -> usize {
        let same = self.seen.iter().zip(want).take_while(|(a, b)| a == b).count().min(want.len().saturating_sub(1));
        self.rewind(same);
        same
    }
    /// Guess with this (small) model: greedy continuation of `hist`.
    fn guess(&mut self, hist: &[u32], k: usize) -> io::Result<Vec<u32>> {
        if hist.len() + k > self.ctx { return Ok(vec![]); }
        let mut feed = hist[self.sync(hist)..].to_vec();
        let mut out = vec![];
        while out.len() < k {
            let mut l = vec![];
            for c in feed.chunks(256) { l = self.forward(c, false, |_, _| ())?; }
            let t = argmax(&l);
            out.push(t);
            feed = vec![t];
        }
        Ok(out)
    }

    /// Generate a reply. `on` receives each token's bytes and returns false to stop.
    /// Guessed tokens are only kept when the big model picks the same token itself, so the
    /// guesses change speed and never the result.
    pub fn generate(&mut self, prompt: &[u32], o: &Opts, mut helper: Option<&mut Engine>, mut progress: impl FnMut(usize, usize), mut on: impl FnMut(&[u8]) -> bool) -> io::Result<Stats> {
        let mut st = Stats { prompt: prompt.len(), ..Default::default() };
        if prompt.is_empty() || prompt.len() >= self.ctx { return Err(io::Error::new(io::ErrorKind::InvalidInput, "the prompt is empty or longer than the context window")); }
        if helper.as_ref().is_some_and(|h| h.vocab() != self.vocab() || h.tok.vocab != self.tok.vocab) { helper = None; }
        let mut rng = Rng(o.seed.max(1).wrapping_mul(0x9e3779b97f4a7c15) | 1);
        let mut hist = prompt.to_vec();
        let start = Instant::now();
        let from = self.sync(prompt);
        let mut l = vec![];
        for c in prompt[from..].chunks(512) { l = self.forward(c, false, &mut progress)?; st.passes += 1; }
        st.prompt_time = start.elapsed();
        let start = Instant::now();
        let mut next = sample(&mut l, &hist, o, &mut rng);
        let mut k = o.guess.min(4);
        'gen: loop {
            if self.tok.eos.contains(&next) || st.tokens >= o.max || hist.len() + 1 >= self.ctx { break; }
            hist.push(next); st.tokens += 1;
            if !on(self.tok.decode(next)) { st.stopped = true; break; }
            if st.tokens >= o.max { break; }
            let room = k.min(o.max - st.tokens).min(self.ctx - hist.len());
            let mut g = if o.guess > 0 { lookup(&hist, room) } else { vec![] };
            if let (true, Some(h)) = (o.guess > 0 && g.len() < 2, helper.as_deref_mut()) { g = h.guess(&hist, room)?; }
            let mut batch = vec![next];
            batch.extend(&g);
            let base = self.seen.len();
            let mut l = self.forward(&batch, true, &mut progress)?;
            st.passes += 1; st.guessed += g.len();
            let nv = self.vocab();
            for i in 0..batch.len() {
                next = sample(&mut l[i * nv..(i + 1) * nv], &hist, o, &mut rng);
                if i < g.len() && next == g[i] {
                    st.accepted += 1;
                    if self.tok.eos.contains(&next) { break 'gen; }
                    hist.push(next); st.tokens += 1;
                    if !on(self.tok.decode(next)) { st.stopped = true; self.rewind(base + i + 1); break 'gen; }
                } else {
                    self.rewind(base + i + 1);
                    // Guess further after a good run, less after a miss.
                    k = if i == g.len() { (k * 2).min(o.guess) } else { (i + 2).min(o.guess) };
                    break;
                }
            }
        }
        st.gen_time = start.elapsed();
        Ok(st)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn lookup_repeats_history() {
        assert_eq!(lookup(&[1, 2, 3, 4, 5, 9, 1, 2, 3], 2), [4, 5]);
        assert!(lookup(&[1, 2, 3], 4).is_empty());
    }
    #[test]
    fn sampling_respects_limits() {
        let mut r = Rng(77);
        let o = Opts { top_k: 2, top_p: 1.0, repeat: 1.0, ..Default::default() };
        for _ in 0..200 { assert!([1, 3].contains(&sample(&mut [0.0, 5.0, 1.0, 5.0], &[], &o, &mut r))); }
        assert_eq!(sample(&mut [0.0, 5.0, 4.9], &[1], &Opts { temp: 0.0, repeat: 1.5, ..o }, &mut r), 2);
    }
}
