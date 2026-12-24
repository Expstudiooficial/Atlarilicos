//! Makes QR codes for texts of up to 271 bytes, with the lowest level of repair (versions 1 to 10).
/// Data bytes, repair bytes per block, blocks of the first size, blocks that are one byte longer.
const SIZE: [(usize, usize, usize, usize); 10] = [(19, 7, 1, 0), (34, 10, 1, 0), (55, 15, 1, 0), (80, 20, 1, 0), (108, 26, 1, 0), (136, 18, 2, 0), (156, 20, 2, 0), (194, 24, 2, 0), (232, 30, 2, 0), (274, 18, 2, 2)];
const MARKS: [&[usize]; 10] = [&[], &[6, 18], &[6, 22], &[6, 26], &[6, 30], &[6, 34], &[6, 22, 38], &[6, 24, 42], &[6, 26, 46], &[6, 28, 50]];
fn times(mut a: u8, mut b: u8) -> u8 { let mut r = 0; while b > 0 { if b & 1 == 1 { r ^= a; } a = (a << 1) ^ if a & 128 != 0 { 0x1d } else { 0 }; b >>= 1; } r }
fn repair(d: &[u8], n: usize) -> Vec<u8> {
    let mut g = vec![0u8; n]; g[n - 1] = 1; let mut root = 1; for _ in 0..n { for j in 0..n { g[j] = times(g[j], root); if j + 1 < n { g[j] ^= g[j + 1]; } } root = times(root, 2); }
    let mut r = vec![0u8; n]; for b in d { let f = b ^ r.remove(0); r.push(0); for (x, y) in r.iter_mut().zip(&g) { *x ^= times(*y, f); } } r
}
/// Rows of dark (true) and light squares, without the quiet edge. None if the text is too long.
pub fn make(text: &str) -> Option<Vec<Vec<bool>>> {
    let t = text.as_bytes(); let v = (1..=10).find(|v| t.len() + if *v < 10 { 2 } else { 3 } <= SIZE[v - 1].0)?; let (all, fix, a, b) = SIZE[v - 1]; let n = 17 + 4 * v;
    let mut bits: Vec<bool> = vec![]; let mut put = |x: usize, k: usize| for i in (0..k).rev() { bits.push(x >> i & 1 == 1); }; put(4, 4); put(t.len(), if v < 10 { 8 } else { 16 }); for c in t { put(*c as usize, 8); } put(0, 4);
    bits.resize(bits.len().div_ceil(8) * 8, false); let mut data: Vec<u8> = bits.chunks(8).map(|c| c.iter().fold(0, |x, b| x << 1 | *b as u8)).collect(); data.truncate(all); let mut pad = [0xec, 0x11].into_iter().cycle(); while data.len() < all { data.push(pad.next()?); }
    let short = (all - b) / (a + b); let mut at = 0; let blocks: Vec<&[u8]> = (0..a + b).map(|i| { let l = short + (i >= a) as usize; at += l; &data[at - l..at] }).collect(); let ends: Vec<_> = blocks.iter().map(|x| repair(x, fix)).collect();
    let mut out: Vec<u8> = (0..=short).flat_map(|i| blocks.iter().filter_map(move |x| x.get(i).copied())).collect(); out.extend((0..fix).flat_map(|i| ends.iter().map(move |x| x[i])));
    let mut m = vec![vec![false; n]; n]; let mut set = vec![vec![false; n]; n]; let mut dot = |m: &mut Vec<Vec<bool>>, x: usize, y: usize, d: bool| { m[y][x] = d; set[y][x] = true; };
    for i in 0..n { dot(&mut m, i, 6, i % 2 == 0); dot(&mut m, 6, i, i % 2 == 0); }
    for (cx, cy) in [(3i32, 3i32), (n as i32 - 4, 3), (3, n as i32 - 4)] { for y in -4..=4i32 { for x in -4..=4i32 { let (px, py) = (cx + x, cy + y); if px >= 0 && py >= 0 && px < n as i32 && py < n as i32 { let r = x.abs().max(y.abs()); dot(&mut m, px as usize, py as usize, r != 2 && r != 4); } } } }
    let k = MARKS[v - 1]; for &y in k { for &x in k { if (x, y) == (6, 6) || (x, y) == (6, n - 7) || (x, y) == (n - 7, 6) { continue; } for dy in 0..5 { for dx in 0..5 { let r = (dx as i32 - 2).abs().max((dy as i32 - 2).abs()); dot(&mut m, x + dx - 2, y + dy - 2, r != 1); } } } }
    // Room for the format, which is written last, and the version.
    for i in 0..9 { if i != 6 { dot(&mut m, 8, i, false); dot(&mut m, i, 8, false); } } for i in 0..8 { dot(&mut m, n - 1 - i, 8, false); dot(&mut m, 8, n - 1 - i, false); }
    if v >= 7 { let mut r = v; for _ in 0..12 { r = r << 1 ^ (r >> 11) * 0x1f25; } let b = v << 12 | r; for i in 0..18 { let d = b >> i & 1 == 1; dot(&mut m, n - 11 + i % 3, i / 3, d); dot(&mut m, i / 3, n - 11 + i % 3, d); } }
    let mut stream = out.iter().flat_map(|b| (0..8).rev().map(move |i| b >> i & 1 == 1)); let mut x = n - 1; let mut up = true;
    loop { if x == 6 { x -= 1; } for i in 0..n { let y = if up { n - 1 - i } else { i }; for c in [x, x - 1] { if !set[y][c] { m[y][c] = stream.next().unwrap_or(false); } } } up = !up; if x < 2 { break; } x -= 2; }
    let mask = |k: usize, x: usize, y: usize| match k { 0 => (x + y) % 2 == 0, 1 => y % 2 == 0, 2 => x % 3 == 0, 3 => (x + y) % 3 == 0, 4 => (x / 3 + y / 2) % 2 == 0, 5 => x * y % 2 + x * y % 3 == 0, 6 => (x * y % 2 + x * y % 3) % 2 == 0, _ => ((x + y) % 2 + x * y % 3) % 2 == 0 };
    (0..8).map(|k| {
        let mut q = m.clone(); for y in 0..n { for x in 0..n { if !set[y][x] && mask(k, x, y) { q[y][x] = !q[y][x]; } } }
        let d = 1 << 3 | k; let mut r = d; for _ in 0..10 { r = r << 1 ^ (r >> 9) * 0x537; } let f = (d << 10 | r) ^ 0x5412; let g = |i: usize| f >> i & 1 == 1;
        for i in 0..6 { q[i][8] = g(i); } q[7][8] = g(6); q[8][8] = g(7); q[8][7] = g(8); for i in 9..15 { q[8][14 - i] = g(i); } for i in 0..8 { q[8][n - 1 - i] = g(i); } for i in 8..15 { q[n - 15 + i][8] = g(i); } q[n - 8][8] = true; (cost(&q), q)
    }).min_by_key(|x| x.0).map(|x| x.1)
}
fn cost(q: &[Vec<bool>]) -> usize {
    let n = q.len(); let mut c = 0; let find = [[true, false, true, true, true, false, true, false, false, false, false], [false, false, false, false, true, false, true, true, true, false, true]];
    for side in 0..2 { let g = |a: usize, b: usize| if side == 0 { q[a][b] } else { q[b][a] }; for a in 0..n { let mut run = 1; for b in 1..=n { if b < n && g(a, b) == g(a, b - 1) { run += 1; } else { if run >= 5 { c += run - 2; } run = 1; } } for b in 0..n - 10 { if find.iter().any(|f| (0..11).all(|i| g(a, b + i) == f[i])) { c += 40; } } } }
    for y in 1..n { for x in 1..n { if q[y][x] == q[y - 1][x] && q[y][x] == q[y][x - 1] && q[y][x] == q[y - 1][x - 1] { c += 3; } } } let dark = q.iter().flatten().filter(|d| **d).count() * 100 / (n * n); c + dark.abs_diff(50) / 5 * 10
}
#[cfg(test)]
mod tests { use super::*; #[test] fn shapes() { for (t, n) in [("HI", 21), ("https://example.com/", 25), (&*"x".repeat(271), 57)] { let q = make(t).unwrap(); assert_eq!(q.len(), n); assert!(q.iter().all(|r| r.len() == n)); } assert!(make(&"x".repeat(272)).is_none()); }
    #[test] fn print() { if let Ok(t) = std::env::var("QR") { let q = make(&t).unwrap(); println!("P1\n{0} {0}", q.len() + 8); let e = "0 ".repeat(q.len() + 8); for _ in 0..4 { println!("{e}"); } for r in &q { println!("0 0 0 0 {}0 0 0 0", r.iter().map(|d| if *d { "1 " } else { "0 " }).collect::<String>()); } for _ in 0..4 { println!("{e}"); } } } }
