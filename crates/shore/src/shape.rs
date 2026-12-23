//! Icon shapes as outlines in a 0..1 square.
use std::f32::consts::TAU;
pub const NAMES: &[&str] = &["circle", "pebble", "squircle", "rounded", "square", "shell", "flower", "hexagon", "octagon", "diamond", "drop", "shield", "leaf", "gem"];

pub fn outline(name: &str, corner: f32) -> Vec<(f32, f32)> {
    let n = 96;
    let polar = |f: &dyn Fn(f32) -> f32| (0..n).map(|i| { let a = i as f32 / n as f32 * TAU; let r = f(a); (r * a.cos(), r * a.sin()) }).collect::<Vec<_>>();
    // |x|^p + |y|^p = 1: from diamond (1) over circle (2) to square.
    let sup = |p: f32| polar(&move |a| (a.cos().abs().powf(p) + a.sin().abs().powf(p)).powf(-1.0 / p));
    let poly = |k: f32, turn: f32, soft: f32| polar(&move |a| { let s = TAU / k; let d = ((a + turn).rem_euclid(s) - s / 2.0).cos(); let r = (s / 2.0).cos() / d; r * (1.0 - soft) + soft * (0.5 + 0.5 * (s / 2.0).cos()) });
    // A box where each corner has its own radius, as (tl, tr, br, bl) in 0..1.
    let boxy = |c: [f32; 4]| { let mut v = vec![]; for (i, (sx, sy)) in [(1.0, 1.0), (-1.0, 1.0), (-1.0, -1.0), (1.0, -1.0)].into_iter().enumerate() { let r = c[[2, 3, 0, 1][i]].clamp(0.0, 1.0); for k in 0..n / 4 { let a = (i as f32 + k as f32 / (n / 4 - 1) as f32) * TAU / 4.0; v.push((sx * (1.0 - r) + r * a.cos(), sy * (1.0 - r) + r * a.sin())); } } v };
    let c = corner.clamp(0.0, 1.0);
    let v = match name {
        "circle" => sup(2.0), "squircle" => sup(4.2), "square" => boxy([0.04; 4]), "diamond" => sup(1.25),
        "pebble" => polar(&|a| (a.cos().abs().powf(2.7) + a.sin().abs().powf(2.7)).powf(-1.0 / 2.7) * (1.0 + 0.035 * (3.0 * a + 0.6).sin())),
        "shell" => polar(&|a| 0.93 + 0.07 * (12.0 * a).cos()), "flower" => polar(&|a| 0.86 + 0.14 * (6.0 * a).cos()),
        "hexagon" => poly(6.0, TAU / 12.0, 0.25), "octagon" => poly(8.0, 0.0, 0.2), "gem" => poly(5.0, TAU / 4.0 + TAU / 10.0, 0.3),
        "drop" => boxy([1.0, 0.12, 1.0, 1.0]), "leaf" => boxy([1.0, 0.18, 1.0, 0.18]), "shield" => boxy([0.35, 0.35, 1.0, 1.0]),
        _ => boxy([c; 4]),
    };
    let m = v.iter().fold(0f32, |m, p| m.max(p.0.abs()).max(p.1.abs()));
    v.into_iter().map(|(x, y)| (0.5 + 0.5 * x / m, 0.5 + 0.5 * y / m)).collect()
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn shapes_fill_the_box_and_stay_inside() {
        for n in NAMES { let v = outline(n, 0.4); assert!(v.len() >= 90 && v.iter().all(|p| (-0.001..=1.001).contains(&p.0) && (-0.001..=1.001).contains(&p.1)), "{n}");
            let area: f32 = (0..v.len()).map(|i| { let (a, b) = (v[i], v[(i + 1) % v.len()]); a.0 * b.1 - b.0 * a.1 }).sum::<f32>().abs() / 2.0; assert!(area > 0.5, "{n} covers only {area}"); }
        assert_eq!(NAMES.iter().map(|n| format!("{:?}", outline(n, 0.4))).collect::<std::collections::HashSet<_>>().len(), NAMES.len());
    }
}
