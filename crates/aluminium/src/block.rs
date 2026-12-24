//! Reads the filter lists that ad blockers share (EasyList and friends) and says what to stop and what to hide.
//! Rules are found by a word they contain, so a page with hundreds of parts is checked against 140,000 rules in no time.
use std::collections::{HashMap, HashSet};

pub const DOCUMENT: u16 = 1; pub const SUBDOCUMENT: u16 = 2; pub const SCRIPT: u16 = 4; pub const IMAGE: u16 = 8; pub const STYLE: u16 = 16; pub const XHR: u16 = 32;
pub const FONT: u16 = 64; pub const MEDIA: u16 = 128; pub const PING: u16 = 256; pub const POPUP: u16 = 512; pub const OTHER: u16 = 1024;
/// What a rule without a type covers: every part of a page, but neither the page itself nor new windows.
const PARTS: u16 = SUBDOCUMENT | SCRIPT | IMAGE | STYLE | XHR | FONT | MEDIA | PING | OTHER;

fn hash(s: &[u8]) -> u64 { s.iter().fold(0xcbf29ce484222325, |h, b| (h ^ *b as u64).wrapping_mul(0x100000001b3)) }
fn word(b: u8) -> bool { b.is_ascii_alphanumeric() || b == b'%' }
/// "a.b.example.com" gives itself, "b.example.com", "example.com" and "com".
fn parents(h: &str) -> impl Iterator<Item = &str> { std::iter::successors((!h.is_empty()).then_some(h), |h| h.split_once('.').map(|x| x.1)) }
pub fn host(url: &str) -> &str {
    let r = url.split_once("://").map_or("", |x| x.1); let r = &r[..r.find(['/', '?', '#']).unwrap_or(r.len())]; let r = r.rsplit_once('@').map_or(r, |x| x.1);
    if r.starts_with('[') { &r[..r.find(']').map_or(r.len(), |i| i + 1)] } else { r.split(':').next().unwrap_or("") }
}
/// The part of a host that one owner holds: "news.bbc.co.uk" is "bbc.co.uk".
pub fn site(h: &str) -> &str {
    if h.starts_with('[') || h.bytes().all(|b| b.is_ascii_digit() || b == b'.') { return h; }
    let p: Vec<_> = h.rmatch_indices('.').map(|x| x.0).collect(); let two = |n: usize| p.get(n).map_or(h, |i| &h[i + 1..]);
    let last = p.first().map_or("", |i| &h[i + 1..]); let second = p.first().map_or("", |i| { let a = &h[..*i]; &a[a.rfind('.').map_or(0, |j| j + 1)..] });
    if last.len() == 2 && (matches!(second, "co" | "ac" | "or" | "ne" | "go" | "gv" | "me" | "ltd" | "plc" | "sch" | "com" | "net" | "org" | "gov" | "edu" | "gob" | "gouv")) && p.len() > 1 { two(2) } else { two(1) }
}

struct Rule { text: Box<str>, types: u16, third: Option<bool>, start: bool, domain: bool, end: bool, on: Box<[u64]>, off: Box<[u64]>, strong: bool }
impl Rule {
    fn applies(&self, q: &Ask) -> bool {
        self.types & q.kind != 0 && self.third.is_none_or(|t| t == q.third) && (self.on.is_empty() || q.page.iter().any(|h| self.on.contains(h))) && !q.page.iter().any(|h| self.off.contains(h)) && self.fits(q)
    }
    fn fits(&self, q: &Ask) -> bool {
        let (t, u) = (self.text.as_bytes(), q.low.as_bytes());
        if self.domain { let s = q.at; // The name may start at the host or after any dot in it.
            return (s..s + q.host).filter(|i| *i == s || u[i - 1] == b'.').any(|i| wild(t, &u[i..], self.end)); }
        if self.start { return wild(t, u, self.end); }
        if !t.contains(&b'*') && !t.contains(&b'^') && !self.end { return q.low.contains(&*self.text); }
        (0..u.len()).any(|i| wild(t, &u[i..], self.end))
    }
}
/// `*` stands for anything and `^` for a separator or the end.
fn wild(t: &[u8], u: &[u8], end: bool) -> bool {
    let (mut i, mut j, mut back) = (0, 0, None::<(usize, usize)>);
    loop {
        if i == t.len() { if !end || j == u.len() { return true; } }
        else if t[i] == b'*' { back = Some((i + 1, j)); i += 1; continue; }
        else if j < u.len() && (t[i] == u[j] || t[i] == b'^' && !(u[j].is_ascii_alphanumeric() || matches!(u[j], b'_' | b'-' | b'.' | b'%'))) { i += 1; j += 1; continue; }
        else if j == u.len() && t[i..].iter().all(|b| matches!(b, b'^' | b'*')) { return true; }
        match back { Some((a, b)) if b < u.len() => { i = a; j = b + 1; back = Some((a, b + 1)); } _ => return false }
    }
}
struct Ask { low: String, at: usize, host: usize, page: Vec<u64>, third: bool, kind: u16 }

