//! Pattern rules: thousands of patterns, one pass over the file.
use crate::{Kind, Level};
use aho_corasick::AhoCorasick;
use std::collections::HashSet;

struct Pat { rule: usize, must: bool, lead: usize, tail: Vec<Option<u8>> }
struct Rule { name: String, level: Level, kinds: Vec<Kind>, need: usize, musts: usize, why: String }
pub struct Rules { ac: AhoCorasick, pats: Vec<Pat>, rules: Vec<Rule>, pub longest: usize }

impl Rules {
    pub fn parse(sources: &[&str]) -> Result<Rules, String> {
        let (mut rules, mut pats, mut anchors): (Vec<Rule>, Vec<Pat>, Vec<Vec<u8>>) = (vec![], vec![], vec![]);
        for src in sources { for (ln, line) in src.lines().enumerate() {
            let line = line.trim();
            if line.is_empty() || line.starts_with('#') { continue; }
            let (tag, rest) = line.split_once(' ').ok_or(format!("line {}: incomplete", ln + 1))?;
            if tag == "rule" {
                let f: Vec<&str> = rest.split_whitespace().collect();
                let [name, level, kinds, need] = f[..] else { return Err(format!("line {}: rule needs a name, level, kinds and count", ln + 1)) };
                let level = match level { "malicious" => Level::Malicious, "suspicious" => Level::Suspicious, _ => return Err(format!("line {}: unknown level", ln + 1)) };
                let kinds = if kinds == "any" { vec![] } else { kinds.split(',').map(Kind::parse).collect::<Option<_>>().ok_or(format!("line {}: unknown kind", ln + 1))? };
                rules.push(Rule { name: name.into(), level, kinds, need: need.parse().map_err(|_| format!("line {}: bad count", ln + 1))?, musts: 0, why: String::new() });
                continue;
            }
            let id = rules.len().checked_sub(1).ok_or("pattern before any rule")?;
            let full: Vec<Option<u8>> = match tag {
                "=" | "!" => rest.bytes().map(Some).collect(),
                "x" => rest.split_whitespace().map(|h| if h == "??" { Ok(None) } else { u8::from_str_radix(h, 16).map(Some) }).collect::<Result<_, _>>().map_err(|_| format!("line {}: bad hex", ln + 1))?,
                "why" => { rules[id].why = rest.into(); continue }
                _ => return Err(format!("line {}: unknown '{tag}'", ln + 1)),
            };
            if tag == "!" { rules[id].musts += 1; }
            // Search for the longest fixed run, then check the bytes around it.
            let (mut best, mut i) = ((0, 0), 0);
            while i < full.len() { let s = i; while i < full.len() && full[i].is_some() { i += 1; } if i - s > best.1 { best = (s, i - s); } i += 1; }
            if best.1 < 3 { return Err(format!("line {}: needs at least 3 fixed bytes in a row", ln + 1)); }
            anchors.push(full[best.0..best.0 + best.1].iter().map(|b| b.unwrap()).collect());
            pats.push(Pat { rule: id, must: tag == "!", lead: best.0, tail: full });
        } }
        let longest = pats.iter().map(|p| p.tail.len()).max().unwrap_or(1);
        Ok(Rules { ac: AhoCorasick::new(&anchors).map_err(|e| e.to_string())?, pats, rules, longest })
    }
    pub fn len(&self) -> usize { self.rules.len() }
    pub fn is_empty(&self) -> bool { self.rules.is_empty() }
    pub fn feed(&self, data: &[u8], hits: &mut HashSet<usize>) {
        for m in self.ac.find_overlapping_iter(data) {
            let id = m.pattern().as_usize();
            if hits.contains(&id) { continue; }
            let p = &self.pats[id];
            let Some(s) = m.start().checked_sub(p.lead) else { continue };
            if s + p.tail.len() <= data.len() && p.tail.iter().zip(&data[s..]).all(|(a, b)| a.is_none_or(|a| a == *b)) { hits.insert(id); }
        }
    }
    pub fn verdicts(&self, kind: Kind, hits: &HashSet<usize>) -> Vec<(Level, String, String)> {
        let mut c = vec![(0, 0); self.rules.len()];
        for &h in hits { let p = &self.pats[h]; if p.must { c[p.rule].1 += 1 } else { c[p.rule].0 += 1 } }
        self.rules.iter().zip(c).filter(|(r, c)| c.0 >= r.need && c.1 == r.musts && (r.kinds.is_empty() || r.kinds.contains(&kind))).map(|(r, _)| (r.level, r.name.clone(), r.why.clone())).collect()
    }
}
