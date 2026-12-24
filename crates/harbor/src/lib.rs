//! Harbor: the file explorer engine. Browsing, searching and long file jobs with progress.
pub mod more;
pub mod trash;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::{cmp::Ordering, collections::BTreeMap, fs::{self, File}, io::{self, Read, Write}, os::{fd::AsRawFd, unix::fs::{MetadataExt, PermissionsExt}}, path::{Path, PathBuf}, sync::{atomic::{AtomicBool, AtomicU64, Ordering::Relaxed}, Arc, Mutex}, time::SystemTime};

fn err<T>(m: impl Into<String>) -> io::Result<T> { Err(io::Error::other(m.into())) }

#[derive(Serialize, Clone, Debug)]
pub struct Item { pub name: String, pub path: PathBuf, pub dir: bool, pub link: bool, pub size: u64, pub time: i64, pub kind: &'static str, pub hidden: bool, pub mode: u32 }
impl Item {
    pub fn of(p: &Path) -> io::Result<Item> {
        let l = fs::symlink_metadata(p)?;
        let m = if l.file_type().is_symlink() { fs::metadata(p).unwrap_or_else(|_| l.clone()) } else { l.clone() };
        let name = p.file_name().unwrap_or(p.as_os_str()).to_string_lossy().into_owned();
        Ok(Item { hidden: name.starts_with('.'), kind: if m.is_dir() { "folder" } else { kind(&name) }, name, path: p.into(), dir: m.is_dir(), link: l.file_type().is_symlink(), size: if m.is_dir() { 0 } else { m.len() }, time: m.mtime(), mode: m.permissions().mode() & 0o777 })
    }
}
pub fn kind(name: &str) -> &'static str {
    match name.rsplit_once('.').map_or(String::new(), |x| x.1.to_lowercase()).as_str() {
        "jpg" | "jpeg" | "png" | "gif" | "webp" | "heic" | "bmp" | "svg" | "avif" | "dng" => "image",
        "mp4" | "mkv" | "webm" | "mov" | "avi" | "3gp" | "m4v" => "video",
        "mp3" | "m4a" | "ogg" | "opus" | "flac" | "wav" | "aac" => "audio",
        "pdf" | "doc" | "docx" | "xls" | "xlsx" | "ppt" | "pptx" | "odt" | "epub" => "document",
        "zip" | "tar" | "gz" | "tgz" | "7z" | "rar" | "xz" => "archive",
        "apk" | "apks" | "xapk" => "app",
        "txt" | "md" | "log" | "csv" | "json" | "xml" | "yml" | "yaml" | "toml" | "ini" | "conf" => "text",
        "rs" | "kt" | "java" | "py" | "js" | "ts" | "c" | "h" | "cpp" | "go" | "sh" | "html" | "css" | "lua" => "code",
        _ => "other",
    }
}
/// "file2" sorts before "file10".
pub fn natural(a: &str, b: &str) -> Ordering {
    let (mut x, mut y) = (a.chars().flat_map(char::to_lowercase).peekable(), b.chars().flat_map(char::to_lowercase).peekable());
    loop {
        match (x.peek().copied(), y.peek().copied()) {
            (None, None) => return a.cmp(b), (None, _) => return Ordering::Less, (_, None) => return Ordering::Greater,
            (Some(c), Some(d)) if c.is_ascii_digit() && d.is_ascii_digit() => {
                let take = |i: &mut std::iter::Peekable<_>| { let mut s = String::new(); while let Some(c) = Iterator::next(&mut std::iter::from_fn(|| next_digit(i))) { s.push(c); } s.trim_start_matches('0').to_string() };
                let (n, m) = (take(&mut x), take(&mut y));
                match n.len().cmp(&m.len()).then_with(|| n.cmp(&m)) { Ordering::Equal => {} o => return o }
            }
            (Some(c), Some(d)) => { if c != d { return c.cmp(&d); } x.next(); y.next(); }
        }
    }
}
fn next_digit(i: &mut std::iter::Peekable<impl Iterator<Item = char>>) -> Option<char> { i.next_if(|c| c.is_ascii_digit()) }

