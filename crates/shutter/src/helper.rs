//! A tiny helper that learns from the video itself how to steady it.
//!
//! It takes a small grey picture of the middle of every other frame, finds how far the picture really moved, and compares that
//! with what the turning sensor said. From many such pairs it learns three things about this phone: how strong the correction
//! has to be on each side (and which way, so a sensor that is mounted the other way round gets fixed by itself), and how late
//! the pictures come compared with the sensor. It is a handful of numbers trained on the phone while you film. Nothing leaves it.
use crate::Steady;

/// Side of the small grey picture.
pub const SIDE: usize = 64;
/// How far a picture may have moved, in its own pixels.
const SEARCH: i32 = 7;
/// How late the pictures may be, in nanoseconds, tried in steps.
const LATE: [i64; 13] = { let mut l = [0; 13]; let mut i = 0; while i < 13 { l[i] = (i as i64 - 6) * 5_000_000; i += 1; } l };

#[derive(Clone, Debug, PartialEq)]
pub struct Known { pub gain: (f64, f64), pub late: i64, pub sure: f64 }
impl Default for Known { fn default() -> Self { Known { gain: (1.0, 1.0), late: 0, sure: 0.0 } } }

#[derive(Default)]
pub struct Helper { prev: Option<(i64, Vec<u8>)>, sums: Vec<[f64; 6]>, pub known: Known, pub seen: u32 }
impl Helper {
    pub fn new(k: Known) -> Self { Helper { known: k, ..Default::default() } }
    /// One small picture of the middle, taken at `t`. `scale` is how many pixels of the camera picture one of its pixels is.
    pub fn look(&mut self, t: i64, img: Vec<u8>, scale: f64, lens: f64, front: bool, s: &Steady) {
        if img.len() != SIDE * SIDE || !(scale > 0.0) || !(lens > 1.0) { return; }
        let Some((t0, old)) = self.prev.replace((t, img)) else { return }; let dt = t - t0; if dt <= 0 || dt > 200_000_000 { return; }
        let Some((mx, my)) = motion(&old, &self.prev.as_ref().unwrap().1) else { return }; let (mx, my) = (mx * scale, my * scale);
        if self.sums.len() != LATE.len() { self.sums = vec![[0.0; 6]; LATE.len()]; }
        let way = if front { -1.0 } else { 1.0 }; let mut any = false;
        for (i, l) in LATE.iter().enumerate() {
            // A picture that is `l` late shows what the sensor said `l` before it.
            let (Some(a), Some(b)) = (s.turned(t0 - l), s.turned(t - l)) else { continue };
            // What the sensor says the picture did: the same formula the frame uses to follow it.
            let (px, py) = (way * lens * (b.1 - a.1), -lens * (b.0 - a.0)); let x = &mut self.sums[i];
            for v in x.iter_mut() { *v *= 0.992; }
            x[0] += px * px; x[1] += px * mx; x[2] += mx * mx; x[3] += py * py; x[4] += py * my; x[5] += my * my; any = true;
        }
        if any { self.seen += 1; self.think(); }
    }
    /// Picks the lateness that explains the pictures best, and the strength that goes with it.
    fn think(&mut self) {
        let fit = |x: &[f64; 6]| { let e = |a: f64, b: f64, c: f64| if a > 1e-9 { c - b * b / a } else { c }; (e(x[0], x[1], x[2]) + e(x[3], x[4], x[5]), x[2] + x[5]) };
        let Some((i, x)) = self.sums.iter().enumerate().filter(|x| x.1[0] > 0.0 && x.1[3] > 0.0).min_by(|a, b| fit(a.1).0.total_cmp(&fit(b.1).0)) else { return };
        let (err, all) = fit(x); let sure = if all > 1e-9 { (1.0 - err / all).clamp(0.0, 1.0) } else { 0.0 };
        // Until the phone has moved enough and the numbers agree, it keeps what it had.
        let moved = x[0].min(x[3]) > 4000.0; if !moved || self.seen < 20 || sure < 0.5 { return; }
        let g = |a: f64, b: f64, old: f64| { let v = b / a; if v.abs() < 0.3 || v.abs() > 3.0 { old } else { v } };
        self.known = Known { gain: (g(x[0], x[1], self.known.gain.0), g(x[3], x[4], self.known.gain.1)), late: LATE[i], sure };
    }
}