#[derive(Default)]
struct Set { hosts: HashSet<u64>, by: HashMap<u64, Vec<u32>>, all: Vec<u32>, rules: Vec<Rule> }
impl Set {
    fn add(&mut self, r: Rule) {
        let t = r.text.as_bytes();
        if r.domain && r.types == PARTS && r.third.is_none() && r.on.is_empty() && r.off.is_empty() && t.last() == Some(&b'^') && t[..t.len() - 1].iter().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'-')) { self.hosts.insert(hash(&t[..t.len() - 1])); return; }
        // The rarest looking whole word: the longest one that surely ends where the rule says.
        let mut best: Option<&[u8]> = None; let mut i = 0;
        while i < t.len() { if !word(t[i]) { i += 1; continue; } let s = i; while i < t.len() && word(t[i]) { i += 1; }
            let left = if s == 0 { r.start || r.domain } else { t[s - 1] != b'*' }; let right = if i == t.len() { r.end } else { t[i] != b'*' };
            if left && right && i - s > 1 && best.is_none_or(|b| b.len() < i - s) && !matches!(&t[s..i], b"http" | b"https" | b"www" | b"com") { best = Some(&t[s..i]); } }
        let n = self.rules.len() as u32; match best { Some(b) => self.by.entry(hash(b)).or_default().push(n), None => self.all.push(n) } self.rules.push(r);
    }
    fn find(&self, q: &Ask) -> Option<&Rule> {
        let u = q.low.as_bytes(); let mut i = 0;
        while i < u.len() { if !word(u[i]) { i += 1; continue; } let s = i; while i < u.len() && word(u[i]) { i += 1; } if let Some(v) = self.by.get(&hash(&u[s..i])) { for n in v { let r = &self.rules[*n as usize]; if r.applies(q) { return Some(r); } } } }
        self.all.iter().map(|n| &self.rules[*n as usize]).find(|r| r.applies(q))
    }
    fn stops(&self, q: &Ask) -> bool { q.kind & PARTS != 0 && parents(&q.low[q.at..q.at + q.host]).any(|h| self.hosts.contains(&hash(h.as_bytes()))) || self.find(q).is_some() }
}

#[derive(Default)]
pub struct Shield { stop: Set, allow: Set, plain: HashSet<u64>, strong: Set,
    /// What to hide everywhere, by the class or id it needs, and the rest.
    named: HashMap<u64, Vec<Box<str>>>, wide: Vec<Box<str>>, here: HashMap<u64, Vec<(Box<str>, Box<[u64]>)>>, not: HashMap<u64, Vec<Box<str>>>, never: HashSet<Box<str>> }
