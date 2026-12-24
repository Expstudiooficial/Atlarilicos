//! Phone numbers: which ones are the same, and how they are written for people.
use serde::{Deserialize, Serialize};

/// Only what a phone dials: digits, a leading plus, and the signs a keypad has.
pub fn bare(n: &str) -> String {
    let mut o = String::new();
    for c in n.chars() { match c { '+' if o.is_empty() => o.push('+'), '*' | '#' | ',' | ';' => o.push(c), c if c.is_numeric() => if let Some(d) = c.to_digit(10).or_else(|| foreign(c)) { o.push((b'0' + d as u8) as char) }, _ => {} } }
    if let Some(r) = o.strip_prefix("00") && r.len() > 6 { return format!("+{r}"); } o
}
/// Digits of other scripts, such as Arabic or Devanagari ones. Every block starts with its zero.
fn foreign(c: char) -> Option<u32> { let u = c as u32; [0x660, 0x6f0, 0x966, 0x9e6, 0xa66, 0xae6, 0xb66, 0xbe6, 0xc66, 0xce6, 0xd66, 0xe50, 0xed0, 0x1040, 0xff10].into_iter().find(|z| (*z..z + 10).contains(&u)).map(|z| u - z) }

/// The same person, whether saved as 0171 2345678 or +49 171 2345678. Short numbers such as 112 must be equal.
pub fn same(a: &str, b: &str) -> bool {
    let (a, b) = (bare(a), bare(b)); if a.is_empty() || b.is_empty() { return false; } if a == b { return true; } if a.contains(['*', '#']) || b.contains(['*', '#']) { return false; }
    let (pa, pb) = (a.starts_with('+'), b.starts_with('+')); if pa && pb { return false; }
    let t = |s: &str| s.trim_start_matches('+').trim_start_matches('0').to_string(); let (x, y) = (t(&a), t(&b)); if !pa && !pb { return x == y && x.len() >= 7; }
    // One has its country in front, the other does not. What is left over has to look like a country, which has 1 to 3 digits.
    let (long, short) = if pa { (x, y) } else { (y, x) }; short.len() >= 7 && long.len() > short.len() && long.len() - short.len() <= 3 && long.ends_with(&short) || short.len() >= 9 && long == short
}
/// Groups that are easy to read. The phone's own rules are better where it knows the country; this is for the rest.
pub fn pretty(n: &str) -> String {
    let b = bare(n); if b.len() < 7 || b.contains(['*', '#', ',', ';']) { return b; } let (head, rest) = if b.starts_with('+') { b.split_at(3.min(b.len())) } else { b.split_at(0) };
    let mut o = String::from(head); let k: Vec<char> = rest.chars().collect(); let mut i = 0; while i < k.len() { let left = k.len() - i; let n = if left == 4 || left == 2 { left } else { 3.min(left) }; if !o.is_empty() { o.push(' '); } o.extend(&k[i..i + n]); i += n; } o
}