/// How far picture `b` moved against picture `a`, in pixels, or nothing when the picture has too little in it to tell.
pub fn motion(a: &[u8], b: &[u8]) -> Option<(f64, f64)> {
    let n = SIDE as i32; let s = SEARCH; let w = (2 * s + 1) as usize; let mut cost = vec![0f64; w * w];
    for dy in -s..=s { for dx in -s..=s { let mut sum = 0u32;
        for y in s..n - s { for x in s..n - s { sum += (b[(y * n + x) as usize] as i32 - a[((y - dy) * n + x - dx) as usize] as i32).unsigned_abs(); } }
        cost[((dy + s) as usize) * w + (dx + s) as usize] = sum as f64; } }
    let (best, &low) = cost.iter().enumerate().min_by(|a, b| a.1.total_cmp(b.1))?; let mean = cost.iter().sum::<f64>() / cost.len() as f64;
    let (bx, by) = ((best % w) as i32 - s, (best / w) as i32 - s); if bx.abs() == s || by.abs() == s || low > mean * 0.7 || mean < 1.0 * ((n - 2 * s) * (n - 2 * s)) as f64 { return None; }
    let at = |dx: i32, dy: i32| cost[((dy + s) as usize) * w + (dx + s) as usize];
    let part = |l: f64, m: f64, r: f64| { let d = l - 2.0 * m + r; if d > 1e-9 { (0.5 * (l - r) / d).clamp(-0.5, 0.5) } else { 0.0 } };
    Some((bx as f64 + part(at(bx - 1, by), low, at(bx + 1, by)), by as f64 + part(at(bx, by - 1), low, at(bx, by + 1))))
}

#[cfg(test)]
mod tests {
    use super::*;
    /// Something to look at: soft stripes and spots, moved by (x, y) pixels.
    fn scene(x: f64, y: f64) -> Vec<u8> { (0..SIDE * SIDE).map(|i| { let (u, v) = ((i % SIDE) as f64 - x, (i / SIDE) as f64 - y); (128.0 + 50.0 * (u * 0.31).sin() * (v * 0.23).cos() + 40.0 * ((u + v) * 0.17).sin() + 20.0 * (u * 0.53 - v * 0.41).cos()) as u8 }).collect() }
    #[test] fn sees_how_far_the_picture_moved() { let (x, y) = motion(&scene(0.0, 0.0), &scene(2.4, -1.3)).unwrap(); assert!((x - 2.4).abs() < 0.35 && (y + 1.3).abs() < 0.35, "{x} {y}"); assert!(motion(&vec![90; SIDE * SIDE], &vec![90; SIDE * SIDE]).is_none()); }
    #[test] fn learns_a_sensor_that_is_the_wrong_way_round_and_late() {
        // The pictures move the other way than the formula thinks, a bit more, and 20 ms after the sensor.
        let (mut s, mut h) = (Steady::default(), Helper::default()); let (lens, scale) = (1400.0, 8.0); let true_x = |t: f64| 0.012 * (t * 19.0).sin() + 0.006 * (t * 7.0).cos(); let true_y = |t: f64| 0.01 * (t * 23.0).cos();
        let mut t = 0i64; let mut frame = 0;
        while t < 6_000_000_000 { t += 5_000_000; let sec = t as f64 / 1e9; let d = 1e-6;
            s.turn(t, (true_x(sec + d) - true_x(sec - d)) / (2.0 * d), (true_y(sec + d) - true_y(sec - d)) / (2.0 * d), (1.0, 1.0));
            if t % 66_000_000 < 5_000_000 && t > 300_000_000 { frame += 1; let late = sec - 0.02;
                // The picture: x moves -1.2 times and y 0.9 times what the formula says, in small-picture pixels.
                let (px, py) = (-1.2 * lens * true_y(late) / scale, 0.9 * -lens * true_x(late) / scale); h.look(t, scene(px, py), scale, lens, false, &s); } }
        let k = &h.known; assert!(frame > 50 && k.sure > 0.8, "{k:?}"); assert!((k.gain.0 + 1.2).abs() < 0.15 && (k.gain.1 - 0.9).abs() < 0.12, "{k:?}"); assert!((k.late - 20_000_000).abs() <= 5_000_000, "{k:?}");
    }
}
