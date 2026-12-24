//! Contact cards (.vcf), old and new ones, and the short form for QR codes.
use crate::ics::{fold, lines, open, shut, split};
use serde::{Deserialize, Serialize};

#[derive(Serialize, Deserialize, Clone, Debug, Default, PartialEq)] pub struct Entry { pub kind: String, pub value: String }
#[derive(Serialize, Deserialize, Clone, Debug, Default, PartialEq)] #[serde(default)]
pub struct Card { pub name: String, pub first: String, pub last: String, pub numbers: Vec<Entry>, pub mails: Vec<Entry>, pub places: Vec<Entry>, pub sites: Vec<String>, pub firm: String, pub job: String, pub birthday: String, pub note: String, /** Base64 */ pub photo: String }

fn quoted(v: &str) -> Vec<u8> { let b = v.as_bytes(); let mut o = Vec::new(); let mut i = 0; while i < b.len() { if b[i] == b'=' && i + 2 < b.len() + 0 && let Some(x) = b.get(i + 1..i + 3).and_then(|h| std::str::from_utf8(h).ok()).and_then(|h| u8::from_str_radix(h, 16).ok()) { o.push(x); i += 3; } else { o.push(b[i]); i += 1; } } o }
/// Values are split at semicolons that are not escaped.
fn fields(v: &str) -> Vec<String> { let mut o = vec![String::new()]; let mut esc = false; for c in v.chars() { if esc { o.last_mut().unwrap().extend(['\\', c]); esc = false; } else if c == '\\' { esc = true; } else if c == ';' { o.push(String::new()); } else { o.last_mut().unwrap().push(c); } } o.iter().map(|x| open(x).trim().to_string()).collect() }

