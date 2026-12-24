//! What Forge and its app say to each other over a local socket: one byte for the kind, four for the length, then the bytes.
use std::io::{self, Read, Write};
pub const ASK: u8 = 0; pub const OUT: u8 = 1; pub const ERR: u8 = 2; pub const END: u8 = 3; pub const DATA: u8 = 4; pub const DONE: u8 = 5; pub const KILL: u8 = 6; /// Four bytes: columns and rows of the terminal.
pub const SIZE: u8 = 7;
pub fn send(w: &mut impl Write, kind: u8, b: &[u8]) -> io::Result<()> { let mut m = Vec::with_capacity(b.len() + 5); m.push(kind); m.extend((b.len() as u32).to_be_bytes()); m.extend(b); w.write_all(&m)?; w.flush() }
pub fn recv(r: &mut impl Read) -> io::Result<(u8, Vec<u8>)> {
    let mut h = [0; 5]; r.read_exact(&mut h)?; let n = u32::from_be_bytes([h[1], h[2], h[3], h[4]]) as usize; if n > 8 << 20 { return Err(io::Error::other("that message is too long")); }
    let mut b = vec![0; n]; r.read_exact(&mut b)?; Ok((h[0], b))
}
