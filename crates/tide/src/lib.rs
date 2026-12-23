//! Tide: the storage cleaner. It only ever suggests; cleaning moves files to the trash, re-checks
//! each one first, and can be undone.
use harbor::trash::{self, Trash};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{collections::{HashMap, HashSet}, fs::{self, File}, io::{self, Read, Seek, SeekFrom}, os::unix::fs::MetadataExt, path::{Path, PathBuf}, sync::{atomic::{AtomicBool, AtomicU64, Ordering::Relaxed}, Mutex}, time::{SystemTime, UNIX_EPOCH}};

#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct Found { pub path: PathBuf, pub size: u64, pub time: i64, pub group: String, pub why: String, /// Ticked for the user from the start.
    pub safe: bool, /// For duplicates: the copy that stays.
    #[serde(default)] pub keep: Option<PathBuf> }
#[derive(Deserialize, Clone)]
#[serde(default)]
pub struct Options { pub installed: Vec<String>, pub protect: Vec<PathBuf>, pub large_mb: u64, pub old_days: u64, pub duplicates: bool, pub min_dup_kb: u64 }
impl Default for Options { fn default() -> Self { Options { installed: vec![], protect: vec![], large_mb: 100, old_days: 180, duplicates: true, min_dup_kb: 64 } } }
#[derive(Serialize, Clone, Debug, Default)]
pub struct Node { pub name: String, pub path: PathBuf, pub size: u64, pub files: u64, pub kids: Vec<Node> }
#[derive(Serialize, Default, Debug)]
pub struct Result { pub found: Vec<Found>, pub map: Node, pub kinds: HashMap<&'static str, (u64, u64)>, pub files: u64, pub bytes: u64 }
#[derive(Default)]
pub struct Progress { pub files: AtomicU64, pub bytes: AtomicU64, pub stage: Mutex<&'static str>, pub stop: AtomicBool }

struct F { path: PathBuf, size: u64, time: i64, id: (u64, u64) }
fn now() -> i64 { SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_secs() as i64) }

/// Places that are never offered for cleaning, only counted.
fn guarded(root: &Path, p: &Path, o: &Options) -> bool {
    let r = p.strip_prefix(root).unwrap_or(p).to_string_lossy().to_lowercase();
    ["dcim/camera", "documents", "android/obb", "backups", "whatsapp/databases"].iter().any(|g| r == *g || r.starts_with(&format!("{g}/"))) || o.protect.iter().any(|g| p.starts_with(g))
}

/// Why a file is junk, if it is. (group, reason, safe to tick)
fn junk(root: &Path, f: &F, o: &Options, t: i64) -> Option<(&'static str, &'static str, bool)> {
    let r = f.path.strip_prefix(root).ok()?.to_string_lossy().to_lowercase();
    let (dir, name) = r.rsplit_once('/').unwrap_or(("", &r));
    let age = (t - f.time) / 86400;
    let ends = |x: &[&str]| x.iter().any(|e| name.ends_with(e));
    let within = |x: &str| dir.split('/').any(|d| d == x);
    // Anything touched in the last ten minutes may still be in use.
    if t - f.time < 600 { return None; }
    if within(".thumbnails") || within(".thumbs") { return Some(("cache", "Thumbnails. They are rebuilt when needed.", true)); }
    if dir.starts_with("android/data/") && (within("cache") || within(".cache")) || within("image_cache") || within("videocache") { return Some(("cache", "App cache. The app downloads it again if it needs it.", true)); }
    if ends(&[".tmp", ".temp", ".crdownload", ".partial", ".download"]) && age >= 1 { return Some(("temp", "A leftover from an unfinished download or save.", true)); }
    if ends(&[".log", ".log.1", ".trace", ".hprof", ".dmp"]) && age >= 3 { return Some(("logs", "A log file only developers need.", true)); }
    if name.ends_with(".apk") && (r.starts_with("download") || age > 30) { return Some(("installers", "An app installer. The installed app does not need it.", age > 7)); }
    if name == ".ds_store" || name == "thumbs.db" || name == "desktop.ini" { return Some(("temp", "Left by a computer. Phones do not use it.", true)); }
    if f.size == 0 && name != ".nomedia" && age >= 1 && !name.starts_with('.') { return Some(("empty", "Has nothing in it.", false)); }
    if (within("screenshots")) && age as u64 > o.old_days { return Some(("screenshots", "An old screenshot.", false)); }
    if f.size >= o.large_mb << 20 { return Some(("large", "Takes a lot of space.", false)); }
    if r.starts_with("download") && age as u64 > o.old_days { return Some(("downloads", "An old download.", false)); }
    None
}

pub fn scan(root: &Path, o: &Options, p: &Progress) -> io::Result<Result> {
    let root = &fs::canonicalize(root)?;
    *p.stage.lock().unwrap() = "Looking at your files";
    let (t, mut out, mut files) = (now(), Result::default(), vec![]);
    let installed: HashSet<&str> = o.installed.iter().map(|s| &s[..]).collect();
    out.map = walk(root, root, o, 0, p, &mut files, &mut out.found, &installed);
    let claimed: Vec<PathBuf> = out.found.iter().map(|f| f.path.clone()).collect();
    let mut rest = vec![];
    for f in files {
        out.files += 1; out.bytes += f.size;
        let k = out.kinds.entry(harbor::kind(&f.path.to_string_lossy())).or_default();
        k.0 += 1; k.1 += f.size;
        if guarded(root, &f.path, o) { rest.push(f); continue; }
        if claimed.iter().any(|c| f.path.starts_with(c)) { continue; }
        match junk(root, &f, o, t) {
            Some((group, why, safe)) => { let large = !safe; out.found.push(Found { path: f.path.clone(), size: f.size, time: f.time, group: group.into(), why: why.into(), safe, keep: None }); if large { rest.push(f); } }
            None => rest.push(f),
        }
    }
    if o.duplicates && !p.stop.load(Relaxed) {
        *p.stage.lock().unwrap() = "Comparing copies";
        for mut g in duplicates(rest, o.min_dup_kb << 10, p) {
            // Keep the one in a protected place, else the oldest, else the shortest path.
            g.sort_by_key(|f| (!guarded(root, &f.path, o), f.time, f.path.as_os_str().len()));
            let keep = g[0].path.clone();
            for f in g.into_iter().skip(1) {
                if guarded(root, &f.path, o) { continue; }
                out.found.retain(|x| x.path != f.path);
                out.found.push(Found { why: format!("The same as {}", keep.strip_prefix(root).unwrap_or(&keep).display()), path: f.path, size: f.size, time: f.time, group: "duplicates".into(), safe: false, keep: Some(keep.clone()) });
            }
        }
    }
    out.found.sort_by(|a, b| a.group.cmp(&b.group).then(b.size.cmp(&a.size)));
    Ok(out)
}
#[allow(clippy::too_many_arguments)]
fn walk(root: &Path, d: &Path, o: &Options, depth: u32, p: &Progress, files: &mut Vec<F>, found: &mut Vec<Found>, inst: &HashSet<&str>) -> Node {
    let mut n = Node { name: d.file_name().unwrap_or_default().to_string_lossy().into_owned(), path: d.into(), ..Default::default() };
    let Ok(rd) = fs::read_dir(d) else { return n };
    let mut any = false;
    for e in rd.flatten() {
        any = true;
        if p.stop.load(Relaxed) { break; }
        // Links are never followed: a link could point at something outside the scan.
        let Ok(m) = e.metadata() else { continue };
        if m.is_dir() {
            if e.file_name() == trash::DIR { continue; }
            let k = walk(root, &e.path(), o, depth + 1, p, files, found, inst);
            n.size += k.size; n.files += k.files;
            n.kids.push(k);
        } else if m.is_file() {
            n.size += m.len(); n.files += 1;
            p.files.fetch_add(1, Relaxed); p.bytes.fetch_add(m.len(), Relaxed);
            files.push(F { path: e.path(), size: m.len(), time: m.mtime(), id: (m.dev(), m.ino()) });
        }
    }
    let rel = d.strip_prefix(root).unwrap_or(d).to_string_lossy().to_lowercase();
    if let Some(pkg) = rel.strip_prefix("android/data/").or(rel.strip_prefix("android/media/")) {
        // Without the list of installed apps every folder would look like a leftover.
        if !pkg.contains('/') && pkg.contains('.') && !inst.is_empty() && !inst.iter().any(|i| i.eq_ignore_ascii_case(pkg)) {
            found.push(Found { path: d.into(), size: n.size, time: 0, group: "leftovers".into(), why: format!("Left behind by {pkg}, which is no longer installed."), safe: true, keep: None });
        }
    } else if !any && depth > 1 && !guarded(root, d, o) && !rel.starts_with("android/") && fs::metadata(d).is_ok_and(|m| now() - m.mtime() > 86400) {
        found.push(Found { path: d.into(), size: 0, time: 0, group: "empty".into(), why: "An empty folder.".into(), safe: true, keep: None });
    }
    n.kids.sort_by_key(|k| std::cmp::Reverse(k.size));
    // The map shows three levels, and only what is big enough to see.
    if depth >= 3 { n.kids.clear(); } else { let min = n.size / 200; n.kids.retain(|k| k.size > min); n.kids.truncate(24); }
    n
}

fn digest(p: &Path, size: u64, full: bool, pr: Option<&Progress>) -> Option<[u8; 32]> {
    let (mut f, mut h, mut b) = (File::open(p).ok()?, Sha256::new(), vec![0; if full { 1 << 18 } else { 8192 }]);
    if !full {
        // First and last pieces are enough to rule out nearly everything.
        for at in [0, size.saturating_sub(8192)] { f.seek(SeekFrom::Start(at)).ok()?; let n = f.read(&mut b).ok()?; h.update(&b[..n]); }
    } else { loop { if pr.is_some_and(|p| p.stop.load(Relaxed)) { return None; } let n = f.read(&mut b).ok()?; if n == 0 { break; } h.update(&b[..n]); } }
    Some(h.finalize().into())
}
fn duplicates(files: Vec<F>, min: u64, p: &Progress) -> Vec<Vec<F>> {
    let (mut by, mut seen): (HashMap<u64, Vec<F>>, HashSet<(u64, u64)>) = Default::default();
    // Two names for one file on disk free nothing when removed.
    for f in files { if f.size >= min.max(1) && seen.insert(f.id) { by.entry(f.size).or_default().push(f); } }
    let split = |gs: Vec<Vec<F>>, full: bool| -> Vec<Vec<F>> {
        let (gs, out) = (Mutex::new(gs), Mutex::new(vec![]));
        std::thread::scope(|s| for _ in 0..std::thread::available_parallelism().map_or(2, |n| n.get()).min(6) {
            s.spawn(|| loop {
                let Some(g) = gs.lock().unwrap().pop() else { return };
                let mut m: HashMap<[u8; 32], Vec<F>> = HashMap::new();
                for f in g { if p.stop.load(Relaxed) { return; } if let Some(d) = digest(&f.path, f.size, full, Some(p)) { m.entry(d).or_default().push(f); } }
                out.lock().unwrap().extend(m.into_values().filter(|v| v.len() > 1));
            });
        });
        out.into_inner().unwrap()
    };
    split(split(by.into_values().filter(|v| v.len() > 1).collect(), false), true)
}

#[derive(Serialize, Default, Debug)]
pub struct Cleaned { pub undo: String, pub freed: u64, pub count: usize, pub skipped: Vec<(PathBuf, String)> }
/// Move the chosen finds to the trash. Each is checked again first: the scan may be minutes old.
pub fn clean(root: &Path, picks: &[Found], o: &Options) -> io::Result<Cleaned> {
    let root = &fs::canonicalize(root)?;
    let (t, mut c) = (Trash::new(root), Cleaned::default());
    let mut b = t.begin()?;
    c.undo = b.id().into();
    let chosen: HashSet<&PathBuf> = picks.iter().map(|p| &p.path).collect();
    for f in picks {
        let check = || -> std::result::Result<(), String> {
            let real = fs::canonicalize(f.path.parent().unwrap_or(root)).map_err(|e| e.to_string())?;
            if !real.starts_with(root) || f.path.components().any(|c| c.as_os_str() == "..") { return Err("is outside the storage being cleaned".into()); }
            if guarded(root, &f.path, o) { return Err("is in a protected folder".into()); }
            let m = fs::symlink_metadata(&f.path).map_err(|_| "is already gone")?;
            if m.file_type().is_symlink() { return Err("is a link".into()); }
            if m.is_file() && (m.len() != f.size || m.mtime() != f.time) { return Err("changed since the scan".into()); }
            if f.group == "empty" && m.is_dir() && fs::read_dir(&f.path).map_err(|e| e.to_string())?.next().is_some() { return Err("is no longer empty".into()); }
            if f.group == "duplicates" {
                let k = f.keep.as_ref().ok_or("has no surviving copy")?;
                if chosen.contains(k) || k == &f.path { return Err("is the last copy".into()); }
                let same = fs::metadata(k).is_ok_and(|x| x.len() == f.size) && digest(k, f.size, true, None).zip(digest(&f.path, f.size, true, None)).is_some_and(|(a, b)| a == b);
                if !same { return Err("no longer matches its copy".into()); }
            }
            Ok(())
        };
        match check().and_then(|_| b.put(&f.path, f.size).map_err(|e| e.to_string())) { Ok(()) => { c.freed += f.size; c.count += 1; } Err(e) => c.skipped.push((f.path.clone(), e)) }
    }
    Ok(c)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::Duration;
    fn put(root: &Path, n: &str, b: &[u8], days: u64) -> PathBuf {
        let p = root.join(n); fs::create_dir_all(p.parent().unwrap()).unwrap(); fs::write(&p, b).unwrap();
        File::options().write(true).open(&p).unwrap().set_modified(SystemTime::now() - Duration::from_secs(days * 86400 + 3600)).unwrap(); p
    }
    fn tmp(n: &str) -> PathBuf { let p = std::env::temp_dir().join(format!("tide-{n}-{}", std::process::id())); let _ = fs::remove_dir_all(&p); fs::create_dir_all(&p).unwrap(); fs::canonicalize(p).unwrap() }

    #[test]
    fn finds_junk_protects_photos_and_undoes() {
        let d = tmp("a"); let pic: Vec<u8> = (0..200_000u32).map(|i| (i * 7) as u8).collect();
        let cam = put(&d, "DCIM/Camera/1.jpg", &pic, 5); let copy = put(&d, "Pictures/copy.jpg", &pic, 9);
        put(&d, "DCIM/Camera/x.tmp", b"x", 30); let thumb = put(&d, "DCIM/.thumbnails/9.jpg", b"th", 2);
        put(&d, "Download/app.apk", b"PK", 20); put(&d, "Download/fresh.tmp", b"now", 0);
        put(&d, "Android/data/com.gone.app/files/a", b"left", 2); put(&d, "Android/data/com.here.app/cache/c", b"cc", 2); put(&d, "Android/data/com.here.app/files/save.dat", b"save", 400);
        std::os::unix::fs::symlink("/etc", d.join("Download/link")).unwrap();
        let o = Options { installed: vec!["com.here.app".into()], ..Default::default() };
        let r = scan(&d, &o, &Progress::default()).unwrap();
        let g = |n: &str| r.found.iter().filter(|f| f.group == n).map(|f| f.path.strip_prefix(&d).unwrap().to_string_lossy().into_owned()).collect::<Vec<_>>();
        assert_eq!(g("cache").len(), 2); assert_eq!(g("installers"), ["Download/app.apk"]); assert_eq!(g("leftovers"), ["Android/data/com.gone.app"]);
        assert_eq!(g("duplicates"), ["Pictures/copy.jpg"], "the camera original is the one kept");
        assert!(g("temp").is_empty(), "camera folder is off limits and fresh files are left alone");
        assert!(r.found.iter().all(|f| !f.path.ends_with("save.dat")) && r.files == 9);
        let c = clean(&d, &r.found, &o).unwrap();
        assert!(c.skipped.is_empty(), "{:?}", c.skipped); assert!(cam.exists() && !copy.exists() && !thumb.exists());
        Trash::new(&d).undo(&c.undo).unwrap();
        assert!(copy.exists() && thumb.exists() && d.join("Android/data/com.gone.app/files/a").exists());
        fs::remove_dir_all(d).unwrap();
    }
    #[test]
    fn cleaning_rechecks_everything() {
        let d = tmp("b"); let body = vec![9u8; 100_000];
        let (a, b) = (put(&d, "x/a", &body, 9), put(&d, "x/b", &body, 5));
        let o = Options { min_dup_kb: 1, ..Default::default() };
        let mut r = scan(&d, &o, &Progress::default()).unwrap().found;
        assert_eq!((r.len(), &r[0].path), (1, &b));
        fs::write(&a, vec![8u8; 100_000]).unwrap();
        assert_eq!(clean(&d, &r, &o).unwrap().count, 0, "the kept copy changed, so nothing is removed"); assert!(b.exists());
        r[0].path = "/etc/hostname".into(); r.push(Found { path: d.join("x/../../b"), ..r[0].clone() });
        assert_eq!(clean(&d, &r, &o).unwrap().count, 0);
        // Ticking both copies must leave one.
        fs::write(&a, &body).unwrap();
        let mk = |p: &Path, k: &Path| Found { path: p.into(), size: 100_000, time: fs::metadata(p).unwrap().mtime(), group: "duplicates".into(), why: String::new(), safe: false, keep: Some(k.into()) };
        assert_eq!(clean(&d, &[mk(&a, &b), mk(&b, &a)], &o).unwrap().count, 0); assert!(a.exists() && b.exists());
        fs::remove_dir_all(d).unwrap();
    }
}
