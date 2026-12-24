//! Shapes on a sheet: joining, cutting, growing and shrinking.
use i_overlay::core::fill_rule::FillRule;
use i_overlay::core::overlay_rule::OverlayRule;
use i_overlay::float::clip::FloatClip;
use i_overlay::float::simplify::SimplifyShape;
use i_overlay::float::single::SingleFloatOverlay;
use i_overlay::mesh::float::outline::offset::OutlineOffset;
use i_overlay::mesh::float::style::OutlineStyle;
use i_overlay::mesh::float::style::LineJoin;
use i_overlay::string::clip::ClipRule;

pub type P2 = [f64; 2];
pub type Ring = Vec<P2>;
/// The outside first (counterclockwise), then the holes (clockwise).
pub type Shape = Vec<Ring>;
pub type Shapes = Vec<Shape>;

pub fn area(r: &[P2]) -> f64 {
    (0..r.len()).map(|i| { let (a, b) = (r[i], r[(i + 1) % r.len()]); a[0] * b[1] - b[0] * a[1] }).sum::<f64>() / 2.0
}
pub fn total(s: &Shapes) -> f64 { s.iter().flatten().map(|r| area(r)).sum() }
pub fn length(r: &[P2]) -> f64 { (0..r.len()).map(|i| dist(r[i], r[(i + 1) % r.len()])).sum() }
pub fn dist(a: P2, b: P2) -> f64 { (a[0] - b[0]).hypot(a[1] - b[1]) }

pub fn bounds<'a>(it: impl Iterator<Item = &'a P2>) -> Option<[f64; 4]> {
    let mut b = [f64::MAX, f64::MAX, f64::MIN, f64::MIN];
    for p in it { b = [b[0].min(p[0]), b[1].min(p[1]), b[2].max(p[0]), b[3].max(p[1])]; }
    (b[0] <= b[2]).then_some(b)
}

/// Turns loose outlines into clean shapes. Overlaps are joined, holes are kept.
pub fn clean(rings: &[Ring]) -> Shapes {
    let r: Vec<Ring> = rings.iter().filter(|r| r.len() > 2).cloned().collect();
    if r.is_empty() { return vec![]; }
    r.simplify_shape(FillRule::NonZero)
}
/// The same for outlines without a direction: what lies inside twice is a hole.
pub fn clean_even(rings: &[Ring]) -> Shapes {
    let r: Vec<Ring> = rings.iter().filter(|r| r.len() > 2).cloned().collect();
    if r.is_empty() { return vec![]; }
    r.simplify_shape(FillRule::EvenOdd)
}
fn rule(a: &Shapes, b: &Shapes, r: OverlayRule) -> Shapes { a.overlay(b, r, FillRule::NonZero) }
/// Nearly the same outline, point for point. Straight walls give the same cut at every height.
pub fn same(a: &Shapes, b: &Shapes) -> bool {
    a.len() == b.len() && a.iter().zip(b).all(|(a, b)| a.len() == b.len() && a.iter().zip(b).all(|(a, b)| a.len() == b.len() && a.iter().zip(b).all(|(p, q)| (p[0] - q[0]).abs() < 1e-4 && (p[1] - q[1]).abs() < 1e-4)))
}
/// Only the shapes that could touch `near`.
fn close_to(s: &Shapes, near: &Shapes) -> Shapes {
    let Some(n) = bounds(near.iter().flat_map(|s| &s[0])) else { return vec![] };
    s.iter().filter(|s| bounds(s[0].iter()).is_some_and(|b| b[0] <= n[2] && n[0] <= b[2] && b[1] <= n[3] && n[1] <= b[3])).cloned().collect()
}
pub fn join(a: &Shapes, b: &Shapes) -> Shapes {
    if a.is_empty() || same(a, b) { return b.clone(); } if b.is_empty() { return a.clone(); }
    rule(a, b, OverlayRule::Union)
}
pub fn join_all<'a>(l: impl Iterator<Item = &'a Shapes>) -> Shapes {
    let l: Vec<&Shapes> = l.filter(|s| !s.is_empty()).collect();
    match l.len() { 0 => vec![], 1 => l[0].clone(), _ => { let r: Vec<Ring> = l.into_iter().flatten().flatten().cloned().collect(); r.simplify_shape(FillRule::NonZero) } }
}
pub fn cut(a: &Shapes, b: &Shapes) -> Shapes {
    if a.is_empty() || b.is_empty() { return a.clone(); } if same(a, b) { return vec![]; }
    let b = close_to(b, a); if b.is_empty() { return a.clone(); }
    rule(a, &b, OverlayRule::Difference)
}
pub fn both(a: &Shapes, b: &Shapes) -> Shapes {
    let b = close_to(b, a); if a.is_empty() || b.is_empty() { return vec![]; } if same(a, &b) { return b; }
    rule(a, &b, OverlayRule::Intersect)
}
/// Without crumbs.
pub fn tidy(mut s: Shapes, least: f64, narrow: f64) -> Shapes { s.retain(|s| { let a: f64 = s.iter().map(|r| area(r)).sum(); a > least && a * 2.0 > narrow * s.iter().map(|r| length(r)).sum::<f64>() }); s }
/// Grows (above 0) or shrinks (below 0) by `d`.
pub fn grow(s: &Shapes, d: f64) -> Shapes {
    if s.is_empty() || d == 0.0 { return s.clone(); }
    s.outline(&OutlineStyle::new(d).line_join(if d > 0.0 { LineJoin::Round(0.25) } else { LineJoin::Miter(0.6) }))
}
pub fn grow_round(s: &Shapes, d: f64) -> Shapes {
    if s.is_empty() || d == 0.0 { return s.clone(); }
    s.outline(&OutlineStyle::new(d).line_join(LineJoin::Round(0.12)))
}
/// Takes away what is thinner than `2 * d`.
pub fn open(s: &Shapes, d: f64) -> Shapes { grow(&grow(s, -d), d) }

