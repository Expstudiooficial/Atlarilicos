//! Quantised dot products. Activations are always 8-bit in blocks of 32, whatever the
//! weight format, so one quantised activation serves every weight type.
use crate::gguf::Ty;

/// Branch-free, because it runs once per 32 weights. Infinities do not occur in weights.
#[inline(always)]
pub fn f16_to_f32(h: u16) -> f32 {
    let v = f32::from_bits((h as u32 & 0x7fff) << 13) * f32::from_bits(0x7780_0000);
    f32::from_bits(v.to_bits() | (h as u32 & 0x8000) << 16)
}
pub fn f32_to_f16(f: f32) -> u16 {
    let b = f.to_bits();
    let (s, a) = ((b >> 16 & 0x8000) as u16, f.abs());
    if a < 6.1035156e-5 { return s | (a * 16_777_216.0).round() as u16; }
    if a >= 65504.0 { return s | 0x7bff; }
    s | (((b & 0x7fff_ffff) + 0x1000 >> 13) - (112 << 10)) as u16
}
#[inline(always)] fn h(b: &[u8]) -> f32 { f16_to_f32(u16::from_le_bytes([b[0], b[1]])) }

/// 8-bit activations: 32 values share a scale; `sum` is each half-block's total.
#[derive(Default, Clone)]
pub struct Act { pub q: Vec<i8>, pub scale: Vec<f32>, pub sum: Vec<i32>, pub raw: Vec<f32> }

#[derive(Clone, Copy)]
pub struct ActRef<'a> { pub q: &'a [i8], pub scale: &'a [f32], pub sum: &'a [i32], pub raw: &'a [f32] }

impl Act {
    pub fn view(&self) -> ActRef<'_> { ActRef { q: &self.q, scale: &self.scale, sum: &self.sum, raw: &self.raw } }
    /// The part covering 32-value blocks `from..from + n`.
    pub fn blocks(&self, from: usize, n: usize) -> ActRef<'_> {
        ActRef { q: &self.q[from * 32..(from + n) * 32], scale: &self.scale[from..from + n], sum: &self.sum[from..from + n], raw: &[] }
    }
    pub fn set(&mut self, x: &[f32], keep_raw: bool) {
        let nb = x.len().div_ceil(32);
        self.q.clear(); self.q.resize(nb * 32, 0);
        self.scale.resize(nb, 0.0); self.sum.resize(nb, 0);
        for (b, xs) in x.chunks(32).enumerate() {
            let q = &mut self.q[b * 32..b * 32 + 32];
            self.scale[b] = quant32(xs, q);
            self.sum[b] = q.iter().map(|&v| v as i32).sum();
        }
        self.raw.clear();
        if keep_raw { self.raw.extend_from_slice(x); }
    }
}

/// Quantise up to 32 floats to i8; returns the scale that turns them back.
pub fn quant32(x: &[f32], q: &mut [i8]) -> f32 {
    let m = x.iter().fold(0f32, |a, v| a.max(v.abs()));
    if m == 0.0 || !m.is_finite() { q.fill(0); return 0.0; }
    let inv = 127.0 / m;
    for (o, v) in q.iter_mut().zip(x) { *o = (v * inv).round() as i8; }
    m / 127.0
}

/// Decode one row to floats (embedding lookups and small tensors).
pub fn decode(ty: Ty, w: &[u8], out: &mut [f32]) {
    match ty {
        Ty::F32 => for (o, b) in out.iter_mut().zip(w.chunks_exact(4)) { *o = f32::from_le_bytes([b[0], b[1], b[2], b[3]]); },
        Ty::F16 => for (o, b) in out.iter_mut().zip(w.chunks_exact(2)) { *o = h(b); },
        Ty::Q4_0 => for (o, b) in out.chunks_exact_mut(32).zip(w.chunks_exact(18)) {
            let d = h(b);
            for i in 0..16 { o[i] = d * ((b[2 + i] & 15) as f32 - 8.0); o[16 + i] = d * ((b[2 + i] >> 4) as f32 - 8.0); }
        },
        Ty::Q4_1 => for (o, b) in out.chunks_exact_mut(32).zip(w.chunks_exact(20)) {
            let (d, m) = (h(b), h(&b[2..]));
            for i in 0..16 { o[i] = d * (b[4 + i] & 15) as f32 + m; o[16 + i] = d * (b[4 + i] >> 4) as f32 + m; }
        },
        Ty::Q8_0 => for (o, b) in out.chunks_exact_mut(32).zip(w.chunks_exact(34)) {
            let d = h(b);
            for i in 0..32 { o[i] = d * b[2 + i] as i8 as f32; }
        },
        Ty::Q4K | Ty::Q5K => {
            let sz = ty.block().1;
            for (o, b) in out.chunks_exact_mut(256).zip(w.chunks_exact(sz)) {
                let (d, dm) = (h(b), h(&b[2..]));
                let (ls, lm) = k_scales(&b[4..16]);
                for i in 0..256 { let j = i / 32; o[i] = d * ls[j] as f32 * k_val(ty, b, i) as f32 - dm * lm[j] as f32; }
            }
        }
        Ty::Q6K => for (o, b) in out.chunks_exact_mut(256).zip(w.chunks_exact(210)) {
            let d = h(&b[208..]);
            for i in 0..256 { o[i] = d * b[192 + i / 16] as i8 as f32 * q6_val(b, i) as f32; }
        },
    }
}

