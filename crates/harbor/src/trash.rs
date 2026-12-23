//! Undo for deletes. Files move into a hidden folder on the same drive, with a journal of where
//! they came from. Shared by Harbor and Tide, so one Undo works for both.
use serde::{Deserialize, Serialize};
use std::{fs, io, path::{Path, PathBuf}, sync::atomic::{AtomicU32, Ordering::Relaxed}, time::{SystemTime, UNIX_EPOCH}};

#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct Moved { pub from: PathBuf, pub file: String, pub size: u64 }
#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct Batch { pub id: String, pub when: u64, pub items: Vec<Moved> }
pub struct Trash { root: PathBuf }
pub const DIR: &str = ".atlarilic-trash";
static N: AtomicU32 = AtomicU32::new(0);
fn now() -> u64 { SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs()) }

pub struct Open<'a> { t: &'a Trash, b: Batch }
impl Trash {
    /// `volume` is the top of the drive the files live on.
    pub fn new(volume: &Path) -> Trash { Trash { root: volume.join(DIR) } }
    pub fn begin(&self) -> io::Result<Open<'_>> {
        let id = format!("{:x}-{:x}-{}", now(), std::process::id(), N.fetch_add(1, Relaxed));
        fs::create_dir_all(self.root.join(&id))?;
        let _ = fs::File::options().create(true).append(true).open(self.root.join(".nomedia"));
        Ok(Open { t: self, b: Batch { id, when: now(), items: vec![] } })
    }
    pub fn list(&self) -> Vec<Batch> {
        let mut v: Vec<Batch> = fs::read_dir(&self.root).into_iter().flatten().flatten().filter_map(|e| serde_json::from_slice(&fs::read(e.path().join("journal.json")).ok()?).ok()).collect();
        v.sort_by(|a, b| b.when.cmp(&a.when).then(b.id.cmp(&a.id)));
        v
    }
    fn batch(&self, id: &str) -> io::Result<Batch> { self.list().into_iter().find(|b| b.id == id).ok_or_else(|| io::Error::new(io::ErrorKind::NotFound, "that delete can no longer be undone")) }
    /// Put a batch back. Anything whose old place is taken returns under a new name.
    pub fn undo(&self, id: &str) -> io::Result<Vec<PathBuf>> {
        let b = self.batch(id)?;
        let (dir, mut back, mut left) = (self.root.join(&b.id), vec![], vec![]);
        for m in b.items.iter().rev() {
            if let Some(d) = m.from.parent() { let _ = fs::create_dir_all(d); }
            let to = crate::free_name(&m.from);
            match fs::rename(dir.join(&m.file), &to) { Ok(()) => back.push(to), Err(_) => left.push(m.clone()) }
        }
        if left.is_empty() { fs::remove_dir_all(dir)?; } else { fs::write(dir.join("journal.json"), serde_json::to_vec(&Batch { items: left, ..b })?)?; }
        Ok(back)
    }
    /// Delete for good everything older than `days`. Returns the bytes freed.
    pub fn purge(&self, days: u64) -> u64 {
        let old = now().saturating_sub(days * 86400);
        self.list().into_iter().filter(|b| b.when <= old).filter(|b| fs::remove_dir_all(self.root.join(&b.id)).is_ok()).flat_map(|b| b.items).map(|m| m.size).sum()
    }
}
impl Open<'_> {
    pub fn id(&self) -> &str { &self.b.id }
    pub fn put(&mut self, p: &Path, size: u64) -> io::Result<()> {
        if p.starts_with(&self.t.root) || self.t.root.starts_with(p) { return Err(io::Error::new(io::ErrorKind::InvalidInput, "that is the trash itself")); }
        let file = self.b.items.len().to_string();
        self.b.items.push(Moved { from: p.into(), file: file.clone(), size });
        let dir = self.t.root.join(&self.b.id);
        // Journal first: a crash between the two steps must never lose track of a file.
        let r = fs::write(dir.join("journal.json"), serde_json::to_vec(&self.b)?).and_then(|_| fs::rename(p, dir.join(&file)));
        if r.is_err() { self.b.items.pop(); if self.b.items.is_empty() { let _ = fs::remove_dir_all(dir); } else { let _ = fs::write(dir.join("journal.json"), serde_json::to_vec(&self.b)?); } }
        r
    }
}
