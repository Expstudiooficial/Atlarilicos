//! The one door between the Kotlin screens and the Rust engines: a JSON question in, a JSON answer
//! out. A panic in an engine becomes an error message, never a crash.
#![allow(unused_imports, dead_code)]
use serde::de::DeserializeOwned;
use serde_json::{json, Value};
use std::{path::{Path, PathBuf}, sync::{atomic::Ordering::Relaxed, Arc, Mutex, OnceLock}};

type R = Result<Value, String>;
fn e(x: impl ToString) -> String { x.to_string() }
fn arg<T: DeserializeOwned>(a: &Value, k: &str) -> Result<T, String> { serde_json::from_value(a.get(k).cloned().unwrap_or(Value::Null)).map_err(|x| format!("{k}: {x}")) }
fn or<T: DeserializeOwned>(a: &Value, k: &str, d: T) -> T { arg(a, k).unwrap_or(d) }

pub fn call(q: &[u8]) -> Vec<u8> {
    let r = std::panic::catch_unwind(|| {
        let a: Value = serde_json::from_slice(q).map_err(e)?;
        let m = a["m"].as_str().ok_or("no method")?.to_string();
        match m.split_once('.').unwrap_or((&m, "")) {
            #[cfg(feature = "shore")] ("shore", f) => shore_(f, &a),
            #[cfg(feature = "harbor")] ("harbor", f) => harbor_(f, &a),
            #[cfg(feature = "reef")] ("reef", f) => reef_(f, &a),
            #[cfg(feature = "reef")] ("market", f) => market_(f, &a),
            #[cfg(feature = "tide")] ("tide", f) => tide_(f, &a),
            #[cfg(feature = "fathom")] ("fathom", f) => fathom_(f, &a),
            #[cfg(feature = "fathom")] ("atla", f) => atla::atla_(f, &a),
            #[cfg(feature = "beacon")] ("beacon", f) => beacon_(f, &a),
            #[cfg(feature = "beacon")] ("drop", f) => drop_(f, &a),
            #[cfg(feature = "forge")] ("forge", f) => forge_(f, &a),
            #[cfg(feature = "aluminium")] ("aluminium", f) => aluminium_(f, &a),
            #[cfg(any(feature = "calls", feature = "texts", feature = "planner", feature = "people"))] ("strand", f) => strand_(f, &a),
            #[cfg(feature = "shutter")] ("shutter", f) => shutter_(f, &a),
            #[cfg(feature = "porthole")] ("porthole", f) => porthole_(f, &a),
            #[cfg(feature = "people")] ("people", "qr") => Ok(json!(aluminium::qr::make(a["text"].as_str().unwrap_or("")).ok_or("This is too long for a QR code")?)),
            ("water", "drop") => Ok(json!(water::drop_sound())),
            _ => Err(format!("unknown method {m}")),
        }
    }).unwrap_or_else(|_| Err("something went wrong inside the engine".into()));
    match r { Ok(v) => json!({ "ok": v }), Err(m) => json!({ "error": m }) }.to_string().into_bytes()
}

#[cfg(feature = "shore")]
fn shore_(f: &str, a: &Value) -> R {
    use shore::*;
    Ok(match f {
        "palette" => json!(color::palette(color::Rgb::parse(a["accent"].as_str().unwrap_or("")).ok_or("bad colour")?, or(a, "dark", false), or(a, "tint", 0.0), or(a, "boost", 0.0))),
        "shape" => json!(shape::outline(a["name"].as_str().unwrap_or(""), or(a, "corner", 0.4)).into_iter().flat_map(|p| [p.0, p.1]).collect::<Vec<_>>()),
        "search" => { let q: String = arg(a, "q")?; json!({ "apps": find::rank(&q, &arg::<Vec<find::App>>(a, "apps")?, or(a, "limit", 24)), "answer": calc::answer(&q) }) }
        _ => return Err("unknown".into()),
    })
}