impl Shield {
    pub fn read(&mut self, list: &str) { for l in list.lines() { self.line(l.trim()); } }
    fn line(&mut self, l: &str) {
        if l.is_empty() || l.starts_with(['!', '[']) { return; }
        if let Some(i) = l.find('#') { let r = &l[i..];
            if let Some(s) = r.strip_prefix("##") { return self.hide(&l[..i], s); }
            if let Some(s) = r.strip_prefix("#@#") { if i == 0 { self.never.insert(s.into()); } else { for d in l[..i].split(',') { self.not.entry(hash(d.as_bytes())).or_default().push(s.into()); } } return; }
            if r.starts_with("#?#") || r.starts_with("#$#") || r.starts_with("#@") { return; } }
        self.net(l);
    }
    fn hide(&mut self, on: &str, s: &str) {
        if s.starts_with(['+', '^']) || s.contains([':', '{', '}', '<']) && [":has-text(", ":matches", ":upward(", ":style(", ":remove(", ":xpath(", ":min-text", ":-abp", ":others(", ":watch-attr", "{", "}", "<"].iter().any(|x| s.contains(x)) { return; }
        if on.is_empty() {
            let n = s.strip_prefix(['.', '#']); let end = n.map(|n| n.find(|c: char| !(c.is_ascii_alphanumeric() || matches!(c, '-' | '_'))).unwrap_or(n.len())).unwrap_or(0);
            // "a.b > c" can only match where something has the class b.
            if end > 0 && !s.contains(',') { self.named.entry(hash(s[..end + 1].as_bytes())).or_default().push(s.into()); } else { self.wide.push(s.into()); } return;
        }
        let off: Box<[u64]> = on.split(',').filter_map(|d| d.strip_prefix('~')).map(|d| hash(d.as_bytes())).collect(); let mut any = false;
        for d in on.split(',').filter(|d| !d.starts_with('~') && !d.is_empty()) { any = true; self.here.entry(hash(d.as_bytes())).or_default().push((s.into(), off.clone())); }
        if !any { self.here.entry(0).or_default().push((s.into(), off)); }
    }
    fn net(&mut self, l: &str) {
        let (allow, l) = l.strip_prefix("@@").map_or((false, l), |x| (true, x)); if l.starts_with('/') && l.len() > 1 && (l.ends_with('/') || l.contains("/$")) && l.contains(['\\', '(', '[', '|']) { return; }
        let (body, opts) = match l.rfind('$') { Some(i) if l[i + 1..].starts_with(|c: char| c.is_ascii_alphabetic() || c == '~') && !l[i..].contains('/') => (&l[..i], &l[i + 1..]), _ => (l, "") };
        let (mut yes, mut no, mut third, mut on, mut off, mut strong, mut plain) = (0u16, 0u16, None, vec![], vec![], false, false);
        for o in opts.split(',').filter(|o| !o.is_empty()) {
            let (neg, n) = o.strip_prefix('~').map_or((false, o), |x| (true, x)); let (n, v) = n.split_once('=').unwrap_or((n, ""));
            let t = match n { "document" | "doc" => DOCUMENT, "subdocument" | "frame" => SUBDOCUMENT, "script" => SCRIPT, "image" | "background" => IMAGE, "stylesheet" | "css" => STYLE, "xmlhttprequest" | "xhr" | "websocket" => XHR, "font" => FONT, "media" => MEDIA, "ping" | "beacon" => PING, "popup" => POPUP, "other" | "object" => OTHER, _ => 0 };
            if t != 0 { if neg { no |= t } else { yes |= t } continue; }
            match n { "third-party" | "3p" => third = Some(!neg), "first-party" | "1p" => third = Some(neg), "important" => strong = true, "match-case" | "all" => {}, "generichide" | "ghide" | "elemhide" | "ehide" if allow => plain = true,
                "domain" | "from" => for d in v.split('|') { match d.strip_prefix('~') { Some(d) => off.push(hash(d.as_bytes())), None => on.push(hash(d.as_bytes())) } },
                _ => return } // An option this shield does not know: leaving the rule out is safer than half following it.
        }
        let (domain, b) = body.strip_prefix("||").map_or((false, body), |x| (true, x)); let (start, b) = if domain { (false, b) } else { b.strip_prefix('|').map_or((false, b), |x| (true, x)) }; let (end, b) = b.strip_suffix('|').map_or((false, b), |x| (true, x));
        let b = b.trim_matches('*').to_ascii_lowercase(); if b.is_empty() && on.is_empty() || !b.is_ascii() { return; }
        if plain { if domain { self.plain.insert(hash(b.trim_end_matches('^').split('/').next().unwrap_or("").as_bytes())); } if yes == 0 { return; } }
        let types = if yes != 0 { yes } else { PARTS & !no }; let r = Rule { text: b.into(), types, third, start, domain, end, on: on.into(), off: off.into(), strong };
        if allow { self.allow.add(r) } else if r.strong { self.strong.add(r) } else { self.stop.add(r) }
    }
    fn ask(url: &str, page: &str, kind: u16) -> Ask { let low = url.to_ascii_lowercase(); let h = host(&low); let (at, n) = (if h.is_empty() { 0 } else { h.as_ptr() as usize - low.as_ptr() as usize }, h.len()); let p = host(page).to_ascii_lowercase(); let third = site(h) != site(&p);
        Ask { at, host: n, third, kind, page: parents(&p).map(|x| hash(x.as_bytes())).collect(), low } }
    /// Whether a part of `page` must not load.
    pub fn stops(&self, url: &str, page: &str, kind: u16) -> bool {
        if !url.starts_with("http") && !url.starts_with("ws") { return false; } let q = Self::ask(url, page, kind);
        if self.strong.stops(&q) { return true; } if !self.stop.stops(&q) || self.allow.stops(&q) { return false; }
        // A page that the lists let through as a whole.
        let p = Self::ask(page, page, DOCUMENT); kind & DOCUMENT != 0 || self.allow.find(&p).is_none()
    }
    fn free(&self, h: &str) -> (HashSet<&str>, Vec<u64>) { let hs: Vec<_> = parents(h).map(|x| hash(x.as_bytes())).collect(); (hs.iter().filter_map(|x| self.not.get(x)).flatten().map(|s| &**s).chain(self.never.iter().map(|s| &**s)).collect(), hs) }
    /// The style sheet for a page: what its own rules hide, and what is hidden everywhere without needing a name.
    pub fn sheet(&self, page: &str) -> String {
        let h = host(page).to_ascii_lowercase(); let (free, hs) = self.free(&h); let mut o = String::new(); let mut put = |s: &str| if !free.contains(s) { o.push_str(s); o.push_str("{display:none!important}\n"); };
        for (s, off) in hs.iter().chain([&0]).filter_map(|x| self.here.get(x)).flatten() { if !off.iter().any(|x| hs.contains(x)) { put(s); } }
        if !hs.iter().any(|x| self.plain.contains(x)) { for s in &self.wide { put(s); } } o
    }
    /// The same for the classes (".x") and ids ("#x") that were seen in the page.
    pub fn named(&self, page: &str, names: &[String]) -> String {
        let h = host(page).to_ascii_lowercase(); let (free, hs) = self.free(&h); if hs.iter().any(|x| self.plain.contains(x)) { return String::new(); }
        names.iter().filter_map(|n| self.named.get(&hash(n.as_bytes()))).flatten().filter(|s| !free.contains(&***s)).fold(String::new(), |mut o, s| { o.push_str(s); o.push_str("{display:none!important}\n"); o })
    }
    pub fn size(&self) -> usize { self.stop.hosts.len() + self.stop.rules.len() + self.strong.hosts.len() + self.strong.rules.len() + self.named.values().map(Vec::len).sum::<usize>() + self.wide.len() + self.here.values().map(Vec::len).sum::<usize>() }
}
/// What a part of a page is, from what the page says it wants and the address.
pub fn kind(url: &str, accept: &str, dest: &str, main: bool) -> u16 {
    if main { return DOCUMENT; }
    match dest { "script" | "worker" | "serviceworker" | "sharedworker" => return SCRIPT, "image" => return IMAGE, "style" => return STYLE, "font" => return FONT, "video" | "audio" | "track" => return MEDIA, "iframe" | "frame" => return SUBDOCUMENT, "empty" => return XHR, _ => {} }
    if accept.starts_with("text/css") { return STYLE; } if accept.starts_with("image/") { return IMAGE; } if accept.starts_with("text/html") { return SUBDOCUMENT; }
    let p = url.split(['?', '#']).next().unwrap_or(""); let p = p.rsplit('/').next().unwrap_or(""); match p.rsplit_once('.').map_or("", |x| x.1).to_ascii_lowercase().as_str() { "js" | "mjs" => SCRIPT, "css" => STYLE, "woff" | "woff2" | "ttf" | "otf" => FONT, "png" | "jpg" | "jpeg" | "gif" | "webp" | "svg" | "avif" | "ico" => IMAGE, "mp4" | "webm" | "mp3" | "m4a" | "ogg" | "m3u8" | "ts" => MEDIA, "json" => XHR, _ => SCRIPT | XHR | MEDIA | PING | OTHER }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn s(l: &str) -> Shield { let mut s = Shield::default(); s.read(l); s }
    #[test] fn rules() {
        let x = s("||ads.example^\n||track.example^$third-party\n/banner/*/img^\n|https://start.example/x\n.gif|\n||cdn.example/lib.js$script,domain=news.example|~sport.news.example\n@@||ads.example/ok.js\n||pop.example^$popup\n||must.example^$important\n@@||must.example^\n||odd.example^$csp=script-src\n||whole.example^\n@@||friend.example^$document\n");
        let p = "https://news.example/a"; let t = |u: &str, k| x.stops(u, p, k);
        assert!(t("https://ads.example/a.js", SCRIPT)); assert!(t("https://eu.ads.example:443/a", IMAGE)); assert!(!t("https://notads.example/a.js", SCRIPT)); assert!(!t("https://ads.example.org/a.js", SCRIPT)); assert!(!t("https://ads.example/ok.js", SCRIPT));
        assert!(t("https://track.example/p", XHR)); assert!(!x.stops("https://a.track.example/p", "https://track.example/", XHR));
        assert!(t("https://z.example/banner/12/img?x", IMAGE)); assert!(t("https://z.example/banner/12/img", IMAGE)); assert!(!t("https://z.example/banner/12/imgs", IMAGE));
        assert!(t("https://start.example/x1", IMAGE)); assert!(!t("https://q.example/?u=https://start.example/x1", IMAGE)); assert!(t("https://z.example/a.gif", IMAGE)); assert!(!t("https://z.example/a.gif?1", IMAGE));
        assert!(t("https://cdn.example/lib.js", SCRIPT)); assert!(!t("https://cdn.example/lib.js", IMAGE)); assert!(!x.stops("https://cdn.example/lib.js", "https://sport.news.example/", SCRIPT)); assert!(!x.stops("https://cdn.example/lib.js", "https://other.example/", SCRIPT));
        assert!(t("https://pop.example/", POPUP)); assert!(!t("https://pop.example/x.js", SCRIPT)); assert!(t("https://must.example/x.js", SCRIPT)); assert!(!t("https://odd.example/x.js", SCRIPT)); assert!(!t("https://whole.example/", DOCUMENT)); assert!(!x.stops("https://ads.example/a.js", "https://friend.example/", SCRIPT)); assert!(!t("data:image/png,ads.example", IMAGE));
    }
    #[test] fn hiding() {
        let x = s("##.ad-box\n###top_ad > div\n##div[id^=\"ad-\"]\nnews.example##.promo\nnews.example,~sport.news.example##.x\n#@#.never\n##.never\nfree.example#@#.ad-box\n@@||calm.example^$generichide\nnews.example#?#div:has-text(Ad)\n##a:has-text(x)\n");
        let a = x.sheet("https://www.news.example/"); assert!(a.contains(".promo{") && a.contains(".x{") && a.contains("ad-") && !a.contains("has-text")); assert!(!x.sheet("https://sport.news.example/").contains(".x{")); assert!(!x.sheet("https://calm.example/").contains("ad-"));
        let n = |p: &str, n: &[&str]| x.named(p, &n.iter().map(|s| s.to_string()).collect::<Vec<_>>()); assert_eq!(n("https://a.example/", &[".ad-box", "#top_ad", ".fine"]).lines().count(), 2); assert_eq!(n("https://free.example/", &[".ad-box"]), ""); assert_eq!(n("https://a.example/", &[".never"]), ""); assert_eq!(n("https://calm.example/", &[".ad-box"]), "");
    }
    #[test] fn sites() { for (a, b) in [("www.bbc.co.uk", "bbc.co.uk"), ("a.b.example.com", "example.com"), ("example.com", "example.com"), ("x.com.br", "x.com.br"), ("localhost", "localhost"), ("10.0.0.1", "10.0.0.1"), ("a.t.co", "t.co")] { assert_eq!(site(a), b, "{a}"); } assert_eq!(host("https://u:p@Ex.com:81/x@y"), "Ex.com"); assert_eq!(host("about:blank"), ""); }
    #[test] fn the_real_lists() {
        let d = concat!(env!("CARGO_MANIFEST_DIR"), "/../../android/aluminium/src/main/assets/lists/"); let mut x = Shield::default(); let t = std::time::Instant::now(); for l in ["easylist", "easyprivacy", "cookies"] { x.read(&std::fs::read_to_string(format!("{d}{l}.txt")).unwrap()); } let read = t.elapsed(); assert!(x.size() > 150_000, "{}", x.size());
        let p = "https://www.theguardian.com/international"; for (u, k, stop) in [("https://securepubads.g.doubleclick.net/tag/js/gpt.js", SCRIPT, true), ("https://www.google-analytics.com/analytics.js", SCRIPT, true), ("https://www.googletagmanager.com/gtm.js?id=GTM-1", SCRIPT, true), ("https://i.guim.co.uk/img/media/1.jpg", IMAGE, false), ("https://upload.wikimedia.org/a.png", IMAGE, false), ("https://code.jquery.com/jquery-3.7.1.min.js", SCRIPT, false), ("https://fonts.gstatic.com/s/a.woff2", FONT, false), ("https://static.criteo.net/js/ld/ld.js", SCRIPT, true)] { assert_eq!(x.stops(u, p, k), stop, "{u}"); }
        let t = std::time::Instant::now(); for i in 0..2000 { x.stops(&format!("https://cdn{i}.example.com/assets/js/main-{i}.bundle.min.js?v={i}&u=https%3A%2F%2Fa.b"), p, SCRIPT); } println!("read in {read:?}, 2000 questions in {:?}, sheet {} bytes, {} rules", t.elapsed(), x.sheet(p).len(), x.size());
    }
}
