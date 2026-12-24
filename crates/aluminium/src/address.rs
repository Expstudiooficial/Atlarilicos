//! What people type, and how addresses are cleaned and shown.
use crate::block::host;

/// Characters that may stand in a question to a website.
fn code(s: &str) -> String { s.bytes().fold(String::new(), |mut o, b| { if b.is_ascii_alphanumeric() || b"-_.~".contains(&b) { o.push(b as char) } else if b == b' ' { o.push('+') } else { o.push_str(&format!("%{b:02X}")) } o }) }
/// Short cuts: "!yt cats" or "yt cats" asks that site directly.
const ASK: &[(&str, &str, &str)] = &[("yt", "YouTube", "https://m.youtube.com/results?search_query={}"), ("w", "Wikipedia", "https://en.wikipedia.org/w/index.php?search={}"), ("g", "Google", "https://www.google.com/search?q={}"), ("d", "DuckDuckGo", "https://duckduckgo.com/?q={}"), ("maps", "Maps", "https://www.google.com/maps/search/{}"), ("osm", "OpenStreetMap", "https://www.openstreetmap.org/search?query={}"),
    ("gh", "GitHub", "https://github.com/search?q={}"), ("a", "Amazon", "https://www.amazon.com/s?k={}"), ("e", "eBay", "https://www.ebay.com/sch/i.html?_nkw={}"), ("r", "Reddit", "https://www.reddit.com/search/?q={}"), ("so", "Stack Overflow", "https://stackoverflow.com/search?q={}"), ("i", "Pictures", "https://duckduckgo.com/?iax=images&ia=images&q={}"), ("imdb", "IMDb", "https://www.imdb.com/find?q={}"), ("mw", "MakerWorld", "https://makerworld.com/en/search/models?keyword={}"), ("tr", "Translate", "https://translate.google.com/?sl=auto&text={}")];
const ENGINES: &[(&str, &str)] = &[("duckduckgo", "https://duckduckgo.com/?q={}"), ("google", "https://www.google.com/search?q={}"), ("brave", "https://search.brave.com/search?q={}"), ("startpage", "https://www.startpage.com/do/search?q={}"), ("bing", "https://www.bing.com/search?q={}"), ("ecosia", "https://www.ecosia.org/search?q={}"), ("qwant", "https://www.qwant.com/?q={}")];
pub fn search(q: &str, engine: &str, own: &str) -> String { let t = if engine == "custom" && own.starts_with("http") { own } else { ENGINES.iter().find(|e| e.0 == engine).unwrap_or(&ENGINES[0]).1 }; if t.contains("{}") { t.replace("{}", &code(q)) } else { format!("{t}{}", code(q)) } }
fn looks_like_address(t: &str) -> bool {
    if t.contains(char::is_whitespace) || t.contains('"') { return false; } let h = host(&format!("x://{t}")).to_string(); if h == "localhost" || h.starts_with('[') { return true; }
    let p: Vec<_> = h.split('.').collect(); if p.len() == 4 && p.iter().all(|x| x.parse::<u8>().is_ok()) { return true; }
    p.len() > 1 && p.iter().all(|x| !x.is_empty() && x.chars().all(|c| c.is_alphanumeric() || c == '-')) && p.last().is_some_and(|x| x.chars().count() > 1 && x.chars().all(char::is_alphabetic) || x.starts_with("xn--"))
}
pub fn go(typed: &str, engine: &str, own: &str) -> String {
    let t = typed.trim(); let low = t.to_lowercase(); if ["http://", "https://", "about:", "view-source:", "file:", "content:"].iter().any(|s| low.starts_with(s)) { return t.replace(' ', "%20"); }
    if let Some((k, q)) = t.split_once(' ') { let (bang, k) = k.strip_prefix('!').map_or((false, k), |k| (true, k)); if let Some(a) = ASK.iter().find(|a| a.0 == k.to_lowercase()) { if bang || a.0.len() > 1 { return a.2.replace("{}", &code(q.trim())); } } }
    if looks_like_address(t) { let near = { let h = host(&format!("x://{t}")).to_string(); h == "localhost" || h.starts_with("192.168.") || h.starts_with("10.") || h.starts_with("127.") }; return format!("{}://{t}", if near { "http" } else { "https" }); }
    search(t, engine, own)
}
/// The name of the site a short cut would ask, to show while typing.
pub fn shortcut(typed: &str) -> Option<&'static str> { let (k, _) = typed.trim_start().split_once(' ')?; let (bang, k) = k.strip_prefix('!').map_or((false, k), |k| (true, k)); ASK.iter().find(|a| a.0 == k.to_lowercase() && (bang || a.0.len() > 1)).map(|a| a.1) }

