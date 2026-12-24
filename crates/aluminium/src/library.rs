//! Where the user has been and what they starred. Kept in plain files that belong to the browser alone.
use serde::{Deserialize, Serialize};
use std::{collections::HashMap, fs, io::{self, Write}, path::{Path, PathBuf}};

#[derive(Clone, Serialize, Deserialize, Debug, PartialEq)] pub struct Visit { pub time: u64, pub url: String, pub title: String }
#[derive(Clone, Serialize, Deserialize, Debug, PartialEq)] pub struct Mark { pub url: String, pub title: String, #[serde(default)] pub folder: String, #[serde(default)] pub time: u64 }
#[derive(Serialize, Debug)] pub struct Hint { pub url: String, pub title: String, pub from: &'static str, #[serde(skip)] score: f64 }
pub struct Library { dir: PathBuf, visits: Vec<Visit>, marks: Vec<Mark> }
const MOST: usize = 30_000;
fn flat(s: &str) -> String { s.replace(['\t', '\n', '\r'], " ") }
/// Written whole beside the old file and then put in its place, so a power cut leaves one of the two.
fn put(p: &Path, t: &str) -> io::Result<()> { let n = p.with_extension("new"); let mut f = fs::File::create(&n)?; f.write_all(t.as_bytes())?; f.sync_all()?; fs::rename(n, p) }

