//! Quarantine. Files are scrambled so nothing can run or preview them, and can be put back intact.
use crate::Report;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{fs::{self, File}, io::{self, Read, Write}, os::unix::fs::{MetadataExt, PermissionsExt}, path::{Path, PathBuf}, time::{SystemTime, UNIX_EPOCH}};

#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct Item { pub id: String, pub path: PathBuf, pub name: String, pub why: Vec<String>, pub size: u64, pub when: u64, pub mode: u32 }
pub struct Vault { dir: PathBuf, key: [u8; 32] }

impl Vault {
    pub fn open(dir: &Path) -> io::Result<Vault> {
        fs::create_dir_all(dir)?;
        fs::set_permissions(dir, fs::Permissions::from_mode(0o700))?;
        let kp = dir.join("key");
        if !kp.exists() { let mut k = [0; 32]; File::open("/dev/urandom")?.read_exact(&mut k)?; fs::write(&kp, k)?; }
        let key = fs::read(kp)?.try_into().map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "quarantine key is damaged"))?;
        Ok(Vault { dir: dir.into(), key })
    }
    fn stream(&self, id: &str, from: &Path, to: &Path) -> io::Result<()> {
        let (mut r, mut w) = (File::open(from)?, File::options().write(true).create_new(true).open(to)?);
        let (mut b, mut n) = (vec![0; 1 << 16], 0u64);
        loop {
            let mut k = 0;
            while k < b.len() { let g = r.read(&mut b[k..])?; if g == 0 { break; } k += g; }
            if k == 0 { break; }
            for c in b[..k].chunks_mut(32) {
                let pad = Sha256::new().chain_update(self.key).chain_update(id).chain_update(n.to_le_bytes()).finalize();
                c.iter_mut().zip(pad).for_each(|(a, p)| *a ^= p);
                n += 1;
            }
            w.write_all(&b[..k])?;
        }
        w.sync_all()
    }
    /// Move a file in. The original is removed only once the copy is safely on disk.
    pub fn put(&self, r: &Report) -> io::Result<Item> {
        let m = fs::symlink_metadata(&r.path)?;
        if !m.is_file() { return Err(io::Error::new(io::ErrorKind::InvalidInput, "only files can be quarantined")); }
        let t = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default();
        let id = format!("{:x}-{:x}", t.as_micros(), m.ino());
        let it = Item { id: id.clone(), path: r.path.clone(), name: r.name.clone(), why: r.why.clone(), size: m.len(), when: t.as_secs(), mode: m.mode() & 0o7777 };
        let q = self.dir.join(format!("{id}.q"));
        self.stream(&id, &r.path, &q).and_then(|_| fs::write(self.dir.join(format!("{id}.json")), serde_json::to_vec(&it)?)).and_then(|_| fs::remove_file(&r.path)).inspect_err(|_| self.drop_files(&id))?;
        Ok(it)
    }
    fn drop_files(&self, id: &str) { for x in ["q", "json"] { let _ = fs::remove_file(self.dir.join(format!("{id}.{x}"))); } }
    pub fn list(&self) -> io::Result<Vec<Item>> {
        let mut v: Vec<Item> = fs::read_dir(&self.dir)?.flatten().filter(|e| e.path().extension().is_some_and(|x| x == "json")).filter_map(|e| serde_json::from_slice(&fs::read(e.path()).ok()?).ok()).collect();
        v.sort_by_key(|i| std::cmp::Reverse(i.when));
        Ok(v)
    }
    fn item(&self, id: &str) -> io::Result<Item> { self.list()?.into_iter().find(|i| i.id == id).ok_or_else(|| io::Error::new(io::ErrorKind::NotFound, "not in quarantine")) }
    pub fn restore(&self, id: &str) -> io::Result<PathBuf> {
        let it = self.item(id)?;
        if let Some(d) = it.path.parent() { fs::create_dir_all(d)?; }
        self.stream(id, &self.dir.join(format!("{id}.q")), &it.path)?;
        let _ = fs::set_permissions(&it.path, fs::Permissions::from_mode(it.mode));
        self.drop_files(id);
        Ok(it.path)
    }
    pub fn delete(&self, id: &str) -> io::Result<()> { self.item(id)?; self.drop_files(id); Ok(()) }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{Kind, Level};
    #[test]
    fn round_trip() {
        let d = std::env::temp_dir().join(format!("reef-vault-{}", std::process::id()));
        let _ = fs::remove_dir_all(&d); fs::create_dir_all(&d).unwrap();
        let f = d.join("bad.bin"); let body: Vec<u8> = (0..200_001u32).map(|i| i as u8).collect();
        fs::write(&f, &body).unwrap(); fs::set_permissions(&f, fs::Permissions::from_mode(0o750)).unwrap();
        let v = Vault::open(&d.join("v")).unwrap();
        let r = Report { path: f.clone(), level: Level::Malicious, name: "T".into(), why: vec![], kind: Kind::Other, sha256: String::new(), size: 0, package: String::new() };
        let it = v.put(&r).unwrap();
        assert!(!f.exists()); assert_eq!(v.list().unwrap().len(), 1);
        assert!(!fs::read(d.join("v").join(format!("{}.q", it.id))).unwrap().starts_with(&body[..16]));
        fs::write(&f, "new file").unwrap();
        assert!(v.restore(&it.id).is_err(), "restoring never overwrites");
        fs::remove_file(&f).unwrap();
        v.restore(&it.id).unwrap();
        assert_eq!(fs::read(&f).unwrap(), body); assert_eq!(fs::metadata(&f).unwrap().mode() & 0o777, 0o750);
        assert!(v.delete("../../etc/passwd").is_err()); assert!(v.list().unwrap().is_empty());
        fs::remove_dir_all(d).unwrap();
    }
}
