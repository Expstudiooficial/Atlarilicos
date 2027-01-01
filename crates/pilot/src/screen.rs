//! What is on the screen: the raw list Android gives, turned into a short numbered list a model can use.
use serde::Deserialize;

pub const CLICK: u32 = 1;
pub const EDIT: u32 = 2;
pub const SECRET: u32 = 4;
pub const SCROLL: u32 = 8;
pub const CHECKED: u32 = 16;
pub const CHECKABLE: u32 = 32;
pub const FOCUSED: u32 = 64;
pub const DISABLED: u32 = 128;

/// One thing Android says is on the screen. `up` is the number of the thing it is inside of, -1 for none.
#[derive(Deserialize, Clone, Debug, Default)]
#[serde(default)]
pub struct Raw { pub t: String, pub d: String, pub i: String, pub f: u32, pub b: [i32; 4], pub up: i32 }
#[derive(Deserialize, Clone, Debug, Default)]
#[serde(default)]
pub struct Raws { pub app: String, pub pkg: String, pub w: i32, pub h: i32, pub nodes: Vec<Raw>, pub now: String, pub shut: bool }

/// Something worth naming: a button, a field or a piece of text.
#[derive(Clone, Debug, Default)]
pub struct Thing { pub text: String, pub id: String, pub f: u32, pub b: [i32; 4] }
#[derive(Clone, Debug, Default)]
pub struct Screen { pub app: String, pub pkg: String, pub w: i32, pub h: i32, pub now: String, pub shut: bool, pub things: Vec<Thing> }

impl Thing {
    pub fn is(&self, f: u32) -> bool { self.f & f != 0 }
    pub fn middle(&self) -> (f64, f64) { ((self.b[0] + self.b[2]) as f64 / 2.0, (self.b[1] + self.b[3]) as f64 / 2.0) }
    fn holds(&self, x: f64, y: f64) -> bool { x >= self.b[0] as f64 && x < self.b[2] as f64 && y >= self.b[1] as f64 && y < self.b[3] as f64 }
    fn area(&self) -> i64 { (self.b[2] - self.b[0]) as i64 * (self.b[3] - self.b[1]) as i64 }
}
pub fn short(s: &str, n: usize) -> String {
    let s = s.split_whitespace().collect::<Vec<_>>().join(" ");
    if s.chars().count() <= n { s } else { s.chars().take(n.saturating_sub(1)).chain(['…']).collect() }
}

