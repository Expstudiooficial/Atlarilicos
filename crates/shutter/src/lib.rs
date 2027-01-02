//! Shutter: how far the phone is tilted, and how much of the picture has to go so that a level frame always fits.
//! Angles are in radians, turning left is positive, 0 is the phone standing upright.
use std::{collections::VecDeque, f64::consts::{PI, TAU}};
pub mod helper;

/// From -PI to PI.
pub fn wrap(a: f64) -> f64 { let x = (a + PI).rem_euclid(TAU) - PI; if x == -PI { PI } else { x } }

/// Joins the two sensors: the turning sensor is quick but drifts, gravity is slow and shaky but knows where down is.
#[derive(Default)]
pub struct Tilt { now: Option<f64>, last: Option<i64>, past: VecDeque<(i64, f64)> }
impl Tilt {
    /// Turning speed around the axis that comes out of the screen, in radians a second.
    pub fn turn(&mut self, t: i64, z: f64) {
        if let (Some(a), Some(l)) = (self.now, self.last) { let dt = (t - l) as f64 / 1e9; if dt > 0.0 && dt < 0.25 && z.is_finite() { self.set(t, a + z * dt); } }
        if self.last.is_none_or(|l| t > l) { self.last = Some(t); }
    }
    /// Gravity with whatever shaking is in it.
    pub fn pull(&mut self, t: i64, x: f64, y: f64, z: f64) {
        let flat = x.hypot(y); let all = flat.hypot(z); if !all.is_finite() || all < 1.0 { return; } let want = x.atan2(y);
        match self.now {
            None => if flat > 2.0 { self.set(t, want) },
            // Lying nearly flat says nothing about the horizon, and neither does a hard shake.
            Some(a) => { let trust = ((flat / all - 0.25) / 0.5).clamp(0.0, 1.0) * (1.0 - (all - 9.81).abs() / 3.0).clamp(0.0, 1.0); self.set(t, a + wrap(want - a) * 0.02 * trust); }
        }
    }
    fn set(&mut self, t: i64, a: f64) { let a = wrap(a); self.now = Some(a); self.past.push_back((t, a)); if self.past.len() > 600 { self.past.pop_front(); } }
    /// The tilt at the moment a picture was taken, which is a little in the past.
    pub fn at(&self, t: i64) -> f64 {
        let i = self.past.iter().rposition(|p| p.0 <= t); let Some(i) = i else { return self.past.front().map_or(0.0, |p| p.1) }; let a = self.past[i];
        match self.past.get(i + 1) { Some(b) if b.0 > a.0 => wrap(a.1 + wrap(b.1 - a.1) * (t - a.0) as f64 / (b.0 - a.0) as f64), _ => a.1 }
    }
}
/// Small shakes up, down and to the sides, from the turning sensor. Slow moves that are meant, such as following a runner, pass.
/// Angles are around the screen's two flat axes: `x` points right, `y` points up.
#[derive(Default)]
pub struct Steady { raw: (f64, f64), calm: (f64, f64), last: Option<i64>, past: VecDeque<(i64, f64, f64)>, path: VecDeque<(i64, f64, f64)> }
impl Steady {
    /// How quickly the calm path follows the real one, in seconds. Shorter lets more shake through, longer needs more room.
    const FOLLOW: f64 = 0.45;
    /// Turning speeds in radians a second, and how far the frame may move, as angles.
    pub fn turn(&mut self, t: i64, x: f64, y: f64, room: (f64, f64)) {
        if let Some(l) = self.last { let dt = (t - l) as f64 / 1e9; if dt > 0.0 && dt < 0.25 && x.is_finite() && y.is_finite() {
            self.raw.0 += x * dt; self.raw.1 += y * dt; let f = (dt / Self::FOLLOW).min(1.0);
            self.calm.0 += (self.raw.0 - self.calm.0) * f; self.calm.1 += (self.raw.1 - self.calm.1) * f;
            // Near the edge the calm path is pulled along, so the frame slides to a stop instead of hitting it.
            let keep = |raw: f64, calm: &mut f64, r: f64| { let r = r.max(0.0); let d = raw - *calm; if d.abs() > r { *calm = raw - d.signum() * r } };
            keep(self.raw.0, &mut self.calm.0, room.0); keep(self.raw.1, &mut self.calm.1, room.1);
            self.past.push_back((t, self.raw.0 - self.calm.0, self.raw.1 - self.calm.1)); if self.past.len() > 600 { self.past.pop_front(); }
            self.path.push_back((t, self.raw.0, self.raw.1)); if self.path.len() > 600 { self.path.pop_front(); }
        } }
        if self.last.is_none_or(|l| t > l) { self.last = Some(t); }
    }
    /// How far the phone is turned away from the calm path at time `t`: what the frame has to make up.
    pub fn at(&self, t: i64) -> (f64, f64) { between(&self.past, t) }
    /// How far the phone has turned in all, at time `t`. Only differences of it mean something.
    pub fn turned(&self, t: i64) -> Option<(f64, f64)> { let (a, b) = (self.path.front()?, self.path.back()?); (t >= a.0 && t <= b.0).then(|| between(&self.path, t)) }
}
fn between(l: &VecDeque<(i64, f64, f64)>, t: i64) -> (f64, f64) {
    let Some(i) = l.iter().rposition(|p| p.0 <= t) else { return l.front().map_or((0.0, 0.0), |p| (p.1, p.2)) }; let a = l[i];
    match l.get(i + 1) { Some(b) if b.0 > a.0 => { let f = (t - a.0) as f64 / (b.0 - a.0) as f64; (a.1 + (b.1 - a.1) * f, a.2 + (b.2 - a.2) * f) } _ => (a.1, a.2) }
}
/// Where the smaller frame goes against a shake, in pixels of the picture, and how far it may go, as turns for [Steady].
/// `angle` is how the frame is turned in the picture, `fa` and `fb` are how far it may move along its own width and height,
/// `lens` is the focal length in pixels, and `off` what [Steady::at] said.
pub fn shift(angle: f64, fa: f64, fb: f64, lens: f64, front: bool, off: (f64, f64)) -> ((f64, f64), (f64, f64)) { shift_by(angle, fa, fb, lens, front, off, (1.0, 1.0)) }
/// The same, with what the [helper::Helper] learned: how much stronger, or which way, each side has to go.
pub fn shift_by(angle: f64, fa: f64, fb: f64, lens: f64, front: bool, off: (f64, f64), gain: (f64, f64)) -> ((f64, f64), (f64, f64)) {
    let (ca, sa) = (angle.cos().abs(), angle.sin().abs()); let (fa, fb) = (fa.max(0.0), fb.max(0.0)); let lens = if lens.is_finite() && lens > 1.0 { lens } else { 1000.0 };
    // The frame is a turned box. The straight box that fits in it is where its middle may go.
    let (bx, by) = if ca >= sa { (fa, fb) } else { (fb, fa) }; let k = 1f64.min(fa / (bx * ca + by * sa).max(1e-9)).min(fb / (bx * sa + by * ca).max(1e-9)); let (rx, ry) = (bx * k, by * k);
    // Turning around the phone's x moves what is seen up or down, around its y to the side. A selfie is a mirror, so the side goes the other way.
    let way = if front { -1.0 } else { 1.0 }; let (gx, gy) = (gain.0.abs().max(0.2), gain.1.abs().max(0.2));
    let x = (gain.0 * way * lens * off.1.tan()).clamp(-rx, rx); let y = (-gain.1 * lens * off.0.tan()).clamp(-ry, ry);
    ((x, y), ((ry / (lens * gy)).atan(), (rx / (lens * gx)).atan()))
}
/// The biggest factor a `w` x `h` frame can have so that it stays inside `pw` x `ph` while it turns up to `range` either way.
pub fn fit(w: f64, h: f64, pw: f64, ph: f64, range: f64) -> f64 {
    let at = |a: f64| { let (s, c) = (a.sin().abs(), a.cos().abs()); (pw / (w * c + h * s)).min(ph / (w * s + h * c)) }; let n = 90;
    (0..=n).map(|i| at(range.clamp(0.0, PI) * i as f64 / n as f64)).fold(f64::MAX, f64::min)
}
/// The nearest quarter turn, but it keeps the old one until the phone is clearly past the middle.
pub fn quarter(a: f64, old: i32) -> i32 { let was = old as f64 * PI / 2.0; if wrap(a - was).abs() < 55f64.to_radians() { old.rem_euclid(4) } else { ((a / (PI / 2.0)).round() as i32).rem_euclid(4) } }

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn stays_level_while_turning() {
        let mut k = Tilt::default(); let real = |t: f64| (t * 1.3).sin() * 2.6; let mut worst: f64 = 0.0;
        // Ten seconds of hard turning with a drifting sensor and a shaking hand.
        for i in 0..2000 { let t = i as f64 * 0.005; let ns = (t * 1e9) as i64; let a = real(t); let shake = (t * 90.0).sin() * 1.5; k.pull(ns, 9.81 * a.sin() + shake, 9.81 * a.cos(), 0.5); k.turn(ns, 1.3 * (t * 1.3).cos() * 2.6 + 0.02); if i > 200 { worst = worst.max(wrap(k.at(ns) - a).abs()); } }
        assert!(worst < 2.5f64.to_radians(), "{}", worst.to_degrees());
    }
    #[test] fn flat_on_the_table_keeps_the_last_level() { let mut k = Tilt::default(); k.pull(0, 0.0, 9.81, 0.0); for i in 1..500 { k.pull(i * 5_000_000, 0.3, -0.2, 9.8); } assert!(k.at(i64::MAX).abs() < 0.001); }
    #[test] fn the_frame_never_leaves_the_picture() {
        let f = fit(1920.0, 1080.0, 1920.0, 2560.0, PI); assert!((f - 1920.0 / 1920f64.hypot(1080.0)).abs() < 0.001); assert!((fit(1080.0, 1920.0, 1080.0, 1920.0, 0.0) - 1.0).abs() < 1e-9); assert!(fit(1080.0, 1920.0, 1080.0, 1920.0, 0.3) > fit(1080.0, 1920.0, 1080.0, 1920.0, PI));
    }
    #[test] fn shaking_is_taken_out_and_a_slow_pan_is_not() {
        let mut k = Steady::default(); let room = (0.05, 0.05); let mut worst: f64 = 0.0; let mut pan = 0.0;
        // Five seconds: a shaking hand at 8 turns a second on top of a slow pan to the side.
        for i in 0..1000 { let t = i as f64 * 0.005; let ns = (t * 1e9) as i64; let shake = 0.01 * (t * 8.0 * std::f64::consts::TAU).sin(); let speed = 0.01 * 8.0 * std::f64::consts::TAU * (t * 8.0 * std::f64::consts::TAU).cos();
            k.turn(ns, speed, 0.05, room); pan += 0.05 * 0.005; if i > 400 { let (x, y) = k.at(ns); worst = worst.max((x - shake).abs()); assert!(y.abs() <= 0.05 + 1e-9 && y > 0.0, "{y}"); } }
        assert!(worst < 0.004, "{worst}"); assert!(pan > 0.2);
    }
    #[test] fn the_frame_stops_at_the_edge() { let mut k = Steady::default(); for i in 0..400 { k.turn(i * 5_000_000, 1.0, 0.0, (0.03, 0.03)); } let (x, _) = k.at(i64::MAX); assert!((x - 0.03).abs() < 1e-9, "{x}"); }
    #[test] fn the_move_stays_inside() {
        // Tipping the top of the phone away makes the picture run down, so the frame goes down with it.
        let ((x, y), room) = shift(0.0, 50.0, 80.0, 1000.0, false, (0.01, 0.0)); assert!(x.abs() < 1e-9 && (y + 10.0).abs() < 0.01, "{y}"); assert!((room.0 - 0.08f64.atan()).abs() < 1e-9 && (room.1 - 0.05f64.atan()).abs() < 1e-9);
        let ((x, _), _) = shift(0.0, 50.0, 80.0, 1000.0, false, (0.0, 1.0)); assert_eq!(x, 50.0); let ((x, _), _) = shift(0.0, 50.0, 80.0, 1000.0, true, (0.0, 0.02)); assert!(x < -19.0);
        // A frame turned a quarter swaps its room, one turned halfway between has less of it.
        let (_, r) = shift(PI / 2.0, 50.0, 80.0, 1000.0, false, (0.0, 0.0)); assert!((r.1 - 0.08f64.atan()).abs() < 1e-6); let (_, r) = shift(PI / 4.0, 50.0, 80.0, 1000.0, false, (0.0, 0.0)); assert!(r.0 < 0.05 && r.1 < 0.05);
    }
    #[test] fn quarters() { assert_eq!(quarter(1.5, 0), 1); assert_eq!(quarter(0.8, 0), 0); assert_eq!(quarter(-1.6, 0), 3); assert_eq!(quarter(3.1, 1), 2); }
    #[test] fn between_two_readings() { let mut k = Tilt::default(); k.pull(0, 0.0, 9.81, 0.0); k.turn(0, 1.0); k.turn(100_000_000, 1.0); assert!((k.at(50_000_000) - 0.05).abs() < 1e-6); }
}
