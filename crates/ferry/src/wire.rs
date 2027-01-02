//! The sealed line between two phones. Each side makes a fresh key for every transfer, both work out the same secret,
//! and from then on every frame is locked with ChaCha20-Poly1305. Both screens show a four digit number made from the
//! secret: when the numbers match, nobody sits in between.
use chacha20poly1305::{aead::{Aead, KeyInit}, ChaCha20Poly1305, Key, Nonce};
use hkdf::Hkdf;
use sha2::Sha256;
use std::io::{self, Read, Write};
use x25519_dalek::{PublicKey, StaticSecret};

const MAGIC: &[u8; 9] = b"ATLADROP1";
/// The largest frame, so a broken or hostile peer cannot make us hold gigabytes.
pub const MOST: usize = 1 << 20;

pub struct Line<S> { s: S, tx: ChaCha20Poly1305, rx: ChaCha20Poly1305, ntx: u64, nrx: u64, pub check: String }

fn bad(t: &str) -> io::Error { io::Error::new(io::ErrorKind::InvalidData, t.to_string()) }
fn nonce(n: u64) -> Nonce { let mut b = [0u8; 12]; b[4..].copy_from_slice(&n.to_le_bytes()); *Nonce::from_slice(&b) }

impl<S: Read + Write> Line<S> {
    /// `first` is the side that called. Both sides send their key at once, so the order does not matter for speed.
    pub fn open(mut s: S, first: bool) -> io::Result<Self> {
        let mut seed = [0u8; 32]; getrandom::getrandom(&mut seed).map_err(|_| bad("no randomness"))?;
        let me = StaticSecret::from(seed); let mine = PublicKey::from(&me);
        let mut hello = MAGIC.to_vec(); hello.extend_from_slice(mine.as_bytes()); s.write_all(&hello)?; s.flush()?;
        let mut got = [0u8; 41]; s.read_exact(&mut got)?; if &got[..9] != MAGIC { return Err(bad("this is not AtlaDrop")); }
        let mut theirs = [0u8; 32]; theirs.copy_from_slice(&got[9..]); let shared = me.diffie_hellman(&PublicKey::from(theirs));
        if !shared.was_contributory() { return Err(bad("a broken key")); }
        let (a, b) = if first { (mine.as_bytes().to_vec(), theirs.to_vec()) } else { (theirs.to_vec(), mine.as_bytes().to_vec()) };
        let mut salt = a.clone(); salt.extend_from_slice(&b);
        let mut out = [0u8; 68]; Hkdf::<Sha256>::new(Some(&salt), shared.as_bytes()).expand(b"atladrop 1", &mut out).map_err(|_| bad("key"))?;
        let (up, down) = (ChaCha20Poly1305::new(Key::from_slice(&out[..32])), ChaCha20Poly1305::new(Key::from_slice(&out[32..64])));
        let check = format!("{:04}", u32::from_le_bytes([out[64], out[65], out[66], out[67]]) % 10_000);
        let (tx, rx) = if first { (up, down) } else { (down, up) };
        Ok(Line { s, tx, rx, ntx: 0, nrx: 0, check })
    }
    pub fn send(&mut self, b: &[u8]) -> io::Result<()> {
        let c = self.tx.encrypt(&nonce(self.ntx), b).map_err(|_| bad("lock"))?; self.ntx += 1;
        self.s.write_all(&(c.len() as u32).to_le_bytes())?; self.s.write_all(&c)?; self.s.flush()
    }
    pub fn recv(&mut self) -> io::Result<Vec<u8>> {
        let mut l = [0u8; 4]; self.s.read_exact(&mut l)?; let n = u32::from_le_bytes(l) as usize; if n > MOST + 16 { return Err(bad("a frame that is too big")); }
        let mut c = vec![0u8; n]; self.s.read_exact(&mut c)?; let p = self.rx.decrypt(&nonce(self.nrx), c.as_slice()).map_err(|_| bad("a frame was changed on the way"))?; self.nrx += 1; Ok(p)
    }
    pub fn send_json(&mut self, v: &serde_json::Value) -> io::Result<()> { self.send(v.to_string().as_bytes()) }
    pub fn recv_json(&mut self) -> io::Result<serde_json::Value> { serde_json::from_slice(&self.recv()?).map_err(|_| bad("not a message")) }
}
