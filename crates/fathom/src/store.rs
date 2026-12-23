//! Where weights come from. Pinned weights stay in RAM. Everything else flows through a small ring
//! of buffers: background readers fill it in exactly the order the model will need, so a model of
//! any size runs in `ring slots x piece size` bytes of weight memory.
use std::{cell::UnsafeCell, collections::HashMap, fs::File, io, os::fd::AsRawFd, os::unix::fs::FileExt, sync::{atomic::{AtomicU64, Ordering::Relaxed}, Arc, Condvar, Mutex}, thread::JoinHandle};

#[derive(Clone, Copy, Debug)]
pub struct Piece { pub off: u64, pub len: usize, pub row0: usize, pub rows: usize }

pub struct Disk { pub file: File, pub read: AtomicU64, pub drop_cache: bool }
impl Disk {
    pub fn read(&self, off: u64, buf: &mut [u8]) -> io::Result<()> {
        self.file.read_exact_at(buf, off)?;
        self.read.fetch_add(buf.len() as u64, Relaxed);
        // SAFETY: plain syscall on an open descriptor.
        if self.drop_cache { unsafe { libc::posix_fadvise(self.file.as_raw_fd(), off as _, buf.len() as _, libc::POSIX_FADV_DONTNEED); } }
        Ok(())
    }
}

struct St { next: u64, freed: u64, ready: Vec<Option<u64>>, stop: bool, err: Option<String> }
struct Sh { st: Mutex<St>, filled: Condvar, space: Condvar, disk: Arc<Disk>, pieces: Vec<Piece>, bufs: Vec<UnsafeCell<Vec<u8>>> }
// SAFETY: a slot's buffer is touched only by the one reader that claimed its sequence number, then,
// after `ready` is set under the lock, only by the consumer until it frees the slot.
unsafe impl Sync for Sh {}
unsafe impl Send for Sh {}

pub struct Ring { sh: Arc<Sh>, seq: u64, threads: Vec<JoinHandle<()>>, pub waited: std::time::Duration }

impl Ring {
    pub fn new(disk: Arc<Disk>, pieces: Vec<Piece>, slots: usize, readers: usize) -> Ring {
        let max = pieces.iter().map(|p| p.len).max().unwrap_or(0);
        let slots = if pieces.is_empty() { 0 } else { slots.clamp(2, pieces.len().max(2)) };
        let sh = Arc::new(Sh { st: Mutex::new(St { next: 0, freed: 0, ready: vec![None; slots], stop: false, err: None }), filled: Condvar::new(), space: Condvar::new(), disk, pieces, bufs: (0..slots).map(|_| UnsafeCell::new(vec![0; max])).collect() });
        let threads = (0..if slots == 0 { 0 } else { readers.clamp(1, slots) }).map(|_| { let sh = sh.clone(); std::thread::spawn(move || reader(&sh)) }).collect();
        Ring { sh, seq: 0, threads, waited: Default::default() }
    }
    pub fn bytes(&self) -> usize { self.sh.bufs.len() * self.sh.pieces.iter().map(|p| p.len).max().unwrap_or(0) }

    /// Hand the next piece to `f`, then free its buffer. Pieces always arrive in plan order.
    pub fn next(&mut self, f: impl FnOnce(&Piece, &[u8])) -> io::Result<()> {
        let sh = &*self.sh;
        let slot = (self.seq % sh.bufs.len() as u64) as usize;
        let p = &sh.pieces[(self.seq % sh.pieces.len() as u64) as usize];
        let mut st = sh.st.lock().unwrap();
        if st.ready[slot] != Some(self.seq) && st.err.is_none() {
            let t = std::time::Instant::now();
            while st.ready[slot] != Some(self.seq) && st.err.is_none() { st = sh.filled.wait(st).unwrap(); }
            self.waited += t.elapsed();
        }
        if let Some(e) = &st.err { return Err(io::Error::other(e.clone())); }
        drop(st);
        // SAFETY: the slot is ready and not yet freed, so this thread owns it.
        f(p, unsafe { &(&*sh.bufs[slot].get())[..p.len] });
        let mut st = sh.st.lock().unwrap();
        st.ready[slot] = None; st.freed = self.seq + 1;
        drop(st);
        self.seq += 1;
        sh.space.notify_all();
        Ok(())
    }
}
fn reader(sh: &Sh) {
    let n = sh.bufs.len() as u64;
    loop {
        let seq = {
            let mut st = sh.st.lock().unwrap();
            while !st.stop && st.next >= st.freed + n { st = sh.space.wait(st).unwrap(); }
            if st.stop || st.err.is_some() { return; }
            st.next += 1;
            st.next - 1
        };
        let p = sh.pieces[(seq % sh.pieces.len() as u64) as usize];
        // SAFETY: this reader alone claimed `seq`, and its slot was freed.
        let r = sh.disk.read(p.off, unsafe { &mut (&mut *sh.bufs[(seq % n) as usize].get())[..p.len] });
        let mut st = sh.st.lock().unwrap();
        match r { Ok(()) => st.ready[(seq % n) as usize] = Some(seq), Err(e) => st.err = Some(format!("reading the model failed: {e}")) }
        drop(st);
        sh.filled.notify_all();
    }
}
impl Drop for Ring {
    fn drop(&mut self) {
        self.sh.st.lock().unwrap().stop = true;
        self.sh.space.notify_all();
        for t in self.threads.drain(..) { let _ = t.join(); }
    }
}

