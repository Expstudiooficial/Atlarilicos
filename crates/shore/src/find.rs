//! Finding apps from a few letters, forgiving about spelling and aware of habits.
use serde::Deserialize;
#[derive(Deserialize)]
pub struct App { pub id: String, pub name: String, #[serde(default)] pub uses: u32, #[serde(default)] pub also: String }

fn fold(s: &str) -> Vec<char> { s.chars().flat_map(char::to_lowercase).map(|c| match c { 'à'..='å' => 'a', 'ç' | 'č' | 'ć' => 'c', 'è'..='ë' => 'e', 'ì'..='ï' => 'i', 'ñ' => 'n', 'ò'..='ö' => 'o', 'ù'..='ü' => 'u', 'š' => 's', 'ž' => 'z', c => c }).collect() }
/// Higher is better; None means it does not match at all.
pub fn score(q: &[char], name: &str) -> Option<i32> {
    let orig: Vec<char> = name.chars().collect();
    let n = fold(name);
    if q.is_empty() { return Some(0); }
    if n == q { return Some(1000); }
    if n.starts_with(q) { return Some(800 - n.len() as i32); }
    let start = |i: usize| i == 0 || !n[i - 1].is_alphanumeric() || n.len() == orig.len() && orig[i].is_uppercase() && orig[i - 1].is_lowercase();
    if let Some(i) = (0..n.len()).find(|&i| start(i) && n[i..].starts_with(q)) { return Some(650 - i as i32); }
    let init: Vec<char> = (0..n.len()).filter(|&i| start(i)).map(|i| n[i]).collect();
    let words: Vec<char> = (0..n.len()).filter(|&i| i == 0 || !n[i - 1].is_alphanumeric()).map(|i| n[i]).collect();
    if q.len() > 1 && (init.starts_with(q) || words.starts_with(q)) { return Some(600); }
    if let Some(i) = n.windows(q.len()).position(|w| w == q) { return Some(450 - i as i32); }
    let (mut i, mut gaps) = (0, 0);
    for c in q { let j = n[i..].iter().position(|x| x == c)?; gaps += j as i32; i += j + 1; }
    (gaps < 3 * q.len() as i32).then_some(250 - gaps * 10)
}
/// One wrong, missing or swapped letter near the start of the name.
fn typo(q: &[char], name: &str) -> bool {
    if q.len() < 4 { return false; }
    let n = fold(name);
    (q.len() - 1..=q.len() + 1).filter(|&l| l <= n.len()).any(|l| {
        let w = &n[..l];
        let a = q.iter().zip(w).take_while(|(a, b)| a == b).count();
        let (x, y) = (&q[a..], &w[a..]);
        x.len() == y.len() && (x.is_empty() || x[1..] == y[1..] || x.len() > 1 && x[0] == y[1] && x[1] == y[0] && x[2..] == y[2..]) || x.len() == y.len() + 1 && x[1..] == *y || y.len() == x.len() + 1 && y[1..] == *x
    })
}
pub fn rank(q: &str, apps: &[App], limit: usize) -> Vec<String> {
    let f = fold(q.trim());
    let mut v: Vec<(i32, &App)> = apps.iter().filter_map(|a| {
        let s = score(&f, &a.name).or_else(|| typo(&f, &a.name).then_some(200)).or_else(|| (!a.also.is_empty()).then(|| a.also.split(' ').filter_map(|w| score(&f, w)).max()).flatten().filter(|s| *s > 600).map(|s| s / 4))?;
        Some((s + (a.uses.min(5000) as f32).sqrt() as i32, a))
    }).collect();
    v.sort_by(|a, b| b.0.cmp(&a.0).then_with(|| a.1.name.to_lowercase().cmp(&b.1.name.to_lowercase())));
    v.into_iter().take(limit).map(|x| x.1.id.clone()).collect()
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn ranks_like_a_person_would() {
        let a: Vec<App> = [("YouTube", 0), ("YouTube Music", 900), ("PyCmd", 0), ("Camera", 0), ("Google Maps", 0), ("Calculator", 0), ("Pokémon GO", 0)].iter().map(|(n, u)| App { id: n.to_string(), name: n.to_string(), uses: *u, also: if *n == "Camera" { "photo picture".into() } else { String::new() } }).collect();
        let top = |q: &str| rank(q, &a, 9).first().cloned().unwrap_or_default();
        assert_eq!(top("youtube"), "YouTube"); assert_eq!(top("ym"), "YouTube Music"); assert_eq!(top("gm"), "Google Maps"); assert_eq!(top("cmd"), "PyCmd"); assert_eq!(top("pokemon"), "Pokémon GO");
        assert_eq!(top("camrea"), "Camera"); assert_eq!(top("calculater"), "Calculator"); assert_eq!(top("photo"), "Camera"); assert!(rank("zzzz", &a, 9).is_empty()); assert_eq!(rank("", &a, 3).len(), 3);
    }
}