/// Eight 6-bit scales and eight 6-bit minimums packed in 12 bytes.
#[inline]
fn k_scales(s: &[u8]) -> ([u8; 8], [u8; 8]) {
    let (mut a, mut b) = ([0; 8], [0; 8]);
    for i in 0..4 {
        a[i] = s[i] & 63; b[i] = s[4 + i] & 63;
        a[4 + i] = (s[8 + i] & 15) | (s[i] >> 6) << 4;
        b[4 + i] = (s[8 + i] >> 4) | (s[4 + i] >> 6) << 4;
    }
    (a, b)
}
#[inline]
fn k_val(ty: Ty, b: &[u8], i: usize) -> u8 {
    let (g, j) = (i / 64, i % 64);
    let (qs, hi) = if ty == Ty::Q4K { (&b[16..], 0) } else { (&b[48..], (b[16 + j % 32] >> (2 * g + j / 32) & 1) << 4) };
    let v = qs[g * 32 + j % 32];
    (if j < 32 { v & 15 } else { v >> 4 }) | hi
}
#[inline]
fn q6_val(b: &[u8], i: usize) -> i32 {
    let (g, j) = (i / 128, i % 128);
    let (l, hb) = (b[g * 64 + j % 64], b[128 + g * 32 + j % 32] >> (2 * (j / 32)) & 3);
    ((if j < 64 { l & 15 } else { l >> 4 }) | hb << 4) as i32 - 32
}

