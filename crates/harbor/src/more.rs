//! The tools of a big computer's explorer: search words, comparing and syncing folders, tidying up, splitting files, and taking any of it back.
use crate::*;

/// `holiday kind:image size:>5mb date:month ext:jpg inside:beach`. Everything that is not a filter is looked for in the name.
pub fn ask(s: &str) -> Query {
    let mut q = Query::default(); let (mut name, mut inside) = (vec![], vec![]);
    for w in words(s) {
        let Some((k, v)) = w.split_once(':').filter(|x| !x.1.is_empty()) else { name.push(w); continue };
        let v = v.trim().to_lowercase();
        match &k.to_lowercase()[..] {
            "kind" | "type" => q.kind = match &v[..] { "picture" | "pictures" | "photo" | "photos" | "images" | "pic" => "image", "music" | "song" | "songs" | "sound" => "audio", "film" | "films" | "movie" | "movies" | "videos" => "video", "doc" | "docs" | "documents" => "document", "zip" | "archives" => "archive", "apk" | "apps" => "app", "folders" | "dir" => "folder", x => x }.into(),
            "ext" => name.push(format!("*.{}", v.trim_start_matches('.'))),
            "size" => { let (less, n) = (v.starts_with('<'), bytes(v.trim_start_matches(['<', '>', '=']))); if less { q.max = n.max(1); } else { q.min = n; } }
            "date" | "days" | "changed" => q.days = match &v[..] { "today" => 1, "yesterday" => 2, "week" => 7, "month" => 31, "year" => 366, x => x.parse().unwrap_or(0) },
            "inside" | "content" | "text" => inside.push(v),
            "hidden" => q.hidden = v != "no",
            _ => name.push(w),
        }
    }
    if !inside.is_empty() { q.words = inside.join(" "); }
    q.text = name.join(" "); q
}
fn words(s: &str) -> Vec<String> {
    let (mut out, mut w, mut quote) = (vec![], String::new(), false);
    for c in s.chars() { match c { '"' => quote = !quote, c if c.is_whitespace() && !quote => if !w.is_empty() { out.push(std::mem::take(&mut w)) }, c => w.push(c) } }
    if !w.is_empty() { out.push(w); } out
}
fn bytes(s: &str) -> u64 {
    let n: String = s.chars().take_while(|c| c.is_ascii_digit() || *c == '.').collect();
    let k = match s[n.len()..].trim().chars().next() { Some('k') => 1e3, Some('m') => 1e6, Some('g') => 1e9, Some('t') => 1e12, _ => 1.0 };
    (n.parse::<f64>().unwrap_or(0.0) * k) as u64
}
/// Which names fit `*.jpg; *.png`. A word without a star fits anywhere in the name.
pub fn pick(names: &[String], pattern: &str) -> Vec<usize> {
    let ps: Vec<Vec<char>> = pattern.to_lowercase().split([';', ',']).map(str::trim).filter(|p| !p.is_empty()).map(|p| if p.contains(['*', '?']) { p.chars().collect() } else { format!("*{p}*").chars().collect() }).collect();
    names.iter().enumerate().filter(|(_, n)| { let n: Vec<char> = n.to_lowercase().chars().collect(); ps.iter().any(|p| wild(p, &n)) }).map(|x| x.0).collect()
}