#[derive(Deserialize, Clone, Default)]
#[serde(default)]
pub struct View { pub sort: String, pub desc: bool, pub hidden: bool, pub mixed: bool }
pub fn list(dir: &Path, v: &View) -> io::Result<Vec<Item>> {
    let mut o: Vec<Item> = fs::read_dir(dir)?.flatten().filter_map(|e| Item::of(&e.path()).ok()).filter(|i| v.hidden || !i.hidden).collect();
    o.sort_by(|a, b| {
        let k = match &v.sort[..] { "size" => a.size.cmp(&b.size), "time" => a.time.cmp(&b.time), "kind" => a.kind.cmp(b.kind), _ => Ordering::Equal }.then_with(|| natural(&a.name, &b.name));
        (if v.mixed { Ordering::Equal } else { b.dir.cmp(&a.dir) }).then(if v.desc { k.reverse() } else { k })
    });
    Ok(o)
}

/// `photo.jpg` -> `photo (1).jpg` when the first is taken.
pub fn free_name(p: &Path) -> PathBuf {
    if fs::symlink_metadata(p).is_err() { return p.into(); }
    let (stem, ext) = (p.file_stem().unwrap_or_default().to_string_lossy().into_owned(), p.extension().map(|e| format!(".{}", e.to_string_lossy())).unwrap_or_default());
    (1..).map(|i| p.with_file_name(format!("{stem} ({i}){ext}"))).find(|q| fs::symlink_metadata(q).is_err()).unwrap()
}
pub fn valid_name(n: &str) -> io::Result<()> {
    if n.is_empty() || n == "." || n == ".." || n.contains(['/', '\0']) { return err("a name cannot be empty or contain /"); }
    if n.len() > 255 { return err("that name is too long"); }
    Ok(())
}
pub fn rename(p: &Path, name: &str) -> io::Result<PathBuf> {
    valid_name(name)?;
    let to = p.with_file_name(name);
    // On phones "A.txt" and "a.txt" can be one file; renaming case is still fine then.
    let same = fs::symlink_metadata(&to).ok().zip(fs::symlink_metadata(p).ok()).is_some_and(|(a, b)| a.ino() == b.ino() && a.dev() == b.dev());
    if !same && fs::symlink_metadata(&to).is_ok() { return err(format!("\"{name}\" already exists")); }
    fs::rename(p, &to)?;
    Ok(to)
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct Pattern { pub pattern: String, pub find: String, pub replace: String, pub start: usize, pub case: String }
/// New names for many files. {name} {ext} {n} {n3} {date} {parent} are filled in.
pub fn batch_names(ps: &[PathBuf], r: &Pattern) -> io::Result<Vec<(PathBuf, String)>> {
    let mut out: Vec<(PathBuf, String)> = vec![];
    for (i, p) in ps.iter().enumerate() {
        let (stem, ext) = (p.file_stem().unwrap_or_default().to_string_lossy().into_owned(), p.extension().unwrap_or_default().to_string_lossy().into_owned());
        let stem = if r.find.is_empty() { stem } else { stem.replace(&r.find, &r.replace) };
        let (y, m, d) = civil(fs::symlink_metadata(p)?.mtime());
        let n = r.start + i;
        let pat = if r.pattern.is_empty() { if ext.is_empty() { "{name}" } else { "{name}.{ext}" } } else { &r.pattern };
        let s = pat.replace("{n3}", &format!("{n:03}")).replace("{n}", &n.to_string()).replace("{date}", &format!("{y:04}-{m:02}-{d:02}")).replace("{parent}", &p.parent().and_then(Path::file_name).unwrap_or_default().to_string_lossy()).replace("{ext}", &ext).replace("{name}", &stem);
        let s = match &r.case[..] { "lower" => s.to_lowercase(), "upper" => s.to_uppercase(), _ => s };
        valid_name(&s)?;
        out.push((p.clone(), s));
    }
    let mut seen = std::collections::HashSet::new();
    if let Some(d) = out.iter().find(|(p, s)| !seen.insert(p.with_file_name(s))) { return err(format!("two files would both be called \"{}\"", d.1)); }
    Ok(out)
}
pub fn batch_rename(ps: &[PathBuf], r: &Pattern) -> io::Result<usize> {
    let names = batch_names(ps, r)?;
    let mine: std::collections::HashSet<_> = ps.iter().collect();
    if let Some((p, n)) = names.iter().find(|(p, n)| { let t = p.with_file_name(n); !mine.contains(&t) && fs::symlink_metadata(&t).is_ok() }) { return err(format!("\"{n}\" already exists in {}", p.parent().unwrap_or(p).display())); }
    // Two steps, so a -> b, b -> a works.
    let tmp: Vec<PathBuf> = names.iter().enumerate().map(|(i, (p, _))| p.with_file_name(format!(".harbor-{}-{i}", std::process::id()))).collect();
    for i in 0..names.len() { if let Err(e) = fs::rename(&names[i].0, &tmp[i]) { for j in 0..i { let _ = fs::rename(&tmp[j], &names[j].0); } return Err(e); } }
    for (t, (p, n)) in tmp.iter().zip(&names) { fs::rename(t, p.with_file_name(n))?; }
    Ok(names.len())
}
fn civil(t: i64) -> (i64, i64, i64) {
    let z = t.div_euclid(86400) + 719468; let era = z.div_euclid(146097); let doe = z.rem_euclid(146097);
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365; let doy = doe - (365 * yoe + yoe / 4 - yoe / 100); let mp = (5 * doy + 2) / 153;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    (yoe + era * 400 + (m <= 2) as i64, m, doy - (153 * mp + 2) / 5 + 1)
}

/// A long-running piece of work the screen can watch and stop.
#[derive(Default)]
pub struct Job { pub done: AtomicU64, pub total: AtomicU64, pub stop: AtomicBool, pub now: Mutex<String>, pub errors: Mutex<Vec<String>>, pub found: Mutex<Vec<Item>>,
    /// What went from where to where, so it can be taken back. An empty first half is something new.
    pub moved: Mutex<Vec<(PathBuf, PathBuf)>>, pub finished: AtomicBool }
impl Job {
    fn tick(&self, n: u64) -> bool { self.done.fetch_add(n, Relaxed); !self.stop.load(Relaxed) }
    fn at(&self, p: &Path) { *self.now.lock().unwrap() = p.file_name().unwrap_or_default().to_string_lossy().into_owned(); }
    fn fail(&self, p: &Path, e: io::Error) { let mut v = self.errors.lock().unwrap(); if v.len() < 100 { v.push(format!("{}: {e}", p.display())); } }
}
#[derive(Deserialize, Clone, Copy, PartialEq, Debug)]
#[serde(rename_all = "lowercase")]
pub enum Clash { Skip, Replace, Rename }

pub fn tree_size(p: &Path) -> (u64, u64) {
    let (mut n, mut b, mut todo) = (0, 0, vec![p.to_path_buf()]);
    while let Some(p) = todo.pop() {
        let Ok(m) = fs::symlink_metadata(&p) else { continue };
        if m.is_dir() { todo.extend(fs::read_dir(&p).into_iter().flatten().flatten().map(|e| e.path())); } else { n += 1; b += m.len(); }
    }
    (n, b)
}
/// What a storage holds: count and bytes of every kind, the newest files and the biggest ones.
#[derive(Serialize, Default, Debug)]
pub struct Overview { pub kinds: BTreeMap<&'static str, (u64, u64)>, pub recent: Vec<Item>, pub big: Vec<Item>, pub files: u64, pub trash: u64, pub free: u64, pub total: u64 }
pub fn overview(root: &Path) -> Overview {
    const KEEP: usize = 40;
    // Only paths and numbers are kept while walking, so a storage with a million files needs no more memory than an empty one.
    fn keep(l: &mut Vec<(i64, PathBuf)>, k: i64, p: &Path) { if l.len() == KEEP && l.last().is_some_and(|x| x.0 >= k) { return; } let at = l.partition_point(|x| x.0 >= k); l.insert(at, (k, p.into())); l.truncate(KEEP); }
    let (mut o, mut new, mut big, mut todo) = (Overview::default(), Vec::new(), Vec::new(), vec![(root.to_path_buf(), 0)]);
    while let Some((d, deep)) = todo.pop() {
        for e in fs::read_dir(&d).into_iter().flatten().flatten() {
            let Ok(m) = e.metadata() else { continue }; let (p, n) = (e.path(), e.file_name()); let n = n.to_string_lossy();
            if m.is_dir() { if n == trash::DIR { o.trash = tree_size(&p).1; } else if !n.starts_with('.') && deep < 40 { todo.push((p, deep + 1)); } continue; }
            if !m.is_file() || n.starts_with('.') { continue; }
            let k = o.kinds.entry(kind(&n)).or_default(); k.0 += 1; k.1 += m.len(); o.files += 1;
            keep(&mut new, m.mtime(), &p); if m.len() > 5 << 20 { keep(&mut big, m.len() as i64, &p); }
        }
    }
    let items = |l: Vec<(i64, PathBuf)>| l.iter().filter_map(|x| Item::of(&x.1).ok()).collect(); o.recent = items(new); o.big = items(big);
    if let Ok(c) = std::ffi::CString::new(root.as_os_str().as_encoded_bytes()) { let mut s: libc::statvfs = unsafe { std::mem::zeroed() }; // SAFETY: `c` ends with a zero and `s` is ours to fill.
        if unsafe { libc::statvfs(c.as_ptr(), &mut s) } == 0 { #[allow(clippy::unnecessary_cast)] { o.free = s.f_bavail as u64 * s.f_frsize as u64; o.total = s.f_blocks as u64 * s.f_frsize as u64; } } }
    o
}
/// Every entry of a folder with everything inside counted, biggest first.
pub fn sizes(dir: &Path) -> io::Result<Vec<Item>> { let mut l = list(dir, &View { hidden: true, ..View::default() })?; for i in l.iter_mut().filter(|i| i.dir && !i.link) { i.size = tree_size(&i.path).1; } l.sort_by_key(|i| std::cmp::Reverse(i.size)); Ok(l) }
/// Files with exactly the same content, in groups. Only files of equal size are read.
pub fn same(root: &Path, j: &Job) -> Vec<Vec<Item>> {
    let mut by: std::collections::HashMap<u64, Vec<PathBuf>> = Default::default(); let mut todo = vec![root.to_path_buf()];
    while let Some(d) = todo.pop() { for e in fs::read_dir(&d).into_iter().flatten().flatten() { let Ok(m) = e.metadata() else { continue }; if e.file_name().to_string_lossy().starts_with('.') { continue; } if m.is_dir() { todo.push(e.path()); } else if m.is_file() && m.len() > 0 { by.entry(m.len()).or_default().push(e.path()); } } }
    let mut out = Vec::new(); by.retain(|_, v| v.len() > 1); j.total.store(by.iter().map(|(s, v)| s * v.len() as u64).sum(), Relaxed);
    for (_, v) in by { let mut g: BTreeMap<String, Vec<Item>> = BTreeMap::new(); for p in v { if j.stop.load(Relaxed) { return out; } if let (Ok(h), Ok(i)) = (sha256(&p, j), Item::of(&p)) { g.entry(h).or_default().push(i); } } out.extend(g.into_values().filter(|g| g.len() > 1)); }
    out.sort_by_key(|g| std::cmp::Reverse(g[0].size * (g.len() as u64 - 1))); out
}
/// Copy one file next to its destination, then swap it in, so a half-copied file never shows up.
fn copy_file(from: &Path, to: &Path, j: &Job) -> io::Result<()> {
    let (mut r, m) = (File::open(from)?, fs::metadata(from)?);
    let part = to.with_file_name(format!(".{}.part", to.file_name().unwrap_or_default().to_string_lossy()));
    let res = (|| {
        let mut w = File::create(&part)?;
        let mut left = m.len();
        // Let the kernel copy when it can: no trip through our memory.
        while left > 0 {
            // SAFETY: both descriptors are open; null offsets use the file positions.
            let n = unsafe { libc::syscall(libc::SYS_copy_file_range, r.as_raw_fd(), std::ptr::null::<i64>(), w.as_raw_fd(), std::ptr::null::<i64>(), left.min(8 << 20) as usize, 0) };
            if n <= 0 { break; }
            left -= (n as u64).min(left);
            if !j.tick(n as u64) { return Err(io::ErrorKind::Interrupted.into()); }
        }
        let mut b = vec![0; 1 << 18];
        loop { let n = r.read(&mut b)?; if n == 0 { break; } w.write_all(&b[..n])?; if !j.tick(n as u64) { return Err(io::ErrorKind::Interrupted.into()); } }
        if w.metadata()?.len() < m.len() { return err("the copy came out short"); }
        let _ = w.set_modified(m.modified().unwrap_or(SystemTime::now()));
        let _ = fs::set_permissions(&part, m.permissions());
        fs::rename(&part, to)
    })();
    if res.is_err() { let _ = fs::remove_file(&part); }
    res
}
fn copy_tree(from: &Path, to: &Path, clash: Clash, j: &Job) -> io::Result<bool> {
    if j.stop.load(Relaxed) { return Err(io::ErrorKind::Interrupted.into()); }
    j.at(from);
    let m = fs::symlink_metadata(from)?;
    if m.is_dir() {
        let to = if clash == Clash::Rename && !fs::symlink_metadata(to).is_ok_and(|m| m.is_dir()) { free_name(to) } else { to.into() };
        fs::create_dir_all(&to)?;
        let mut all = true;
        for e in fs::read_dir(from)? { let p = e?.path(); match copy_tree(&p, &to.join(p.file_name().unwrap()), clash, j) { Ok(x) => all &= x, Err(e) if e.kind() == io::ErrorKind::Interrupted => return Err(e), Err(e) => { all = false; j.fail(&p, e) } } }
        return Ok(all);
    }
    let to = match (fs::symlink_metadata(to), clash) {
        (Err(_), _) => to.to_path_buf(),
        (Ok(_), Clash::Skip) => { j.tick(m.len()); return Ok(false) }
        (Ok(_), Clash::Rename) => free_name(to),
        (Ok(d), Clash::Replace) => { if d.is_dir() { return err("a folder with that name is in the way"); } to.to_path_buf() }
    };
    if m.file_type().is_symlink() { std::os::unix::fs::symlink(fs::read_link(from)?, to)?; } else if m.is_file() { copy_file(from, &to, j)?; } else { return err("not a normal file"); }
    Ok(true)
}
pub fn transfer(from: &[PathBuf], to: &Path, moving: bool, clash: Clash, j: &Job) -> io::Result<()> {
    if !to.is_dir() { return err("the destination is not a folder"); }
    let dest = fs::canonicalize(to)?;
    for f in from { if fs::symlink_metadata(f)?.is_dir() && dest.starts_with(fs::canonicalize(f)?) { return err(format!("cannot put \"{}\" inside itself", f.file_name().unwrap_or_default().to_string_lossy())); } }
    j.total.store(from.iter().map(|f| tree_size(f).1).sum(), Relaxed);
    for f in from {
        let t = to.join(f.file_name().unwrap_or_default());
        let here = f.parent().and_then(|p| fs::canonicalize(p).ok()) == Some(dest.clone());
        if moving && here { continue; }
        let clash = if here { Clash::Rename } else { clash };
        // Folders of the same name become one, unless a folder is copied right next to itself.
        let old = fs::symlink_metadata(&t); let merge = !here && old.as_ref().is_ok_and(|m| m.is_dir()) && f.is_dir();
        let t = if old.is_ok() && clash == Clash::Rename && !merge { free_name(&t) } else { t };
        let new = fs::symlink_metadata(&t).is_err();
        if moving && new {
            if fs::rename(f, &t).is_ok() { j.moved.lock().unwrap().push((f.clone(), t.clone())); let b = tree_size(&t).1; if !j.tick(b) { return Err(io::ErrorKind::Interrupted.into()); } continue; }
        }
        let r = copy_tree(f, &t, clash, j);
        if new && fs::symlink_metadata(&t).is_ok() && (!moving || matches!(r, Ok(true))) { j.moved.lock().unwrap().push((f.clone(), t.clone())); }
        match r {
            // The original goes only when every part of it arrived.
            Ok(true) if moving => { let r = if fs::symlink_metadata(f)?.is_dir() { fs::remove_dir_all(f) } else { fs::remove_file(f) }; if let Err(e) = r { j.fail(f, e); } }
            Ok(_) => {}
            Err(e) if e.kind() == io::ErrorKind::Interrupted => return Err(e),
            Err(e) => j.fail(f, e),
        }
    }
    Ok(())
}
pub fn delete(ps: &[PathBuf], volume: &Path, forever: bool, j: &Job) -> io::Result<Option<String>> {
    j.total.store(ps.len() as u64, Relaxed);
    let t = trash::Trash::new(volume);
    let mut b = if forever { None } else { Some(t.begin()?) };
    for p in ps {
        if j.stop.load(Relaxed) { break; }
        j.at(p);
        if p == volume || volume.starts_with(p) { j.fail(p, io::Error::other("refusing to delete the whole drive")); continue; }
        let r = match &mut b { Some(b) => b.put(p, tree_size(p).1), None => if fs::symlink_metadata(p)?.is_dir() { fs::remove_dir_all(p) } else { fs::remove_file(p) } };
        if let Err(e) = r { j.fail(p, e); }
        j.tick(1);
    }
    Ok(b.map(|b| b.id().to_string()))
}

#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct Query { pub text: String, pub inside: bool, pub kind: String, pub min: u64, pub max: u64, pub days: u64, pub hidden: bool, pub limit: usize,
    /// Must be in the file, on top of what the name must have.
    pub words: String }
fn wild(p: &[char], s: &[char]) -> bool {
    let (mut i, mut j, mut star) = (0, 0, None);
    while j < s.len() {
        if i < p.len() && p[i] == '*' { star = Some((i, j)); i += 1; } else if i < p.len() && (p[i] == '?' || p[i] == s[j]) { i += 1; j += 1; } else if let Some((a, b)) = star { i = a + 1; j = b + 1; star = Some((a, b + 1)); } else { return false; }
    }
    p[i..].iter().all(|&c| c == '*')
}
pub fn search(root: &Path, q: &Query, j: &Job) {
    let text = q.text.to_lowercase();
    let glob: Option<Vec<char>> = text.contains(['*', '?']).then(|| text.chars().collect());
    let limit = if q.limit == 0 { 2000 } else { q.limit };
    let newest = SystemTime::now().duration_since(SystemTime::UNIX_EPOCH).map_or(0, |d| d.as_secs() as i64) - q.days as i64 * 86400;
    let mut todo = std::collections::VecDeque::from([root.to_path_buf()]);
    while let Some(d) = todo.pop_front() {
        if j.stop.load(Relaxed) { return; }
        for e in fs::read_dir(&d).into_iter().flatten().flatten() {
            let Ok(i) = Item::of(&e.path()) else { continue };
            if i.hidden && !q.hidden || i.name == trash::DIR { continue; }
            if i.dir && !i.link { todo.push_back(i.path.clone()); }
            j.done.fetch_add(1, Relaxed);
            let n = i.name.to_lowercase();
            let name = match &glob { Some(g) => wild(g, &n.chars().collect::<Vec<_>>()), None => text.split_whitespace().all(|w| n.contains(w)) };
            let ok = (q.kind.is_empty() || q.kind == i.kind) && i.size >= q.min && (q.max == 0 || !i.dir && i.size <= q.max) && (q.days == 0 || i.time >= newest);
            if ok && !q.words.is_empty() && (i.dir || !contains(&i.path, q.words.to_lowercase().as_bytes())) { continue; }
            if ok && (name || q.inside && !i.dir && !text.is_empty() && contains(&i.path, text.as_bytes())) {
                let mut f = j.found.lock().unwrap();
                f.push(i);
                if f.len() >= limit { return; }
            }
        }
    }
}
/// Case-insensitive search inside a text file. Binary files are skipped after the first block.
fn contains(p: &Path, needle: &[u8]) -> bool {
    let Ok(mut f) = File::open(p) else { return false };
    let (mut b, mut keep, mut first) = (vec![0; 1 << 16], 0, true);
    if needle.len() > 4096 { return false; }
    while let Ok(n) = f.read(&mut b[keep..]) {
        if n == 0 { return false; }
        if first && b[..n.min(1024)].contains(&0) { return false; }
        first = false;
        b[keep..keep + n].make_ascii_lowercase();
        let end = keep + n;
        if b[..end].windows(needle.len()).any(|w| w == needle) { return true; }
        keep = (needle.len() - 1).min(end);
        b.copy_within(end - keep..end, 0);
    }
    false
}

pub fn sha256(p: &Path, j: &Job) -> io::Result<String> {
    let (mut f, mut h, mut b) = (File::open(p)?, Sha256::new(), vec![0; 1 << 18]);
    if j.total.load(Relaxed) == 0 { j.total.store(f.metadata()?.len(), Relaxed); }
    loop { let n = f.read(&mut b)?; if n == 0 { break; } h.update(&b[..n]); if !j.tick(n as u64) { return Err(io::ErrorKind::Interrupted.into()); } }
    Ok(h.finalize().iter().map(|x| format!("{x:02x}")).collect())
}
/// Text for the built-in editor.
pub fn read_text(p: &Path) -> io::Result<String> {
    if fs::metadata(p)?.len() > 4 << 20 { return err("this file is too large for the editor (4 MB limit)"); }
    String::from_utf8(fs::read(p)?).or_else(|_| err("this is not a text file"))
}
pub fn write_text(p: &Path, s: &str) -> io::Result<()> {
    let t = p.with_file_name(format!(".{}.part", p.file_name().unwrap_or_default().to_string_lossy()));
    let m = fs::metadata(p).ok();
    let mut f = File::create(&t)?; f.write_all(s.as_bytes())?; f.sync_all()?;
    if let Some(m) = m { let _ = fs::set_permissions(&t, m.permissions()); }
    fs::rename(t, p)
}
/// Sixteen bytes per line, for looking inside anything.
pub fn hex_view(p: &Path, from: u64) -> io::Result<String> {
    let mut f = File::open(p)?; io::Seek::seek(&mut f, io::SeekFrom::Start(from / 16 * 16))?;
    let mut b = vec![]; f.take(4096).read_to_end(&mut b)?;
    Ok(b.chunks(16).enumerate().map(|(i, c)| format!("{:08x}  {:<48} {}\n", from / 16 * 16 + i as u64 * 16, c.iter().map(|x| format!("{x:02x} ")).collect::<String>(), c.iter().map(|&x| if (32..127).contains(&x) { x as char } else { '.' }).collect::<String>())).collect())
}

/// Running jobs by number, so the screen can come back to them.
#[derive(Default)]
pub struct Jobs { next: AtomicU64, map: Mutex<BTreeMap<u64, Arc<Job>>> }
impl Jobs {
    pub fn start(&self, f: impl FnOnce(&Job) -> io::Result<()> + Send + 'static) -> u64 {
        let (id, j) = (self.next.fetch_add(1, Relaxed) + 1, Arc::new(Job::default()));
        self.map.lock().unwrap().insert(id, j.clone());
        std::thread::spawn(move || {
            let r = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| f(&j)));
            match r { Ok(Ok(())) => {} Ok(Err(e)) if e.kind() == io::ErrorKind::Interrupted => {} Ok(Err(e)) => j.errors.lock().unwrap().push(e.to_string()), Err(_) => j.errors.lock().unwrap().push("internal error".into()) }
            j.finished.store(true, Relaxed);
        });
        id
    }
    pub fn get(&self, id: u64) -> Option<Arc<Job>> { self.map.lock().unwrap().get(&id).cloned() }
    pub fn forget(&self, id: u64) { self.map.lock().unwrap().remove(&id); }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn tmp(n: &str) -> PathBuf { let p = std::env::temp_dir().join(format!("harbor-{n}-{}", std::process::id())); let _ = fs::remove_dir_all(&p); fs::create_dir_all(&p).unwrap(); fs::canonicalize(p).unwrap() }
    #[test]
    fn overviews() {
        let d = tmp("over"); fs::create_dir_all(d.join("a/b")).unwrap(); fs::write(d.join("a/x.jpg"), "12345").unwrap(); fs::write(d.join("a/b/y.png"), "12345").unwrap(); fs::write(d.join("z.mp3"), "1234567").unwrap(); fs::write(d.join(".no.mp3"), "1").unwrap();
        let o = overview(&d); assert_eq!((o.kinds["image"], o.kinds["audio"], o.files, o.recent.len(), o.big.len()), ((2, 10), (1, 7), 3, 3, 0)); assert!(o.total >= o.free && o.total > 0);
        let s = sizes(&d).unwrap(); assert_eq!((s[0].name.as_str(), s[0].size), ("a", 10)); let g = same(&d, &Job::default()); assert_eq!((g.len(), g[0].len()), (1, 2));
    }
    #[test]
    fn listing_and_names() {
        let d = tmp("ls");
        for n in ["file10.txt", "file2.txt", ".secret", "B.JPG"] { fs::write(d.join(n), "x").unwrap(); }
        fs::create_dir(d.join("zdir")).unwrap();
        let names = |v: &View| list(&d, v).unwrap().into_iter().map(|i| i.name).collect::<Vec<_>>();
        assert_eq!(names(&View::default()), ["zdir", "B.JPG", "file2.txt", "file10.txt"]);
        assert_eq!(names(&View { hidden: true, desc: true, mixed: true, ..Default::default() }).last().unwrap(), ".secret");
        assert_eq!(free_name(&d.join("file2.txt")).file_name().unwrap(), "file2 (1).txt");
        assert!(rename(&d.join("file2.txt"), "file10.txt").is_err()); assert!(rename(&d.join("file2.txt"), "../x").is_err());
        let ps = [d.join("file2.txt"), d.join("file10.txt")];
        assert_eq!(batch_rename(&ps, &Pattern { pattern: "{name}-{n3}.{ext}".into(), find: "file".into(), replace: "doc".into(), start: 1, ..Default::default() }).unwrap(), 2);
        assert!(d.join("doc10-002.txt").exists());
        assert!(batch_names(&[d.join("B.JPG"), d.join("doc10-002.txt")], &Pattern { pattern: "same".into(), ..Default::default() }).is_err());
        assert_eq!(civil(1_798_000_000), (2026, 12, 23));
        fs::remove_dir_all(d).unwrap();
    }
    #[test]
    fn copy_move_and_clashes() {
        let d = tmp("cp"); let (a, b) = (d.join("a"), d.join("b"));
        fs::create_dir_all(a.join("sub")).unwrap(); fs::create_dir(&b).unwrap();
        let big: Vec<u8> = (0..3_000_000u32).map(|i| (i / 7) as u8).collect();
        fs::write(a.join("sub/big"), &big).unwrap(); fs::write(a.join("t"), "new").unwrap();
        let j = Job::default();
        transfer(&[a.clone()], &b, false, Clash::Skip, &j).unwrap();
        assert_eq!(fs::read(b.join("a/sub/big")).unwrap(), big); assert_eq!(j.done.load(Relaxed), j.total.load(Relaxed));
        assert!(transfer(&[a.clone()], &a.join("sub"), false, Clash::Skip, &Job::default()).is_err(), "not into itself");
        fs::write(b.join("t"), "old").unwrap();
        transfer(&[a.join("t")], &b, true, Clash::Skip, &Job::default()).unwrap();
        assert!(a.join("t").exists(), "a skipped move keeps the original"); assert_eq!(fs::read(b.join("t")).unwrap(), b"old");
        transfer(&[a.join("t")], &b, true, Clash::Rename, &Job::default()).unwrap();
        assert_eq!(fs::read(b.join("t (1)")).unwrap(), b"new"); assert!(!a.join("t").exists());
        transfer(&[b.join("t")], &b, false, Clash::Replace, &Job::default()).unwrap();
        assert!(b.join("t (2)").exists(), "copying in place duplicates");
        let j = Job::default(); j.stop.store(true, Relaxed);
        assert!(transfer(&[b.join("a")], &a, false, Clash::Skip, &j).is_err());
        assert!(!list(&a, &View { hidden: true, ..Default::default() }).unwrap().iter().any(|i| i.name.ends_with(".part")));
        fs::remove_dir_all(d).unwrap();
    }
    #[test]
    fn trash_undo_search_text() {
        let d = tmp("tr"); fs::create_dir(d.join("docs")).unwrap();
        fs::write(d.join("docs/note.md"), "The Quick brown fox").unwrap(); fs::write(d.join("pic.png"), "quick\0").unwrap();
        let find = |q: Query| { let j = Job::default(); search(&d, &q, &j); let v = j.found.into_inner().unwrap(); v.into_iter().map(|i| i.name).collect::<Vec<_>>() };
        assert_eq!(find(Query { text: "quick".into(), inside: true, ..Default::default() }), ["note.md"]);
        assert_eq!(find(Query { text: "*.p?g".into(), ..Default::default() }), ["pic.png"]);
        let j = Job::default();
        let id = delete(&[d.join("docs"), d.join("pic.png"), d.clone()], &d, false, &j).unwrap().unwrap();
        assert_eq!(j.errors.lock().unwrap().len(), 1, "the drive itself is refused");
        assert!(!d.join("docs").exists()); fs::write(d.join("pic.png"), "other").unwrap();
        let t = trash::Trash::new(&d);
        assert_eq!(t.undo(&id).unwrap().len(), 2);
        assert!(d.join("docs/note.md").exists() && d.join("pic (1).png").exists() && t.list().is_empty());
        delete(&[d.join("pic.png")], &d, false, &Job::default()).unwrap();
        assert_eq!(t.purge(1), 0); assert_eq!(t.purge(0), 5);
        write_text(&d.join("n.txt"), "héllo").unwrap(); assert_eq!(read_text(&d.join("n.txt")).unwrap(), "héllo");
        assert!(hex_view(&d.join("n.txt"), 0).unwrap().contains("68 c3 a9"));
        fs::remove_dir_all(d).unwrap();
    }
}
