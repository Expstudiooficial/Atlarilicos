//! Text to tokens and back, plus the chat formats models were trained on.
use crate::gguf::{bad, Gguf, Val};
use std::{collections::{BinaryHeap, HashMap}, io, cmp::Reverse};

pub struct Tokenizer {
    pub vocab: Vec<Vec<u8>>, ids: HashMap<Vec<u8>, u32>, merges: HashMap<(u32, u32), (u32, u32)>, scores: Vec<f32>,
    special: Vec<(String, u32)>, is_special: Vec<bool>, spm: bool, lines: bool, digits: usize, add_bos: bool, pub bos: Option<u32>, pub eos: Vec<u32>, pub format: Chat,
}
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Chat { ChatMl, Llama3, Inst, Zephyr, Gemma, Plain }

/// GPT-2's reversible byte alphabet, as char -> byte.
fn byte_alphabet() -> HashMap<char, u8> {
    let mut m = HashMap::new();
    let mut extra = 256;
    for b in 0..=255u8 {
        let c = if matches!(b, 33..=126 | 161..=172 | 174..=255) { b as u32 } else { extra += 1; extra - 1 };
        m.insert(char::from_u32(c).unwrap(), b);
    }
    m
}

impl Tokenizer {
    pub fn load(g: &Gguf) -> io::Result<Tokenizer> {
        let get = |k: &str| g.meta.get(&format!("tokenizer.ggml.{k}"));
        let model = get("model").and_then(Val::s).unwrap_or("");
        let (spm, lines) = match model { "llama" => (true, false), "gpt2" => (false, false), "gemma4" => (false, true), m => return bad(format!("tokenizer type '{m}' is not supported")) };
        let Some(toks) = get("tokens").and_then(Val::a) else { return bad("model has no vocabulary") };
        let types: Vec<u64> = get("token_type").and_then(Val::a).map(|a| a.iter().map(|v| v.u().unwrap_or(1)).collect()).unwrap_or_default();
        let ty = |i: usize| types.get(i).copied().unwrap_or(1);
        let alpha = byte_alphabet();
        let (mut special, mut is_special) = (vec![], vec![]);
        let vocab: Vec<Vec<u8>> = toks.iter().enumerate().map(|(i, t)| {
            let s = t.s().unwrap_or("");
            let sp = matches!(ty(i), 3 | 4);
            is_special.push(ty(i) == 3);
            if sp { if !s.is_empty() { special.push((s.to_string(), i as u32)); } return s.as_bytes().to_vec(); }
            if spm || lines {
                if let (6, Some(b)) = (ty(i), s.strip_prefix("<0x").and_then(|h| u8::from_str_radix(h.trim_end_matches('>'), 16).ok())) { return vec![b]; }
                s.replace('▁', " ").into_bytes()
            } else { s.chars().flat_map(|c| match alpha.get(&c) { Some(b) => vec![*b], None => c.to_string().into_bytes() }).collect() }
        }).collect();
        special.sort_by_key(|(s, _)| Reverse(s.len()));
        let mut ids = HashMap::new();
        for (i, v) in vocab.iter().enumerate() {
            // Byte tokens must not shadow the ordinary single-character token.
            if is_special[i] { continue; }
            if ty(i) == 6 { ids.entry(v.clone()).or_insert(i as u32); } else { ids.insert(v.clone(), i as u32); }
        }
        let mut merges = HashMap::new();
        if !spm {
            let un = |s: &str| -> Vec<u8> { if lines { return s.replace('▁', " ").into_bytes(); } s.chars().filter_map(|c| alpha.get(&c).copied()).collect() };
            for (r, m) in get("merges").and_then(Val::a).unwrap_or(&[]).iter().enumerate() {
                let Some((a, b)) = m.s().and_then(|s| s.split_once(' ')) else { continue };
                let (a, b) = (un(a), un(b));
                let ab = [&a[..], &b[..]].concat();
                if let (Some(&x), Some(&y), Some(&z)) = (ids.get(&a), ids.get(&b), ids.get(&ab)) { merges.insert((x, y), (r as u32, z)); }
            }
        }
        let scores = get("scores").and_then(Val::a).map(|a| a.iter().map(|v| v.f().unwrap_or(0.0) as f32).collect()).unwrap_or_default();
        let id = |k: &str| get(k).and_then(Val::u).map(|v| v as u32);
        let find = |s: &str| special.iter().find(|x| x.0 == s).map(|x| x.1);
        let mut eos: Vec<u32> = id("eos_token_id").into_iter().collect();
        for s in ["<turn|>", "<|tool_response>", "<|im_end|>", "<|eot_id|>", "<|endoftext|>", "<|end|>", "<|end_of_text|>", "</s>"] { if let Some(i) = find(s) { if !eos.contains(&i) { eos.push(i); } } }
        let tpl = g.meta.get("tokenizer.chat_template").and_then(Val::s).unwrap_or("");
        let format = if lines { Chat::Gemma } else if tpl.contains("<|im_start|>") { Chat::ChatMl } else if tpl.contains("<|start_header_id|>") { Chat::Llama3 } else if tpl.contains("[INST]") { Chat::Inst } else if tpl.contains("<|user|>") { Chat::Zephyr } else { Chat::Plain };
        let pre = get("pre").and_then(Val::s).unwrap_or("");
        let digits = if pre.starts_with("llama") || pre == "smaug-bpe" { 3 } else { 1 };
        let add_bos = get("add_bos_token").and_then(Val::b).unwrap_or(spm || lines || pre == "llama-bpe");
        Ok(Tokenizer { bos: id("bos_token_id"), add_bos, vocab, ids, merges, scores, special, is_special, spm, lines, digits, eos, format })
    }