#[cfg(feature = "shutter")]
fn shutter_(f: &str, a: &Value) -> R {
    use shutter::{helper::{Helper, Known, SIDE}, *};
    #[derive(Default)] struct Cam { tilt: Tilt, steady: Steady, room: (f64, f64), help: Helper }
    static CAM: Mutex<Option<Cam>> = Mutex::new(None); let mut g = CAM.lock().unwrap_or_else(|x| x.into_inner()); let n = |k: &str| a[k].as_f64().unwrap_or(0.0); let t = or(a, "t", i64::MAX);
    let known = |k: &Known| json!({ "gain": [k.gain.0, k.gain.1], "late": k.late, "sure": k.sure });
    Ok(match f {
        // Everything the sensors said since the last picture, and the tilt at the time of this one. Kind 1 is turning, 0 is gravity.
        "tilt" => { let c = g.get_or_insert_default();
            for s in or::<Vec<(i64, i64, f64, f64, f64)>>(a, "s", vec![]) { if s.1 == 1 { c.tilt.turn(s.0, s.4); c.steady.turn(s.0, s.2, s.3, c.room) } else { c.tilt.pull(s.0, s.2, s.3, s.4) } }
            json!(c.tilt.at(t)) }
        // Where the frame goes against shaking at that time, in pixels of the picture: [x, y]. What the helper learned is used once it is sure.
        "steady" => { let c = g.get_or_insert_default(); let k = c.help.known.clone(); let (gain, late) = if or(a, "helper", true) { (k.gain, k.late) } else { ((1.0, 1.0), 0) };
            let (p, r) = shift_by(n("angle"), n("fa"), n("fb"), n("lens"), or(a, "front", false), c.steady.at(t - late), gain); c.room = r; json!([p.0, p.1]) }
        // A small grey picture of the middle, as hex, for the helper to learn from.
        "look" => { let c = g.get_or_insert_default(); let h = a["img"].as_str().unwrap_or("");
            let img: Vec<u8> = (0..h.len() / 2).filter_map(|i| u8::from_str_radix(h.get(2 * i..2 * i + 2)?, 16).ok()).collect(); if img.len() != SIDE * SIDE { return Err("a small picture has 64 by 64 points".into()); }
            c.help.look(t, img, n("scale"), n("lens"), or(a, "front", false), &c.steady); known(&c.help.known) }
        "known" => known(&g.get_or_insert_default().help.known),
        // Another lens of the same camera: its own learned numbers, the steadying goes on.
        "switch" => { let c = g.get_or_insert_default(); let k = &a["known"]; c.help = Helper::new(if k.is_object() { Known { gain: (k["gain"][0].as_f64().unwrap_or(1.0), k["gain"][1].as_f64().unwrap_or(1.0)), late: k["late"].as_i64().unwrap_or(0), sure: k["sure"].as_f64().unwrap_or(0.0) } } else { Known::default() }); json!(true) }
        // A new start. What the helper knew about this camera, if it was kept, comes along.
        "forget" => { let k = a.get("known").filter(|k| k.is_object()).map(|k| Known { gain: (k["gain"][0].as_f64().unwrap_or(1.0), k["gain"][1].as_f64().unwrap_or(1.0)), late: k["late"].as_i64().unwrap_or(0), sure: k["sure"].as_f64().unwrap_or(0.0) });
            *g = Some(Cam { help: Helper::new(k.unwrap_or_default()), ..Default::default() }); json!(true) }
        "fit" => json!(fit(n("w"), n("h"), n("pw"), n("ph"), n("range"))),
        _ => return Err("unknown".into()),
    })
}

#[cfg(any(feature = "calls", feature = "texts", feature = "planner", feature = "people"))]
fn strand_(f: &str, a: &Value) -> R {
    use strand::{card, day, ics, number, words};
    // The address book is handed over once and kept, so typing stays quick.
    static BOOK: Mutex<Vec<number::Person>> = Mutex::new(Vec::new()); let s = |k: &str| a[k].as_str().unwrap_or("");
    let moment = |k: &str| -> Result<day::Moment, String> { let v: Vec<i64> = arg(a, k)?; if v.len() != 4 { return Err("bad time".into()); } Ok(day::Moment { date: day::Date::new(v[0] as i32, v[1] as u32, v[2] as u32).ok_or("bad date")?, min: v[3].clamp(0, 1439) as u32 }) };
    Ok(match f {
        "book" => { let l: Vec<number::Person> = arg(a, "people")?; let n = l.len(); *BOOK.lock().unwrap_or_else(|x| x.into_inner()) = l; json!(n) }
        "find" => { let mut h = number::find(&BOOK.lock().unwrap_or_else(|x| x.into_inner()), s("q")); h.truncate(or(a, "limit", 60)); json!(h) }
        "twins" => json!(number::twins(&BOOK.lock().unwrap_or_else(|x| x.into_inner()))),
        "same" => json!(number::same(s("a"), s("b"))),
        "bare" => json!(number::bare(s("n"))),
        // Three questions at once, as every message on the screen needs them.
        "read" => json!({ "code": words::code(s("text")), "parts": words::parts(s("text")), "trick": words::trick(s("text"), or(a, "known", false)) }),
        "code" => json!(words::code(s("text"))),
        "plan" => json!(day::read(s("text"), moment("now")?)),
        "ics" => json!(ics::read(s("text"))),
        "ics_make" => json!(ics::write(&arg::<Vec<ics::Event>>(a, "events")?)),
        "cards" => json!(card::read(s("text"))),
        "cards_make" => json!(card::write(&arg::<Vec<card::Card>>(a, "cards")?)),
        "card_small" => json!(card::small(&arg::<card::Card>(a, "card")?)),
        _ => return Err("unknown".into()),
    })
}