/// Keeps the parts of open lines that lie inside `area`.
pub fn clip(lines: &[Ring], area: &Shapes) -> Vec<Ring> {
    if lines.is_empty() || area.is_empty() { return vec![]; }
    let l: Vec<Ring> = lines.to_vec();
    l.clip_by(area, FillRule::NonZero, ClipRule { invert: false, boundary_included: false })
}

/// Splits a shape into triangles over its own points, in ring order.
pub fn triangles(shape: &Shape) -> Vec<[u32; 3]> {
    let pts: Vec<P2> = shape.iter().flatten().copied().collect();
    let turn = |t: [usize; 3]| if area(&[pts[t[0]], pts[t[1]], pts[t[2]]]) >= 0.0 { t.map(|i| i as u32) } else { [t[0] as u32, t[2] as u32, t[1] as u32] };
    let (mut flat, mut holes, mut n) = (vec![], vec![], 0);
    for (i, r) in shape.iter().enumerate() { if i > 0 { holes.push(n); } n += r.len(); for p in r { flat.extend_from_slice(p); } }
    let quick: Vec<[u32; 3]> = earcutr::earcut(&flat, &holes, 2).unwrap_or_default().chunks_exact(3).map(|t| turn([t[0], t[1], t[2]])).collect();
    if fits(shape, &quick) { return quick; }
    // The careful way, for shapes that nearly touch themselves.
    use i_triangle::float::triangulatable::Triangulatable;
    let tri = shape.triangulate().to_triangulation::<u32>();
    let near: Vec<usize> = tri.points.iter().map(|q: &P2| (0..pts.len()).min_by(|&a, &b| dist(pts[a], *q).total_cmp(&dist(pts[b], *q))).unwrap_or(0)).collect();
    tri.indices.chunks_exact(3).map(|t| [near[t[0] as usize], near[t[1] as usize], near[t[2] as usize]]).filter(|t| t[0] != t[1] && t[1] != t[2] && t[0] != t[2]).map(turn).collect()
}
/// Whether the triangles meet each other and the outline everywhere.
fn fits(shape: &Shape, t: &[[u32; 3]]) -> bool {
    let mut e = std::collections::HashSet::with_capacity(t.len() * 3);
    for t in t { for i in 0..3 { if !e.insert((t[i], t[(i + 1) % 3])) { return false; } } }
    let mut at = 0;
    for r in shape { let n = r.len() as u32; for i in 0..n { if !e.remove(&(at + i, at + (i + 1) % n)) { return false; } } at += n; }
    e.iter().all(|&(a, b)| e.contains(&(b, a)))
}

/// Removes points that hardly change the line.
pub fn thin(r: &[P2], tol: f64, closed: bool) -> Ring {
    if r.len() < 4 { return r.to_vec(); }
    fn go(r: &[P2], a: usize, b: usize, t: f64, keep: &mut [bool]) {
        let mut stack = vec![(a, b)];
        while let Some((a, b)) = stack.pop() {
            if b <= a + 1 { continue; }
            let (p, q) = (r[a], r[b]); let l = dist(p, q);
            let (mut far, mut at) = (0.0, a);
            for i in a + 1..b {
                let d = if l < 1e-9 { dist(p, r[i]) } else { ((q[0] - p[0]) * (r[i][1] - p[1]) - (q[1] - p[1]) * (r[i][0] - p[0])).abs() / l };
                if d > far { far = d; at = i; }
            }
            if far > t { keep[at] = true; stack.push((a, at)); stack.push((at, b)); }
        }
    }
    let mut v = r.to_vec(); if closed { v.push(r[0]); }
    let n = v.len(); let mut keep = vec![false; n]; keep[0] = true; keep[n - 1] = true;
    if closed { let m = (1..n - 1).max_by(|&a, &b| dist(v[0], v[a]).total_cmp(&dist(v[0], v[b]))).unwrap(); keep[m] = true; go(&v, 0, m, tol, &mut keep); go(&v, m, n - 1, tol, &mut keep); }
    else { go(&v, 0, n - 1, tol, &mut keep); }
    let mut out: Ring = v.iter().zip(&keep).filter(|x| *x.1).map(|x| *x.0).collect();
    if closed { out.pop(); }
    if closed && out.len() < 3 { return r.to_vec(); }
    out
}

pub fn circle(r: f64, n: usize) -> Ring { (0..n).map(|i| { let a = i as f64 / n as f64 * std::f64::consts::TAU; [r * a.cos(), r * a.sin()] }).collect() }
pub fn rect(w: f64, d: f64, r: f64) -> Ring {
    let r = r.clamp(0.0, w.min(d) / 2.0 - 1e-3);
    if r < 0.05 { return vec![[-w / 2.0, -d / 2.0], [w / 2.0, -d / 2.0], [w / 2.0, d / 2.0], [-w / 2.0, d / 2.0]]; }
    let n = ((r * 2.0) as usize).clamp(4, 24);
    let mut o = vec![];
    for (k, c) in [[1.0, 1.0], [-1.0, 1.0], [-1.0, -1.0], [1.0, -1.0]].iter().enumerate() {
        for i in 0..=n { let a = (k as f64 + i as f64 / n as f64) * std::f64::consts::FRAC_PI_2; o.push([c[0] * (w / 2.0 - r) + r * a.cos(), c[1] * (d / 2.0 - r) + r * a.sin()]); }
    }
    o
}
pub fn moved(r: &[P2], x: f64, y: f64) -> Ring { r.iter().map(|p| [p[0] + x, p[1] + y]).collect() }
