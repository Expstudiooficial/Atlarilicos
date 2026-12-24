//! Joining and cutting solid bodies.
use crate::mesh::Mesh;
use boolmesh::prelude::*;

fn load(m: &Mesh) -> Option<Manifold> {
    let pos: Vec<f64> = m.v.iter().flatten().copied().collect();
    let idx: Vec<usize> = m.t.iter().flatten().map(|&i| i as usize).collect();
    Manifold::new(&pos, &idx).ok()
}
fn save(m: &Manifold) -> Mesh {
    let idx: Vec<u32> = m.hs.iter().map(|h| h.tail as u32).collect();
    Mesh { v: m.ps.iter().map(|p| [p.x, p.y, p.z]).collect(), t: idx.chunks_exact(3).map(|c| [c[0], c[1], c[2]]).collect() }
}
fn touch(a: &Mesh, b: &Mesh) -> bool {
    let (Some(a), Some(b)) = (a.bounds(), b.bounds()) else { return false };
    (0..3).all(|i| a[0][i] <= b[1][i] + 1e-6 && b[0][i] <= a[1][i] + 1e-6)
}
fn run(a: &Mesh, b: &Mesh, op: OpType) -> Result<Mesh, String> {
    let (p, q) = (load(a).ok_or("open")?, load(b).ok_or("open")?);
    Ok(save(&compute_boolean(&p, &q, op)?))
}
pub fn join(a: &Mesh, b: &Mesh) -> Result<Mesh, String> {
    if a.is_empty() { return Ok(b.clone()); } if b.is_empty() { return Ok(a.clone()); }
    if !touch(a, b) { let mut m = a.clone(); m.append(b); return Ok(m); }
    run(a, b, OpType::Add)
}
pub fn cut(a: &Mesh, b: &Mesh) -> Result<Mesh, String> {
    if a.is_empty() || b.is_empty() || !touch(a, b) { return Ok(a.clone()); }
    run(a, b, OpType::Subtract)
}
pub fn both(a: &Mesh, b: &Mesh) -> Result<Mesh, String> {
    if a.is_empty() || b.is_empty() || !touch(a, b) { return Ok(Mesh::default()); }
    run(a, b, OpType::Intersect)
}