#[cfg(feature = "aluminium")]
fn aluminium_(f: &str, a: &Value) -> R {
    use aluminium::{address, block, library::*, qr, scripts};
    static SHIELD: std::sync::RwLock<Option<block::Shield>> = std::sync::RwLock::new(None); static LIB: Mutex<Option<Library>> = Mutex::new(None);
    let s = |k: &str| a[k].as_str().unwrap_or(""); let mut lib = LIB.lock().unwrap_or_else(|x| x.into_inner());
    let ready = "the library is not open";
    Ok(match f {
        // Filter lists, one text each.
        "lists" => { drop(lib); let mut n = block::Shield::default(); for t in arg::<Vec<String>>(a, "texts")? { n.read(&t); } let k = n.size(); *SHIELD.write().unwrap_or_else(|x| x.into_inner()) = Some(n); json!(k) }
        "stops" => { drop(lib); let g = SHIELD.read().unwrap_or_else(|x| x.into_inner()); let k = if or(a, "popup", false) { block::POPUP } else { block::kind(s("url"), s("accept"), s("dest"), or(a, "main", false)) }; json!(g.as_ref().is_some_and(|g| g.stops(s("url"), s("page"), k))) }
        "sheet" => { drop(lib); let g = SHIELD.read().unwrap_or_else(|x| x.into_inner()); json!(g.as_ref().map(|g| if a["names"].is_array() { g.named(s("page"), &or(a, "names", vec![])) } else { g.sheet(s("page")) }).unwrap_or_default()) }
        "go" => json!(address::go(s("typed"), s("engine"), s("own"))),
        "search" => json!(address::search(s("typed"), s("engine"), s("own"))),
        "shortcut" => json!(address::shortcut(s("typed"))),
        "clean" => json!(address::clean(s("url"))),
        "upgrade" => json!(address::upgrade(s("url"))),
        "short" => json!(address::short(s("url"))),
        "qr" => json!(qr::make(s("text")).ok_or("This is too long for a QR code")?),
        "script" => json!(scripts::about(s("code"))),
        "script_runs" => json!(scripts::runs(&scripts::about(s("code")), s("url"))),
        "open" => { *lib = Some(Library::open(&arg::<PathBuf>(a, "dir")?).map_err(e)?); json!(true) }
        "visit" => { lib.as_mut().ok_or(ready)?.visit(or(a, "time", 0), s("url"), s("title")).map_err(e)?; json!(true) }
        "history" => json!(lib.as_ref().ok_or(ready)?.history(s("find"), or(a, "limit", 500))),
        "forget" => { lib.as_mut().ok_or(ready)?.forget(s("url")).map_err(e)?; json!(true) }
        "clear" => { lib.as_mut().ok_or(ready)?.clear(or(a, "since", 0)).map_err(e)?; json!(true) }
        "marks" => json!(lib.as_ref().ok_or(ready)?.marks()),
        "mark" => { lib.as_mut().ok_or(ready)?.mark(Mark { url: arg(a, "url")?, title: arg(a, "title")?, folder: or(a, "folder", String::new()), time: or(a, "time", 0) }).map_err(e)?; json!(true) }
        "unmark" => { lib.as_mut().ok_or(ready)?.unmark(s("url")).map_err(e)?; json!(true) }
        "starred" => json!(lib.as_ref().ok_or(ready)?.starred(s("url"))),
        "hints" => json!(lib.as_ref().ok_or(ready)?.hints(s("typed"), or(a, "time", 0), or(a, "limit", 8))),
        "often" => json!(lib.as_ref().ok_or(ready)?.often(or(a, "time", 0), or(a, "limit", 8))),
        "export" => json!(lib.as_ref().ok_or(ready)?.export()),
        "import" => json!(lib.as_mut().ok_or(ready)?.import(s("html"), or(a, "time", 0)).map_err(e)?),
        _ => return Err("unknown".into()),
    })
}

