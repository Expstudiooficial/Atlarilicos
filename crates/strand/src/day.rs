//! Dates as people write them: "Dentist tomorrow 15:00", "Lunch fri 12-13", "Rent every month on the 1st".
//! Works on the wall clock of the phone. Time zones are the phone's job.
use serde::{Deserialize, Serialize};

#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)] pub struct Date { pub y: i32, pub m: u32, pub d: u32 }
#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)] pub struct Moment { pub date: Date, /** Minutes since midnight. */ pub min: u32 }
#[derive(Serialize, Debug, PartialEq)] pub struct Plan { pub title: String, pub start: Moment, pub end: Moment, pub all_day: bool, pub rule: Option<String>, pub place: Option<String>, pub dated: bool }

impl Date {
    pub fn new(y: i32, m: u32, d: u32) -> Option<Date> { (1..=12).contains(&m).then(|| length(y, m)).filter(|n| (1..=*n).contains(&d)).map(|_| Date { y, m, d }) }
    /// Days since 1 January 1970.
    pub fn number(self) -> i64 { let y = self.y as i64 - (self.m <= 2) as i64; let era = y.div_euclid(400); let yoe = y.rem_euclid(400); let mp = (self.m as i64 + 9) % 12; era * 146097 + yoe * 365 + yoe / 4 - yoe / 100 + (153 * mp + 2) / 5 + self.d as i64 - 1 - 719468 }
    pub fn from(n: i64) -> Date { let z = n + 719468; let era = z.div_euclid(146097); let doe = z.rem_euclid(146097); let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365; let doy = doe - (365 * yoe + yoe / 4 - yoe / 100); let mp = (5 * doy + 2) / 153; let m = if mp < 10 { mp + 3 } else { mp - 9 }; Date { y: (yoe + era * 400 + (m <= 2) as i64) as i32, m: m as u32, d: (doy - (153 * mp + 2) / 5 + 1) as u32 } }
    pub fn plus(self, n: i64) -> Date { Date::from(self.number() + n) }
    /// 0 is Monday.
    pub fn weekday(self) -> i64 { (self.number() + 3).rem_euclid(7) }
    pub fn months(self, n: i32) -> Date { let t = self.y * 12 + self.m as i32 - 1 + n; let (y, m) = (t.div_euclid(12), t.rem_euclid(12) as u32 + 1); Date { y, m, d: self.d.min(length(y, m)) } }
    /// ISO week number.
    pub fn week(self) -> u32 { let th = self.plus(3 - self.weekday()); ((th.number() - Date { y: th.y, m: 1, d: 1 }.number()) / 7 + 1) as u32 }
}
pub fn length(y: i32, m: u32) -> u32 { match m { 4 | 6 | 9 | 11 => 30, 2 => if y % 4 == 0 && (y % 100 != 0 || y % 400 == 0) { 29 } else { 28 }, _ => 31 } }
impl Moment { pub fn plus(self, min: i64) -> Moment { let t = self.date.number() * 1440 + self.min as i64 + min; Moment { date: Date::from(t.div_euclid(1440)), min: t.rem_euclid(1440) as u32 } } }

