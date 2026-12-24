//! Pictures from the camera of A1 and P1 printers.
use crate::{R, Say, tls::Door};
use serde_json::json;
use std::io::{Read, Write};
use std::sync::{Arc, atomic::{AtomicBool, Ordering::Relaxed}};
use std::time::{Duration, Instant};

pub fn base64(b: &[u8]) -> String {
    const A: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"; let mut o = String::with_capacity(b.len() * 4 / 3 + 4);
    for c in b.chunks(3) { let v = (c[0] as u32) << 16 | (*c.get(1).unwrap_or(&0) as u32) << 8 | *c.get(2).unwrap_or(&0) as u32; for k in 0..4 { o.push(if k <= c.len() { A[(v >> (18 - 6 * k) & 63) as usize] as char } else { '=' }); } } o
}
pub fn watch(door: Door, port: u16, code: String, say: Say, stop: Arc<AtomicBool>) -> R<()> {
    let mut s = door.open(port).map_err(|_| "The camera does not answer.".to_string())?; let mut hi = [0u8; 80];
    for (i, v) in [0x40u32, 0x3000, 0, 0].into_iter().enumerate() { hi[i * 4..i * 4 + 4].copy_from_slice(&v.to_le_bytes()); } hi[16..20].copy_from_slice(b"bblp"); let k = code.len().min(32); hi[48..48 + k].copy_from_slice(&code.as_bytes()[..k]);
    s.write_all(&hi).and_then(|_| s.flush()).map_err(|e| e.to_string())?;
    std::thread::spawn(move || { let mut last = Instant::now() - Duration::from_secs(9); let mut run = || -> std::io::Result<()> { while !stop.load(Relaxed) { let mut h = [0; 16]; s.read_exact(&mut h)?; let n = u32::from_le_bytes([h[0], h[1], h[2], h[3]]) as usize; if n > 8 << 20 { break; } let mut b = vec![0; n]; s.read_exact(&mut b)?; if b.starts_with(&[0xff, 0xd8]) && last.elapsed() > Duration::from_millis(400) { last = Instant::now(); say(json!({"camera": base64(&b)})); } } Ok(()) }; let _ = run(); });
    Ok(())
}