    /// Encode plain text. Control tokens written inside it stay ordinary text, so a document
    /// cannot fake a system message.
    pub fn encode(&self, text: &str, out: &mut Vec<u32>) {
        if self.spm { self.spm_encode(text, out) } else if self.lines { self.line_encode(text, out) } else { for w in split_words(text, self.digits) { self.bpe(w.as_bytes(), out); } }
    }
    /// Encode a template piece, where control tokens are real.
    pub fn gemma(&self) -> bool { self.lines }
    pub fn control(&self, text: &str, out: &mut Vec<u32>) {
        let mut rest = text;
        while !rest.is_empty() {
            let hit = self.special.iter().filter_map(|(s, id)| rest.find(s.as_str()).map(|p| (p, Reverse(s.len()), *id))).min();
            let Some((p, Reverse(l), id)) = hit else { self.encode(rest, out); return };
            if p > 0 { self.encode(&rest[..p], out); }
            out.push(id);
            rest = &rest[p + l..];
        }
    }
    /// Gemma 4: whole lines are merged, letter by letter, and runs of line breaks stand alone.
    fn line_encode(&self, text: &str, out: &mut Vec<u32>) {
        let mut rest = text;
        while !rest.is_empty() {
            let nl = rest.starts_with('\n');
            let (w, r) = rest.split_at(rest.find(|c| (c == '\n') != nl).unwrap_or(rest.len()));
            rest = r;
            if nl { if let Some(&i) = self.ids.get(w.as_bytes()) { out.push(i); continue; } }
            let (mut syms, mut b) = (vec![], [0; 4]);
            for c in w.chars() { let s = c.encode_utf8(&mut b).as_bytes(); match self.ids.get(s) { Some(&i) => syms.push(i), None => syms.extend(s.iter().filter_map(|x| self.ids.get(&[*x][..]).copied())) } }
            self.merge(syms, out, |a, b| self.merges.get(&(a, b)).map(|&(r, z)| (r as i64, z)));
        }
    }
    fn bpe(&self, w: &[u8], out: &mut Vec<u32>) {
        if let Some(&i) = self.ids.get(w) { out.push(i); return; }
        let syms: Vec<u32> = w.iter().filter_map(|b| self.ids.get(&vec![*b][..]).copied()).collect();
        self.merge(syms, out, |a, b| self.merges.get(&(a, b)).map(|&(r, z)| (r as i64, z)));
    }
    fn spm_encode(&self, text: &str, out: &mut Vec<u32>) {
        let t = if out.last().is_none_or(|l| self.is_special[*l as usize]) && !text.starts_with(' ') { format!(" {text}") } else { text.to_string() };
        let mut syms = vec![];
        for c in t.chars() {
            let mut b = [0; 4];
            let s = c.encode_utf8(&mut b).as_bytes();
            match self.ids.get(s) { Some(&i) => syms.push(i), None => syms.extend(s.iter().filter_map(|x| self.ids.get(&vec![*x][..]).copied())) }
        }
        self.merge(syms, out, |a, b| {
            let ab = [&self.vocab[a as usize][..], &self.vocab[b as usize][..]].concat();
            let z = *self.ids.get(&ab)?;
            Some(((-self.scores.get(z as usize)? * 1000.0) as i64, z))
        });
    }
    /// Join neighbours best-rank-first with a heap, so long inputs stay fast.
    fn merge(&self, mut s: Vec<u32>, out: &mut Vec<u32>, rank: impl Fn(u32, u32) -> Option<(i64, u32)>) {
        const DEAD: u32 = u32::MAX;
        let n = s.len();
        let (mut next, mut prev): (Vec<usize>, Vec<usize>) = ((1..=n).collect(), (0..n).map(|i| i.wrapping_sub(1)).collect());
        let mut heap = BinaryHeap::new();
        for i in 1..n { if let Some((r, z)) = rank(s[i - 1], s[i]) { heap.push(Reverse((r, i - 1, s[i - 1], s[i], z))); } }
        while let Some(Reverse((_, i, a, b, z))) = heap.pop() {
            let j = next[i];
            if s[i] != a || j >= n || s[j] != b { continue; }
            s[i] = z; s[j] = DEAD;
            next[i] = next[j];
            if next[i] < n { prev[next[i]] = i; if let Some((r, y)) = rank(z, s[next[i]]) { heap.push(Reverse((r, i, z, s[next[i]], y))); } }
            let p = prev[i];
            if p < n { if let Some((r, y)) = rank(s[p], z) { heap.push(Reverse((r, p, s[p], z, y))); } }
        }
        out.extend(s.into_iter().filter(|&x| x != DEAD));
    }
    pub fn decode(&self, id: u32) -> &[u8] {
        // Gemma writes its thoughts between its own two marks. The screens know these.
        if self.lines { match self.vocab.get(id as usize).map_or(&[][..], |v| &v[..]) { b"<|channel>" => return b"<think>", b"<channel|>" => return b"</think>", _ => {} } }
        if self.is_special.get(id as usize).copied().unwrap_or(true) { &[] } else { &self.vocab[id as usize] }
    }