#[derive(Deserialize, Clone, Debug, Default)]
pub struct Person { pub id: i64, pub name: String, #[serde(default)] pub numbers: Vec<String>, #[serde(default)] pub mails: Vec<String>, #[serde(default)] pub more: String, #[serde(default)] pub often: i64, #[serde(default)] pub star: bool }
#[derive(Serialize, Clone, Debug, PartialEq)]
pub struct Hit { pub id: i64, pub number: Option<usize>, pub from: usize, pub to: usize, pub score: i64 }

fn key(c: char) -> char { match c { 'a'..='c' => '2', 'd'..='f' => '3', 'g'..='i' => '4', 'j'..='l' => '5', 'm'..='o' => '6', 'p'..='s' => '7', 't'..='v' => '8', 'w'..='z' => '9', '0'..='9' => c, _ => ' ' } }
/// Letters without their accents, one for one, so places in the text stay the same.
pub fn plain(c: char) -> char {
    match c.to_lowercase().next().unwrap_or(c) {
        'à'..='å' | 'ā' | 'ă' | 'ą' => 'a', 'ç' | 'ć' | 'č' | 'ĉ' | 'ċ' => 'c', 'ď' | 'đ' | 'ð' => 'd', 'è'..='ë' | 'ē' | 'ĕ' | 'ė' | 'ę' | 'ě' => 'e', 'ĝ' | 'ğ' | 'ġ' | 'ģ' => 'g', 'ì'..='ï' | 'ī' | 'į' | 'ı' => 'i', 'ł' | 'ľ' | 'ĺ' | 'ļ' => 'l',
        'ñ' | 'ń' | 'ň' | 'ņ' => 'n', 'ò'..='ö' | 'ø' | 'ō' | 'ő' => 'o', 'ŕ' | 'ř' => 'r', 'ś' | 'š' | 'ş' | 'ș' | 'ß' => 's', 'ť' | 'ţ' | 'ț' => 't', 'ù'..='ü' | 'ū' | 'ů' | 'ű' | 'ų' => 'u', 'ý' | 'ÿ' => 'y', 'ź' | 'ż' | 'ž' => 'z', x => x }
}
/// Finds people while someone types, by name on the number keys (5646 is "John"), by first letters, by number, or by words.
pub fn find(people: &[Person], q: &str) -> Vec<Hit> {
    let q = q.trim(); if q.is_empty() { return vec![]; } let digits = q.chars().all(|c| c.is_ascii_digit() || "+*# -()".contains(c)); let want: Vec<char> = if digits { bare(q).chars().collect() } else { q.chars().map(plain).collect() }; if want.is_empty() { return vec![]; }
    let words: Vec<Vec<char>> = q.split_whitespace().map(|w| w.chars().map(plain).collect()).collect(); let mut o = Vec::new();
    for p in people {
        let n: Vec<char> = p.name.chars().map(plain).collect(); let t: Vec<char> = if digits { n.iter().map(|c| key(*c)).collect() } else { n.clone() };
        let start = |i: usize| i == 0 || !n[i - 1].is_alphanumeric(); let bonus = p.often.min(200) + if p.star { 150 } else { 0 }; let mut best: Option<Hit> = None;
        let mut take = |h: Hit| if best.as_ref().is_none_or(|b| h.score > b.score) { best = Some(h) };
        if t.len() >= want.len() { for i in 0..=t.len() - want.len() { if t[i..i + want.len()] == want[..] { let s = if i == 0 { 1000 } else if start(i) { 900 } else if digits { continue } else { 400 }; take(Hit { id: p.id, number: None, from: i, to: i + want.len(), score: s + bonus }); if i == 0 { break; } } } }
        // First letters: 56 or "js" finds "John Smith".
        if want.len() >= 2 { let heads: Vec<usize> = (0..t.len()).filter(|i| start(*i) && n[*i].is_alphanumeric()).collect(); if heads.len() >= want.len() && heads.iter().zip(&want).all(|(i, w)| t[*i] == *w) { take(Hit { id: p.id, number: None, from: 0, to: 1, score: 700 + bonus }); } }
        if digits { let d: String = want.iter().collect(); let short = d.trim_start_matches('0'); for (k, m) in p.numbers.iter().enumerate() { let b = bare(m); if let Some(i) = b.find(&d).or_else(|| if short.len() >= 3 { b.find(short) } else { None }) { take(Hit { id: p.id, number: Some(k), from: i, to: i + d.len(), score: if i <= 1 { 800 } else { 500 } + bonus }); break; } } }
        else if !words.is_empty() { let all: String = format!("{} {} {}", p.name, p.mails.join(" "), p.more).chars().map(plain).collect(); if words.iter().all(|w| all.contains(&w.iter().collect::<String>())) { take(Hit { id: p.id, number: None, from: 0, to: 0, score: 300 + bonus }); } }
        o.extend(best);
    }
    o.sort_by(|a, b| b.score.cmp(&a.score).then_with(|| { let n = |i: i64| people.iter().find(|p| p.id == i).map(|p| p.name.to_lowercase()); n(a.id).cmp(&n(b.id)) })); o
}
/// Entries that are most likely the same person: the same number, the same address, or the same full name.
pub fn twins(people: &[Person]) -> Vec<Vec<i64>> {
    let mut up: Vec<usize> = (0..people.len()).collect(); fn root(u: &mut [usize], mut i: usize) -> usize { while u[i] != i { u[i] = u[u[i]]; i = u[i]; } i }
    let mut seen = std::collections::HashMap::<String, Vec<usize>>::new();
    for (i, p) in people.iter().enumerate() {
        let mut keys: Vec<String> = p.mails.iter().map(|m| format!("m{}", m.trim().to_lowercase())).collect(); let mut w: Vec<String> = p.name.split_whitespace().map(|w| w.chars().map(plain).filter(|c| c.is_alphanumeric()).collect()).filter(|w: &String| !w.is_empty()).collect(); w.sort(); if w.len() >= 2 { keys.push(format!("n{}", w.join(" "))); }
        for n in &p.numbers { let b = bare(n); if b.len() >= 7 { keys.push(format!("t{}", &b[b.len() - 7..])); } }
        for k in keys { let l = seen.entry(k.clone()).or_default(); for &j in l.iter() { if !k.starts_with('t') || people[j].numbers.iter().any(|a| p.numbers.iter().any(|b| same(a, b))) { let (a, b) = (root(&mut up, i), root(&mut up, j)); up[a.max(b)] = a.min(b); } } l.push(i); }
    }
    let mut g = std::collections::BTreeMap::<usize, Vec<i64>>::new(); for i in 0..people.len() { let r = root(&mut up, i); g.entry(r).or_default().push(people[i].id); } g.into_values().filter(|x| x.len() > 1).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    fn p(id: i64, name: &str, n: &[&str]) -> Person { Person { id, name: name.into(), numbers: n.iter().map(|s| s.to_string()).collect(), ..Default::default() } }
    #[test] fn numbers() {
        assert!(same("0171 2345678", "+49 171 2345678")); assert!(same("(555) 123-4567", "+1 555 123 4567")); assert!(same("0049 171 2345678", "+491712345678")); assert!(!same("+49 171 2345678", "+43 171 2345678")); assert!(!same("112", "0112")); assert!(!same("2345678", "0171 2345678")); assert!(same("112", "112"));
        assert_eq!(bare("٠١٢٣٤٥٦٧"), "01234567"); assert_eq!(pretty("+491712345678"), "+49 171 234 5678"); assert_eq!(pretty("112"), "112");
    }
    #[test] fn finds() {
        let l = [p(1, "John Smith", &["+1 555 123 4567"]), p(2, "Zoë Müller", &["0171 9998877"]), p(3, "Mum", &["0171 2345678"])];
        let f = |q: &str| find(&l, q).into_iter().map(|h| h.id).collect::<Vec<_>>();
        assert_eq!(f("5646"), [1]); assert_eq!(f("57"), [1]); assert_eq!(f("963"), [2]); assert_eq!(f("muller"), [2]); assert_eq!(f("js"), [1]); assert_eq!(f("0171"), [3, 2]); assert_eq!(f("686"), [3]); assert_eq!(f("4567"), [1, 3]); assert!(f("").is_empty());
    }
    #[test] fn pairs() { let l = [p(1, "John Smith", &["+1 555 123 4567"]), p(2, "Johnny", &["555 123 4567"]), p(3, "Smith, John", &[]), p(4, "Ann", &["112"]), p(5, "Bob", &["112"])]; assert_eq!(twins(&l), [vec![1, 2, 3]]); }
}