impl Library {
    pub fn open(dir: &Path) -> io::Result<Library> {
        fs::create_dir_all(dir)?; let read = |n: &str| fs::read(dir.join(n)).map(|b| String::from_utf8_lossy(&b).into_owned()).unwrap_or_default();
        let mut visits: Vec<Visit> = read("history.tsv").lines().filter_map(|l| { let mut f = l.splitn(3, '\t'); Some(Visit { time: f.next()?.parse().ok()?, url: f.next()?.into(), title: f.next().unwrap_or("").into() }) }).collect();
        let marks = serde_json::from_str(&read("marks.json")).unwrap_or_default(); let long = visits.len() > MOST + 5000; if long { visits.drain(..visits.len() - MOST); }
        let l = Library { dir: dir.into(), visits, marks }; if long { l.save_visits()?; } Ok(l)
    }
    fn save_visits(&self) -> io::Result<()> { put(&self.dir.join("history.tsv"), &self.visits.iter().map(|v| format!("{}\t{}\t{}\n", v.time, v.url, v.title)).collect::<String>()) }
    fn save_marks(&self) -> io::Result<()> { put(&self.dir.join("marks.json"), &serde_json::to_string(&self.marks)?) }
    pub fn visit(&mut self, time: u64, url: &str, title: &str) -> io::Result<()> {
        if !url.starts_with("http") { return Ok(()); } let (url, title) = (flat(url), flat(title));
        // The title comes a moment after the address: both belong to one visit.
        if let Some(v) = self.visits.last_mut() { if v.url == url && time.saturating_sub(v.time) < 1800 { if title.is_empty() || v.title == title { return Ok(()); } v.title = title; return self.save_last(); } }
        self.visits.push(Visit { time, url, title }); self.save_last()
    }
    fn save_last(&self) -> io::Result<()> { let v = self.visits.last().unwrap(); writeln!(fs::OpenOptions::new().create(true).append(true).open(self.dir.join("history.tsv"))?, "{}\t{}\t{}", v.time, v.url, v.title) }
    /// Newest first, each address once a day.
    pub fn history(&self, find: &str, limit: usize) -> Vec<&Visit> { let w = words(find); let mut seen = std::collections::HashSet::new(); self.visits.iter().rev().filter(|v| hits(&w, &v.url, &v.title).is_some()).filter(|v| seen.insert((v.time / 86400, &v.url))).take(limit).collect() }
    pub fn forget(&mut self, url: &str) -> io::Result<()> { self.visits.retain(|v| v.url != url); self.save_visits() }
    /// Everything from `since` on.
    pub fn clear(&mut self, since: u64) -> io::Result<()> { self.visits.retain(|v| v.time < since); self.save_visits() }
    pub fn marks(&self) -> &[Mark] { &self.marks }
    pub fn mark(&mut self, m: Mark) -> io::Result<()> { if let Some(o) = self.marks.iter_mut().find(|x| x.url == m.url) { *o = m } else { self.marks.push(m) } self.save_marks() }
    pub fn unmark(&mut self, url: &str) -> io::Result<()> { self.marks.retain(|m| m.url != url); self.save_marks() }
    pub fn starred(&self, url: &str) -> bool { self.marks.iter().any(|m| m.url == url) }
    /// Best guesses while typing: what is visited often and lately, with the typed letters at the start of a name.
    pub fn hints(&self, typed: &str, now: u64, limit: usize) -> Vec<Hint> {
        let w = words(typed); if w.is_empty() { return vec![]; } let mut by: HashMap<&str, Hint> = HashMap::new();
        for v in &self.visits { let Some(h) = hits(&w, &v.url, &v.title) else { continue }; let days = now.saturating_sub(v.time) as f64 / 86400.0; let s = h * 8.0 / (8.0 + days); by.entry(&v.url).and_modify(|x| { x.score += s; if !v.title.is_empty() { x.title = v.title.clone(); } }).or_insert_with(|| Hint { url: v.url.clone(), title: v.title.clone(), from: "history", score: s }); }
        for m in &self.marks { let Some(h) = hits(&w, &m.url, &m.title) else { continue }; let e = by.entry(&m.url).or_insert_with(|| Hint { url: m.url.clone(), title: m.title.clone(), from: "star", score: 0.0 }); e.score += h * 3.0; e.from = "star"; }
        let mut v: Vec<_> = by.into_values().collect(); v.sort_by(|a, b| b.score.total_cmp(&a.score).then(a.url.len().cmp(&b.url.len()))); v.truncate(limit); v
    }
    /// The sites opened most, for the first page.
    pub fn often(&self, now: u64, limit: usize) -> Vec<Hint> {
        let mut by: HashMap<&str, Hint> = HashMap::new(); for v in &self.visits { let h = crate::block::host(&v.url); let days = now.saturating_sub(v.time) as f64 / 86400.0; let s = 5.0 / (5.0 + days); let end = v.url.split(['?', '#']).next().unwrap_or("").len(); by.entry(h).and_modify(|x| { x.score += s; if end < x.url.len() { x.url = v.url[..end].into(); x.title = v.title.clone(); } }).or_insert_with(|| Hint { url: v.url[..end].into(), title: v.title.clone(), from: "often", score: s }); }
        let mut v: Vec<_> = by.into_values().filter(|h| h.score > 1.2).collect(); v.sort_by(|a, b| b.score.total_cmp(&a.score)); v.truncate(limit); v
    }
    /// The form every browser can read.
    pub fn export(&self) -> String {
        let safe = |s: &str| s.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;"); let mut o = String::from("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n");
        let mut f: Vec<_> = self.marks.iter().map(|m| m.folder.as_str()).collect(); f.sort(); f.dedup(); for d in f { if !d.is_empty() { o += &format!("<DT><H3>{}</H3>\n<DL><p>\n", safe(d)); } for m in self.marks.iter().filter(|m| m.folder == d) { o += &format!("<DT><A HREF=\"{}\" ADD_DATE=\"{}\">{}</A>\n", safe(&m.url), m.time, safe(&m.title)); } if !d.is_empty() { o += "</DL><p>\n"; } } o + "</DL><p>\n"
    }
    pub fn import(&mut self, html: &str, now: u64) -> io::Result<usize> {
        let plain = |s: &str| s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&"); let low = html.to_ascii_lowercase(); let (mut i, mut folder, mut n) = (0, vec![], 0); let mut next = String::new();
        while let Some(j) = low[i..].find('<').map(|x| x + i) {
            let end = low[j..].find('>').map_or(low.len(), |x| x + j + 1); let tag = &low[j..end]; let text = || { let e = low[end..].find('<').map_or(low.len(), |x| x + end); plain(html[end..e].trim()) };
            if tag.starts_with("<h3") { next = text(); } else if tag.starts_with("<dl") { folder.push(std::mem::take(&mut next)); } else if tag.starts_with("</dl") { folder.pop(); }
            else if tag.starts_with("<a ") { if let Some(h) = tag.find("href=\"") { let s = j + h + 6; if let Some(e) = html[s..].find('"') { let url = plain(&html[s..s + e]); if url.starts_with("http") && !self.starred(&url) { let t = text(); self.marks.push(Mark { title: if t.is_empty() { url.clone() } else { t }, url, folder: folder.iter().rev().find(|f| !f.is_empty()).cloned().unwrap_or_default(), time: now }); n += 1; } } } }
            i = end.max(j + 1); if i >= low.len() { break; }
        }
        self.save_marks()?; Ok(n)
    }
}
fn words(t: &str) -> Vec<String> { t.to_lowercase().split_whitespace().map(|w| w.trim_start_matches("https://").trim_start_matches("http://").trim_start_matches("www.").to_string()).filter(|w| !w.is_empty()).collect() }
fn hits(w: &[String], url: &str, title: &str) -> Option<f64> {
    if w.is_empty() { return Some(1.0); } let (u, t) = (url.to_lowercase(), title.to_lowercase()); let u = u.split_once("://").map_or(u.as_str(), |x| x.1); let u = u.strip_prefix("www.").unwrap_or(u); let mut s = 0.0;
    for x in w { s += if u.starts_with(x.as_str()) { 6.0 } else if u.split(['.', '/', '-', '_', '?', '=']).any(|p| p.starts_with(x.as_str())) || t.split(|c: char| !c.is_alphanumeric()).any(|p| p.starts_with(x.as_str())) { 2.0 } else if x.len() > 2 && (u.contains(x.as_str()) || t.contains(x.as_str())) { 0.5 } else { return None }; } Some(s / w.len() as f64)
}
#[cfg(test)]
mod tests {
    use super::*;
    fn dir(n: &str) -> PathBuf { let d = std::env::temp_dir().join(format!("al-{n}-{}", std::process::id())); let _ = fs::remove_dir_all(&d); d }
    #[test] fn visits_and_hints() {
        let d = dir("v"); let mut l = Library::open(&d).unwrap(); let day = 86400;
        for i in 0..5 { l.visit(day * i, "https://www.github.com/", "GitHub").unwrap(); } l.visit(day * 5, "https://gitlab.com/x", "").unwrap(); l.visit(day * 5 + 1, "https://gitlab.com/x", "Git\tLab").unwrap(); l.visit(day * 5 + 2, "about:blank", "").unwrap();
        let mut l = Library::open(&d).unwrap(); assert_eq!(l.hints("git", day * 6, 5)[0].url, "https://www.github.com/"); assert_eq!(l.hints("git lab", day * 6, 5)[0].title, "Git Lab"); assert_eq!(l.history("", 99).len(), 6); assert_eq!(l.history("gitlab", 99).len(), 1); assert!(l.hints("zebra", 0, 5).is_empty());
        assert_eq!(l.often(day * 6, 3)[0].url, "https://www.github.com/"); l.clear(day * 4).unwrap(); assert_eq!(l.history("", 99).len(), 4); l.forget("https://www.github.com/").unwrap(); assert!(Library::open(&d).unwrap().visits.is_empty()); fs::remove_dir_all(d).unwrap();
    }
    #[test] fn marks_travel() {
        let d = dir("m"); let mut l = Library::open(&d).unwrap(); l.mark(Mark { url: "https://a.example/?x=1&y=2".into(), title: "A <b> & \"c\"".into(), folder: "Work".into(), time: 5 }).unwrap(); l.mark(Mark { url: "https://b.example/".into(), title: "B".into(), folder: "".into(), time: 6 }).unwrap(); let h = l.export();
        let e = dir("n"); let mut m = Library::open(&e).unwrap(); assert_eq!(m.import(&h, 9).unwrap(), 2); assert_eq!(m.import(&h, 9).unwrap(), 0); let a = m.marks().iter().find(|x| x.folder == "Work").unwrap(); assert_eq!((a.url.as_str(), a.title.as_str()), ("https://a.example/?x=1&y=2", "A <b> & \"c\"")); m.import("<a href=\"https://c.example\">é</a><", 1).unwrap(); m.unmark("https://c.example").unwrap(); assert_eq!(Library::open(&e).unwrap().marks().len(), 2); fs::remove_dir_all(d).unwrap(); fs::remove_dir_all(e).unwrap();
    }
}
