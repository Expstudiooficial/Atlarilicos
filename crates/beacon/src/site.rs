//! Websites and files over HTTP, including WebDAV so a computer can mount the phone as a drive.
use crate::http::*;
use harbor::{trash::Trash, View};
use std::{fs::{self, File}, io::{self, Seek, SeekFrom}, path::{Component, Path, PathBuf}};

pub struct Site { pub root: PathBuf, pub write: bool, pub browse: bool, pub spa: bool, pub cors: bool }

impl Site {
    /// Map a URL to a file, refusing hidden files, `..` and links that lead outside the folder.
    fn at(&self, url: &str) -> Option<PathBuf> {
        let mut p = self.root.clone();
        for c in Path::new(url.trim_start_matches('/')).components() { match c { Component::Normal(s) if !s.to_string_lossy().starts_with('.') => p.push(s), Component::CurDir => {}, _ => return None } }
        let mut q = p.clone();
        let real = loop { match fs::canonicalize(&q) { Ok(r) => break r, Err(_) => if !q.pop() { return None } } };
        real.starts_with(&self.root).then_some(p)
    }
    pub fn handle(&self, r: &Request, body: &mut Payload) -> io::Result<Reply> {
        let Some(p) = self.at(&r.path) else { return Ok(fail(404)) };
        let out = match &r.method[..] {
            "GET" | "HEAD" => self.get(r, &p)?,
            "OPTIONS" => reply(200, "text/plain", "").with("Allow", if self.write { "OPTIONS, GET, HEAD, PUT, DELETE, PROPFIND, MKCOL, MOVE, COPY" } else { "OPTIONS, GET, HEAD, PROPFIND" }).with("DAV", "1").with("MS-Author-Via", "DAV"),
            "PROPFIND" if self.browse => { body.text(65536)?; self.props(r, &p)? }
            "PUT" | "DELETE" | "MKCOL" | "MOVE" | "COPY" if !self.write || p == self.root => fail(403),
            "PUT" => self.put(&p, body)?,
            "DELETE" => { if fs::symlink_metadata(&p).is_err() { return Ok(fail(404)); } let t = Trash::new(&self.root); t.begin()?.put(&p, harbor::tree_size(&p).1)?; reply(204, "text/plain", "") }
            "MKCOL" => match fs::create_dir(&p) { Ok(()) => reply(201, "text/plain", ""), Err(e) if e.kind() == io::ErrorKind::AlreadyExists => fail(405), Err(_) => fail(409) },
            "MOVE" | "COPY" => self.shift(r, &p)?,
            _ => fail(405),
        };
        Ok(if self.cors { out.with("Access-Control-Allow-Origin", "*").with("Access-Control-Allow-Headers", "*") } else { out })
    }
    fn get(&self, r: &Request, p: &Path) -> io::Result<Reply> {
        let mut p = p.to_path_buf();
        if p.is_dir() {
            if !r.path.ends_with('/') { return Ok(fail(301).with("Location", format!("{}/", escape(&format!("/{}", r.path.trim_start_matches('/')))))); }
            let i = p.join("index.html");
            if i.is_file() { p = i; } else if self.browse { return self.listing(r, &p); } else { return Ok(fail(404)); }
        }
        let mut f = match File::open(&p) { Ok(f) => f, Err(_) if self.spa && self.root.join("index.html").is_file() => { p = self.root.join("index.html"); File::open(&p)? } Err(_) => return Ok(fail(404)) };
        let m = f.metadata()?;
        if !m.is_file() { return Ok(fail(404)); }
        let (len, tag) = (m.len(), format!("\"{:x}-{:x}\"", m.len(), m.modified()?.duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_nanos())));
        if r.header("if-none-match").is_some_and(|t| t.contains(&tag)) { return Ok(fail(304).with("ETag", tag)); }
        let mut out = Reply { code: 200, headers: vec![("Content-Type".into(), mime(&p.to_string_lossy()).into()), ("ETag".into(), tag.clone()), ("Accept-Ranges".into(), "bytes".into())], body: Out::Taken };
        if r.arg("download").is_some() { out = out.with("Content-Disposition", format!("attachment; filename*=UTF-8''{}", escape(&p.file_name().unwrap_or_default().to_string_lossy()))); }
        let (mut from, mut n) = (0, len);
        if let Some(rg) = r.header("range").and_then(|x| x.strip_prefix("bytes=")).filter(|x| !x.contains(',') && r.header("if-range").is_none_or(|t| t == tag)) {
            let pick = match rg.split_once('-') {
                Some(("", b)) => b.parse::<u64>().ok().filter(|&b| b > 0 && len > 0).map(|b| (len.saturating_sub(b), len - 1)),
                Some((a, "")) => a.parse().ok().filter(|&a| a < len).map(|a| (a, len - 1)),
                Some((a, b)) => a.parse::<u64>().ok().zip(b.parse::<u64>().ok()).filter(|x| x.0 <= x.1 && x.0 < len).map(|x| (x.0, x.1.min(len - 1))),
                None => None,
            };
            let Some((a, b)) = pick else { return Ok(fail(416).with("Content-Range", format!("bytes */{len}"))) };
            (from, n) = (a, b - a + 1);
            out.code = 206;
            out = out.with("Content-Range", format!("bytes {a}-{b}/{len}"));
        }
        f.seek(SeekFrom::Start(from))?;
        out.body = Out::File(f, n);
        Ok(out)
    }
    fn listing(&self, r: &Request, p: &Path) -> io::Result<Reply> {
        let items = harbor::list(p, &View::default())?;
        if r.header("accept").is_some_and(|a| a.starts_with("application/json")) { return Ok(json(&serde_json::json!(items.iter().map(|i| serde_json::json!({ "name": i.name, "dir": i.dir, "size": i.size, "time": i.time })).collect::<Vec<_>>()))); }
        let size = |n: u64| if n < 1024 { format!("{n} B") } else { let (mut x, mut u) = (n as f64 / 1024.0, 0); while x >= 1024.0 && u < 3 { x /= 1024.0; u += 1; } format!("{x:.1} {}", ["KB", "MB", "GB", "TB"][u]) };
        let rows: String = items.iter().map(|i| { let s = if i.dir { "/" } else { "" }; format!("<a href=\"{}{s}\"><span>{}{s}</span><small>{}</small></a>", escape(&i.name), html(&i.name), if i.dir { String::new() } else { size(i.size) }) }).collect();
        let up = if self.write { "<label class=up>Add files<input type=file multiple onchange=\"(async()=>{for(const f of this.files){this.parentNode.firstChild.data='Sending '+f.name;const r=await fetch(encodeURIComponent(f.name),{method:'PUT',body:f});if(!r.ok)alert(f.name+': '+r.statusText)}location.reload()})()\"></label>" } else { "" };
        Ok(reply(200, "text/html; charset=utf-8", format!("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><title>{0}</title><style>{1}</style><main><h1>{0}</h1>{up}{2}{rows}</main>", html(&r.path), crate::CSS, if r.path != "/" { "<a href='../'><span>Up one folder</span></a>" } else { "" })))
    }
    fn put(&self, p: &Path, body: &mut Payload) -> io::Result<Reply> {
        if p.is_dir() || !p.parent().is_some_and(Path::is_dir) { return Ok(fail(409)); }
        let new = !p.exists();
        let part = p.with_file_name(format!(".{}.{:?}.part", p.file_name().unwrap_or_default().to_string_lossy(), std::thread::current().id()));
        let r = (|| { let mut f = File::create(&part)?; io::copy(body, &mut f)?; fs::rename(&part, p) })();
        if let Err(e) = r { let _ = fs::remove_file(&part); return if e.kind() == io::ErrorKind::StorageFull { Ok(fail(507)) } else { Err(e) }; }
        Ok(reply(if new { 201 } else { 204 }, "text/plain", ""))
    }
    fn shift(&self, r: &Request, p: &Path) -> io::Result<Reply> {
        let Some(to) = r.header("destination").map(|d| d.split_once("://").map_or(d, |x| x.1.find('/').map_or("/", |i| &x.1[i..]))).and_then(unescape).and_then(|d| self.at(&d)) else { return Ok(fail(403)) };
        if !p.exists() { return Ok(fail(404)); }
        if to == *p || to.starts_with(p) || to == self.root { return Ok(fail(403)); }
        if !to.parent().is_some_and(Path::is_dir) { return Ok(fail(409)); }
        let had = to.exists();
        if had { if r.header("overwrite") == Some("F") { return Ok(fail(412)); } Trash::new(&self.root).begin()?.put(&to, harbor::tree_size(&to).1)?; }
        if r.method == "MOVE" { fs::rename(p, &to)?; } else if p.is_dir() { copy_dir(p, &to)?; } else { fs::copy(p, &to)?; }
        Ok(reply(if had { 204 } else { 201 }, "text/plain", ""))
    }
    fn props(&self, r: &Request, p: &Path) -> io::Result<Reply> {
        let Ok(me) = harbor::Item::of(p) else { return Ok(fail(404)) };
        let base = format!("/{}", r.path.trim_matches('/'));
        let one = |href: String, i: &harbor::Item| format!("<D:response><D:href>{}</D:href><D:propstat><D:prop><D:displayname>{}</D:displayname><D:getlastmodified>{}</D:getlastmodified>{}</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>", html(&escape(&href)), html(&i.name), http_date(i.time), if i.dir { "<D:resourcetype><D:collection/></D:resourcetype>".into() } else { format!("<D:resourcetype/><D:getcontentlength>{}</D:getcontentlength><D:getcontenttype>{}</D:getcontenttype>", i.size, mime(&i.name)) });
        let mut x = one(if me.dir && base != "/" { format!("{base}/") } else { base.clone() }, &me);
        if me.dir && r.header("depth") != Some("0") { for i in harbor::list(p, &View::default())? { x += &one(format!("{}/{}{}", base.trim_end_matches('/'), i.name, if i.dir { "/" } else { "" }), &i); } }
        Ok(reply(207, "application/xml; charset=utf-8", format!("<?xml version=\"1.0\" encoding=\"utf-8\"?><D:multistatus xmlns:D=\"DAV:\">{x}</D:multistatus>")))
    }
}
fn copy_dir(a: &Path, b: &Path) -> io::Result<()> { fs::create_dir(b)?; for e in fs::read_dir(a)? { let e = e?; let t = e.file_type()?; if t.is_dir() { copy_dir(&e.path(), &b.join(e.file_name()))? } else if t.is_file() { fs::copy(e.path(), b.join(e.file_name()))?; } } Ok(()) }
pub fn http_date(t: i64) -> String {
    let (d, s) = (t.div_euclid(86400), t.rem_euclid(86400));
    let z = d + 719468; let era = z.div_euclid(146097); let doe = z.rem_euclid(146097); let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365; let doy = doe - (365 * yoe + yoe / 4 - yoe / 100); let mp = (5 * doy + 2) / 153;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    format!("{}, {:02} {} {} {:02}:{:02}:{:02} GMT", ["Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed"][d.rem_euclid(7) as usize], doy - (153 * mp + 2) / 5 + 1, ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"][m as usize - 1], yoe + era * 400 + (m <= 2) as i64, s / 3600, s / 60 % 60, s % 60)
}