/// Cache of mixture-of-experts slices. A model cycles through more experts per token than fit in
/// memory, which makes "evict the oldest" miss every time. So this keeps the experts used most
/// often, and only lets a newcomer in when it has been wanted more than the least wanted resident.
pub struct Experts { cap: usize, inner: Mutex<Lfu>, pub hits: AtomicU64, pub misses: AtomicU64 }
#[derive(Default)]
struct Lfu { map: HashMap<(u32, u32), Arc<Vec<u8>>>, uses: HashMap<(u32, u32), u32>, used: usize, tick: u64 }
impl Experts {
    pub fn new(cap: usize) -> Experts { Experts { cap, inner: Default::default(), hits: AtomicU64::new(0), misses: AtomicU64::new(0) } }
    pub fn get(&self, key: (u32, u32), load: impl FnOnce() -> io::Result<Vec<u8>>) -> io::Result<Arc<Vec<u8>>> {
        {
            let mut g = self.inner.lock().unwrap();
            g.tick += 1;
            *g.uses.entry(key).or_default() += 16;
            // Fade old counts so a change of subject can take over the cache.
            if g.tick % 20_000 == 0 { g.uses.values_mut().for_each(|u| *u /= 2); }
            if let Some(e) = g.map.get(&key) { self.hits.fetch_add(1, Relaxed); return Ok(e.clone()); }
        }
        self.misses.fetch_add(1, Relaxed);
        let v = Arc::new(load()?);
        if v.len() <= self.cap {
            let mut g = self.inner.lock().unwrap();
            let want = g.uses[&key];
            while g.used + v.len() > self.cap {
                let Some((k, u)) = g.map.keys().map(|k| (*k, g.uses[k])).min_by_key(|e| e.1) else { return Ok(v) };
                if u >= want { return Ok(v); }
                g.used -= g.map.remove(&k).map_or(0, |e| e.len());
            }
            g.used += v.len();
            if let Some(old) = g.map.insert(key, v.clone()) { g.used -= old.len(); }
        }
        Ok(v)
    }
    pub fn bytes(&self) -> usize { self.inner.lock().unwrap().used }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    #[test]
    fn ring_delivers_every_piece_in_order_across_passes() {
        let path = std::env::temp_dir().join(format!("fathom-ring-{}", std::process::id()));
        let data: Vec<u8> = (0..100_000u32).map(|i| (i % 251) as u8).collect();
        File::create(&path).unwrap().write_all(&data).unwrap();
        let disk = Arc::new(Disk { file: File::open(&path).unwrap(), read: Default::default(), drop_cache: true });
        let pieces: Vec<Piece> = (0..37).map(|i| Piece { off: i * 2700, len: 1000 + i as usize * 40, row0: i as usize, rows: 1 }).collect();
        let mut r = Ring::new(disk.clone(), pieces.clone(), 4, 3);
        for i in 0..37 * 5 {
            let p = pieces[i % 37];
            r.next(|q, b| { assert_eq!(q.row0, p.row0); assert_eq!(b, &data[p.off as usize..][..p.len]); }).unwrap();
        }
        assert!(r.bytes() <= 4 * 2440);
        // A model file that vanishes or shrinks is an error, not a hang.
        let mut bad = Ring::new(disk, vec![Piece { off: 99_990, len: 100, row0: 0, rows: 1 }; 3], 2, 2);
        assert!(bad.next(|_, _| ()).is_err());
        std::fs::remove_file(path).unwrap();
    }
    #[test]
    fn cache_keeps_what_is_used_most() {
        let c = Experts::new(300);
        let get = |k| c.get((0, k), || Ok(vec![0; 100])).unwrap();
        // Ten experts cycle through room for three; 0 and 1 are wanted twice as often.
        for _ in 0..50 { for k in 0..10 { get(k); if k < 2 { get(k); } } }
        assert!(c.hits.load(Relaxed) > 150 && c.bytes() <= 300);
    }
}
