//! Atla's brain. It never touches the phone or the network itself: each call takes what happened and returns the next step,
//! which keeps every rule about safety in one place that can be tested.
pub mod brain;
pub mod quick;
pub mod risk;
pub mod screen;
pub mod small;
pub mod tools;
use brain::{Brain, Call, Kind, Said, Shot};
use screen::*;
use serde::Deserialize;
use serde_json::{json, Value};
use small::Small;
use std::collections::VecDeque;

#[derive(Deserialize, Default)]
#[serde(default)]
pub struct Setup { pub service: String, pub url: String, pub key: String, pub model: String, pub effort: String, pub steps: u32, pub ask_all: bool, pub notes: Vec<String>, pub about: String, pub apps: Vec<App>, pub rights: bool, pub scripts: Vec<String> }
#[derive(Deserialize, Default, Clone)]
#[serde(default)]
pub struct App { pub name: String, pub pkg: String, pub go: String }

enum Mind { Far(Brain), Near(Small) }
/// Something that waits for the person, and what to do with the answer.
enum Wait { Yes(Call, Value), Words(Call), Hand(Call), More }
pub struct Pilot { mind: Mind, apps: Vec<App>, seen: Screen, todo: VecDeque<Call>, done: Vec<(Call, String)>, now: Option<Call>, wait: Option<Wait>, steps: u32, used: u32, ask_all: bool, near: bool, pixels: bool, view: (i32, i32), pub notes: Vec<String>, scripts: Vec<String> }

