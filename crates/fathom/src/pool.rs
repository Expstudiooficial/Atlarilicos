//! A small thread pool: every worker joins each job, tasks are handed out by an atomic counter.
use std::sync::{atomic::{AtomicBool, AtomicUsize, Ordering::*}, Arc, Condvar, Mutex};

type Job = *const (dyn Fn(usize) + Sync);
struct Shared { job: Mutex<(usize, Option<SendJob>, usize)>, cv: Condvar, epoch: AtomicUsize, next: AtomicUsize, done: AtomicUsize, panicked: AtomicBool, stop: AtomicBool }
#[derive(Clone, Copy)]
struct SendJob(Job);
// SAFETY: the closure is Sync and `run` outlives every use of the pointer.
unsafe impl Send for SendJob {}

pub struct Pool { sh: Arc<Shared>, threads: Vec<std::thread::JoinHandle<()>> }

impl Pool {
    pub fn new(n: usize) -> Pool {
        let sh = Arc::new(Shared { job: Mutex::new((0, None, 0)), cv: Condvar::new(), epoch: AtomicUsize::new(0), next: AtomicUsize::new(0), done: AtomicUsize::new(0), panicked: AtomicBool::new(false), stop: AtomicBool::new(false) });
        let threads = (1..n.max(1)).map(|_| {
            let sh = sh.clone();
            std::thread::spawn(move || {
                let mut seen = 0;
                loop {
                    // Spin briefly: back-to-back layers arrive within microseconds.
                    for _ in 0..4000 { if sh.epoch.load(Acquire) != seen { break; } std::hint::spin_loop(); }
                    let (f, n) = {
                        let mut g = sh.job.lock().unwrap();
                        while g.0 == seen && !sh.stop.load(Relaxed) { g = sh.cv.wait(g).unwrap(); }
                        if sh.stop.load(Relaxed) { return; }
                        seen = g.0;
                        (g.1.unwrap(), g.2)
                    };
                    // SAFETY: `run` does not return until `done` counts this worker.
                    let f = unsafe { &*f.0 };
                    if std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| loop { let i = sh.next.fetch_add(1, Relaxed); if i >= n { break; } f(i); })).is_err() { sh.panicked.store(true, Relaxed); }
                    sh.done.fetch_add(1, Release);
                }
            })
        }).collect();
        Pool { sh, threads }
    }
    pub fn size(&self) -> usize { self.threads.len() + 1 }

    /// Run `f(0..n)` across all threads and wait for them. `&mut` keeps jobs from overlapping.
    pub fn run(&mut self, n: usize, f: impl Fn(usize) + Sync) {
        if self.threads.is_empty() || n <= 1 { (0..n).for_each(f); return; }
        let sh = &*self.sh;
        {
            let mut g = sh.job.lock().unwrap();
            sh.next.store(0, Relaxed); sh.done.store(0, Relaxed);
            let p: *const (dyn Fn(usize) + Sync + '_) = &f;
            // SAFETY: only the lifetime is erased; see SendJob.
            *g = (g.0 + 1, Some(SendJob(unsafe { std::mem::transmute::<*const (dyn Fn(usize) + Sync + '_), Job>(p) })), n);
            sh.epoch.store(g.0, Release);
        }
        sh.cv.notify_all();
        let mine = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| loop { let i = sh.next.fetch_add(1, Relaxed); if i >= n { break; } f(i); }));
        let mut spins = 0u32;
        while sh.done.load(Acquire) < self.threads.len() { spins += 1; if spins < 10_000 { std::hint::spin_loop() } else { std::thread::yield_now() } }
        if let Err(e) = mine { std::panic::resume_unwind(e); }
        if sh.panicked.swap(false, Relaxed) { panic!("worker thread panicked"); }
    }
}
impl Drop for Pool {
    fn drop(&mut self) {
        { let _g = self.sh.job.lock().unwrap(); self.sh.stop.store(true, Relaxed); self.sh.epoch.fetch_add(1, Release); }
        self.sh.cv.notify_all();
        for t in self.threads.drain(..) { let _ = t.join(); }
    }
}
/// Lets workers write to disjoint parts of one buffer.
pub struct Out(pub *mut f32, pub usize);
unsafe impl Sync for Out {}
impl Out {
    pub fn new(s: &mut [f32]) -> Out { Out(s.as_mut_ptr(), s.len()) }
    /// SAFETY: callers must not hand overlapping ranges to different tasks.
    #[allow(clippy::mut_from_ref)]
    pub unsafe fn part(&self, at: usize, n: usize) -> &mut [f32] { assert!(at + n <= self.1); std::slice::from_raw_parts_mut(self.0.add(at), n) }
}