/// Portable reference kernel. The SIMD kernels are tested against this one.
pub fn dot_scalar(ty: Ty, w: &[u8], a: ActRef) -> f32 {
    let mut s = 0f32;
    match ty {
        Ty::F32 | Ty::F16 => {
            let sz = ty.block().1;
            for (x, b) in a.raw.iter().zip(w.chunks_exact(sz)) { s += x * if sz == 2 { h(b) } else { f32::from_le_bytes([b[0], b[1], b[2], b[3]]) }; }
        }
        Ty::Q4_0 => for (i, b) in w.chunks_exact(18).enumerate() {
            let x = &a.q[i * 32..i * 32 + 32];
            let mut t = 0i32;
            for k in 0..16 { t += ((b[2 + k] & 15) as i32 - 8) * x[k] as i32 + ((b[2 + k] >> 4) as i32 - 8) * x[16 + k] as i32; }
            s += h(b) * a.scale[i] * t as f32;
        },
        Ty::Q4_1 => for (i, b) in w.chunks_exact(20).enumerate() {
            let x = &a.q[i * 32..i * 32 + 32];
            let t: i32 = (0..16).map(|k| (b[4 + k] & 15) as i32 * x[k] as i32 + (b[4 + k] >> 4) as i32 * x[16 + k] as i32).sum();
            s += a.scale[i] * (h(b) * t as f32 + h(&b[2..]) * a.sum[i] as f32);
        },
        Ty::Q8_0 => for (i, b) in w.chunks_exact(34).enumerate() {
            let x = &a.q[i * 32..i * 32 + 32];
            let t: i32 = x.iter().zip(&b[2..]).map(|(&x, &w)| x as i32 * w as i8 as i32).sum();
            s += h(b) * a.scale[i] * t as f32;
        },
        Ty::Q4K | Ty::Q5K => for (i, b) in w.chunks_exact(ty.block().1).enumerate() {
            let (d, dm) = (h(b), h(&b[2..]));
            let (ls, lm) = k_scales(&b[4..16]);
            for j in 0..8 {
                let c = i * 8 + j;
                let t: i32 = (0..32).map(|k| k_val(ty, b, j * 32 + k) as i32 * a.q[c * 32 + k] as i32).sum();
                s += a.scale[c] * (d * (ls[j] as i32 * t) as f32 - dm * (lm[j] as i32 * a.sum[c]) as f32);
            }
        },
        Ty::Q6K => for (i, b) in w.chunks_exact(210).enumerate() {
            let d = h(&b[208..]);
            for j in 0..16 {
                let c = i * 16 + j;
                let t: i32 = (0..16).map(|k| q6_val(b, j * 16 + k) * a.q[c * 16 + k] as i32).sum();
                s += d * a.scale[c / 2] * (b[192 + j] as i8 as i32 * t) as f32;
            }
        },
    }
    s
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Cpu { Scalar, #[cfg(target_arch = "x86_64")] Avx2, #[cfg(target_arch = "aarch64")] Neon, #[cfg(target_arch = "aarch64")] Dotprod }

impl Cpu {
    pub fn detect() -> Cpu {
        #[cfg(target_arch = "x86_64")]
        if is_x86_feature_detected!("avx2") && is_x86_feature_detected!("fma") { return Cpu::Avx2; }
        #[cfg(target_arch = "aarch64")]
        return if std::arch::is_aarch64_feature_detected!("dotprod") { Cpu::Dotprod } else { Cpu::Neon };
        #[allow(unreachable_code)]
        Cpu::Scalar
    }
    /// Dot product of one weight row and one activation vector.
    #[inline]
    pub fn dot(self, ty: Ty, w: &[u8], a: ActRef) -> f32 {
        // The unsafe kernels read exactly these ranges.
        let (e, b) = ty.block();
        let n = w.len() / b * e;
        if matches!(ty, Ty::F32 | Ty::F16) { return dot_scalar(ty, w, a); }
        assert!(a.q.len() >= n && a.scale.len() * 32 >= n && a.sum.len() * 32 >= n);
        match self {
            Cpu::Scalar => dot_scalar(ty, w, a),
            // SAFETY: the variant is only built after its CPU features were detected; lengths checked above.
            #[cfg(target_arch = "x86_64")] Cpu::Avx2 => unsafe { x86::dot(ty, w, a) },
            #[cfg(target_arch = "aarch64")] Cpu::Neon => unsafe { arm::plain::dot(ty, w, a) },
            #[cfg(target_arch = "aarch64")] Cpu::Dotprod => unsafe { arm::fast::dot(ty, w, a) },
        }
    }
}

#[cfg(target_arch = "x86_64")]
mod x86 {
    use super::*;
    use std::arch::x86_64::*;

    #[inline] #[target_feature(enable = "avx2,fma")]
    unsafe fn sum(v: __m256) -> f32 {
        let x = _mm_add_ps(_mm256_castps256_ps128(v), _mm256_extractf128_ps(v, 1));
        let x = _mm_add_ps(x, _mm_movehl_ps(x, x));
        _mm_cvtss_f32(_mm_add_ss(x, _mm_shuffle_ps(x, x, 1)))
    }
    #[inline] #[target_feature(enable = "avx2,fma")]
    unsafe fn mul(w: __m256i, x: __m256i) -> __m256i {
        _mm256_madd_epi16(_mm256_maddubs_epi16(_mm256_sign_epi8(w, w), _mm256_sign_epi8(x, w)), _mm256_set1_epi16(1))
    }
    #[inline] #[target_feature(enable = "avx2,fma")]
    unsafe fn mul_u(w: __m256i, x: __m256i) -> __m256i { _mm256_madd_epi16(_mm256_maddubs_epi16(w, x), _mm256_set1_epi16(1)) }
    #[inline] #[target_feature(enable = "avx2,fma")]
    unsafe fn ld(p: *const u8) -> __m256i { _mm256_loadu_si256(p as *const __m256i) }

    #[target_feature(enable = "avx2,fma")]
    pub unsafe fn dot(ty: Ty, w: &[u8], a: ActRef) -> f32 {
        let (mut acc, m4) = (_mm256_setzero_ps(), _mm256_set1_epi8(15));
        let q = a.q.as_ptr() as *const u8;
        let mut extra = 0f32;
        match ty {
            Ty::Q4_0 => {
                let (n, s, e, one) = (w.len() / 18, a.scale.as_ptr(), _mm256_set1_epi8(8), _mm256_set1_epi16(1));
                let mut acc2 = acc;
                let step = |i: usize, acc: __m256| {
                    let b = w.as_ptr().add(i * 18);
                    let r = _mm_loadu_si128(b.add(2) as _);
                    let v = _mm256_and_si256(_mm256_set_m128i(_mm_srli_epi16(r, 4), r), m4);
                    let x = ld(q.add(i * 32));
                    // (v - 8) * x == v * x - 8 * x, and both halves fit in 16 bits.
                    let t = _mm256_madd_epi16(_mm256_sub_epi16(_mm256_maddubs_epi16(v, x), _mm256_maddubs_epi16(e, x)), one);
                    let c = f16_to_f32((b as *const u16).read_unaligned()) * *s.add(i);
                    _mm256_fmadd_ps(_mm256_set1_ps(c), _mm256_cvtepi32_ps(t), acc)
                };
                for i in 0..n / 2 { acc = step(i * 2, acc); acc2 = step(i * 2 + 1, acc2); }
                if n % 2 == 1 { acc = step(n - 1, acc); }
                acc = _mm256_add_ps(acc, acc2);
            }
            Ty::Q4_1 => for (i, b) in w.chunks_exact(20).enumerate() {
                let r = _mm_loadu_si128(b.as_ptr().add(4) as _);
                let v = _mm256_and_si256(_mm256_set_m128i(_mm_srli_epi16(r, 4), r), m4);
                acc = _mm256_fmadd_ps(_mm256_set1_ps(h(b) * a.scale[i]), _mm256_cvtepi32_ps(mul_u(v, ld(q.add(i * 32)))), acc);
                extra += h(&b[2..]) * a.scale[i] * a.sum[i] as f32;
            },
            Ty::Q8_0 => for (i, b) in w.chunks_exact(34).enumerate() {
                let t = mul(ld(b.as_ptr().add(2)), ld(q.add(i * 32)));
                acc = _mm256_fmadd_ps(_mm256_set1_ps(h(b) * a.scale[i]), _mm256_cvtepi32_ps(t), acc);
            },
            Ty::Q4K | Ty::Q5K => for (i, b) in w.chunks_exact(ty.block().1).enumerate() {
                let (d, dm) = (h(b), h(&b[2..]));
                let (ls, lm) = k_scales(&b[4..16]);
                let five = ty == Ty::Q5K;
                let hb = if five { ld(b.as_ptr().add(16)) } else { _mm256_setzero_si256() };
                for j in 0..8 {
                    let c = i * 8 + j;
                    let r = ld(b.as_ptr().add(if five { 48 } else { 16 } + j / 2 * 32));
                    let mut v = _mm256_and_si256(if j & 1 == 1 { _mm256_srli_epi16(r, 4) } else { r }, m4);
                    if five { v = _mm256_or_si256(v, _mm256_slli_epi16(_mm256_and_si256(_mm256_srl_epi16(hb, _mm_cvtsi32_si128(j as i32)), _mm256_set1_epi8(1)), 4)); }
                    acc = _mm256_fmadd_ps(_mm256_set1_ps(d * ls[j] as f32 * a.scale[c]), _mm256_cvtepi32_ps(mul_u(v, ld(q.add(c * 32)))), acc);
                    extra -= dm * a.scale[c] * (lm[j] as i32 * a.sum[c]) as f32;
                }
            },
            Ty::Q6K => for (i, b) in w.chunks_exact(210).enumerate() {
                let d = h(&b[208..]);
                for j in 0..8 {
                    let (c, g, k) = (i * 8 + j, j / 4, j % 4);
                    let l = ld(b.as_ptr().add(g * 64 + k % 2 * 32));
                    let l = _mm256_and_si256(if k >= 2 { _mm256_srli_epi16(l, 4) } else { l }, m4);
                    let hb = _mm256_srl_epi16(ld(b.as_ptr().add(128 + g * 32)), _mm_cvtsi32_si128(2 * k as i32));
                    let v = _mm256_or_si256(l, _mm256_slli_epi16(_mm256_and_si256(hb, _mm256_set1_epi8(3)), 4));
                    let t = _mm256_cvtepi32_ps(mul(_mm256_sub_epi8(v, _mm256_set1_epi8(32)), ld(q.add(c * 32))));
                    let sc = d * a.scale[c];
                    let s = |x: usize| _mm_set1_ps(sc * b[192 + j * 2 + x] as i8 as f32);
                    acc = _mm256_fmadd_ps(_mm256_set_m128(s(1), s(0)), t, acc);
                }
            },
            _ => return dot_scalar(ty, w, a),
        }
        sum(acc) + extra
    }
}

#[cfg(target_arch = "aarch64")]
mod arm {
    macro_rules! kernels { ($name:ident, $feat:literal, $mla:item) => { pub mod $name {
        use super::super::*;
        use std::arch::aarch64::*;
        #[allow(unused_imports)] use std::arch::asm;
        #[inline] #[target_feature(enable = $feat)] $mla
        #[inline] #[target_feature(enable = $feat)]
        unsafe fn mul(w0: int8x16_t, w1: int8x16_t, x: *const i8) -> int32x4_t {
            mla(mla(vdupq_n_s32(0), w0, vld1q_s8(x)), w1, vld1q_s8(x.add(16)))
        }
        #[target_feature(enable = $feat)]
        pub unsafe fn dot(ty: Ty, w: &[u8], a: ActRef) -> f32 {
            let (mut acc, m4) = (vdupq_n_f32(0.0), vdupq_n_u8(15));
            let q = a.q.as_ptr();
            let mut extra = 0f32;
            match ty {
                Ty::Q4_0 => for (i, b) in w.chunks_exact(18).enumerate() {
                    let (r, e) = (vld1q_u8(b.as_ptr().add(2)), vdupq_n_s8(8));
                    let t = mul(vsubq_s8(vreinterpretq_s8_u8(vandq_u8(r, m4)), e), vsubq_s8(vreinterpretq_s8_u8(vshrq_n_u8::<4>(r)), e), q.add(i * 32));
                    acc = vfmaq_n_f32(acc, vcvtq_f32_s32(t), h(b) * a.scale[i]);
                },
                Ty::Q4_1 => for (i, b) in w.chunks_exact(20).enumerate() {
                    let r = vld1q_u8(b.as_ptr().add(4));
                    let t = mul(vreinterpretq_s8_u8(vandq_u8(r, m4)), vreinterpretq_s8_u8(vshrq_n_u8::<4>(r)), q.add(i * 32));
                    acc = vfmaq_n_f32(acc, vcvtq_f32_s32(t), h(b) * a.scale[i]);
                    extra += h(&b[2..]) * a.scale[i] * a.sum[i] as f32;
                },
                Ty::Q8_0 => for (i, b) in w.chunks_exact(34).enumerate() {
                    let p = b.as_ptr().add(2) as *const i8;
                    acc = vfmaq_n_f32(acc, vcvtq_f32_s32(mul(vld1q_s8(p), vld1q_s8(p.add(16)), q.add(i * 32))), h(b) * a.scale[i]);
                },
                Ty::Q4K | Ty::Q5K => for (i, b) in w.chunks_exact(ty.block().1).enumerate() {
                    let (d, dm) = (h(b), h(&b[2..]));
                    let (ls, lm) = k_scales(&b[4..16]);
                    let five = ty == Ty::Q5K;
                    for j in 0..8 {
                        let c = i * 8 + j;
                        let p = b.as_ptr().add(if five { 48 } else { 16 } + j / 2 * 32);
                        let get = |o: usize| {
                            let r = vld1q_u8(p.add(o));
                            let mut v = if j & 1 == 1 { vshrq_n_u8::<4>(r) } else { vandq_u8(r, m4) };
                            if five {
                                let hb = vshlq_u8(vld1q_u8(b.as_ptr().add(16 + o)), vdupq_n_s8(-(j as i8)));
                                v = vorrq_u8(v, vshlq_n_u8::<4>(vandq_u8(hb, vdupq_n_u8(1))));
                            }
                            vreinterpretq_s8_u8(v)
                        };
                        acc = vfmaq_n_f32(acc, vcvtq_f32_s32(mul(get(0), get(16), q.add(c * 32))), d * ls[j] as f32 * a.scale[c]);
                        extra -= dm * a.scale[c] * (lm[j] as i32 * a.sum[c]) as f32;
                    }
                },
                Ty::Q6K => for (i, b) in w.chunks_exact(210).enumerate() {
                    let d = h(&b[208..]);
                    for j in 0..16 {
                        let (c, g, k, o) = (i * 16 + j, j / 8, j % 8 / 2, j % 2 * 16);
                        let l = vld1q_u8(b.as_ptr().add(g * 64 + k % 2 * 32 + o));
                        let l = if k >= 2 { vshrq_n_u8::<4>(l) } else { vandq_u8(l, m4) };
                        let hb = vandq_u8(vshlq_u8(vld1q_u8(b.as_ptr().add(128 + g * 32 + o)), vdupq_n_s8(-2 * k as i8)), vdupq_n_u8(3));
                        let v = vsubq_s8(vreinterpretq_s8_u8(vorrq_u8(l, vshlq_n_u8::<4>(hb))), vdupq_n_s8(32));
                        let t = mla(vdupq_n_s32(0), v, vld1q_s8(q.add(c * 16)));
                        acc = vfmaq_n_f32(acc, vcvtq_f32_s32(t), d * a.scale[c / 2] * b[192 + j] as i8 as f32);
                    }
                },
                _ => return dot_scalar(ty, w, a),
            }
            vaddvq_f32(acc) + extra
        }
    } } }
    kernels!(plain, "neon", unsafe fn mla(acc: int32x4_t, w: int8x16_t, x: int8x16_t) -> int32x4_t {
        vpadalq_s16(vpadalq_s16(acc, vmull_s8(vget_low_s8(w), vget_low_s8(x))), vmull_high_s8(w, x))
    });
    // The sdot intrinsic is not stable Rust yet, the instruction is.
    kernels!(fast, "neon,dotprod", unsafe fn mla(acc: int32x4_t, w: int8x16_t, x: int8x16_t) -> int32x4_t {
        let mut r = acc;
        asm!("sdot {r:v}.4s, {w:v}.16b, {x:v}.16b", r = inout(vreg) r, w = in(vreg) w, x = in(vreg) x, options(pure, nomem, nostack, preserves_flags));
        r
    });
}

#[cfg(test)]
mod tests {
    use super::*;
    fn rng(s: &mut u64) -> u64 { *s ^= *s << 13; *s ^= *s >> 7; *s ^= *s << 17; *s }

    fn row(ty: Ty, n: usize, s: &mut u64) -> Vec<u8> {
        let mut w: Vec<u8> = (0..ty.row_bytes(n)).map(|_| rng(s) as u8).collect();
        let (_, b) = ty.block();
        // Replace the f16 fields with sane positive scales.
        for blk in w.chunks_exact_mut(b) {
            let at: &[usize] = match ty { Ty::Q4_0 | Ty::Q8_0 => &[0], Ty::Q4_1 | Ty::Q4K | Ty::Q5K => &[0, 2], Ty::Q6K => &[208], _ => &[] };
            for &i in at { blk[i] = rng(s) as u8; blk[i + 1] = 0x20 | rng(s) as u8 & 7; }
        }
        w
    }

    #[test]
    fn every_kernel_matches_decoded_weights() {
        let mut s = 0x9e3779b97f4a7c15;
        for ty in [Ty::Q4_0, Ty::Q4_1, Ty::Q8_0, Ty::Q4K, Ty::Q5K, Ty::Q6K] {
            for _ in 0..50 {
                let n = 1024;
                let w = row(ty, n, &mut s);
                let x: Vec<f32> = (0..n).map(|_| (rng(&mut s) % 2001) as f32 / 1000.0 - 1.0).collect();
                let mut a = Act::default();
                a.set(&x, false);
                let mut d = vec![0.0; n];
                decode(ty, &w, &mut d);
                let exact: f64 = d.iter().enumerate().map(|(i, w)| *w as f64 * a.q[i] as f64 * a.scale[i / 32] as f64).sum();
                let mag: f64 = d.iter().zip(&x).map(|(w, x)| (*w as f64 * *x as f64).abs()).sum();
                #[allow(unused_mut)] let mut cpus = vec![Cpu::Scalar, Cpu::detect()];
                #[cfg(target_arch = "aarch64")] cpus.push(Cpu::Neon);
                for c in cpus { let g = c.dot(ty, &w, a.view()) as f64; assert!((g - exact).abs() < 1e-5 * mag + 1e-6, "{ty:?} {c:?} {g} vs {exact}"); }
            }
        }
    }
    #[test]
    fn f16_round_trip() {
        for v in [0.0f32, 1.0, -0.37, 6e-6, 1e-3, 1234.5] { assert!((f16_to_f32(f32_to_f16(v)) - v).abs() <= v.abs() * 1e-3 + 6e-8); }
        for (h, f) in [(0x3c00, 1.0), (0xc000, -2.0), (0x0001, 5.9604645e-8), (0x7bff, 65504.0), (0, 0.0)] { assert_eq!(f16_to_f32(h), f); }
    }
}