impl Pilot {
    pub fn new(s: Setup) -> Result<Pilot, String> {
        let kind = brain::kind(&s.service);
        let (home, first) = brain::home(&s.service);
        let near = kind == Kind::Local;
        let mut who = if near { tools::WHO_SMALL } else { tools::WHO }.to_string();
        if !s.about.is_empty() { who += &format!("\n\nAbout this phone: {}", s.about); }
        let scripts: Vec<String> = s.scripts.iter().map(|x| short(x, 60)).take(40).collect();
        if !scripts.is_empty() { who += &format!("\n\nThe person's own programs in Code that you may run with run_script: {}.", scripts.join(", ")); }
        if !s.notes.is_empty() { who += "\n\nWhat the person asked you to remember:"; for n in &s.notes { who += &format!("\n- {}", short(n, 200)); } }
        if kind == Kind::Gemini { who += "\n\nPlaces on the screen are from 0 to 1000, across and down."; } else if !near { who += "\n\nPlaces on the screen are in pixels of the newest picture."; }
        let mind = if near { Mind::Near(Small::new(who)) } else {
            let url = brain::safe_url(if s.url.trim().is_empty() { home } else { &s.url })?;
            let model = if s.model.trim().is_empty() { first } else { s.model.trim() };
            if model.is_empty() { return Err("Pick a model in Atla's settings first".into()); }
            if !model.chars().all(|c| c.is_ascii_alphanumeric() || "-_.:/@".contains(c)) || model.contains("..") { return Err("That model name does not work".into()); }
            if s.key.trim().is_empty() && !home.is_empty() { return Err("Add your key in Atla's settings first".into()); }
            Mind::Far(Brain::new(kind, url, s.key.trim().into(), model.into(), if s.effort.is_empty() { "low".into() } else { s.effort }, who))
        };
        Ok(Pilot { mind, apps: s.apps, seen: Screen::default(), todo: VecDeque::new(), done: vec![], now: None, wait: None, steps: s.steps.clamp(3, 500), used: 0, ask_all: s.ask_all, near, pixels: kind != Kind::Gemini && !near, view: (0, 0), notes: vec![], scripts })
    }
    /// The newest screen. `view` is the size of the pictures that go with it.
    fn look(&mut self, r: &Raws, view: (i32, i32)) { self.seen = Screen::read(r); self.seen.trim(if self.near { 45 } else { 110 }); if view.0 > 0 { self.view = view; } }
    /// True when the list says so little that a picture is needed.
    pub fn thin(&self) -> bool { self.seen.things.iter().filter(|t| t.is(CLICK | EDIT | CHECKABLE)).count() < 4 }
    fn told(&self) -> String {
        let (w, h) = (self.seen.w as f64, self.seen.h as f64);
        let (vw, vh) = if self.pixels && self.view.0 > 0 { (self.view.0 as f64, self.view.1 as f64) } else if self.pixels { (w, h) } else { (1000.0, 1000.0) };
        let mut t = self.seen.tell(if self.near { 50 } else { 110 }, |x, y| ((x / w * vw).round() as i64, (y / h * vh).round() as i64));
        if self.pixels && self.view.0 > 0 { t += &format!("\n(Picture: {}x{} pixels)", self.view.0, self.view.1); }
        t
    }
    fn place(&self, a: &Value, kx: &str, ky: &str) -> Option<(f64, f64)> {
        let (x, y) = (num(&a[kx])?, num(&a[ky])?);
        let (vw, vh) = if !self.pixels { (1000.0, 1000.0) } else if self.view.0 > 0 { (self.view.0 as f64, self.view.1 as f64) } else { (self.seen.w as f64, self.seen.h as f64) };
        if x < 0.0 || y < 0.0 || x > vw || y > vh { return None; }
        Some(((x / vw).clamp(0.001, 0.999), (y / vh).clamp(0.001, 0.999)))
    }
    /// The person says something: a new task, or more about the running one.
    pub fn say(&mut self, words: &str, r: &Raws, view: (i32, i32), shots: &[Shot]) -> Value {
        // Whatever was still open gets an answer first, because every service wants one for each step.
        let mut done = std::mem::take(&mut self.done);
        if let Some(c) = self.now.take() { done.push((c, "Stopped by the person.".into())); }
        match self.wait.take() { Some(Wait::Yes(c, _) | Wait::Words(c) | Wait::Hand(c)) => done.push((c, "Stopped by the person.".into())), _ => {} }
        for c in self.todo.drain(..) { done.push((c, "Not done, stopped by the person.".into())); }
        self.used = 0;
        self.look(r, view);
        let screen = self.told();
        match &mut self.mind { Mind::Far(b) => b.tell(done, Some(&format!("{words}\n\n{screen}")), shots), Mind::Near(s) => s.tell(done, Some(words), &screen, shots) }
        self.think()
    }
    fn think(&mut self) -> Value {
        if self.used >= self.steps { self.wait = Some(Wait::More); return json!({ "do": "more", "text": format!("I have taken {} steps. Shall I keep going?", self.used) }); }
        self.used += 1;
        match &self.mind { Mind::Far(b) => b.request(), Mind::Near(_) => json!({ "do": "local" }) }
    }
    pub fn prompt(&self) -> Vec<small::Bit> { match &self.mind { Mind::Near(s) => s.prompt(), _ => vec![] } }
    /// The answer of a service, or the raw words of the model on the phone.
    pub fn heard(&mut self, status: u32, body: &str, wait: u64, r: &Raws) -> Value {
        let s = match &mut self.mind { Mind::Far(b) => b.read(status, body, wait), Mind::Near(s) => if status == 200 { s.read(body) } else { Said::Fail(body.into()) } };
        match s {
            Said::Fail(t) => json!({ "do": "fail", "text": t }),
            Said::Again(ms) => { if self.near { return self.think(); } let Mind::Far(b) = &self.mind else { unreachable!() }; let mut q = b.request(); q["wait"] = json!(ms); q }
            Said::Words(t) => json!({ "do": "done", "text": t }),
            Said::Do { calls, words } => { self.todo = calls.into(); let mut v = self.step(r); if !words.is_empty() { v["say"] = json!(words); } v }
        }
    }
    /// The next waiting call, or back to the model when all are done.
    fn step(&mut self, r: &Raws) -> Value {
        while let Some(c) = self.todo.pop_front() {
            match self.plan(&c, r) {
                Ok(act) => return self.guard(c, act),
                Err(Stop::Say(t)) => self.done.push((c, t)),
                Err(Stop::Ask(v)) => { self.wait = Some(Wait::Words(c)); return v; }
                Err(Stop::Hand(t)) => { self.wait = Some(Wait::Hand(c)); return json!({ "do": "hand", "text": t }); }
            }
        }
        json!({ "do": "look" })
    }
    /// Asks the person first when a step matters.
    fn guard(&mut self, c: Call, act: Value) -> Value {
        let why = act["why"].as_str().unwrap_or("").to_string();
        if !why.is_empty() || self.ask_all && !matches!(c.name.as_str(), "wait" | "watch" | "apps") {
            let v = json!({ "do": "confirm", "title": act["label"], "why": why, "act": act });
            self.wait = Some(Wait::Yes(c, act));
            return v;
        }
        self.now = Some(c);
        act
    }
    /// The person answered: yes or no, or words.
    pub fn answer(&mut self, yes: bool, words: &str, r: &Raws) -> Value {
        match self.wait.take() {
            Some(Wait::Yes(c, mut act)) => {
                if !yes { self.done.push((c, "The person said no. Do not do this.".into())); self.refuse(); return json!({ "do": "look" }); }
                // Time has passed, so the button must still be there, under the same name.
                match self.plan(&c, r) { Ok(a) if a["label"] == act["label"] => act = a, _ => { self.done.push((c, "The screen changed while the person was asked. Look again.".into())); self.refuse(); return json!({ "do": "look" }); } }
                self.now = Some(c);
                act["why"] = json!("");
                act
            }
            Some(Wait::Words(c)) => { self.done.push((c, if yes { format!("The person answered: {words}") } else { "The person did not want to answer.".into() })); self.step(r) }
            Some(Wait::Hand(c)) => { self.done.push((c, if yes { "The person did this part. Look at the screen and go on.".into() } else { "The person did not do it.".into() })); self.refuse(); json!({ "do": "look" }) }
            Some(Wait::More) => { if yes { self.used = 0; return self.think(); } json!({ "do": "done", "text": "Stopped." }) }
            None => json!({ "do": "done", "text": "" }),
        }
    }
    fn refuse(&mut self) { for c in self.todo.drain(..) { self.done.push((c, "Not done, because the step before it was not.".into())); } }
    /// What came of the last step.
    pub fn did(&mut self, ok: bool, text: &str, r: &Raws) -> Value {
        if let Some(c) = self.now.take() { self.done.push((c, if ok { if text.is_empty() { "Done.".into() } else { text.into() } } else { format!("This did not work: {text}") })); }
        if !ok { self.refuse(); }
        // Later calls of the same answer were meant for the screen of that time.
        if self.todo.is_empty() { json!({ "do": "look" }) } else { self.step(r) }
    }
    /// The fresh screen after the steps, and on to the next thought.
    pub fn saw(&mut self, r: &Raws, view: (i32, i32), shots: &[Shot]) -> Value {
        self.look(r, view);
        let screen = self.told();
        let mut done = std::mem::take(&mut self.done);
        match &mut self.mind { Mind::Far(b) => { if let Some(l) = done.last_mut() { l.1 += &format!("\n\n{screen}"); b.tell(done, None, shots); } else { b.tell(vec![], Some(&screen), shots); } } Mind::Near(s) => s.tell(done, None, &screen, shots) }
        self.think()
    }

