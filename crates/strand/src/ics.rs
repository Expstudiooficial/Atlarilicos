//! Calendar files (.ics), to bring dates in and to give them away.
use crate::day::{Date, Moment};
use serde::{Deserialize, Serialize};

#[derive(Serialize, Deserialize, Clone, Debug, Default, PartialEq)]
pub struct Event { pub title: String, #[serde(default)] pub place: String, #[serde(default)] pub note: String, /** 2027-01-05T09:30 or 2027-01-05 */ pub start: String, pub end: String, #[serde(default)] pub all_day: bool, /** Empty: the clock on the wall. "UTC", or a name such as Europe/Berlin. */ #[serde(default)] pub zone: String, #[serde(default)] pub rule: String, /** Minutes before. */ #[serde(default)] pub warn: Vec<i64>, #[serde(default)] pub uid: String }

/// Long lines are folded: the rest starts with a space. Shared with contact cards.
pub(crate) fn lines(t: &str) -> Vec<String> { let mut o: Vec<String> = Vec::new(); for l in t.split('\n') { let l = l.trim_end_matches('\r'); if (l.starts_with(' ') || l.starts_with('\t')) && !o.is_empty() { o.last_mut().unwrap().push_str(&l[1..]); } else { o.push(l.into()); } } o }
/// NAME;PARAM=x;PARAM="a:b":value
pub(crate) fn split(l: &str) -> Option<(String, Vec<(String, String)>, &str)> { let mut quoted = false; let at = l.char_indices().find(|(_, c)| { if *c == '"' { quoted = !quoted; } *c == ':' && !quoted })?.0; let mut p = l[..at].split(';'); let name = p.next()?.rsplit('.').next()?.to_uppercase(); Some((name, p.map(|x| x.split_once('=').map_or((String::from("TYPE"), x.to_string()), |(k, v)| (k.to_uppercase(), v.trim_matches('"').to_string()))).collect(), &l[at + 1..])) }
pub(crate) fn open(v: &str) -> String { let mut o = String::new(); let mut c = v.chars(); while let Some(x) = c.next() { if x == '\\' { match c.next() { Some('n' | 'N') => o.push('\n'), Some(y) => o.push(y), None => {} } } else { o.push(x); } } o }
pub(crate) fn shut(v: &str) -> String { v.replace('\\', "\\\\").replace("\r\n", "\\n").replace('\n', "\\n").replace(',', "\\,").replace(';', "\\;") }
pub(crate) fn fold(l: &str) -> String { let mut o = String::new(); let mut n = 0; for c in l.chars() { if n + c.len_utf8() > 74 { o.push_str("\r\n "); n = 1; } o.push(c); n += c.len_utf8(); } o + "\r\n" }

/// 20270105T093000Z → 2027-01-05T09:30
fn when(v: &str) -> Option<(String, bool)> { let v = v.trim(); if !v.is_ascii() || v.len() < 8 { return None; } let d = Date::new(v[..4].parse().ok()?, v[4..6].parse().ok()?, v[6..8].parse().ok()?)?; let day = format!("{:04}-{:02}-{:02}", d.y, d.m, d.d); if v.len() == 8 { return Some((day, true)); } let (h, m): (u32, u32) = (v.get(9..11)?.parse().ok()?, v.get(11..13)?.parse().ok()?); (h < 24 && m < 60).then(|| (format!("{day}T{h:02}:{m:02}"), false)) }
fn moment(s: &str) -> Option<Moment> { let d = Date::new(s.get(..4)?.parse().ok()?, s.get(5..7)?.parse().ok()?, s.get(8..10)?.parse().ok()?)?; Some(Moment { date: d, min: if s.len() >= 16 { s.get(11..13)?.parse::<u32>().ok()? * 60 + s.get(14..16)?.parse::<u32>().ok()? } else { 0 } }) }
fn show(m: Moment, day: bool) -> String { let d = m.date; if day { format!("{:04}-{:02}-{:02}", d.y, d.m, d.d) } else { format!("{:04}-{:02}-{:02}T{:02}:{:02}", d.y, d.m, d.d, m.min / 60, m.min % 60) } }
/// -PT15M, P1DT2H, in minutes
fn span(v: &str) -> Option<i64> { let v = v.trim(); let (sign, v) = v.strip_prefix('-').map_or((1, v.trim_start_matches('+')), |x| (-1, x)); let mut n = 0i64; let mut t = 0i64; for c in v.strip_prefix('P')?.chars() { match c { 'T' => {} '0'..='9' => n = n.checked_mul(10)?.checked_add(c as i64 - 48)?, _ => { t = t.checked_add(n.checked_mul(match c { 'W' => 10080, 'D' => 1440, 'H' => 60, 'M' => 1, 'S' => 0, _ => return None })?)?; n = 0; } } } Some(sign * t) }

pub fn read(t: &str) -> Vec<Event> {
    let mut o = Vec::new(); let mut e: Option<(Event, Option<i64>)> = None; let mut alarm = false;
    for l in lines(t) { let Some((name, p, v)) = split(&l) else { continue }; let zone = || if v.trim().ends_with('Z') { "UTC".into() } else { p.iter().find(|x| x.0 == "TZID").map(|x| x.1.clone()).unwrap_or_default() };
        match (name.as_str(), v.trim().to_uppercase().as_str()) { ("BEGIN", "VEVENT") => { e = Some(Default::default()); alarm = false; } ("BEGIN", "VALARM") => alarm = true, ("END", "VALARM") => alarm = false,
            ("END", "VEVENT") => if let Some((mut x, long)) = e.take() && !x.start.is_empty() { if x.end.is_empty() { x.end = match (long, moment(&x.start)) { (Some(n), Some(m)) => show(m.plus(if x.all_day { (n - 1440).max(0) } else { n }), x.all_day), _ => x.start.clone() }; } if x.title.is_empty() { x.title = "No title".into(); } o.push(x); if o.len() >= 20000 { break; } },
            _ => if let Some((x, long)) = &mut e { match (name.as_str(), alarm) { ("TRIGGER", true) => if let Some(n) = span(v) && n <= 0 { x.warn.push(-n) }, (_, true) => {} ("SUMMARY", _) => x.title = open(v), ("LOCATION", _) => x.place = open(v), ("DESCRIPTION", _) => x.note = open(v), ("UID", _) => x.uid = v.into(), ("RRULE", _) => x.rule = v.trim().into(), ("DURATION", _) => *long = span(v),
                ("DTSTART", _) => if let Some((s, d)) = when(v) { x.start = s; x.all_day = d; x.zone = zone(); },
                // The end of a whole day is the first day after it.
                ("DTEND", _) => if let Some((s, d)) = when(v) { x.end = if d { moment(&s).map(|m| show(m.plus(-1440), true)).filter(|y| *y >= x.start).unwrap_or(x.start.clone()) } else { s } }, _ => {} } } } }
    o
}
pub fn write(l: &[Event]) -> String {
    let mut o = String::from("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Atlarilic OS//Planner//EN\r\n");
    for (i, e) in l.iter().enumerate() { let (Some(s), Some(n)) = (moment(&e.start), moment(&e.end)) else { continue }; let at = |m: Moment| { let d = m.date; if e.all_day { format!("{:04}{:02}{:02}", d.y, d.m, d.d) } else { format!("{:04}{:02}{:02}T{:02}{:02}00{}", d.y, d.m, d.d, m.min / 60, m.min % 60, if e.zone == "UTC" { "Z" } else { "" }) } }; let p = if e.all_day { ";VALUE=DATE".to_string() } else if e.zone.is_empty() || e.zone == "UTC" { String::new() } else { format!(";TZID={}", e.zone) };
        let uid = if e.uid.is_empty() { format!("{}-{i}@atlarilic", at(s)) } else { e.uid.clone() }; let mut w = |x: String| o.push_str(&fold(&x)); w("BEGIN:VEVENT".into()); w(format!("UID:{uid}")); w(format!("DTSTAMP:{}T000000Z", at(s).split('T').next().unwrap())); w(format!("DTSTART{p}:{}", at(s))); w(format!("DTEND{p}:{}", at(if e.all_day { n.plus(1440) } else { n }))); w(format!("SUMMARY:{}", shut(&e.title)));
        if !e.place.is_empty() { w(format!("LOCATION:{}", shut(&e.place))); } if !e.note.is_empty() { w(format!("DESCRIPTION:{}", shut(&e.note))); } if !e.rule.is_empty() { w(format!("RRULE:{}", e.rule.replace(['\r', '\n'], ""))); } for m in &e.warn { w("BEGIN:VALARM".into()); w("ACTION:DISPLAY".into()); w(format!("DESCRIPTION:{}", shut(&e.title))); w(format!("TRIGGER:-PT{m}M")); w("END:VALARM".into()); } w("END:VEVENT".into()); }
    o + "END:VCALENDAR\r\n"
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn there_and_back() {
        let l = vec![Event { title: "Lunch, with Ana; and a very long title that has to be folded somewhere äöü äöü äöü".into(), place: "Café".into(), note: "a\nb".into(), start: "2027-01-05T09:30".into(), end: "2027-01-05T10:30".into(), zone: "Europe/Berlin".into(), rule: "FREQ=WEEKLY".into(), warn: vec![15], uid: "x1".into(), ..Default::default() }, Event { title: "Trip".into(), start: "2027-02-01".into(), end: "2027-02-03".into(), all_day: true, uid: "x2".into(), ..Default::default() }];
        let t = write(&l); assert!(t.split("\r\n").all(|x| x.len() <= 75)); assert!(t.contains("DTEND;VALUE=DATE:20270204")); assert_eq!(read(&t), l);
    }
    #[test] fn others() { let e = read("BEGIN:VCALENDAR\nBEGIN:VEVENT\nDTSTART:20270105T093000Z\nDURATION:PT1H30M\nSUMMARY:A\\, b\nEND:VEVENT\nBEGIN:VEVENT\nDTSTART:bad\nEND:VEVENT\nEND:VCALENDAR"); assert_eq!(e.len(), 1); assert_eq!((e[0].title.as_str(), e[0].end.as_str(), e[0].zone.as_str()), ("A, b", "2027-01-05T11:00", "UTC")); }
}