    /// Turn a conversation of (role, text) into the model's own prompt format.
    pub fn chat(&self, msgs: &[(&str, &str)], think: bool) -> Vec<u32> {
        let mut o = vec![];
        if let (true, Some(b)) = (self.add_bos, self.bos) { o.push(b); }
        let mut sys = String::new();
        if self.format == Chat::Gemma && think && msgs.first().is_none_or(|m| m.0 != "system") { self.control("<|turn>system\n<|think|>\n<turn|>\n", &mut o); }
        for &(role, text) in msgs {
            let role = match role { "system" | "assistant" => role, _ => "user" };
            match self.format {
                Chat::ChatMl => { self.control(&format!("<|im_start|>{role}\n"), &mut o); self.encode(text, &mut o); self.control("<|im_end|>\n", &mut o); }
                Chat::Llama3 => { self.control(&format!("<|start_header_id|>{role}<|end_header_id|>\n\n"), &mut o); self.encode(text, &mut o); self.control("<|eot_id|>", &mut o); }
                Chat::Zephyr => { self.control(&format!("<|{role}|>\n"), &mut o); self.encode(text, &mut o); self.control("</s>\n", &mut o); }
                Chat::Inst => match role {
                    "system" => sys = format!("{text}\n\n"),
                    "user" => { self.encode(&format!("[INST] {}{text} [/INST]", std::mem::take(&mut sys)), &mut o); }
                    _ => { self.encode(text, &mut o); self.control("</s>", &mut o); }
                },
                Chat::Gemma => {
                    let role = if role == "assistant" { "model" } else { role };
                    self.control(&format!("<|turn>{role}\n"), &mut o);
                    if think && role == "system" { self.control("<|think|>\n", &mut o); }
                    self.encode(text.trim(), &mut o); self.control("<turn|>\n", &mut o);
                }
                Chat::Plain => self.encode(&format!("{role}: {text}\n"), &mut o),
            }
        }
        match self.format {
            Chat::ChatMl => {
                self.control("<|im_start|>assistant\n", &mut o);
                if !think && self.special.iter().any(|s| s.0 == "<think>") { self.control("<think>\n\n</think>\n\n", &mut o); }
            }
            Chat::Llama3 => self.control("<|start_header_id|>assistant<|end_header_id|>\n\n", &mut o),
            Chat::Zephyr => self.control("<|assistant|>\n", &mut o),
            Chat::Gemma => self.control("<|turn>model\n", &mut o),
            Chat::Inst => {}
            Chat::Plain => self.encode("assistant:", &mut o),
        }
        o
    }
}