#[cfg(feature = "harbor")]
fn harbor_(f: &str, a: &Value) -> R {
    use harbor::*;
    static JOBS: OnceLock<Jobs> = OnceLock::new();
    let jobs = JOBS.get_or_init(Jobs::default);
    let path = || arg::<PathBuf>(a, "path");
    let paths = || arg::<Vec<PathBuf>>(a, "paths");
    Ok(match f {
        "list" => json!(list(&path()?, &or(a, "view", View::default())).map_err(e)?),
        "info" => { let p = path()?; let (n, b) = tree_size(&p); json!({ "item": Item::of(&p).map_err(e)?, "files": n, "bytes": b }) }
        "overview" => json!(overview(&path()?)),
        "sizes" => json!(sizes(&path()?).map_err(e)?),
        "same" => { let p = path()?; json!(jobs.start(move |j| { let g = same(&p, j); *j.found.lock().unwrap() = g.into_iter().flatten().collect(); Ok(()) })) }
        "mkdir" => { let p = path()?; valid_name(&p.file_name().unwrap_or_default().to_string_lossy()).map_err(e)?; std::fs::create_dir(&p).map_err(e)?; json!(p) }
        "touch" => { let p = free_name(&path()?); std::fs::File::create_new(&p).map_err(e)?; json!(p) }
        "rename" => json!(rename(&path()?, &arg::<String>(a, "name")?).map_err(e)?),
        "batch_preview" => json!(batch_names(&paths()?, &arg(a, "pattern")?).map_err(e)?),
        "batch_rename" => json!(batch_rename(&paths()?, &arg(a, "pattern")?).map_err(e)?),
        "read" => json!(read_text(&path()?).map_err(e)?),
        "write" => { write_text(&path()?, &arg::<String>(a, "text")?).map_err(e)?; Value::Null }
        "hex" => json!(hex_view(&path()?, or(a, "from", 0)).map_err(e)?),
        "zip_list" => json!(zipkit::Zip::open(&path()?).map_err(e)?.entries.iter().take(5000).map(|x| json!({ "name": x.name, "size": x.size, "dir": x.is_dir() })).collect::<Vec<_>>()),
        "transfer" => { let (p, to, mv, c) = (paths()?, arg::<PathBuf>(a, "to")?, or(a, "move", false), arg(a, "clash")?); json!(jobs.start(move |j| transfer(&p, &to, mv, c, j))) }
        "delete" => { let (p, v, x) = (paths()?, arg::<PathBuf>(a, "volume")?, or(a, "forever", false)); json!(jobs.start(move |j| delete(&p, &v, x, j).map(|id| *j.now.lock().unwrap() = id.unwrap_or_default()))) }
        "ask" => { let (r, t) = (path()?, arg::<String>(a, "text")?); let mut q = more::ask(&t); q.hidden |= or(a, "hidden", false); json!(jobs.start(move |j| { search(&r, &q, j); Ok(()) })) }
        "pick" => json!(more::pick(&arg::<Vec<String>>(a, "names")?, &arg::<String>(a, "pattern")?)),
        "folders" => json!(more::folders(&path()?, or(a, "hidden", false)).map_err(e)?),
        "empties" => { let p = path()?; json!(jobs.start(move |j| { *j.found.lock().unwrap() = more::empties(&p); Ok(()) })) }
        "compare" => { let (l, r) = (path()?, arg::<PathBuf>(a, "with")?); json!(jobs.start(move |j| { let d = more::compare(&l, &r, j); *j.now.lock().unwrap() = json!(d).to_string(); Ok(()) })) }
        "sync" => { let (l, r, both, vl, vr) = (path()?, arg::<PathBuf>(a, "with")?, or(a, "both", false), arg::<PathBuf>(a, "volume")?, arg::<PathBuf>(a, "volume2")?); json!(jobs.start(move |j| more::sync(&l, &r, both, &vl, &vr, j))) }
        "shelve" => { let mut n = std::collections::BTreeMap::<String, u32>::new(); for (_, f) in more::shelve(&path()?, &arg::<String>(a, "by")?).map_err(e)? { *n.entry(f).or_default() += 1; } json!(n) }
        "tidy" => { let (p, by) = (path()?, arg::<String>(a, "by")?); json!(jobs.start(move |j| more::tidy(&p, &by, j))) }
        "back" => { let (m, c, v) = (arg::<Vec<(PathBuf, PathBuf)>>(a, "moved")?, or(a, "copies", false), arg::<PathBuf>(a, "volume")?); json!(jobs.start(move |j| more::back(&m, c, &v, j))) }
        "split" => { let (p, n) = (path()?, arg::<u64>(a, "part")?); json!(jobs.start(move |j| more::split(&p, n, j))) }
        "join" => { let p = path()?; json!(jobs.start(move |j| more::join(&p, j))) }
        "search" => { let (r, q) = (path()?, arg::<Query>(a, "query")?); json!(jobs.start(move |j| { search(&r, &q, j); Ok(()) })) }
        "extract" => { let (p, to) = (path()?, free_name(&arg::<PathBuf>(a, "to")?)); json!(jobs.start(move |j| { j.total.store(std::fs::metadata(&p)?.len(), Relaxed); zipkit::extract(&p, &to, |n| { j.done.fetch_add(n, Relaxed); !j.stop.load(Relaxed) }).map(|_| ()) })) }
        "compress" => { let (p, to) = (paths()?, free_name(&arg::<PathBuf>(a, "to")?)); json!(jobs.start(move |j| { j.total.store(p.iter().map(|x| tree_size(x).1).sum(), Relaxed); zipkit::create(&to, &p, |n| { j.done.fetch_add(n, Relaxed); !j.stop.load(Relaxed) }) })) }
        "hash" => { let p = path()?; json!(jobs.start(move |j| sha256(&p, j).map(|h| *j.now.lock().unwrap() = h))) }
        "job" => {
            let id = arg(a, "id")?; let j = jobs.get(id).ok_or("no such job")?;
            if or(a, "stop", false) { j.stop.store(true, Relaxed); }
            let end = j.finished.load(Relaxed);
            let from: usize = or(a, "from", 0);
            let v = json!({ "done": j.done.load(Relaxed), "total": j.total.load(Relaxed), "now": *j.now.lock().unwrap(), "errors": *j.errors.lock().unwrap(), "found": j.found.lock().unwrap().iter().skip(from).collect::<Vec<_>>(), "moved": if end { std::mem::take(&mut *j.moved.lock().unwrap()) } else { vec![] }, "finished": end });
            if end { jobs.forget(id); }
            v
        }
        "trash" => json!(trash::Trash::new(&arg::<PathBuf>(a, "volume")?).list()),
        "undo" => json!(trash::Trash::new(&arg::<PathBuf>(a, "volume")?).undo(&arg::<String>(a, "id")?).map_err(e)?),
        "purge" => json!(trash::Trash::new(&arg::<PathBuf>(a, "volume")?).purge(or(a, "days", 30))),
        _ => return Err("unknown".into()),
    })
}

