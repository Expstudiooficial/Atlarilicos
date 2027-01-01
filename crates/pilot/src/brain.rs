//! Talks to the AI the person chose: what to send, and what the answer means. Sending itself is done by the phone's own code.
use crate::tools;
use serde_json::{json, Value};

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Kind { Claude, Gemini, Open, Local }
#[derive(Clone, Debug, PartialEq)]
pub struct Call { pub id: String, pub name: String, pub args: Value }
#[derive(Debug, PartialEq)]
pub enum Said { Do { calls: Vec<Call>, words: String }, Words(String), Again(u64), Fail(String) }
/// A picture of the screen as JPEG in base64, and how many seconds ago it was taken.
#[derive(Clone, Debug)]
pub struct Shot { pub data: String, pub ago: f64 }

pub struct Brain { pub kind: Kind, key: String, model: String, url: String, effort: String, system: String, pub log: Vec<Value>, plain: bool, blind: bool, tries: u32 }

/// Plain http only reaches computers in the same home, so a key never crosses the internet in the open.
pub fn safe_url(u: &str) -> Result<String, String> {
    let u = u.trim().trim_end_matches('/');
    let bad = || "Enter an address that starts with https://".to_string();
    let (scheme, rest) = u.split_once("://").ok_or_else(bad)?;
    let host = rest.split('/').next().unwrap_or("");
    if host.is_empty() || host.contains('@') || u.contains(char::is_whitespace) || u.contains(['?', '#', '\\']) { return Err("That address does not work".into()); }
    let name = if let Some(v) = host.strip_prefix('[') { v.split(']').next().unwrap_or("") } else { host.split(':').next().unwrap_or("") }.to_lowercase();
    let near = name == "localhost" || name == "::1" || name.ends_with(".local") || name.parse::<std::net::Ipv4Addr>().is_ok_and(|i| i.is_loopback() || i.is_private() || i.is_link_local());
    match scheme.to_lowercase().as_str() { "https" => Ok(u.into()), "http" if near => Ok(u.into()), "http" => Err("This address is not private. Use https:// so nobody can read your key".into()), _ => Err(bad()) }
}
pub fn kind(s: &str) -> Kind { match s { "claude" => Kind::Claude, "gemini" => Kind::Gemini, "local" => Kind::Local, _ => Kind::Open } }
/// Where each service lives, and the model to start with.
pub fn home(s: &str) -> (&'static str, &'static str) { match s { "claude" => ("https://api.anthropic.com", "claude-opus-5-6"), "gemini" => ("https://generativelanguage.googleapis.com", "gemini-3.8-flash"), "chatgpt" => ("https://api.openai.com/v1", "gpt-6.2-sol"), "openrouter" => ("https://openrouter.ai/api/v1", ""), _ => ("", "") } }