#[derive(Serialize, Debug, PartialEq)]
pub struct Folder { pub name: String, pub path: PathBuf, pub more: bool }
/// The folders in a folder, and whether they have folders in them.
pub fn folders(dir: &Path, hidden: bool) -> io::Result<Vec<Folder>> {
    let l = list(dir, &View { hidden, ..View::default() })?;
    Ok(l.into_iter().filter(|i| i.dir && i.name != trash::DIR).map(|i| Folder { more: fs::read_dir(&i.path).is_ok_and(|r| r.flatten().any(|e| e.file_type().is_ok_and(|t| t.is_dir()) && (hidden || !e.file_name().to_string_lossy().starts_with('.')))), name: i.name, path: i.path }).collect())
}
/// The topmost folders in which there is not a single file.
pub fn empties(root: &Path) -> Vec<Item> {
    fn bare(d: &Path, root: bool, out: &mut Vec<Item>) -> bool {
        let Ok(r) = fs::read_dir(d) else { return false }; let mut all = true; let mut mine = vec![];
        for e in r.flatten() {
            let Ok(t) = e.file_type() else { all = false; continue }; let p = e.path(); let n = e.file_name();
            if !t.is_dir() || n == trash::DIR || root && n == "Android" { all = false; continue; }
            if bare(&p, false, out) { mine.push(p); } else { all = false; }
        }
        if !all || root { out.extend(mine.iter().filter_map(|p| Item::of(p).ok())); }
        all && !root
    }
    let mut out = vec![]; bare(root, true, &mut out); out.sort_by(|a, b| natural(&a.path.to_string_lossy(), &b.path.to_string_lossy())); out
}