impl Screen {
    pub fn read(r: &Raws) -> Screen {
        let n = r.nodes.len();
        let own = |x: &Raw| -> String { if x.f & SECRET != 0 { return String::new(); } if !x.t.trim().is_empty() && !x.d.trim().is_empty() && !x.t.contains(x.d.trim()) { format!("{} ({})", x.t.trim(), x.d.trim()) } else if x.t.trim().is_empty() { x.d.trim().into() } else { x.t.trim().into() } };
        // The button a piece of text belongs to. Parents come before what is inside them.
        let mut boss = vec![usize::MAX; n];
        for i in 0..n {
            let up = r.nodes[i].up;
            let p = if up >= 0 && (up as usize) < i { up as usize } else { usize::MAX };
            boss[i] = if r.nodes[i].f & (CLICK | EDIT | CHECKABLE) != 0 { i } else if p != usize::MAX { boss[p] } else { usize::MAX };
        }
        let mut names: Vec<Vec<String>> = vec![vec![]; n];
        for (i, x) in r.nodes.iter().enumerate() { let t = own(x); if !t.is_empty() && boss[i] != usize::MAX && !names[boss[i]].contains(&t) && names[boss[i]].len() < 6 { names[boss[i]].push(t); } }
        let mut things = vec![];
        for (i, x) in r.nodes.iter().enumerate() {
            let b = [x.b[0].max(0), x.b[1].max(0), x.b[2].min(r.w), x.b[3].min(r.h)];
            if b[2] - b[0] < 3 || b[3] - b[1] < 3 { continue; }
            let acts = x.f & (CLICK | EDIT | CHECKABLE | SCROLL) != 0;
            let text = if boss[i] == i { names[i].join(", ") } else if boss[i] == usize::MAX { own(x) } else { continue };
            if text.is_empty() && !acts || !acts && things.iter().any(|t: &Thing| t.text == text && t.b == b) { continue; }
            // A huge button without a name is only a background.
            if text.is_empty() && x.i.is_empty() && x.f & (EDIT | SCROLL | CHECKABLE) == 0 && (b[2] - b[0]) as i64 * (b[3] - b[1]) as i64 > r.w as i64 * r.h as i64 / 3 { continue; }
            things.push(Thing { text, id: x.i.rsplit('/').next().unwrap_or("").into(), f: x.f, b });
        }
        Screen { app: short(&r.app, 60), pkg: r.pkg.clone(), w: r.w.max(1), h: r.h.max(1), now: r.now.clone(), shut: r.shut, things }
    }
    /// Keeps at most `most` things: what can be used first, then text, in the order of the screen.
    pub fn trim(&mut self, most: usize) {
        if self.things.len() <= most { return; }
        let acts = |t: &Thing| t.is(CLICK | EDIT | CHECKABLE);
        let mut left = most - (self.things.iter().filter(|t| acts(t)).count()).min(most * 3 / 4);
        let mut room = most - left.min(most);
        self.things.retain(|t| { let k = if acts(t) { &mut room } else { &mut left }; if *k > 0 { *k -= 1; true } else { false } });
    }
    /// How the screen is told to a model. `say` turns a place in pixels into the numbers this model uses.
    pub fn tell(&self, len: usize, say: impl Fn(f64, f64) -> (i64, i64)) -> String {
        if self.shut { return "The screen is off or locked.".into(); }
        let mut o = format!("On screen: {}{}", if self.app.is_empty() { "unknown app" } else { &self.app }, if self.pkg.is_empty() { String::new() } else { format!(" [{}]", self.pkg) });
        if !self.now.is_empty() { o += &format!(" · {}", self.now); }
        if self.things.is_empty() { o += "\nAndroid lists nothing here. Use the picture and places."; }
        for (i, t) in self.things.iter().enumerate() {
            let (x, y) = t.middle();
            let (x, y) = say(x, y);
            let kind = if t.is(SECRET) { "password field" } else if t.is(EDIT) { "field" } else if t.is(CHECKABLE) { if t.is(CHECKED) { "switch on" } else { "switch off" } } else if t.is(CLICK) { "button" } else if t.is(SCROLL) { "list" } else { "text" };
            let name = if t.text.is_empty() { if t.id.is_empty() { String::new() } else { format!(" ({})", short(&t.id.replace('_', " "), 30)) } } else { format!(" \"{}\"", short(&t.text, len)) };
            o += &format!("\n[{}] {kind}{name}{}{} at {x},{y}", i + 1, if t.is(FOCUSED) && t.is(EDIT) { ", typing here" } else { "" }, if t.is(DISABLED) { ", greyed out" } else { "" });
        }
        o
    }
    /// What a finger at this place would press: the smallest usable thing under it.
    pub fn under(&self, x: f64, y: f64) -> Option<&Thing> { self.things.iter().filter(|t| t.is(CLICK | EDIT | CHECKABLE) && t.holds(x, y)).min_by_key(|t| t.area()) }
    /// The same thing on a newer screen. Only an exact match of its name and kind counts.
    pub fn again(&self, old: &Thing) -> Option<&Thing> {
        let far = |t: &Thing| { let (a, b) = (t.middle(), old.middle()); (a.0 - b.0).abs() + (a.1 - b.1).abs() };
        let kind = CLICK | EDIT | CHECKABLE | SECRET;
        self.things.iter().filter(|t| t.f & kind == old.f & kind && t.id == old.id && (t.text == old.text || old.is(EDIT))).filter(|t| !old.text.is_empty() || !old.id.is_empty() || far(t) < 40.0).min_by(|a, b| far(a).total_cmp(&far(b)))
    }
}