pub fn read(t: &str) -> Vec<Card> {
    // Old cards end a line with "=" when it goes on in the next one.
    let mut l: Vec<String> = Vec::new(); for x in lines(t) { if let Some(p) = l.last_mut() && p.ends_with('=') && p.to_uppercase().contains("QUOTED-PRINTABLE") { p.pop(); p.push_str(&x); } else { l.push(x); } }
    let mut o = Vec::new(); let mut c: Option<Card> = None;
    for x in l { let Some((name, p, raw)) = split(&x) else { continue }; let has = |w: &str| p.iter().any(|(k, v)| v.split(',').any(|y| y.eq_ignore_ascii_case(w)) || k.eq_ignore_ascii_case(w)); let text = if has("QUOTED-PRINTABLE") { let b = quoted(raw); String::from_utf8(b).unwrap_or_else(|e| e.into_bytes().iter().map(|b| *b as char).collect()) } else { raw.to_string() }; let v = text.trim();
        let kind = || (if has("CELL") || has("MOBILE") { "mobile" } else if has("WORK") { "work" } else if has("HOME") { "home" } else { "other" }).to_string(); let entry = |s: String| Entry { kind: kind(), value: s };
        if name == "BEGIN" { c = v.eq_ignore_ascii_case("VCARD").then(Card::default); continue; } let Some(k) = &mut c else { continue };
        match name.as_str() {
            "END" => { let mut k = c.take().unwrap(); if k.name.is_empty() { k.name = format!("{} {}", k.first, k.last).trim().to_string(); } if k.name.is_empty() { k.name = if !k.firm.is_empty() { k.firm.clone() } else { k.mails.first().or(k.numbers.first()).map(|e| e.value.clone()).unwrap_or_default() }; } if !k.name.is_empty() { o.push(k); } if o.len() >= 50000 { break; } }
            "FN" => k.name = open(v).trim().into(), "N" => { let f = fields(v); k.last = f.first().cloned().unwrap_or_default(); k.first = [f.get(1), f.get(2)].into_iter().flatten().filter(|x| !x.is_empty()).cloned().collect::<Vec<_>>().join(" "); }
            "TEL" => { let n = v.strip_prefix("tel:").unwrap_or(v).trim().to_string(); if !n.is_empty() { k.numbers.push(entry(n)); } } "EMAIL" => if !v.is_empty() { k.mails.push(entry(open(v))) }, "ADR" => { let a = fields(v).into_iter().filter(|x| !x.is_empty()).collect::<Vec<_>>().join(", "); if !a.is_empty() { k.places.push(entry(a)); } }
            "URL" => if !v.is_empty() { k.sites.push(open(v)) }, "ORG" => k.firm = fields(v).into_iter().filter(|x| !x.is_empty()).collect::<Vec<_>>().join(", "), "TITLE" => k.job = open(v), "NOTE" => k.note = open(v), "BDAY" => { let d: String = v.chars().take_while(|c| *c != 'T').filter(|c| c.is_ascii_digit() || *c == '-').collect(); k.birthday = if d.len() == 8 && d.bytes().all(|b| b.is_ascii_digit()) { format!("{}-{}-{}", &d[..4], &d[4..6], &d[6..]) } else { d }; }
            "PHOTO" => k.photo = v.split_once("base64,").map_or(if has("B") || has("BASE64") { v } else { "" }, |x| x.1).split_whitespace().collect(), _ => {} }
    } o
}
pub fn write(l: &[Card]) -> String {
    let mut o = String::new(); for c in l { let mut w = |x: String| o.push_str(&fold(&x)); let t = |k: &str| match k { "mobile" => ";TYPE=CELL", "work" => ";TYPE=WORK", "home" => ";TYPE=HOME", _ => "" };
        w("BEGIN:VCARD".into()); w("VERSION:3.0".into()); w(format!("FN:{}", shut(&c.name))); w(format!("N:{};{};;;", shut(&c.last), shut(if c.first.is_empty() && c.last.is_empty() { &c.name } else { &c.first }))); for e in &c.numbers { w(format!("TEL{}:{}", t(&e.kind), e.value.replace(['\r', '\n'], ""))); } for e in &c.mails { w(format!("EMAIL{}:{}", t(&e.kind), shut(&e.value))); } for e in &c.places { w(format!("ADR{}:;;{};;;;", t(&e.kind), shut(&e.value))); } for s in &c.sites { w(format!("URL:{}", shut(s))); }
        if !c.firm.is_empty() { w(format!("ORG:{}", shut(&c.firm))); } if !c.job.is_empty() { w(format!("TITLE:{}", shut(&c.job))); } if !c.birthday.is_empty() { w(format!("BDAY:{}", c.birthday)); } if !c.note.is_empty() { w(format!("NOTE:{}", shut(&c.note))); } if !c.photo.is_empty() { w(format!("PHOTO;ENCODING=b;TYPE=JPEG:{}", c.photo)); } w("END:VCARD".into()); } o
}
/// Small enough for a QR code: no picture, no note.
pub fn small(c: &Card) -> String { write(&[Card { photo: String::new(), note: String::new(), places: vec![], ..c.clone() }]) }

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn there_and_back() { let c = Card { name: "Ana Kovač, jr".into(), first: "Ana".into(), last: "Kovač; x".into(), numbers: vec![Entry { kind: "mobile".into(), value: "+385 91 234 5678".into() }], mails: vec![Entry { kind: "work".into(), value: "ana@b.hr".into() }], sites: vec!["https://b.hr".into()], firm: "B".into(), birthday: "1990-05-01".into(), note: "a\nb".into(), photo: "QUJD".repeat(60), ..Default::default() }; assert_eq!(read(&write(std::slice::from_ref(&c))), [c]); }
    #[test] fn old() { let c = read("BEGIN:VCARD\r\nVERSION:2.1\r\nN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:M=C3=BCller;Zo=C3=\r\n=AB;;;\r\nTEL;CELL;PREF:0171 2345678\r\nitem1.EMAIL:z@m.de\r\nBDAY:19900501\r\nEND:VCARD\r\n"); assert_eq!(c.len(), 1); assert_eq!((c[0].name.as_str(), c[0].numbers[0].kind.as_str(), c[0].mails[0].value.as_str(), c[0].birthday.as_str()), ("Zoë Müller", "mobile", "z@m.de", "1990-05-01")); }
}