    /// Turns a call into something the phone can do. `r` is the screen as it is right now, `self.seen` the one the model saw.
    fn plan(&mut self, c: &Call, r: &Raws) -> Result<Value, Stop> {
        let (a, now) = (&c.args, Screen::read(r));
        if tools::find(&c.name).is_none() { return Err(Stop::Say(format!("There is no tool called {}.", c.name))); }
        let s = |k: &str| a[k].as_str().unwrap_or("").trim().to_string();
        let n = |k: &str, d: f64, lo: f64, hi: f64| num(&a[k]).unwrap_or(d).clamp(lo, hi);
        let flag = if a["important"] == true { "do this" } else { "" };
        let hands = |now: &Screen| -> Result<(), Stop> {
            if now.shut { return Err(Stop::Say("The screen is off or locked. Only the person can unlock it.".into())); }
            if risk::hands_off(&now.pkg) { return Err(Stop::Hand(format!("{} decides about your safety, so only you may press here. Tap Continue when you are done.", if now.app.is_empty() { "This screen" } else { &now.app }))); }
            Ok(())
        };
        // The thing with this number, where it is now.
        let thing = |k: &str| -> Result<Option<Thing>, Stop> {
            let Some(i) = num(&a[k]) else { return Ok(None) };
            let Some(t) = self.seen.things.get((i as usize).wrapping_sub(1)) else { return Err(Stop::Say(format!("There is no number {i} on this screen. The newest list has 1 to {}.", self.seen.things.len()))) };
            now.again(t).cloned().map(Some).ok_or_else(|| Stop::Say(format!("\"{}\" is not there any more, the screen changed.", short(&t.text, 40))))
        };
        let part = |t: &Thing| { let (x, y) = t.middle(); (x / now.w as f64, y / now.h as f64) };
        let name = |t: &Thing| if t.text.is_empty() { if t.id.is_empty() { "this".into() } else { short(&t.id.replace('_', " "), 30) } } else { format!("\"{}\"", short(&t.text, 40)) };
        Ok(match c.name.as_str() {
            "tap" => {
                hands(&now)?;
                let (x, y, t) = match thing("number")? { Some(t) => { let (x, y) = part(&t); (x, y, Some(t)) } None => { let (x, y) = self.place(a, "x", "y").ok_or_else(|| Stop::Say("Give a number from the list, or x and y inside the picture.".into()))?; (x, y, now.under(x * now.w as f64, y * now.h as f64).cloned()) } };
                // Under the finger there may be a button inside the one that was named.
                let hit = now.under(x * now.w as f64, y * now.h as f64).cloned().or(t);
                let why = hit.as_ref().and_then(risk::of_press).unwrap_or(flag);
                let hold = a["hold"] == true;
                json!({ "do": "act", "act": "tap", "x": x, "y": y, "hold": hold, "label": format!("{} {}", if hold { "Hold" } else { "Tap" }, hit.as_ref().map_or("here".into(), name)), "why": why })
            }
            "type" => {
                hands(&now)?;
                let t = match thing("number")? { Some(t) => Some(t), None => now.things.iter().find(|t| t.is(EDIT) && t.is(FOCUSED)).or_else(|| { let mut f = now.things.iter().filter(|t| t.is(EDIT)); match (f.next(), f.next()) { (Some(t), None) => Some(t), _ => None } }).cloned() };
                if let Some(t) = &t { if t.is(SECRET) { return Err(Stop::Hand("Please type this yourself. I do not see or touch passwords. Tap Continue when you are done.".into())); } }
                let text = s("text");
                if text.chars().count() > 8000 { return Err(Stop::Say("That text is too long.".into())); }
                let enter = a["enter"] == true;
                let why = if enter { risk::of_enter(t.as_ref(), &now.pkg).unwrap_or(flag) } else { flag };
                let (x, y) = t.as_ref().map_or((-1.0, -1.0), part);
                json!({ "do": "act", "act": "type", "x": x, "y": y, "text": text, "add": a["add"] == true, "enter": enter, "label": format!("Type \"{}\"", short(&text, 60)), "why": why })
            }
            "scroll" => {
                hands(&now)?;
                let list = thing("number")?;
                let b = list.map_or([0, 0, now.w, now.h], |t| t.b);
                let (l, t, w, h) = (b[0] as f64 / now.w as f64, b[1] as f64 / now.h as f64, (b[2] - b[0]) as f64 / now.w as f64, (b[3] - b[1]) as f64 / now.h as f64);
                let p = path(&s("direction"));
                json!({ "do": "act", "act": "swipe", "x": l + w * p[0], "y": t + h * p[1], "x2": l + w * p[2], "y2": t + h * p[3], "ms": 260, "label": "Scroll", "why": "" })
            }
            "drag" => {
                hands(&now)?;
                let (p, q) = (self.place(a, "x", "y"), self.place(a, "x2", "y2"));
                let (Some(p), Some(q)) = (p, q) else { return Err(Stop::Say("Those places are not on the screen.".into())) };
                // "Slide to pay" is a button too.
                let why = now.under(p.0 * now.w as f64, p.1 * now.h as f64).and_then(risk::of_press).unwrap_or(flag);
                json!({ "do": "act", "act": "swipe", "x": p.0, "y": p.1, "x2": q.0, "y2": q.1, "ms": n("ms", 400.0, 50.0, 3000.0) as i64, "label": "Drag", "why": why })
            }
            "auto_scroll" => {
                hands(&now)?;
                let p = path(&s("direction"));
                let (m, e) = (n("minutes", 5.0, 0.1, 180.0), n("every", 15.0, 2.0, 600.0));
                json!({ "do": "act", "act": "auto", "x": p[0], "y": p[1], "x2": p[2], "y2": p[3], "ms": 260, "seconds": (m * 60.0) as i64, "every": e as i64, "pkg": now.pkg, "label": format!("Scroll every {} s for {}", e as i64, if m < 1.0 { format!("{} s", (m * 60.0) as i64) } else { format!("{m:.0} min") }), "why": "" })
            }
            "key" => {
                let k = s("name");
                if k == "enter" { hands(&now)?; }
                let f = now.things.iter().find(|t| t.is(EDIT) && t.is(FOCUSED));
                let why = if k == "enter" { risk::of_enter(f, &now.pkg).unwrap_or("") } else { "" };
                json!({ "do": "act", "act": "key", "key": k, "label": match k.as_str() { "back" => "Go back".into(), "home" => "Go home".into(), _ => format!("Press {}", k.replace('_', " ")) }, "why": why })
            }
            "open_app" | "close_app" => {
                let q = s("name");
                let Some(x) = pick(&self.apps, &q) else { let l: Vec<_> = near_names(&self.apps, &q); return Err(Stop::Say(format!("No app called \"{q}\" is on this phone.{}", if l.is_empty() { String::new() } else { format!(" Close to it: {}.", l.join(", ")) }))) };
                let open = c.name == "open_app";
                json!({ "do": "act", "act": if open { "open" } else { "close" }, "app": x.go, "pkg": x.pkg, "label": format!("{} {}", if open { "Open" } else { "Close" }, x.name), "why": "" })
            }
            "open_link" => {
                let l = s("link");
                let web = l.to_lowercase().starts_with("https://") || l.to_lowercase().starts_with("http://");
                if l.is_empty() || l.contains("://") && !web { return Err(Stop::Say("Only web addresses and search words work here.".into())); }
                json!({ "do": "act", "act": "link", "link": l, "web": web, "label": format!("Open {}", short(&l, 50)), "why": "" })
            }
            "wait" => json!({ "do": "act", "act": "wait", "seconds": n("seconds", 2.0, 1.0, 30.0), "label": "Wait", "why": "" }),
            "watch" => json!({ "do": "act", "act": "watch", "seconds": n("seconds", 5.0, 1.0, 20.0), "label": "Watch", "why": "" }),
            "apps" => return Err(Stop::Say(format!("Apps: {}", self.apps.iter().map(|a| short(&a.name, 30)).take(300).collect::<Vec<_>>().join(", ")))),
            "ask" => return Err(Stop::Ask(json!({ "do": "ask", "text": short(&s("question"), 400), "choices": a["choices"].as_array().into_iter().flatten().filter_map(|x| x.as_str()).map(|x| short(x, 60)).take(4).collect::<Vec<_>>() }))),
            "phone" => json!({ "do": "act", "act": "phone", "what": s("what"), "value": n("value", 1.0, 0.0, 100.0) as i64, "label": format!("Set {}", s("what").replace('_', " ")), "why": "" }),
            "timer" => json!({ "do": "act", "act": "timer", "seconds": n("seconds", 60.0, 1.0, 86400.0) as i64, "text": short(&s("label"), 60), "label": "Start a timer", "why": "" }),
            "run_script" => {
                let q = s("name").trim().to_lowercase();
                let Some(n) = self.scripts.iter().find(|x| x.to_lowercase() == q || x.rsplit_once('.').is_some_and(|p| p.0.to_lowercase() == q)) else { return Err(Stop::Say(if self.scripts.is_empty() { "The person has not shared any programs with you. They can in Code, in a program's menu.".into() } else { format!("There is no program called \"{q}\". These can run: {}.", self.scripts.join(", ")) })) };
                json!({ "do": "act", "act": "script", "name": n, "input": short(&s("input"), 2000), "label": format!("Run {n}"), "why": "" })
            }
            "alarm" => json!({ "do": "act", "act": "alarm", "hour": n("hour", 7.0, 0.0, 23.0) as i64, "minute": n("minute", 0.0, 0.0, 59.0) as i64, "text": short(&s("label"), 60), "label": "Set an alarm", "why": "" }),
            _ => { let t = short(&s("note"), 200); if t.is_empty() || t.chars().filter(|c| c.is_ascii_digit()).count() > 7 { return Err(Stop::Say("This cannot be kept. Notes are short sentences without long numbers.".into())); } json!({ "do": "act", "act": "note", "text": t, "label": format!("Remember: {t}"), "why": "remember this" }) }
        })
    }
}
enum Stop { Say(String), Ask(Value), Hand(String) }
fn num(v: &Value) -> Option<f64> { v.as_f64().or_else(|| v.as_str().and_then(|s| s.trim().trim_matches(['[', ']']).parse().ok())).filter(|n| n.is_finite()) }
/// Where a finger goes to show more in a direction, as parts of the area.
fn path(d: &str) -> [f64; 4] { match d { "up" => [0.5, 0.3, 0.5, 0.75], "left" => [0.2, 0.5, 0.85, 0.5], "right" => [0.85, 0.5, 0.2, 0.5], _ => [0.5, 0.75, 0.5, 0.25] } }