/// The word split used by Qwen and Llama 3 vocabularies:
/// contractions | optional symbol + letters | digits | symbols | newlines | spaces.
fn split_words(t: &str, digits: usize) -> Vec<&str> {
    let c: Vec<(usize, char)> = t.char_indices().collect();
    let n = c.len();
    let at = |i: usize| if i < n { c[i].0 } else { t.len() };
    let (l, d, s) = (|i: usize| i < n && c[i].1.is_alphabetic(), |i: usize| i < n && c[i].1.is_numeric(), |i: usize| i < n && c[i].1.is_whitespace());
    let nl = |i: usize| i < n && matches!(c[i].1, '\r' | '\n');
    let sym = |i: usize| i < n && !l(i) && !d(i) && !s(i);
    let (mut v, mut i) = (vec![], 0);
    while i < n {
        let b = i;
        if c[i].1 == '\'' {
            let r = t[at(i + 1)..].get(..2.min(t.len() - at(i + 1))).unwrap_or("").to_lowercase();
            let k = if ["re", "ve", "ll"].contains(&&r[..]) { 2 } else if r.starts_with(['s', 't', 'm', 'd']) { 1 } else { 0 };
            if k > 0 { i += 1 + k; v.push(&t[at(b)..at(i)]); continue; }
        }
        if l(i) || (!d(i) && !nl(i) && l(i + 1)) {
            i += 1; while l(i) { i += 1; }
        } else if d(i) {
            while d(i) && i - b < digits { i += 1; }
        } else if sym(i) || (c[i].1 == ' ' && sym(i + 1)) {
            i += 1; while sym(i) { i += 1; }
            while nl(i) { i += 1; }
        } else {
            while s(i) { i += 1; }
            if let Some(k) = (b..i).rev().find(|&k| nl(k)) { i = k + 1; } else if i < n && i - b > 1 { i -= 1; }
        }
        v.push(&t[at(b)..at(i)]);
    }
    v
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn splits_like_the_reference_regex() {
        assert_eq!(split_words("Hello world, it's 2026!\n\n  ok", 1), ["Hello", " world", ",", " it", "'s", " ", "2", "0", "2", "6", "!\n\n", " ", " ok"]);
        assert_eq!(split_words("x=12345", 3), ["x", "=", "123", "45"]);
        for t in ["", " ", "'", "a'", "é'sß\r\n\t x  ", "日本語 テスト'S"] { assert_eq!(split_words(t, 1).concat(), t); }
    }
}
