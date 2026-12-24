//! Puts a file on the printer's memory card (FTP inside TLS).
use crate::{R, tls::{Door, Stream}};
use std::io::{Read, Write};
use std::net::{IpAddr, SocketAddr, TcpStream};
use std::time::Duration;

struct Line { s: Stream, buf: Vec<u8> }
impl Line {
    fn read(&mut self) -> R<(u32, String)> {
        loop {
            while let Some(i) = self.buf.iter().position(|&b| b == b'\n') { let l = String::from_utf8_lossy(&self.buf[..i]).trim().to_string(); self.buf.drain(..=i); if l.len() >= 3 && l.as_bytes().get(3) != Some(&b'-') && let Some(n) = l.get(..3).and_then(|v| v.parse().ok()) { return Ok((n, l)); } }
            if self.buf.len() > 65536 { return Err("The printer’s answer makes no sense.".into()); }
            let mut b = [0; 1024]; let n = self.s.read(&mut b).map_err(|_| "The printer stopped answering while the file was sent.".to_string())?; if n == 0 { return Err("The printer closed the connection.".into()); } self.buf.extend(&b[..n]);
        }
    }
    fn ask(&mut self, q: &str) -> R<(u32, String)> { self.s.write_all(format!("{q}\r\n").as_bytes()).and_then(|_| self.s.flush()).map_err(|e| e.to_string())?; self.read() }
    fn need(&mut self, q: &str, ok: std::ops::Range<u32>, why: &str) -> R<String> { let (n, l) = self.ask(q)?; if ok.contains(&n) { Ok(l) } else { Err(format!("{why} ({n})")) } }
}
/// Sends and checks that everything arrived.
pub fn send(door: &Door, port: u16, code: &str, name: &str, data: &[u8], mut step: impl FnMut(u32)) -> R<()> {
    let mut c = Line { s: door.open(port)?, buf: vec![] }; let (n, _) = c.read()?; if n != 220 { return Err(format!("The printer takes no files right now ({n}).")); }
    let (n, _) = c.ask("USER bblp")?; if n != 230 { c.need(&format!("PASS {code}"), 200..300, "The printer did not accept the access code.")?; }
    c.need("TYPE I", 200..300, "The printer refused the file.")?; let _ = c.ask("PBSZ 0")?; c.need("PROT P", 200..300, "The printer refused a safe connection.")?;
    let l = c.need("PASV", 227..228, "The printer refused the file.")?;
    let v: Vec<u16> = l.split_once('(').and_then(|(_, r)| r.split_once(')')).map(|(n, _)| n.split(',').filter_map(|v| v.trim().parse().ok()).collect()).unwrap_or_default(); if v.len() != 6 || v[4] > 255 || v[5] > 255 { return Err("The printer’s answer makes no sense.".into()); }
    // Always the address we know, whatever the printer says.
    let t = TcpStream::connect_timeout(&SocketAddr::new(door.ip as IpAddr, v[4] << 8 | v[5]), Duration::from_secs(8)).map_err(|_| "The printer opened no way for the file.".to_string())?; let _ = t.set_write_timeout(Some(Duration::from_secs(30))); let _ = t.set_read_timeout(Some(Duration::from_secs(12)));
    c.s.write_all(format!("STOR {name}\r\n").as_bytes()).and_then(|_| c.s.flush()).map_err(|e| e.to_string())?; let (n, _) = c.read()?; if !(100..200).contains(&n) { return Err(format!("The printer cannot save the file. Is there a memory card in it, with free space? ({n})")); }
    let mut d = door.tls(t)?; let mut done = 0;
    for p in data.chunks(32768) { d.write_all(p).map_err(|_| "The connection broke while the file was sent. Try again closer to the router.".to_string())?; done += p.len(); step((done * 100 / data.len().max(1)) as u32); }
    d.flush().map_err(|e| e.to_string())?; d.conn.send_close_notify(); let _ = d.flush(); let _ = d.sock.shutdown(std::net::Shutdown::Write); let mut b = [0; 64]; let _ = d.sock.set_read_timeout(Some(Duration::from_secs(3))); while matches!(d.sock.read(&mut b), Ok(n) if n > 0) {} drop(d);
    let end = c.read(); // Some printers grumble about the way the connection was closed. The size tells the truth.
    if !matches!(end, Ok((n, _)) if (200..300).contains(&n)) { let l = c.need(&format!("SIZE {name}"), 213..214, "The file did not arrive.")?; if l.split_whitespace().nth(1).and_then(|v| v.parse::<usize>().ok()) != Some(data.len()) { return Err("The file did not arrive completely. Try again.".into()); } }
    let _ = c.ask("QUIT"); Ok(())
}