/// One long scan at a time, watched from the screen.
struct Slot<P, T> { p: Arc<P>, out: Arc<Mutex<Option<Result<T, String>>>> }
fn spawn<P: Default + Send + Sync + 'static, T: Send + 'static>(f: impl FnOnce(&P) -> Result<T, String> + Send + 'static) -> Slot<P, T> {
    let (p, out) = (Arc::new(P::default()), Arc::new(Mutex::new(None)));
    let (p2, o2) = (p.clone(), out.clone());
    std::thread::spawn(move || { let r = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| f(&p2))).unwrap_or_else(|_| Err("the scan stopped unexpectedly".into())); *o2.lock().unwrap() = Some(r); });
    Slot { p, out }
}

#[cfg(feature = "reef")]
fn market_(f: &str, a: &Value) -> R {
    use market::*; use std::collections::HashMap;
    static M: Mutex<Option<Arc<Market>>> = Mutex::new(None);
    let m = || M.lock().map_err(e)?.clone().ok_or_else(|| "The list of apps is not here yet".to_string());
    Ok(match f {
        "shops" => json!(SHOPS.iter().map(|s| json!({ "id": s.0, "name": s.1, "url": s.2, "key": s.3 })).collect::<Vec<_>>()),
        "open" => { let n = Arc::new(Market::open(&arg::<PathBuf>(a, "dir")?).map_err(e)?); let c = n.list.len(); *M.lock().map_err(e)? = Some(n); json!(c) }
        "make" => json!(make(&arg::<PathBuf>(a, "dir")?, &arg::<Vec<(String, PathBuf)>>(a, "from")?, &Phone { abi: &arg::<String>(a, "abi")?, sdk: arg(a, "sdk")?, lang: &arg::<String>(a, "lang")? }).map_err(e)?),
        "sum" => json!(sum(&arg::<PathBuf>(a, "path")?).map_err(e)?),
        "search" => json!(m()?.search(&arg::<String>(a, "q")?, or(a, "limit", 60))),
        "kinds" => json!(m()?.kinds()),
        "kind" => json!(m()?.kind(&arg::<String>(a, "kind")?, or(a, "newest", false), or(a, "limit", 300))),
        "app" => { let m = m()?; match m.get(&arg::<String>(a, "id")?) { Some(x) => json!(x), None => Value::Null } }
        "long" => { let m = m()?; let x = m.get(&arg::<String>(a, "id")?).ok_or("This app is not in the list")?; json!(m.long(x).map_err(e)?) }
        "newer" => json!(m()?.newer(&arg::<HashMap<String, (i64, Vec<String>)>>(a, "have")?)),
        _ => return Err(format!("unknown: {f}")),
    })
}
#[cfg(feature = "reef")]
fn reef_(f: &str, a: &Value) -> R {
    use reef::{vault::Vault, *};
    static S: Mutex<Option<Arc<Scanner>>> = Mutex::new(None);
    static JOB: Mutex<Option<Slot<Progress, Vec<Report>>>> = Mutex::new(None);
    let get = |fresh: bool| -> Result<Arc<Scanner>, String> { let mut g = S.lock().map_err(e)?; if fresh || g.is_none() { *g = Some(Arc::new(Scanner::new(Some(&arg::<PathBuf>(a, "db")?))?)); } Ok(g.clone().unwrap()) };
    let vault = || Vault::open(&arg::<PathBuf>(a, "vault")?).map_err(e);
    Ok(match f {
        "load" => { let c = get(true)?.counts(); json!({ "rules": c.0, "fingerprints": c.1 }) }
        "scan" => json!(get(false)?.scan(&arg::<PathBuf>(a, "path")?).map_err(e)?),
        "start" => { let (s, r) = (get(false)?, arg::<Vec<PathBuf>>(a, "roots")?); *JOB.lock().unwrap() = Some(spawn(move |p: &Progress| Ok(s.scan_tree(&r, p)))); Value::Null }
        "progress" => { let g = JOB.lock().unwrap(); let s = g.as_ref().ok_or("no scan is running")?; let p = &s.p; if or(a, "stop", false) { p.stop.store(true, Relaxed); }
            let o = s.out.lock().unwrap(); json!({ "done": p.done.load(Relaxed), "total": p.total.load(Relaxed), "bytes": p.bytes.load(Relaxed), "found": p.found.load(Relaxed), "now": *p.now.lock().unwrap(), "finished": o.is_some(), "reports": o.as_ref().and_then(|r| r.as_ref().ok()) }) }
        "quarantine" => { let r = get(false)?.scan(&arg::<PathBuf>(a, "path")?).map_err(e)?; json!(vault()?.put(&r).map_err(e)?) }
        "vault" => json!(vault()?.list().map_err(e)?),
        "restore" => json!(vault()?.restore(&arg::<String>(a, "id")?).map_err(e)?),
        "erase" => { vault()?.delete(&arg::<String>(a, "id")?).map_err(e)?; Value::Null }
        _ => return Err("unknown".into()),
    })
}