const DAYS: [(&str, i64); 21] = [("monday", 0), ("mon", 0), ("tuesday", 1), ("tue", 1), ("tues", 1), ("wednesday", 2), ("wed", 2), ("thursday", 3), ("thu", 3), ("thur", 3), ("thurs", 3), ("friday", 4), ("fri", 4), ("saturday", 5), ("sat", 5), ("sunday", 6), ("sun", 6), ("montag", 0), ("freitag", 4), ("samstag", 5), ("sonntag", 6)];
const MONTHS: [&str; 12] = ["january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december"];
const CODE: [&str; 7] = ["MO", "TU", "WE", "TH", "FR", "SA", "SU"];
fn weekday(w: &str) -> Option<i64> { DAYS.iter().find(|x| x.0 == w).map(|x| x.1) }
fn month(w: &str) -> Option<u32> { let w = w.trim_end_matches('.'); if w.len() < 3 { return None; } MONTHS.iter().position(|m| m.starts_with(w) || w == "sept" && *m == "september").map(|i| i as u32 + 1) }
fn count(w: &str) -> Option<i64> { w.parse().ok().filter(|n| (1..=999).contains(n)).or_else(|| ["a", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten"].iter().position(|x| *x == w || w == "an" && *x == "a" || w == "one" && *x == "a").map(|i| i as i64 + 1)) }
/// 5, 1st, 22nd
fn nth(w: &str) -> Option<u32> { let t = w.trim_end_matches(['.', ',']); let n = ["st", "nd", "rd", "th"].iter().find_map(|x| t.strip_suffix(x)).unwrap_or(t); n.parse().ok().filter(|d| (1..=31).contains(d)) }
/// 15:00, 15.30, 3pm, 3:30pm, 15h. A bare 15 counts only where a time has to be.
fn time(w: &str, sure: bool) -> Option<(u32, bool)> {
    let w = w.trim_end_matches([',', '.', ';']); let (t, half) = if let Some(x) = w.strip_suffix("pm").or_else(|| w.strip_suffix("p.m")) { (x, Some(12)) } else if let Some(x) = w.strip_suffix("am").or_else(|| w.strip_suffix("a.m")) { (x, Some(0)) } else { (w, None) }; let (t, h_end) = match t.strip_suffix('h') { Some(x) => (x, true), None => (t, false) };
    let (h, m, exact) = if let Some((h, m)) = t.split_once([':', '.', 'h']) { if m.len() != 2 { return None; } (h.parse::<u32>().ok()?, m.parse::<u32>().ok()?, true) } else { (t.parse::<u32>().ok()?, 0, false) }; if !exact && half.is_none() && !h_end && !sure || m > 59 { return None; }
    let h = match half { Some(p) if (1..=12).contains(&h) => h % 12 + p, None if h < 24 => h, _ => return None }; Some((h * 60 + m, half.is_some()))
}

/// Reads one line. What is not a date or a time stays as the title.
pub fn read(text: &str, now: Moment) -> Plan {
    let raw: Vec<&str> = text.split_whitespace().collect(); let low: Vec<String> = raw.iter().map(|w| w.to_lowercase()).collect(); let w: Vec<&str> = low.iter().map(|s| s.trim_end_matches([',', ';', '!', '?'])).collect(); let mut used = vec![false; w.len()];
    let today = now.date; let (mut date, mut begin, mut end, mut long, mut rule, mut last): (Option<Date>, Option<(u32, bool)>, Option<(u32, bool)>, Option<i64>, Option<String>, Option<Date>) = Default::default(); let mut moment = None; let g = |i: usize| w.get(i).copied().unwrap_or(""); let next = |d: i64| today.plus((d - today.weekday()).rem_euclid(7)); let mut i = 0;
    while i < w.len() {
        let mut take = 0; let at = matches!(w[i], "on" | "at" | "from" | "am" | "um" | "@") as usize; let j = i + at;
        // every day, every monday, every 2 weeks, every month on the 1st, weekdays
        if rule.is_none() && matches!(w[i], "every" | "each" | "jeden" | "daily" | "weekly" | "monthly" | "yearly" | "weekdays") {
            let unit = |u: &str| Some(match u { "day" | "days" | "tag" | "daily" => "DAILY", "week" | "weeks" | "weekly" => "WEEKLY", "month" | "months" | "monthly" => "MONTHLY", "year" | "years" | "yearly" => "YEARLY", _ => return None });
            if let Some(f) = unit(w[i]) { rule = Some(format!("FREQ={f}")); take = 1; } else if w[i] == "weekdays" || matches!(g(i + 1), "weekday" | "workday") { rule = Some("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR".into()); take = 1 + (w[i] != "weekdays") as usize; if date.is_none() { date = (0..7).map(|k| today.plus(k)).find(|d| d.weekday() < 5); } }
            else if let Some(f) = unit(g(i + 1)) { rule = Some(format!("FREQ={f}")); take = 2; } else if let (Some(n), Some(f)) = (count(g(i + 1)).or((g(i + 1) == "other" || g(i + 1) == "second").then_some(2)), unit(g(i + 2)).or(unit(&format!("{}s", g(i + 2))))) { rule = Some(format!("FREQ={f};INTERVAL={n}")); take = 3; }
            else { let mut k = i + 1; let mut l = Vec::new(); while let Some(d) = weekday(g(k).trim_end_matches('s')).or_else(|| weekday(g(k))) { l.push(d); k += 1; if g(k) == "and" || g(k) == "&" { if weekday(g(k + 1)).is_some() { k += 1; } else { break; } } } if !l.is_empty() { rule = Some(format!("FREQ=WEEKLY;BYDAY={}", l.iter().map(|d| CODE[*d as usize]).collect::<Vec<_>>().join(","))); if date.is_none() { date = l.iter().map(|d| next(*d)).min(); } take = k - i; } }
            // "on the 1st" after "every month"
            if take > 0 && rule.as_deref().is_some_and(|r| r.starts_with("FREQ=MONTHLY")) { let k = i + take + (g(i + take) == "on") as usize; let k = k + (g(k) == "the") as usize; if k > i + take && let Some(d) = nth(g(k)) { rule = Some(format!("{};BYMONTHDAY={d}", rule.unwrap())); date = (0..13).filter_map(|n| { let m = Date { d: 1, ..today }.months(n); Date::new(m.y, m.m, d) }).find(|x| *x >= today); take = k + 1 - i; } }
        }
        // in 2 hours, in 3 days
        if take == 0 && w[i] == "in" && let Some(n) = count(g(i + 1)) { take = 3; match g(i + 2) { "min" | "mins" | "minute" | "minutes" => moment = Some(now.plus(n)), "h" | "hour" | "hours" | "stunden" | "stunde" => moment = Some(now.plus(n * 60)), "day" | "days" => date = Some(today.plus(n)), "week" | "weeks" => date = Some(today.plus(n * 7)), "month" | "months" => date = Some(today.months(n as i32)), "year" | "years" => date = Some(today.months(n as i32 * 12)), _ => take = 0 } }
        // for 2 hours
        if take == 0 && w[i] == "for" && let Some(n) = count(g(i + 1)) { take = 3; match g(i + 2) { "min" | "mins" | "minute" | "minutes" => long = Some(n), "h" | "hour" | "hours" => long = Some(n * 60), "day" | "days" => long = Some(n * 1440), _ => take = 0 } }
        if take == 0 && date.is_none() {
            let (d, n) = match g(j) { "today" | "heute" => (Some(today), 1), "tonight" => { if begin.is_none() { begin = Some((20 * 60, true)); } (Some(today), 1) } "tomorrow" | "tmrw" | "morgen" => (Some(today.plus(1)), 1), "übermorgen" => (Some(today.plus(2)), 1), "next" | "this" => match g(j + 1) { "week" => (Some(today.plus(7 - today.weekday())), 2), "month" => (Some(Date { d: 1, ..today }.months(1)), 2), "weekend" => (Some(next(5)), 2), x => match weekday(x) { Some(d) => (Some(if g(j) == "next" { next(d).plus(if next(d).number() - today.number() < 7 && next(d).number() > today.number() && d > today.weekday() { 7 } else if d == today.weekday() { 7 } else { 0 }) } else { next(d) }), 2), None => (None, 0) } },
                x => if let Some(d) = weekday(x) { let n = next(d); (Some(if n == today { n.plus(7) } else { n }), 1) } else { let j = j + (x == "the") as usize; written(&w, j, today).map_or((None, 0), |(d, n)| (Some(d), n + (x == "the") as usize)) } };
            // "sun" and "may" are also words, so alone in the middle of a sentence they count only after "on" or beside a time.
            if d.is_some() && !(at == 0 && matches!(g(j), "sun" | "sat" | "wed") && i > 0 && raw[i].chars().next().is_some_and(char::is_lowercase) && i + 1 < w.len() && time(g(i + 1), false).is_none() && g(i + 1) != "at") { date = d; take = at + n;
                // until another day: "5 Jan - 9 Jan"
                if matches!(g(i + take), "-" | "–" | "to" | "until" | "till" | "bis") && let Some((e, n)) = written(&w, i + take + 1, date.unwrap()).or_else(|| weekday(g(i + take + 1)).map(|x| (date.unwrap().plus((x - date.unwrap().weekday()).rem_euclid(7)), 1))) && e > date.unwrap() { last = Some(e); take += 1 + n; } }
        }
        if take == 0 && begin.is_none_or(|b| b == (1200, true)) && moment.is_none() {
            let sure = at == 1 && w[i] != "on"; match g(j) { "noon" => { begin = Some((720, true)); take = at + 1; } "midnight" => { begin = Some((0, true)); take = at + 1; } x => {
                if let Some((a, b)) = x.split_once(['-', '–']) && let Some(e) = time(b, true) && let Some(s) = time(a, true) && (sure || date.is_some() || x.contains(':') || e.1) { begin = Some(half(s, e)); end = Some(e); take = at + 1; }
                else { let glued = format!("{x}{}", g(j + 1)); let (t, n) = if matches!(g(j + 1), "am" | "pm" | "a.m." | "p.m.") { (time(&glued, false), 2) } else if matches!(g(j + 1), "uhr" | "o'clock") { (time(x, true), 2) } else { (time(x, sure), 1) };
                    if let Some(s) = t { begin = Some(s); take = at + n; let k = i + take; if matches!(g(k), "-" | "–" | "to" | "until" | "till" | "bis") { let two = format!("{}{}", g(k + 1), g(k + 2)); let (e, n) = if matches!(g(k + 2), "am" | "pm") { (time(&two, false), 2) } else { (time(g(k + 1), true), 1) }; if let Some(e) = e { begin = Some(half(s, e)); end = Some(e); take += 1 + n; } } } } } }
        }
        if take > 0 { for k in i..(i + take).min(w.len()) { used[k] = true; } i += take; } else { i += 1; }
    }
    // What comes after "@" or a last "at" or "in" with a big letter is a place.
    let mut place = None; if let Some(k) = (0..w.len()).rev().find(|k| !used[*k] && (matches!(w[*k], "@" | "at" | "in" | "bei") && raw.get(k + 1).is_some_and(|x| !used[k + 1] && x.chars().next().is_some_and(char::is_uppercase)) || raw[*k].len() > 1 && raw[*k].starts_with('@')) && *k > 0) { let from = if raw[k].len() > 1 && raw[k].starts_with('@') { k } else { k + 1 }; let l: Vec<&str> = (from..w.len()).take_while(|x| !used[*x]).map(|x| raw[x].trim_start_matches('@')).collect(); for x in k..from + l.len() { used[x] = true; } place = Some(l.join(" ").trim_end_matches([',', '.']).to_string()).filter(|p| !p.is_empty()); }
    let mut t: Vec<&str> = raw.iter().zip(&used).filter(|x| !x.1).map(|x| *x.0).collect(); while t.last().is_some_and(|x| matches!(x.to_lowercase().as_str(), "on" | "at" | "from" | "-" | "," | "the")) { t.pop(); } while t.first().is_some_and(|x| matches!(x.to_lowercase().as_str(), "on" | "at" | "-" | ",")) { t.remove(0); } let title = t.join(" ").trim_end_matches([',', '-', ' ']).to_string();
    let dated = date.is_some() || begin.is_some() || moment.is_some() || rule.is_some(); let hour = |b: (u32, bool)| b.0;
    let (start, all_day) = if let Some(m) = moment { (m, false) } else { match (date, begin) { (Some(d), Some(b)) => (Moment { date: d, min: hour(b) }, false), (None, Some(b)) => { let m = Moment { date: today, min: hour(b) }; (if m < now { m.plus(1440) } else { m }, false) } (d, None) => (Moment { date: d.unwrap_or(today), min: 0 }, true) } };
    let end = if let Some(l) = last { Moment { date: l, min: end.map_or(start.min, hour) } } else if let Some(e) = end { let m = Moment { date: start.date, min: hour(e) }; if m <= start { m.plus(1440) } else { m } } else if let Some(n) = long { if all_day && n >= 1440 { start.plus(n - 1440) } else { start.plus(n) } } else if all_day { start } else { start.plus(60) };
    Plan { title, start, end, all_day: all_day && long.is_none_or(|n| n >= 1440), rule, place, dated }
}
/// In "3-5pm" the 3 is in the afternoon too.
fn half(s: (u32, bool), e: (u32, bool)) -> (u32, bool) { if e.1 && !s.1 && e.0 >= 720 && s.0 < 720 && s.0 + 720 <= e.0 { (s.0 + 720, true) } else { s } }
/// 5 jan, jan 5, 5 january 2027, 5.1., 5.1.2027, 2027-01-05, 1/5
fn written(w: &[&str], i: usize, today: Date) -> Option<(Date, usize)> {
    let g = |k: usize| w.get(k).copied().unwrap_or(""); let year = |k: usize| g(k).parse::<i32>().ok().filter(|y| (1900..2200).contains(y)); let soon = |m: u32, d: u32| { let a = Date::new(today.y, m, d); if a.is_some_and(|a| a.number() >= today.number() - 1) { a } else { Date::new(today.y + 1, m, d).or_else(|| (2..9).find_map(|k| Date::new(today.y + k, m, d))) } };
    if let (Some(d), Some(m)) = (nth(g(i)), month(g(i + (g(i + 1) == "of") as usize + 1))) { let o = (g(i + 1) == "of") as usize; return if let Some(y) = year(i + 2 + o) { Date::new(y, m, d).map(|x| (x, 3 + o)) } else { soon(m, d).map(|x| (x, 2 + o)) }; }
    if let (Some(m), Some(d)) = (month(g(i)), nth(g(i + 1))) { return if let Some(y) = year(i + 2) { Date::new(y, m, d).map(|x| (x, 3)) } else { soon(m, d).map(|x| (x, 2)) }; }
    let t = g(i); let n = |s: &str| -> Option<Vec<i32>> { s.split(['.', '-', '/']).filter(|x| !x.is_empty()).map(|x| x.parse().ok()).collect() }; let v = n(t)?;
    if t.matches('-').count() == 2 && v.len() == 3 && v[0] > 999 { return Date::new(v[0], v[1] as u32, v[2] as u32).map(|x| (x, 1)); } if v.iter().any(|x| *x < 1) { return None; }
    if t.matches('.').count() == 2 && v.len() >= 2 { return (if let Some(y) = v.get(2) { Date::new(if *y < 100 { 2000 + y } else { *y }, v[1] as u32, v[0] as u32) } else { soon(v[1] as u32, v[0] as u32) }).map(|x| (x, 1)); }
    // Two numbers with a slash: the bigger one is the day where that is clear, else month first, as where people write it so.
    if t.contains('/') && v.len() >= 2 { let (m, d) = if v[0] > 12 { (v[1], v[0]) } else { (v[0], v[1]) }; return (if let Some(y) = v.get(2) { Date::new(if *y < 100 { 2000 + y } else { *y }, m as u32, d as u32) } else { soon(m as u32, d as u32) }).map(|x| (x, 1)); } None
}

#[cfg(test)]
mod tests {
    use super::*;
    // Thursday, 24 December 2026, 10:00
    const NOW: Moment = Moment { date: Date { y: 2026, m: 12, d: 24 }, min: 600 };
    fn s(t: &str) -> String { let p = read(t, NOW); let f = |m: Moment| if p.all_day { format!("{}-{}-{}", m.date.y, m.date.m, m.date.d) } else { format!("{}-{}-{} {}:{:02}", m.date.y, m.date.m, m.date.d, m.min / 60, m.min % 60) }; format!("{}|{}|{}|{}|{}", p.title, f(p.start), f(p.end), p.rule.unwrap_or_default(), p.place.unwrap_or_default()) }
    #[test] fn calendar() { assert_eq!(NOW.date.weekday(), 3); for n in [-1, 0, 20000, 11016, 146097] { assert_eq!(Date::from(n).number(), n); } assert_eq!(Date { y: 2026, m: 12, d: 31 }.week(), 53); assert_eq!(Date { y: 2027, m: 1, d: 4 }.week(), 1); assert_eq!(Date { y: 2026, m: 1, d: 31 }.months(1), Date { y: 2026, m: 2, d: 28 }); }
    #[test] fn sentences() {
        for (t, want) in [
            ("Dentist tomorrow 15:00", "Dentist|2026-12-25 15:00|2026-12-25 16:00||"), ("Lunch with Ana fri 12-13", "Lunch with Ana|2026-12-25 12:00|2026-12-25 13:00||"), ("Call mum in 2 hours", "Call mum|2026-12-24 12:00|2026-12-24 13:00||"), ("Party on 5 Jan at 9pm for 3 hours", "Party|2027-1-5 21:00|2027-1-6 0:00||"),
            ("Holiday 5 jan - 9 jan", "Holiday|2027-1-5|2027-1-9||"), ("Gym every monday and wed 18:30", "Gym|2026-12-28 18:30|2026-12-28 19:30|FREQ=WEEKLY;BYDAY=MO,WE|"), ("Rent every month on the 1st", "Rent|2027-1-1|2027-1-1|FREQ=MONTHLY;BYMONTHDAY=1|"), ("Standup every weekday 9am", "Standup|2026-12-24 9:00|2026-12-24 10:00|FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR|"),
            ("Meeting 3-5pm", "Meeting|2026-12-24 15:00|2026-12-24 17:00||"), ("Coffee at Starbucks tomorrow at 9", "Coffee|2026-12-25 9:00|2026-12-25 10:00||Starbucks"), ("Buy milk", "Buy milk|2026-12-24|2026-12-24||"), ("Watch the sun rise", "Watch the sun rise|2026-12-24|2026-12-24||"), ("Birthday Leo 3.2.2027", "Birthday Leo|2027-2-3|2027-2-3||"),
            ("Flight 2027-03-14 06:45", "Flight|2027-3-14 6:45|2027-3-14 7:45||"), ("Wake up 8am", "Wake up|2026-12-25 8:00|2026-12-25 9:00||"), ("Dinner tonight", "Dinner|2026-12-24 20:00|2026-12-24 21:00||"), ("Team trip next week", "Team trip|2026-12-28|2026-12-28||"), ("Review every 2 weeks", "Review|2026-12-24|2026-12-24|FREQ=WEEKLY;INTERVAL=2|"), ("Buy 3 apples", "Buy 3 apples|2026-12-24|2026-12-24||"),
        ] { assert_eq!(s(t), want, "{t}"); }
    }
}