fn heads(k: Kind, key: &str) -> Value {
    match k {
        Kind::Claude => json!({ "x-api-key": key, "anthropic-version": "2026-10-21" }),
        Kind::Gemini => json!({ "x-goog-api-key": key }),
        _ if key.is_empty() => json!({}),
        _ => json!({ "authorization": format!("Bearer {key}") }),
    }
}
/// Asks a service which models this key may use.
pub fn models(k: Kind, url: &str, key: &str) -> Value {
    let u = match k { Kind::Claude => format!("{url}/v1/models?limit=100"), Kind::Gemini => format!("{url}/v1beta/models?pageSize=1000"), _ => format!("{url}/models") };
    json!({ "url": u, "headers": heads(k, key) })
}
pub fn read_models(k: Kind, body: &str) -> Vec<String> {
    let v: Value = serde_json::from_str(body).unwrap_or_default();
    let mut l: Vec<String> = match k {
        Kind::Gemini => v["models"].as_array().into_iter().flatten().filter(|m| m["supportedGenerationMethods"].as_array().is_some_and(|a| a.iter().any(|x| x == "generateContent"))).filter_map(|m| m["name"].as_str()).map(|s| s.trim_start_matches("models/").to_string()).collect(),
        _ => v["data"].as_array().into_iter().flatten().filter_map(|m| m["id"].as_str()).map(String::from).collect(),
    };
    const NO: &[&str] = &["embed", "tts", "image", "audio", "realtime", "whisper", "moderation", "dall-e", "transcribe", "live", "veo", "lyria", "sora", "aqa", "banana"];
    l.retain(|m| !NO.iter().any(|n| m.to_lowercase().contains(n)));
    if k != Kind::Claude { l.sort_by(|a, b| b.cmp(a)); }
    l.dedup();
    l
}
/// Turns a spoken question into text with Gemini, for phones without a speech service.
pub fn hear(url: &str, key: &str, model: &str, wav: &str) -> Value {
    let b = json!({ "store": false, "contents": [{ "role": "user", "parts": [{ "inlineData": { "mimeType": "audio/wav", "data": wav } }, { "text": "Write down exactly what is said, in the language it is said in. Answer with these words only, and with nothing at all if nobody speaks." }] }] });
    json!({ "url": format!("{url}/v1beta/models/{model}:generateContent"), "headers": heads(Kind::Gemini, key), "body": b.to_string() })
}
pub fn heard(body: &str) -> String { let v: Value = serde_json::from_str(body).unwrap_or_default(); gemini_words(&v["candidates"][0]["content"]["parts"]).trim().to_string() }
fn gemini_words(parts: &Value) -> String { parts.as_array().into_iter().flatten().filter(|p| p["thought"] != true).filter_map(|p| p["text"].as_str()).collect() }