/// Marks that only say who sent you. Pages work the same without them.
pub fn clean(url: &str) -> String {
    let (u, frag) = url.split_once('#').map_or((url, None), |(a, b)| (a, Some(b))); let Some((base, q)) = u.split_once('?') else { return url.into() };
    let drop = |k: &str| { let k = k.to_ascii_lowercase(); k.starts_with("utm_") || k.starts_with("hsa_") || k.starts_with("pk_") || k.starts_with("mtm_") || matches!(k.as_str(), "fbclid" | "gclid" | "dclid" | "gbraid" | "wbraid" | "msclkid" | "yclid" | "twclid" | "ttclid" | "igshid" | "igsh" | "mc_cid" | "mc_eid" | "_hsenc" | "_hsmi" | "mkt_tok" | "oly_enc_id" | "oly_anon_id" | "vero_id" | "wickedid" | "srsltid" | "ref_src" | "ref_url" | "li_fat_id" | "epik" | "_openstat" | "s_cid" | "rb_clickid") };
    let keep: Vec<_> = q.split('&').filter(|p| !drop(p.split('=').next().unwrap_or(""))).collect(); if keep.len() == q.split('&').count() { return url.into(); }
    let mut o = base.to_string(); if !keep.is_empty() { o.push('?'); o.push_str(&keep.join("&")); } if let Some(f) = frag { o.push('#'); o.push_str(f); } o
}
/// The https form of an http address, for sites that are out on the internet.
pub fn upgrade(url: &str) -> Option<String> { let r = url.strip_prefix("http://")?; let h = host(url); if !h.contains('.') || h.bytes().all(|b| b.is_ascii_digit() || b == b'.') || h.ends_with(".local") || h.ends_with(".lan") || h.ends_with(".onion") || r[..r.find('/').unwrap_or(r.len())].contains(':') { None } else { Some(format!("https://{r}")) } }
/// A short name for the address field: the host without "www.".
pub fn short(url: &str) -> String { let h = host(url); if h.is_empty() { url.chars().take(80).collect() } else { h.strip_prefix("www.").or(h.strip_prefix("m.").filter(|x| x.contains('.'))).unwrap_or(h).to_string() } }

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn typed() {
        for (t, u) in [("example.com", "https://example.com"), ("Example.com/a b", "https://duckduckgo.com/?q=Example.com%2Fa+b"), ("cute cats", "https://duckduckgo.com/?q=cute+cats"), ("localhost:3000", "http://localhost:3000"), ("192.168.1.1", "http://192.168.1.1"), ("8.8.8.8", "https://8.8.8.8"), ("http://a.b/c", "http://a.b/c"), ("3.14", "https://duckduckgo.com/?q=3.14"), ("what.", "https://duckduckgo.com/?q=what."), ("!w Rust", "https://en.wikipedia.org/w/index.php?search=Rust"), ("yt lofi", "https://m.youtube.com/results?search_query=lofi"), ("a book", "https://duckduckgo.com/?q=a+book"), ("ñandú.es", "https://ñandú.es"), ("c++", "https://duckduckgo.com/?q=c%2B%2B")] { assert_eq!(go(t, "duckduckgo", ""), u, "{t}"); }
        assert_eq!(search("x", "custom", "https://s.example/?q={}&l=en"), "https://s.example/?q=x&l=en"); assert_eq!(shortcut("yt "), Some("YouTube")); assert_eq!(shortcut("a "), None);
    }
    #[test] fn cleaning() { assert_eq!(clean("https://a.b/x?utm_source=q&id=3&fbclid=9#top"), "https://a.b/x?id=3#top"); assert_eq!(clean("https://a.b/x?gclid=1"), "https://a.b/x"); assert_eq!(clean("https://a.b/x?a=1&&b=2"), "https://a.b/x?a=1&&b=2"); assert_eq!(upgrade("http://a.example/x"), Some("https://a.example/x".into())); for u in ["http://10.0.0.2/", "http://nas.local/", "http://a.example:8080/", "https://a.example/"] { assert_eq!(upgrade(u), None); } assert_eq!(short("https://www.example.com/a"), "example.com"); assert_eq!(short("https://m.youtube.com/"), "youtube.com"); }
}