#[cfg(feature = "tide")]
fn tide_(f: &str, a: &Value) -> R {
    use tide::*;
    static JOB: Mutex<Option<Slot<Progress, Value>>> = Mutex::new(None);
    let root = || arg::<PathBuf>(a, "root");
    Ok(match f {
        "start" => { let (r, o) = (root()?, arg::<Options>(a, "options")?); *JOB.lock().unwrap() = Some(spawn(move |p: &Progress| scan(&r, &o, p).map(|r| json!(r)).map_err(e))); Value::Null }
        "progress" => { let g = JOB.lock().unwrap(); let s = g.as_ref().ok_or("no scan is running")?; let p = &s.p; if or(a, "stop", false) { p.stop.store(true, Relaxed); }
            let o = s.out.lock().unwrap(); json!({ "files": p.files.load(Relaxed), "bytes": p.bytes.load(Relaxed), "stage": *p.stage.lock().unwrap(), "finished": o.is_some(), "result": o.as_ref().and_then(|r| r.as_ref().ok()), "error": o.as_ref().and_then(|r| r.as_ref().err()) }) }
        "clean" => json!(clean(&root()?, &arg::<Vec<Found>>(a, "picks")?, &arg(a, "options")?).map_err(e)?),
        "trash" => json!(harbor::trash::Trash::new(&root()?).list()),
        "undo" => json!(harbor::trash::Trash::new(&root()?).undo(&arg::<String>(a, "id")?).map_err(e)?),
        "purge" => json!(harbor::trash::Trash::new(&root()?).purge(or(a, "days", 30))),
        _ => return Err("unknown".into()),
    })
}

#[cfg(feature = "forge")]
fn forge_(f: &str, a: &Value) -> R {
    use forge::*;
    Ok(match f {
        "langs" => json!({ "languages": lang::LANGS, "extra": lang::EXTRA }),
        "check" => json!(check::source(a["code"].as_str().ok_or("no code")?)),
        "file" => { let p: PathBuf = arg(a, "path")?; let n = std::fs::metadata(&p).map_err(e)?.len(); if n > 256 << 20 { return Ok(json!(check::source(""))); } let b = std::fs::read(&p).map_err(e)?; json!(match std::str::from_utf8(&b) { Ok(t) => check::source(t), Err(_) => check::program(&b) }) }
        _ => return Err("unknown".into()),
    })
}

#[cfg(feature = "fathom")] mod chat;
#[cfg(feature = "fathom")] use chat::fathom_;
#[cfg(feature = "fathom")] mod atla;

#[cfg(feature = "beacon")]
/// AtlaDrop. Files come from the phone as open file numbers, so the engine never needs to read the phone's storage.
#[cfg(feature = "beacon")]
fn drop_(f: &str, a: &Value) -> R {
    use ferry::{web, Ferry, Item};
    use std::{fs::File, os::fd::FromRawFd};
    static F: OnceLock<Arc<Ferry>> = OnceLock::new();
    // Takes over each file number it is given, so none is left open, even when something else is wrong.
    let files = |k: &str| -> Result<Vec<(Item, File)>, String> { let l = a[k].as_array().cloned().unwrap_or_default(); let mut out = vec![]; let mut bad = None;
        for x in l { let fd = x["fd"].as_i64().unwrap_or(-1); if fd < 0 { bad = Some("a file could not be opened"); continue; } let file = unsafe { File::from_raw_fd(fd as i32) };
            let size = file.metadata().map(|m| m.len()).unwrap_or(0); let size = x["size"].as_u64().filter(|s| *s > 0).unwrap_or(size);
            out.push((Item { name: x["name"].as_str().unwrap_or("file").into(), size, mime: x["mime"].as_str().unwrap_or("").into() }, file)); }
        if let Some(b) = bad { return Err(b.into()); } Ok(out) };
    if f == "start" { let name = arg::<String>(a, "name")?; let inbox = arg::<PathBuf>(a, "inbox")?; if F.get().is_none() { let _ = F.set(Ferry::start(&name, &inbox).map_err(e)?); } return Ok(Value::Null); }
    let d = F.get().ok_or("AtlaDrop has not started")?;
    Ok(match f {
        "seen" => { d.set_seen(arg(a, "on")?, a["name"].as_str().unwrap_or("")); Value::Null }
        "state" => d.state(),
        "clips" => json!(d.clips()),
        "send" => { let addr = arg::<String>(a, "addr")?.parse().map_err(|_| "that phone's address is wrong")?; let text = a["text"].as_str().filter(|t| !t.is_empty()).map(String::from); json!(d.send(addr, files("files")?, text)) }
        "answer" => { d.answer(arg(a, "id")?, arg(a, "yes")?); Value::Null }
        "forget" => { d.forget(arg(a, "id")?); Value::Null }
        "beam" => if arg::<bool>(a, "on")? { let (port, code) = web::start(d).map_err(e)?; json!({ "port": port, "code": code }) } else { web::stop(d); Value::Null },
        "clip" => { d.lock().clip = arg::<String>(a, "text")?.chars().take(200_000).collect(); Value::Null }
        "share" => { let l = files("files")?; d.lock().shared = l.into_iter().map(|(i, f)| (ferry::safe_name(&i.name), i.size, Arc::new(f))).collect(); Value::Null }
        _ => return Err("unknown".into()),
    })
}
#[cfg(feature = "beacon")]
fn beacon_(f: &str, a: &Value) -> R {
    use beacon::*;
    static B: OnceLock<Arc<Beacon>> = OnceLock::new();
    if f == "init" { B.get_or_init(|| Beacon::new(or(a, "dir", PathBuf::from(".")))); return Ok(Value::Null); }
    let host = || arg::<String>(a, "host");
    match f {
        "hash" => return Ok(json!(guard::hash(&arg::<String>(a, "password")?))),
        "lookup" => return Ok(json!(net::lookup(&host()?).map_err(e)?)),
        "ping" => return Ok(json!(net::ping(&host()?, or(a, "port", 443)).map_err(e)?)),
        "ports" => return Ok(json!(net::ports(host()?.parse().map_err(|_| "enter an address like 192.168.1.5")?).map_err(e)?)),
        "devices" => return Ok(json!(net::devices().map_err(e)?)),
        "wake" => { net::wake(&arg::<String>(a, "mac")?).map_err(e)?; return Ok(Value::Null) }
        "interfaces" => return Ok(json!(net::interfaces())),
        _ => {}
    }
    let b = B.get().ok_or("The server engine has not been started")?;
    Ok(match f {
        "apply" => json!(b.apply(&arg::<Config>(a, "config")?)),
        "status" => b.status(), "log" => json!(b.log()), "inbox" => json!(b.inbox()),
        "pardon" => { b.pardon(host()?.parse().map_err(e)?); Value::Null }
        _ => return Err("unknown".into()),
    })
}