#[derive(Serialize, Debug, Clone, PartialEq)]
pub struct Diff { pub rel: String, pub what: &'static str, pub left: Option<(u64, i64)>, pub right: Option<(u64, i64)> }
fn files(root: &Path) -> BTreeMap<String, (u64, i64)> {
    let (mut m, mut todo) = (BTreeMap::new(), vec![root.to_path_buf()]);
    while let Some(d) = todo.pop() { for e in fs::read_dir(&d).into_iter().flatten().flatten() {
        let (p, Ok(x)) = (e.path(), e.metadata()) else { continue }; if e.file_name() == trash::DIR { continue; }
        if x.is_dir() { todo.push(p); } else if x.is_file() { m.insert(p.strip_prefix(root).unwrap_or(&p).to_string_lossy().into_owned(), (x.len(), x.mtime())); }
    } }
    m
}
fn equal(a: &Path, b: &Path) -> bool {
    let (Ok(mut a), Ok(mut b)) = (File::open(a), File::open(b)) else { return false }; let (mut x, mut y) = (vec![0; 1 << 17], vec![0; 1 << 17]);
    loop { let Ok(n) = a.read(&mut x) else { return false }; if n == 0 { return b.read(&mut y).is_ok_and(|m| m == 0); } if b.read_exact(&mut y[..n]).is_err() || x[..n] != y[..n] { return false; } }
}
/// What is different between two folders and everything in them. Memory cards keep time in steps of two seconds, so that much is no difference.
pub fn compare(a: &Path, b: &Path, j: &Job) -> Vec<Diff> {
    let (l, mut r) = (files(a), files(b)); let mut out = vec![]; j.total.store((l.len() + r.len()) as u64, Relaxed);
    for (rel, x) in l {
        if !j.tick(1) { return out; }
        match r.remove(&rel) {
            None => out.push(Diff { rel, what: "left", left: Some(x), right: None }),
            Some(y) if x.0 == y.0 && ((x.1 - y.1).abs() <= 2 || equal(&a.join(&rel), &b.join(&rel))) => { j.tick(1); }
            Some(y) => { j.tick(1); out.push(Diff { what: if (x.1 - y.1).abs() <= 2 { "differs" } else if x.1 > y.1 { "newer_left" } else { "newer_right" }, rel, left: Some(x), right: Some(y) }) }
        }
    }
    out.extend(r.into_iter().map(|(rel, y)| Diff { rel, what: "right", left: None, right: Some(y) })); out.sort_by(|x, y| natural(&x.rel, &y.rel)); out
}
/// Copies what is missing or older. Nothing is deleted, and an older file that gets replaced goes to the trash.
pub fn sync(a: &Path, b: &Path, both: bool, va: &Path, vb: &Path, j: &Job) -> io::Result<()> {
    let d = compare(a, b, &Job::default()); let mut n = 0;
    let want: Vec<(PathBuf, PathBuf, &Path, u64)> = d.iter().filter_map(|d| match d.what { "left" | "newer_left" => Some((a.join(&d.rel), b.join(&d.rel), vb, d.left?.0)), "right" | "newer_right" if both => Some((b.join(&d.rel), a.join(&d.rel), va, d.right?.0)), _ => None }).collect();
    j.done.store(0, Relaxed); j.total.store(want.iter().map(|w| w.3).sum(), Relaxed);
    for (from, to, volume, _) in want {
        if j.stop.load(Relaxed) { return Err(io::ErrorKind::Interrupted.into()); }
        if let Some(p) = to.parent() { fs::create_dir_all(p)?; }
        let r = (|| { if let Ok(m) = fs::symlink_metadata(&to) { trash::Trash::new(volume).begin()?.put(&to, m.len())?; } copy_tree(&from, &to, Clash::Skip, j).map(|_| ()) })();
        match r { Ok(()) => n += 1, Err(e) if e.kind() == io::ErrorKind::Interrupted => return Err(e), Err(e) => j.fail(&from, e) }
    }
    *j.now.lock().unwrap() = n.to_string(); Ok(())
}

/// Where each loose file of a folder would go.
pub fn shelve(dir: &Path, by: &str) -> io::Result<Vec<(PathBuf, String)>> {
    Ok(list(dir, &View::default())?.into_iter().filter(|i| !i.dir).map(|i| { let f = match by {
        "month" => { let (y, m, _) = civil(i.time); format!("{y}-{m:02}") } "letter" => i.name.chars().next().filter(|c| c.is_alphabetic()).map_or("0-9".into(), |c| c.to_uppercase().collect()),
        _ => match i.kind { "image" => "Pictures", "video" => "Videos", "audio" => "Music", "document" | "text" => "Documents", "archive" => "Archives", "app" => "Apps", "code" => "Code", _ => "Other" }.into() }; (i.path, f) }).collect())
}
pub fn tidy(dir: &Path, by: &str, j: &Job) -> io::Result<()> {
    let plan = shelve(dir, by)?; j.total.store(plan.len() as u64, Relaxed);
    for (p, f) in plan { let d = dir.join(f); if !d.exists() { fs::create_dir(&d)?; j.moved.lock().unwrap().push((PathBuf::new(), d.clone())); }
        let to = free_name(&d.join(p.file_name().unwrap_or_default())); match fs::rename(&p, &to) { Ok(()) => j.moved.lock().unwrap().push((p, to)), Err(e) => j.fail(&p, e) } if !j.tick(1) { break; } }
    Ok(())
}
/// Takes back what a job wrote down: moved things return, copies go to the trash, new folders go if nothing is in them.
pub fn back(moved: &[(PathBuf, PathBuf)], copies: bool, volume: &Path, j: &Job) -> io::Result<()> {
    if copies { let v: Vec<PathBuf> = moved.iter().map(|m| m.1.clone()).filter(|p| fs::symlink_metadata(p).is_ok()).collect(); return delete(&v, volume, false, j).map(|_| ()); }
    j.total.store(moved.iter().map(|m| if m.0.as_os_str().is_empty() { 0 } else { tree_size(&m.1).1 }).sum(), Relaxed);
    for (from, to) in moved.iter().rev() {
        if from.as_os_str().is_empty() { let _ = fs::remove_dir(to); continue; }
        if fs::symlink_metadata(from).is_ok() { j.fail(from, io::Error::other("something new has this name, so it stays where it is")); continue; }
        if let Some(p) = from.parent() { fs::create_dir_all(p)?; }
        if fs::rename(to, from).is_ok() { j.tick(tree_size(from).1); continue; }
        match copy_tree(to, from, Clash::Skip, j) { Ok(true) => { let _ = if to.is_dir() { fs::remove_dir_all(to) } else { fs::remove_file(to) }; } Ok(false) => {} Err(e) if e.kind() == io::ErrorKind::Interrupted => return Err(e), Err(e) => j.fail(to, e) }
    }
    Ok(())
}

/// `film.mp4` -> `film.mp4.001`, `film.mp4.002` … so that each part fits a mail or an old memory card.
pub fn split(p: &Path, part: u64, j: &Job) -> io::Result<()> {
    let len = fs::metadata(p)?.len(); let part = part.max(1 << 16); if len <= part { return err("the file is already smaller than one part"); } if len.div_ceil(part) > 999 { return err("that would be more than 999 parts"); }
    j.total.store(len, Relaxed); let mut r = File::open(p)?;
    for n in 1..=len.div_ceil(part) { let to = PathBuf::from(format!("{}.{n:03}", p.display())); if to.exists() { return err(format!("{} already exists", to.display())); } j.moved.lock().unwrap().push((PathBuf::new(), to.clone())); pour(&mut r, &mut File::create_new(&to)?, part, j)?; }
    Ok(())
}
pub fn join(first: &Path, j: &Job) -> io::Result<()> {
    let s = first.to_string_lossy(); let Some(base) = s.strip_suffix(".001") else { return err("choose the part that ends with .001") }; let to = free_name(Path::new(base));
    let parts: Vec<PathBuf> = (1..=999).map(|n| PathBuf::from(format!("{base}.{n:03}"))).take_while(|p| p.is_file()).collect(); j.total.store(parts.iter().map(|p| tree_size(p).1).sum(), Relaxed);
    let tmp = to.with_file_name(format!(".{}.part", to.file_name().unwrap_or_default().to_string_lossy())); let mut w = File::create(&tmp)?;
    for p in parts { if let Err(e) = pour(&mut File::open(p)?, &mut w, u64::MAX, j) { let _ = fs::remove_file(&tmp); return Err(e); } }
    fs::rename(tmp, &to)?; *j.now.lock().unwrap() = to.to_string_lossy().into_owned(); Ok(())
}
fn pour(r: &mut File, w: &mut File, mut left: u64, j: &Job) -> io::Result<()> {
    let mut b = vec![0; 1 << 18];
    while left > 0 { let n = r.read(&mut b[..left.min(1 << 18) as usize])?; if n == 0 { break; } w.write_all(&b[..n])?; left -= n as u64; if !j.tick(n as u64) { return Err(io::ErrorKind::Interrupted.into()); } }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    fn tmp(n: &str) -> PathBuf { let p = std::env::temp_dir().join(format!("harbor-more-{n}-{}", std::process::id())); let _ = fs::remove_dir_all(&p); fs::create_dir_all(&p).unwrap(); fs::canonicalize(p).unwrap() }
    #[test]
    fn search_words() {
        let q = ask("summer kind:photo size:>1.5mb date:week inside:\"blue sea\" \"two words\"");
        assert_eq!((&q.text[..], &q.kind[..], q.min, q.max, q.days, &q.words[..]), ("summer two words", "image", 1_500_000, 0, 7, "blue sea"));
        assert_eq!((ask("ext:pdf").text, ask("size:<2k").max, ask("12:30").text), ("*.pdf".into(), 2000, "12:30".into()));
        let n: Vec<String> = ["a.JPG", "b.png", "cat.txt"].map(String::from).into(); assert_eq!(pick(&n, "*.jpg; *.png"), [0, 1]); assert_eq!(pick(&n, "cat"), [2]); assert!(pick(&n, " ").is_empty());
        let d = tmp("ask"); fs::write(d.join("a.txt"), "The blue sea").unwrap(); fs::write(d.join("b.txt"), "red").unwrap(); let j = Job::default(); search(&d, &ask("inside:blue"), &j); assert_eq!(j.found.lock().unwrap().len(), 1); fs::remove_dir_all(d).unwrap();
    }
    #[test]
    fn compares_and_syncs() {
        let d = tmp("sync"); let (a, b) = (d.join("a"), d.join("b")); fs::create_dir_all(a.join("x")).unwrap(); fs::create_dir_all(&b).unwrap();
        fs::write(a.join("x/only"), "1").unwrap(); fs::write(b.join("right"), "2").unwrap(); fs::write(a.join("same"), "s").unwrap(); fs::write(b.join("same"), "s").unwrap(); fs::write(a.join("both"), "new!").unwrap(); fs::write(b.join("both"), "old").unwrap();
        File::options().write(true).open(b.join("both")).unwrap().set_modified(SystemTime::now() - std::time::Duration::from_secs(100)).unwrap(); File::options().write(true).open(b.join("same")).unwrap().set_modified(SystemTime::now() - std::time::Duration::from_secs(100)).unwrap();
        let what = |a: &Path, b: &Path| compare(a, b, &Job::default()).into_iter().map(|d| (d.rel, d.what)).collect::<Vec<_>>();
        assert_eq!(what(&a, &b), [("both".into(), "newer_left"), ("right".into(), "right"), ("x/only".into(), "left")]);
        let j = Job::default(); sync(&a, &b, false, &d, &d, &j).unwrap(); assert_eq!(*j.now.lock().unwrap(), "2"); assert_eq!(what(&a, &b), [("right".into(), "right")]);
        assert_eq!(fs::read(b.join("both")).unwrap(), b"new!"); assert_eq!(trash::Trash::new(&d).list().len(), 1, "the old one is in the trash");
        sync(&a, &b, true, &d, &d, &Job::default()).unwrap(); assert!(what(&a, &b).is_empty()); fs::remove_dir_all(d).unwrap();
    }
    #[test]
    fn everything_can_be_taken_back() {
        let d = tmp("back"); let (a, b) = (d.join("a"), d.join("b")); fs::create_dir_all(a.join("in")).unwrap(); fs::create_dir(&b).unwrap(); fs::write(a.join("p.jpg"), "p").unwrap(); fs::write(a.join("t.txt"), "t").unwrap(); fs::write(a.join("in/f"), "f").unwrap();
        let j = Job::default(); transfer(&[a.join("p.jpg"), a.join("in")], &b, true, Clash::Rename, &j).unwrap(); let m = j.moved.into_inner().unwrap(); assert_eq!(m.len(), 2); assert!(!a.join("p.jpg").exists());
        back(&m, false, &d, &Job::default()).unwrap(); assert!(a.join("p.jpg").exists() && a.join("in/f").exists() && !b.join("in").exists());
        let j = Job::default(); transfer(&[a.join("in")], &a, false, Clash::Rename, &j).unwrap(); assert!(a.join("in (1)/f").exists() && !a.join("in/f (1)").exists(), "a folder copied in place gets a new name"); back(&j.moved.into_inner().unwrap(), true, &d, &Job::default()).unwrap(); assert!(!a.join("in (1)").exists() && a.join("in").exists());
        let j = Job::default(); tidy(&a, "kind", &j).unwrap(); assert!(a.join("Pictures/p.jpg").exists() && a.join("Documents/t.txt").exists()); back(&j.moved.into_inner().unwrap(), false, &d, &Job::default()).unwrap(); assert!(a.join("p.jpg").exists() && !a.join("Pictures").exists());
        fs::create_dir_all(b.join("e/f/g")).unwrap(); fs::create_dir_all(b.join("h/i")).unwrap(); fs::write(b.join("h/file"), "").unwrap(); let e: Vec<_> = empties(&b).into_iter().map(|i| i.path).collect(); assert_eq!(e, [b.join("e"), b.join("h/i")]);
        assert_eq!(folders(&b, false).unwrap().iter().map(|f| f.more).collect::<Vec<_>>(), [true, true]); fs::remove_dir_all(d).unwrap();
    }
    #[test]
    fn splits_and_joins() {
        let d = tmp("split"); let big: Vec<u8> = (0..200_000u32).map(|i| (i * 7 / 3) as u8).collect(); let f = d.join("x.bin"); fs::write(&f, &big).unwrap(); split(&f, 1 << 16, &Job::default()).unwrap(); assert!(d.join("x.bin.004").exists() && !d.join("x.bin.005").exists());
        fs::remove_file(&f).unwrap(); join(&d.join("x.bin.001"), &Job::default()).unwrap(); assert_eq!(fs::read(&f).unwrap(), big); assert!(join(&d.join("x.bin.002"), &Job::default()).is_err()); fs::remove_dir_all(d).unwrap();
    }
}
