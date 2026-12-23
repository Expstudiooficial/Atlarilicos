//! A tiny database over HTTP: keys to JSON values, saved as an append-only log that survives crashes.
use serde_json::{json, Value};
use std::{collections::BTreeMap, fs::{self, File}, io::{self, Write}, path::{Path, PathBuf}, sync::Mutex};

struct In { map: BTreeMap<String, Value>, log: File, dead: usize }
pub struct Db { path: PathBuf, m: Mutex<In> }
impl Db {
    pub fn open(path: &Path) -> io::Result<Db> {
        let (mut map, mut dead) = (BTreeMap::new(), 0);
        let old = fs::read(path).unwrap_or_default();
        for l in old.split(|&b| b == b'\n') {
            // A torn last line after a power cut is skipped; everything before it is intact.
            let Ok(Value::Array(a)) = serde_json::from_slice::<Value>(l) else { continue };
            match &a[..] { [Value::String(k), v] => { dead += map.insert(k.clone(), v.clone()).is_some() as usize; } [Value::String(k)] => { dead += 1 + map.remove(k).is_some() as usize; } _ => {} }
        }
        let mut log = File::options().create(true).append(true).open(path)?;
        if !old.is_empty() && !old.ends_with(b"\n") { log.write_all(b"\n")?; }
        Ok(Db { path: path.into(), m: Mutex::new(In { map, log, dead }) })
    }
    pub fn get(&self, k: &str) -> Option<Value> { self.m.lock().unwrap().map.get(k).cloned() }
    pub fn len(&self) -> usize { self.m.lock().unwrap().map.len() }
    pub fn is_empty(&self) -> bool { self.len() == 0 }
    pub fn list(&self, prefix: &str, limit: usize) -> Vec<(String, Value)> { self.m.lock().unwrap().map.range(prefix.to_string()..).take_while(|x| x.0.starts_with(prefix)).take(limit).map(|(k, v)| (k.clone(), v.clone())).collect() }
    pub fn put(&self, k: &str, v: Value) -> io::Result<bool> { let mut g = self.m.lock().unwrap(); self.set(&mut g, k, v) }
    fn set(&self, g: &mut In, k: &str, v: Value) -> io::Result<bool> {
        writeln!(g.log, "{}", json!([k, v]))?;
        let had = g.map.insert(k.into(), v).is_some();
        g.dead += had as usize;
        self.compact(g)?;
        Ok(had)
    }
    pub fn delete(&self, k: &str) -> io::Result<bool> {
        let mut g = self.m.lock().unwrap();
        if g.map.remove(k).is_none() { return Ok(false); }
        writeln!(g.log, "{}", json!([k]))?; g.dead += 2;
        self.compact(&mut g)?; Ok(true)
    }
    /// Add to a number without two callers losing each other's update.
    pub fn add(&self, k: &str, n: f64) -> io::Result<Option<f64>> {
        let mut g = self.m.lock().unwrap();
        let v = match g.map.get(k) { None => 0.0, Some(v) => match v.as_f64() { Some(v) => v, None => return Ok(None) } } + n;
        self.set(&mut g, k, json!(v))?; Ok(Some(v))
    }
    fn compact(&self, g: &mut In) -> io::Result<()> {
        if g.dead < 1000 || g.dead < g.map.len() { return Ok(()); }
        let t = self.path.with_extension("new");
        let mut w = io::BufWriter::new(File::create(&t)?);
        for (k, v) in &g.map { writeln!(w, "{}", json!([k, v]))?; }
        w.into_inner().map_err(|e| e.into_error())?.sync_all()?;
        fs::rename(&t, &self.path)?;
        g.log = File::options().append(true).open(&self.path)?; g.dead = 0;
        Ok(())
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn survives_restart_torn_writes_and_compaction() {
        let p = std::env::temp_dir().join(format!("beacon-db-{}", std::process::id())); let _ = fs::remove_file(&p);
        let d = Db::open(&p).unwrap();
        for i in 0..3000 { d.put(&format!("k{}", i % 10), json!({ "n": i })).unwrap(); }
        d.delete("k3").unwrap(); d.add("hits", 2.0).unwrap(); assert_eq!(d.add("hits", 0.5).unwrap(), Some(2.5)); assert_eq!(d.add("k1", 1.0).unwrap(), None);
        assert!(fs::metadata(&p).unwrap().len() < 40_000, "log was compacted");
        drop(d);
        File::options().append(true).open(&p).unwrap().write_all(b"[\"k5\",{\"n\":").unwrap();
        let d = Db::open(&p).unwrap(); d.put("after", json!(1)).unwrap();
        let d = Db::open(&p).unwrap();
        assert_eq!((d.get("k5").unwrap()["n"].as_i64(), d.get("k3"), d.get("after")), (Some(2995), None, Some(json!(1)))); assert_eq!(d.list("k", 99).len(), 9);
        fs::remove_file(p).unwrap();
    }
}