fn plain(s: &str) -> String { s.to_lowercase().chars().filter(|c| c.is_alphanumeric()).collect() }
fn off(a: &str, b: &str) -> usize {
    let b: Vec<char> = b.chars().collect();
    let mut row: Vec<usize> = (0..=b.len()).collect();
    for (i, x) in a.chars().enumerate() { let mut last = row[0]; row[0] = i + 1; for (j, y) in b.iter().enumerate() { let t = row[j + 1]; row[j + 1] = (last + (x != *y) as usize).min(t + 1).min(row[j] + 1); last = t; } }
    row[b.len()]
}
/// Finds an app the way people name it, with small slips allowed.
fn pick<'a>(l: &'a [App], q: &str) -> Option<&'a App> {
    let q = plain(q);
    if q.is_empty() { return None; }
    let score = |a: &App| { let n = plain(&a.name); if n == q { 0 } else if n.starts_with(&q) { 10 + n.len() - q.len() } else if q.chars().count() > 2 && n.contains(&q) { 100 + n.len() } else if n.chars().count() > 3 && q.contains(&n) { 200 + q.len() - n.len() } else { let d = off(&n, &q); if d <= 1 + q.chars().count() / 6 && q.chars().count() > 3 { 300 + d } else if q.len() > 3 && a.pkg.split('.').any(|p| p == q) { 400 } else { usize::MAX } } };
    l.iter().map(|a| (score(a), a)).filter(|x| x.0 < usize::MAX).min_by_key(|x| x.0).map(|x| x.1)
}
fn near_names(l: &[App], q: &str) -> Vec<String> { let q = plain(q); let mut v: Vec<_> = l.iter().map(|a| (off(&plain(&a.name), &q), &a.name)).collect(); v.sort(); v.into_iter().take(4).map(|x| x.1.clone()).collect() }

#[cfg(test)]
mod tests;
