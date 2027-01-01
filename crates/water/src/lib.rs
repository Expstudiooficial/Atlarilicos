//! How the water in buttons, switches and sliders moves. Small enough to run for every drop on every picture.

/// Steps are this short, whatever the screen does, so the water never blows up on a slow phone.
const STEP: f32 = 1.0 / 240.0;

/// One strip of water. The first half of `s` is how high each column stands (0..1), the second half how fast it rises.
/// `level` is how full it is, `lean` how far the phone leans (-1..1), `thick` runs from water (0) to honey (1).
/// Returns how much still moves: near zero means nothing needs drawing any more.
pub fn flow(s: &mut [f32], dt: f32, level: f32, lean: f32, thick: f32) -> f32 {
    let n = s.len() / 2; if n < 2 || s.iter().any(|v| !v.is_finite()) { s.iter_mut().for_each(|v| *v = 0.0); s[..n].fill(level); return 0.0; }
    let (h, v) = s[..n * 2].split_at_mut(n);
    let (pull, spread, drag) = (70.0, 1900.0 * (n * n) as f32 / 256.0, 1.6 + 9.0 * thick);
    // Water in a leaning glass lies slanted against the glass. A full or an empty glass has no room for that.
    let room = (level * (1.0 - level) * 4.0).clamp(0.0, 1.0); let want = |i: usize| level + lean * 0.35 * room * (i as f32 / (n - 1) as f32 - 0.5);
    let mut left = dt.clamp(0.0, 0.05);
    while left > 1e-5 {
        let d = left.min(STEP); left -= d;
        let mut before = h[0] - want(0);
        for i in 0..n {
            let u = h[i] - want(i); let next = if i + 1 < n { h[i + 1] - want(i + 1) } else { u };
            v[i] += (spread * (before - 2.0 * u + next) - pull * u - drag * v[i]) * d; before = u;
        }
        for i in 0..n { h[i] = (h[i] + v[i] * d).clamp(-0.25, 1.25); }
    }
    (0..n).map(|i| (h[i] - want(i)).abs().max(v[i].abs() * 0.06)).fold(0.0, f32::max)
}

/// A finger, or a drop, hits the water at `at` (0..1).
pub fn splash(s: &mut [f32], at: f32, force: f32) { let n = s.len() / 2; for i in 0..n { let d = (i as f32 / (n.max(2) - 1) as f32 - at) * 5.0; s[n + i] += force * (-d * d).exp(); } }

/// A drop on a rubber string: `s` is where it is and how fast it goes. Returns how much still moves.
pub fn pull(s: &mut [f32; 2], to: f32, stiff: f32, damp: f32, dt: f32) -> f32 {
    let mut left = dt.clamp(0.0, 0.05); if !(s[0].is_finite() && s[1].is_finite()) { *s = [to, 0.0]; }
    while left > 1e-5 { let d = left.min(STEP); left -= d; s[1] += (stiff * (to - s[0]) - damp * s[1]) * d; s[0] += s[1] * d; }
    (s[0] - to).abs().max(s[1].abs() * 0.05)
}

/// The sound of a drop: a bubble that closes, so its tone climbs while it fades. 22050 samples a second, 16 bits.
pub fn drop_sound() -> Vec<i16> {
    let (rate, mut turn) = (22050.0f32, 0.0f32);
    (0..2600).map(|i| { let t = i as f32 / rate; turn += std::f32::consts::TAU * (520.0 + 5200.0 * t) / rate; (turn.sin() * (-t * 38.0).exp() * (t * 900.0).min(1.0) * 9000.0) as i16 }).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    fn glass(level: f32) -> Vec<f32> { let mut s = vec![level; 12]; s.extend([0.0; 12]); s }
    #[test]
    fn waves_rise_and_then_rest() {
        let mut s = glass(0.5); splash(&mut s, 0.2, 2.0); let mut top = 0.0f32; let mut calm = 0;
        for i in 0..600 { let m = flow(&mut s, 1.0 / 60.0, 0.5, 0.0, 0.2); top = top.max(m); if m < 0.002 && calm == 0 { calm = i } }
        assert!(top > 0.03, "{top}"); assert!((30..360).contains(&calm), "rests after {calm} pictures"); assert!(s[..12].iter().all(|h| (h - 0.5).abs() < 0.002));
    }
    #[test]
    fn it_leans_with_the_phone_and_fills_up() {
        let mut s = glass(0.5); for _ in 0..600 { flow(&mut s, 1.0 / 60.0, 0.5, 1.0, 0.3); } assert!(s[11] - s[0] > 0.3, "{s:?}");
        for _ in 0..600 { flow(&mut s, 1.0 / 60.0, 1.0, 1.0, 0.3); } assert!(s[..12].iter().all(|h| (h - 1.0).abs() < 0.01));
    }
    #[test]
    fn nothing_makes_it_explode() {
        for n in [4, 12, 24] { let mut s = vec![0.5; n]; s.extend(vec![50.0; n]); for k in 0..400 { flow(&mut s, 0.5, (k % 2) as f32, 1.0, 0.0); assert!(s.iter().all(|v| v.is_finite()) && s[..n].iter().all(|h| (-0.25..=1.25).contains(h))); } }
        let mut s = vec![f32::NAN; 24]; flow(&mut s, 0.1, 0.4, 0.0, 0.0); assert!(s[..12].iter().all(|h| *h == 0.4));
        let mut d = [0.0, 0.0]; let mut over = 0.0f32; for _ in 0..200 { pull(&mut d, 1.0, 420.0, 22.0, 1.0 / 60.0); over = over.max(d[0]); } assert!((d[0] - 1.0).abs() < 1e-3 && over > 1.01 && over < 1.4, "{over}");
    }
    #[test]
    fn a_drop_is_short_and_not_too_loud() { let d = drop_sound(); assert!(d.iter().all(|v| v.abs() < 9500) && d.iter().any(|v| v.abs() > 3000) && d.last().unwrap().abs() < 400); }
}
