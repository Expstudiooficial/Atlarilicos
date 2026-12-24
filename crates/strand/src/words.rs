//! Reads messages: codes to copy, links, and what does not smell right.
use serde::Serialize;

/// The code in "Your code is 482 913". Only if the message is about a code, so prices and dates are left alone.
pub fn code(t: &str) -> Option<String> {
    let low = t.to_lowercase(); const ABOUT: [&str; 26] = ["code", "otp", "pin", "passcode", "password", "verif", "bestätig", "kode", "código", "codigo", "codice", "kod", "tan", "token", "login", "log in", "sign in", "anmeld", "confirm", "код", "пароль", "验证码", "確認コード", "인증", "sifra", "šifra"];
    let about: Vec<usize> = ABOUT.iter().flat_map(|w| low.match_indices(w).map(|x| x.0)).collect(); if about.is_empty() { return None; }
    let c: Vec<(usize, char)> = t.char_indices().collect(); let mut best: Option<(usize, String)> = None; let mut i = 0;
    while i < c.len() {
        if !c[i].1.is_ascii_alphanumeric() { i += 1; continue; } let s = i; let mut w = String::new(); while i < c.len() && c[i].1.is_ascii_alphanumeric() { w.push(c[i].1); i += 1; }
        // "482 913" and "482-913" are one code.
        if w.len() == 3 && w.bytes().all(|b| b.is_ascii_digit()) && i + 3 < c.len() && " -".contains(c[i].1) && c[i + 1..=i + 3].iter().all(|x| x.1.is_ascii_digit()) && c.get(i + 4).is_none_or(|x| !x.1.is_ascii_alphanumeric()) { w.extend(c[i + 1..=i + 3].iter().map(|x| x.1)); i += 4; }
        let before = if s > 0 { c[s - 1].1 } else { ' ' }; let after = c.get(i).map_or(' ', |x| x.1); let next = c.get(i + 1).map_or(' ', |x| x.1); let digits = w.bytes().filter(u8::is_ascii_digit).count();
        let shape = digits == w.len() && (4..=8).contains(&w.len()) || (5..=8).contains(&w.len()) && digits >= 2 && w.bytes().all(|b| b.is_ascii_digit() || b.is_ascii_uppercase());
        if !shape || "$€£¥+/.:@".contains(before) || "€$£¥%/@".contains(after) || ".,:".contains(after) && next.is_ascii_digit() || after == ' ' && "€$£¥".contains(next) || (w.len() == 4 && (w.starts_with("19") || w.starts_with("20")) && digits == 4 && about.iter().all(|a| a.abs_diff(c[s].0) > 14)) { continue; }
        let d = about.iter().map(|a| a.abs_diff(c[s].0)).min().unwrap_or(999); if best.as_ref().is_none_or(|b| d < b.0) { best = Some((d, w)); }
    }
    best.filter(|b| b.0 < 90).map(|b| b.1)
}

#[derive(Serialize, Debug, PartialEq)] pub struct Part { pub from: usize, pub to: usize, pub kind: &'static str }
/// Places in the text (counted like Java does, in UTF-16) that can be tapped.
pub fn parts(t: &str) -> Vec<Part> {
    let mut o = Vec::new(); let mut at = 0; for w in t.split_inclusive(char::is_whitespace) {
        let lead = w.len() - w.trim_start_matches(|c: char| "([{<\"'„“".contains(c)).len(); let b = &w[lead..]; let b = b.trim_end().trim_end_matches(|c: char| ".,;:!?)]}>\"'“”".contains(c)); let l = b.to_lowercase();
        let host = |s: &str| { let h = s.split(['/', '?', '#']).next().unwrap_or(""); h.contains('.') && !h.starts_with('.') && h.rsplit('.').next().is_some_and(|x| x.len() >= 2 && x.chars().all(|c| c.is_ascii_lowercase())) && h.chars().all(|c| c.is_alphanumeric() || "-.:".contains(c)) };
        let kind = if let Some(r) = l.strip_prefix("https://").or_else(|| l.strip_prefix("http://")) { host(r).then_some("link") } else if l.contains('@') { l.split_once('@').filter(|(a, h)| !a.is_empty() && host(h)).map(|_| "mail") } else if l.starts_with("www.") && host(&l) || l.contains('/') && host(&l) { Some("link") } else { None };
        if let Some(kind) = kind { let from = at + w[..lead].encode_utf16().count(); o.push(Part { from, to: from + b.encode_utf16().count(), kind }); } at += w.encode_utf16().count();
    } o
}
/// Why a message from a stranger looks like a trick, or nothing. Says only what can be seen, never that a message is safe.
pub fn trick(t: &str, known: bool) -> Option<&'static str> {
    if known { return None; } let l = t.to_lowercase(); let link = parts(t).iter().any(|p| p.kind == "link"); let any = |w: &[&str]| w.iter().any(|x| l.contains(x));
    if any(&["new number", "neue nummer", "phone broke", "handy ist kaputt", "nuevo número", "novi broj"]) && any(&["mum", "mom", "dad", "mama", "papa", "mamá", "papá", "tata"]) { return Some("People who pretend to be family with a new number often want money. Call the old number first."); }
    if !link { return None; }
    if any(&["bit.ly/", "tinyurl.", "is.gd/", "cutt.ly/", "t.ly/", "rb.gy/", "shorturl."]) { return Some("The link hides where it leads, and you do not know the sender."); }
    if any(&["parcel", "package", "delivery", "paket", "customs", "zoll", "paquete", "paket"]) { return Some("Messages about parcels from unknown numbers are a common trick. Open the shop or parcel app instead of the link."); }
    if any(&["bank", "account", "konto", "blocked", "gesperrt", "suspend", "verify", "refund", "tax", "steuer", "cuenta", "won", "prize", "gewonnen"]) { return Some("Banks and offices do not ask for logins by message. Do not use this link."); } None
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn codes() {
        let c = |t: &str| code(t); assert_eq!(c("Your code is 482 913"), Some("482913".into())); assert_eq!(c("G-482913 is your Google verification code."), Some("482913".into())); assert_eq!(c("482913 is your code. Valid until 14:30"), Some("482913".into())); assert_eq!(c("Ihr Bestätigungscode: 5521"), Some("5521".into()));
        assert_eq!(c("Lunch at 1230?"), None); assert_eq!(c("Use code SAVE20 for $1500 off"), Some("SAVE20".into())); assert_eq!(c("Your order 2024 costs 1999 €"), None); assert_eq!(c("Login token: A7K2Q9"), Some("A7K2Q9".into()));
    }
    #[test] fn taps() {
        let t = "Hi 😀 see (https://a.de/x?y=1), mail me@b.com or www.c.org."; let v: Vec<_> = parts(t).into_iter().map(|p| { let u: Vec<u16> = t.encode_utf16().collect(); (String::from_utf16(&u[p.from..p.to]).unwrap(), p.kind) }).collect();
        assert_eq!(v, [("https://a.de/x?y=1".to_string(), "link"), ("me@b.com".into(), "mail"), ("www.c.org".into(), "link")]); assert!(parts("3.5 and e.g. this").is_empty());
    }
    #[test] fn tricks() { assert!(trick("Hi mum, this is my new number", false).is_some()); assert!(trick("Your parcel waits: https://x.top/a", false).is_some()); assert!(trick("Your parcel waits: https://x.top/a", true).is_none()); assert!(trick("See you at 8", false).is_none()); }
}