/// The one screen that is open, and the number it goes by.
#[cfg(feature = "porthole")]
static GLASS: Mutex<Option<(u64, porthole::glass::Glass)>> = Mutex::new(None);
#[cfg(feature = "porthole")]
fn glass(id: u64) -> Result<porthole::glass::Glass, String> { GLASS.lock().unwrap_or_else(|e| e.into_inner()).as_ref().filter(|g| g.0 == id).map(|g| g.1.clone()).ok_or("That program is closed".into()) }
#[cfg(feature = "porthole")]
fn porthole_(f: &str, a: &Value) -> R {
    use porthole::{exe, glass::Glass, pad}; use std::os::fd::{FromRawFd, OwnedFd};
    let g = || glass(arg(a, "id")?);
    Ok(match f {
        "look" => { let i = exe::look(&std::fs::File::open(arg::<String>(a, "path")?).map_err(e)?).map_err(e)?; let to: String = or(a, "icon", String::new()); if !to.is_empty() && !i.icon.is_empty() { std::fs::write(to, &i.icon).map_err(e)?; } json!(i) }
        "open" => {
            static NEXT: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1); let (r, w): (i32, i32) = (arg(a, "read")?, arg(a, "write")?); if r < 3 || w < 3 { return Err("No line to the program".into()); }
            // SAFETY: Kotlin detached both numbers, so nobody else closes them.
            let (r, w) = unsafe { (OwnedFd::from_raw_fd(r), OwnedFd::from_raw_fd(w)) }; let id = NEXT.fetch_add(1, Relaxed); *GLASS.lock().unwrap_or_else(|e| e.into_inner()) = Some((id, Glass::open(r.into(), w.into()))); json!(id)
        }
        "close" => { let id: u64 = arg(a, "id")?; let mut g = GLASS.lock().unwrap_or_else(|e| e.into_inner()); if g.as_ref().is_some_and(|g| g.0 == id) { g.take().unwrap().1.pane(None); } Value::Null }
        "state" => { let g = g()?; let (w, h, n, over) = g.state(); json!({ "w": w, "h": h, "frames": n, "over": over.is_some(), "why": over.unwrap_or_default(), "clip": g.clip() }) }
        "point" => { g()?.point(or(a, "x", 0), or(a, "y", 0), or(a, "b", 0)); Value::Null }
        // One key by name, by its sign, or by Android's number.
        "key" => { let s = match a["key"].as_str() { Some(k) => pad::sym(k), None => char::from_u32(or(a, "sign", 0)).filter(|c| *c >= ' ').map(pad::of).or_else(|| pad::android(or(a, "code", 0))) }; if let Some(s) = s { g()?.key(s, or(a, "down", false)); } json!(s.is_some()) }
        "text" => { g()?.text(&arg::<String>(a, "text")?); Value::Null }
        "give" => { g()?.give(&arg::<String>(a, "text")?); Value::Null }
        "preset" => json!(pad::preset(&arg::<String>(a, "kind")?)), "tidy" => json!(pad::tidy(arg(a, "pad")?)),
        "stick" => json!(pad::stick(&arg::<String>(a, "kind")?, or(a, "x", 0.), or(a, "y", 0.))),
        "names" => json!(arg::<Vec<String>>(a, "keys")?.iter().map(|k| pad::name(k)).collect::<Vec<_>>()),
        "keys" => json!(pad::MORE.iter().map(|x| [x.0.to_string(), x.1.to_string()]).chain(pad::KEYS.iter().map(|x| [x.0.to_string(), x.1.to_string()])).chain(('a'..='z').chain('0'..='9').map(|c| [c.to_string(), c.to_uppercase().to_string()])).collect::<Vec<_>>()),
        _ => return Err("unknown".into()),
    })
}
/// Kotlin: `external fun pane(id: Long, s: Surface?)` in com.expstudio.atlarilic.porthole.Glass. Without a surface, nothing is drawn.
///
/// # Safety
/// Called by the Java runtime with a valid environment and a Surface or null.
#[cfg(all(feature = "porthole", target_os = "android"))]
#[no_mangle]
pub unsafe extern "system" fn Java_com_expstudio_atlarilic_porthole_Glass_pane(env: *mut jni_sys::JNIEnv, _: jni_sys::jclass, id: i64, s: jni_sys::jobject) {
    let w = if s.is_null() { None } else { porthole::glass::window::Window::of(env as _, s as _) };
    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| if let Ok(g) = glass(id as u64) { g.pane(w.map(|w| Box::new(w) as Box<dyn porthole::glass::Pane>)); }));
}

