//! Scripts of the user's own, in the form Greasemonkey made common.
use serde::Serialize;
#[derive(Serialize, Debug, PartialEq, Default)] pub struct About { pub name: String, pub about: String, pub on: Vec<String>, pub off: Vec<String>, pub start: bool }
pub fn about(code: &str) -> About {
    let mut a = About { name: "My script".into(), ..Default::default() }; let mut inside = false;
    for l in code.lines() { let l = l.trim().trim_start_matches('/').trim(); if l == "==UserScript==" { inside = true; } else if l == "==/UserScript==" { break; } else if inside { let Some(l) = l.strip_prefix('@') else { continue }; let (k, v) = l.split_once(char::is_whitespace).unwrap_or((l, "")); let v = v.trim().to_string(); match k { "name" => a.name = v, "description" => a.about = v, "match" | "include" => a.on.push(v), "exclude" | "exclude-match" => a.off.push(v), "run-at" => a.start = v == "document-start", _ => {} } } }
    if a.on.is_empty() { a.on.push("*".into()); } a
}
fn glob(p: &[u8], t: &[u8]) -> bool { let (mut i, mut j, mut back) = (0, 0, None); loop { if i < p.len() && p[i] == b'*' { back = Some((i + 1, j)); i += 1; } else if i < p.len() && j < t.len() && p[i] == t[j] { i += 1; j += 1; } else if i == p.len() && j == t.len() { return true; } else { match back { Some((a, b)) if b < t.len() => { i = a; j = b + 1; back = Some((a, b + 1)); } _ => return false } } } }
/// "*://*.example.com/*" also covers example.com itself.
fn covers(p: &str, url: &str) -> bool { if p == "<all_urls>" || p == "*" { return url.starts_with("http"); } let u = url.split('#').next().unwrap_or(""); glob(p.as_bytes(), u.as_bytes()) || p.contains("://*.") && glob(p.replacen("://*.", "://", 1).as_bytes(), u.as_bytes()) }
pub fn runs(a: &About, url: &str) -> bool { a.on.iter().any(|p| covers(p, url)) && !a.off.iter().any(|p| covers(p, url)) }
#[cfg(test)]
mod tests { use super::*; #[test] fn heads() {
    let a = about("// ==UserScript==\n// @name  Big text\n// @match *://*.example.com/*\n// @exclude https://example.com/no*\n// @run-at document-start\n// ==/UserScript==\nalert(1)"); assert_eq!((a.name.as_str(), a.start), ("Big text", true));
    assert!(runs(&a, "https://example.com/x")); assert!(runs(&a, "http://www.example.com/")); assert!(!runs(&a, "https://example.com/no/1")); assert!(!runs(&a, "https://example.org/")); assert!(runs(&about("x"), "https://a.b/")); } }