impl Brain {
    pub fn new(kind: Kind, url: String, key: String, model: String, effort: String, system: String) -> Brain { Brain { kind, key, model, url, effort, system, log: vec![], plain: false, blind: false, tries: 0 } }
    fn image(&self, s: &Shot) -> Value { match self.kind { Kind::Claude => json!({ "type": "image", "source": { "type": "base64", "media_type": "image/jpeg", "data": s.data } }), Kind::Gemini => json!({ "inlineData": { "mimeType": "image/jpeg", "data": s.data } }), _ => json!({ "type": "image_url", "image_url": { "url": format!("data:image/jpeg;base64,{}", s.data) } }) } }
    fn words(&self, t: &str) -> Value { if self.kind == Kind::Gemini { json!({ "text": t }) } else { json!({ "type": "text", "text": t }) } }
    fn pics(&self, shots: &[Shot]) -> Vec<Value> {
        let mut o = vec![];
        for s in shots { if shots.len() > 1 { o.push(self.words(&if s.ago < 0.15 { "Now:".into() } else { format!("{:.1} s ago:", s.ago) })); } o.push(self.image(s)); }
        o
    }
    /// Adds results of what was done, something the person said, or both. Nothing that was sent before is ever changed.
    pub fn tell(&mut self, done: Vec<(Call, String)>, words: Option<&str>, shots: &[Shot]) {
        let pics = self.pics(shots);
        match self.kind {
            Kind::Claude => {
                let (n, mut c) = (done.len(), vec![]);
                for (i, (k, t)) in done.into_iter().enumerate() { let mut b = vec![self.words(&t)]; if i + 1 == n && words.is_none() { b.extend(pics.iter().cloned()); } c.push(json!({ "type": "tool_result", "tool_use_id": k.id, "content": b })); }
                if let Some(w) = words { c.extend(pics); c.push(self.words(w)); }
                self.log.push(json!({ "role": "user", "content": c }));
            }
            Kind::Gemini => {
                let (n, mut c) = (done.len(), vec![]);
                for (i, (k, t)) in done.into_iter().enumerate() {
                    let mut r = json!({ "name": k.name, "response": { "result": t } });
                    if !k.id.is_empty() { r["id"] = json!(k.id); }
                    if i + 1 == n && words.is_none() && !shots.is_empty() { r["parts"] = json!(shots.iter().map(|s| self.image(s)).collect::<Vec<_>>()); if shots.len() > 1 { r["response"]["pictures"] = json!(shots.iter().map(|s| format!("{:.1} s ago", s.ago)).collect::<Vec<_>>()); } }
                    c.push(json!({ "functionResponse": r }));
                }
                if let Some(w) = words { c.extend(pics); c.push(self.words(w)); }
                self.log.push(json!({ "role": "user", "parts": c }));
            }
            _ => {
                for (k, t) in done { self.log.push(json!({ "role": "tool", "tool_call_id": k.id, "content": t })); }
                // Tool answers are text only here, so pictures come as a message of their own.
                let mut c = pics;
                if let Some(w) = words { c.push(self.words(w)); } else if !c.is_empty() { c.insert(0, self.words("The screen after this step:")); }
                if !c.is_empty() { self.log.push(json!({ "role": "user", "content": c })); }
            }
        }
    }
    pub fn request(&self) -> Value {
        let list = |f: &dyn Fn(&tools::Tool) -> Value| tools::ALL.iter().map(f).collect::<Vec<_>>();
        let (mut h, mut url) = (heads(self.kind, &self.key), String::new());
        let b = match self.kind {
            Kind::Claude => {
                let mut b = json!({ "model": self.model, "max_tokens": 8000, "system": self.system, "cache_control": { "type": "ephemeral" }, "messages": self.log, "tools": list(&|t| json!({ "name": t.name, "description": t.about, "input_schema": t.schema() })) });
                // If a safety check of the newest models stops a harmless request, the service tries again with another one by itself.
                if !self.plain { b["output_config"] = json!({ "effort": self.effort }); b["fallbacks"] = json!("default"); h["anthropic-beta"] = json!("server-side-fallback-2026-07-01"); }
                url = format!("{}/v1/messages", self.url); b
            }
            Kind::Gemini => {
                let mut b = json!({ "store": false, "systemInstruction": { "parts": [{ "text": self.system }] }, "contents": self.log, "tools": [{ "functionDeclarations": list(&|t| if t.args.is_empty() { json!({ "name": t.name, "description": t.about }) } else { json!({ "name": t.name, "description": t.about, "parameters": t.schema() }) }) }] });
                if !self.plain { b["generationConfig"] = json!({ "thinkingConfig": { "thinkingLevel": self.effort } }); }
                url = format!("{}/v1beta/models/{}:generateContent", self.url, self.model); b
            }
            Kind::Open => {
                let mut m = vec![json!({ "role": "system", "content": self.system })];
                m.extend(self.log.iter().cloned());
                if self.blind { for x in &mut m { if let Some(c) = x["content"].as_array_mut() { c.retain(|p| p["type"] != "image_url"); } } }
                let mut b = json!({ "model": self.model, "messages": m, "tools": list(&|t| json!({ "type": "function", "function": { "name": t.name, "description": t.about, "parameters": t.schema() } })) });
                if !self.plain && self.url.contains("api.openai.com") { b["reasoning_effort"] = json!(self.effort); b["store"] = json!(false); }
                url = format!("{}/chat/completions", self.url); b
            }
            Kind::Local => Value::Null,
        };
        json!({ "do": "http", "url": url, "headers": h, "body": b.to_string() })
    }
    /// What the service answered. Our side of the talk is kept exactly as it came, which these services ask for.
    pub fn read(&mut self, status: u32, body: &str, wait: u64) -> Said {
        let v: Value = serde_json::from_str(body).unwrap_or_default();
        if status != 200 {
            let e = if v[0].is_object() { &v[0]["error"] } else { &v["error"] };
            let why = crate::screen::short(e["message"].as_str().or(e.as_str()).unwrap_or(""), 240);
            let low = why.to_lowercase();
            if status == 400 || status == 404 || status == 422 {
                // Older and smaller models do not know every setting, and some cannot look at pictures.
                if !self.plain && ["effort", "output_config", "fallback", "thinking", "reasoning", "beta", "store"].iter().any(|w| low.contains(w)) { self.plain = true; return Said::Again(0); }
                if self.kind == Kind::Open && !self.blind && (low.contains("image") || low.contains("vision") || low.contains("multimodal") || low.contains("content type")) { self.blind = true; return Said::Again(0); }
            }
            let busy = matches!(status, 0 | 408 | 429 | 500..=599);
            if busy && self.tries < 4 && wait <= 90 { self.tries += 1; return Said::Again((wait * 1000).max(1000 << self.tries)); }
            self.tries = 0;
            return Said::Fail(match status {
                0 => "No connection to the AI. Check the internet and try again.".into(),
                401 | 403 => format!("The AI did not accept the key. Check it in Atla's settings. {why}"),
                402 => format!("The account of this key has no credit left. {why}"),
                404 => format!("The AI does not know the model \"{}\". Pick another one in Atla's settings.", self.model),
                429 => format!("The AI says you asked too much for now. Try again later. {why}"),
                500..=599 => "The AI has problems right now. Try again in a minute.".into(),
                _ => if why.is_empty() { format!("The AI answered with error {status}.") } else { format!("The AI answered: {why}") },
            });
        }
        self.tries = 0;
        match self.kind {
            Kind::Claude => {
                let stop = v["stop_reason"].as_str().unwrap_or("").to_string();
                if stop == "refusal" { return Said::Fail("The AI did not want to do this one.".into()); }
                if stop == "max_tokens" { return Said::Fail("The AI thought for too long. Try a smaller task.".into()); }
                let Some(c) = v["content"].as_array() else { return Said::Fail("The AI's answer could not be read.".into()) };
                let words = c.iter().filter(|b| b["type"] == "text").filter_map(|b| b["text"].as_str()).collect::<String>();
                let calls: Vec<Call> = if stop == "tool_use" { c.iter().filter(|b| b["type"] == "tool_use").map(|b| Call { id: b["id"].as_str().unwrap_or("").into(), name: b["name"].as_str().unwrap_or("").into(), args: b["input"].clone() }).collect() } else { vec![] };
                self.log.push(json!({ "role": "assistant", "content": c }));
                said(calls, words)
            }
            Kind::Gemini => {
                let c = &v["candidates"][0];
                let parts = &c["content"]["parts"];
                let words = gemini_words(parts);
                let calls: Vec<Call> = parts.as_array().into_iter().flatten().filter(|p| p["functionCall"].is_object()).map(|p| { let f = &p["functionCall"]; Call { id: f["id"].as_str().unwrap_or("").into(), name: f["name"].as_str().unwrap_or("").into(), args: f["args"].clone() } }).collect();
                if calls.is_empty() && words.trim().is_empty() {
                    let why = v["promptFeedback"]["blockReason"].as_str().or(c["finishReason"].as_str()).unwrap_or("").to_string();
                    if (why.is_empty() || why == "STOP" || why == "MALFORMED_FUNCTION_CALL") && self.tries < 2 { self.tries += 1; return Said::Again(500); }
                    return Said::Fail(if why == "MAX_TOKENS" { "The AI thought for too long. Try a smaller task.".into() } else { "The AI did not want to do this one.".into() });
                }
                self.log.push(json!({ "role": "model", "parts": parts }));
                said(calls, words)
            }
            _ => {
                let m = &v["choices"][0]["message"];
                if !m.is_object() { return Said::Fail("The AI's answer could not be read.".into()); }
                if let Some(r) = m["refusal"].as_str() { return Said::Fail(r.into()); }
                let words = m["content"].as_str().unwrap_or("").to_string();
                let calls: Vec<Call> = m["tool_calls"].as_array().into_iter().flatten().map(|c| { let f = &c["function"]; Call { id: c["id"].as_str().unwrap_or("").into(), name: f["name"].as_str().unwrap_or("").into(), args: match &f["arguments"] { Value::String(s) => serde_json::from_str(s).unwrap_or(Value::Null), x => x.clone() } } }).collect();
                let mut keep = m.clone();
                if let Some(o) = keep.as_object_mut() { o.retain(|k, v| !v.is_null() || k == "content"); o.insert("role".into(), json!("assistant")); }
                self.log.push(keep);
                said(calls, words)
            }
        }
    }
}
pub(crate) fn said(calls: Vec<Call>, words: String) -> Said {
    if !calls.is_empty() { return Said::Do { calls, words: words.trim().into() }; }
    if words.trim().is_empty() { Said::Fail("The AI gave an empty answer. Try again.".into()) } else { Said::Words(words.trim().into()) }
}