/// Kotlin: `external fun call(q: ByteArray): ByteArray` in com.expstudio.atlarilic.kit.Native
///
/// # Safety
/// Called by the Java runtime with a valid environment and array.
#[no_mangle]
pub unsafe extern "system" fn Java_com_expstudio_atlarilic_kit_Native_call(env: *mut jni_sys::JNIEnv, _: jni_sys::jclass, q: jni_sys::jbyteArray) -> jni_sys::jbyteArray {
    let f = &**env;
    let n = f.GetArrayLength.unwrap()(env, q);
    let mut b = vec![0u8; n as usize];
    f.GetByteArrayRegion.unwrap()(env, q, 0, n, b.as_mut_ptr() as *mut i8);
    let r = call(&b);
    let o = f.NewByteArray.unwrap()(env, r.len() as i32);
    if !o.is_null() { f.SetByteArrayRegion.unwrap()(env, o, 0, r.len() as i32, r.as_ptr() as *const i8); }
    o
}

/// Lets Rust move the numbers of a Kotlin FloatArray in place. They are few, so they are copied in and out.
unsafe fn floats<T>(env: *mut jni_sys::JNIEnv, a: jni_sys::jfloatArray, f: impl FnOnce(&mut [f32]) -> T) -> T {
    let j = unsafe { &**env }; let mut b = [0f32; 64];
    unsafe { let n = j.GetArrayLength.unwrap()(env, a).clamp(0, 64); j.GetFloatArrayRegion.unwrap()(env, a, 0, n, b.as_mut_ptr()); let r = f(&mut b[..n as usize]); j.SetFloatArrayRegion.unwrap()(env, a, 0, n, b.as_ptr()); r }
}
/// The water of com.expstudio.atlarilic.kit.Water. Called for every picture, so without JSON.
///
/// # Safety
/// These three are called by the Java runtime with a valid environment and array.
#[no_mangle]
pub unsafe extern "system" fn Java_com_expstudio_atlarilic_kit_Water_flow(env: *mut jni_sys::JNIEnv, _: jni_sys::jclass, s: jni_sys::jfloatArray, dt: f32, level: f32, lean: f32, thick: f32) -> f32 { unsafe { floats(env, s, |s| water::flow(s, dt, level, lean, thick)) } }
/// # Safety
/// See `flow`.
#[no_mangle]
pub unsafe extern "system" fn Java_com_expstudio_atlarilic_kit_Water_pull(env: *mut jni_sys::JNIEnv, _: jni_sys::jclass, s: jni_sys::jfloatArray, to: f32, stiff: f32, damp: f32, dt: f32) -> f32 { unsafe { floats(env, s, |s| <&mut [f32; 2]>::try_from(s).map_or(0.0, |s| water::pull(s, to, stiff, damp, dt))) } }
/// # Safety
/// See `flow`.
#[no_mangle]
pub unsafe extern "system" fn Java_com_expstudio_atlarilic_kit_Water_splash(env: *mut jni_sys::JNIEnv, _: jni_sys::jclass, s: jni_sys::jfloatArray, at: f32, force: f32) { unsafe { floats(env, s, |s| water::splash(s, at, force)) } }

#[cfg(test)]
mod tests {
    use super::*;
    fn ask(v: Value) -> Value { serde_json::from_slice(&call(v.to_string().as_bytes())).unwrap() }
    #[test]
    fn answers_and_errors() {
        assert_eq!(ask(json!({ "m": "shore.search", "q": "2+2", "apps": [] }))["ok"]["answer"], "4");
        assert!(ask(json!({ "m": "shore.palette", "accent": "red" }))["error"].is_string());
        assert!(ask(json!({ "m": "nope.x" }))["error"].is_string()); assert!(serde_json::from_slice::<Value>(&call(b"\xff{")).unwrap()["error"].is_string());
        let d = std::env::temp_dir().join(format!("bridge-{}", std::process::id())); std::fs::create_dir_all(d.join("a")).unwrap(); std::fs::create_dir_all(d.join("b")).unwrap(); std::fs::write(d.join("a/f"), "x").unwrap();
        let id = ask(json!({ "m": "harbor.transfer", "paths": [d.join("a/f")], "to": d.join("b"), "clash": "rename" }))["ok"].clone();
        for i in 0.. { let j = ask(json!({ "m": "harbor.job", "id": id })); if j["ok"]["finished"] == true { assert_eq!(j["ok"]["errors"], json!([])); break; } assert!(i < 200); std::thread::sleep(std::time::Duration::from_millis(10)); }
        assert!(d.join("b/f").exists()); assert!(ask(json!({ "m": "fathom.ask", "messages": [] }))["error"].is_string());
        std::fs::remove_dir_all(d).unwrap();
    }
}
