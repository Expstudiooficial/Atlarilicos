//! Atlarium's engine: turns the long catalogues of F-Droid and IzzyOnDroid into a small one for this phone, and searches it.
use serde::{de::{DeserializeSeed, IgnoredAny, MapAccess, Visitor}, Deserialize, Deserializer, Serialize};
use sha2::{Digest, Sha256};
use std::{collections::{BTreeMap, HashMap}, fmt, fs::{self, File}, io::{self, BufReader, BufWriter, Read, Seek, SeekFrom, Write}, path::Path};

/// Where the apps come from: short name, name for people, address, and the fingerprint of the key that signs the catalogue.
pub const SHOPS: [(&str, &str, &str, &str); 3] = [
    ("f", "F-Droid", "https://f-droid.org/repo", "43238d512c1e5eb2d6569f4a3afbf5523418b82e0a3ed1552770abb9a9c9ccab"),
    ("i", "IzzyOnDroid", "https://apt.izzysoft.de/fdroid/repo", "3bf0d6abfeae2f401707b6d966be743bf0eee49c2561b9ba39073711f628937a"),
    (MICROG, "microG", "https://microg.org/fdroid/repo", MICROG_KEY),
];
/// Google's services as free software. They belong to the system, so they are not offered, only kept new.
const MICROG: &str = "m";
/// Its catalogue names the signature that apps expect, not the real one. Both are right.
const MICROG_KEY: &str = "9bd06727e62796c0130eb6dab39b73157451582cbd138e86c468acc395d14165";
/// Kinds of apps in plain words. The first one that fits counts.
const KINDS: &[(&str, &[&str])] = &[
    ("Games", &["game"]), ("Chats and mail", &["messaging", "email", "social", "forum", "chat", "phone & sms", "contact"]), ("Music and sound", &["music", "podcast", "radio", "local media", "online media", "cast", "recorder", "lyrics", "multimedia"]),
    ("Photos and video", &["camera", "gallery", "draw", "graphics", "video", "image"]), ("Maps and travel", &["navigation", "transport", "location", "travel"]), ("Weather and time", &["weather", "clock", "timer", "time", "calendar"]),
    ("Notes and work", &["note", "task", "writing", "office", "text editor", "habit", "schedule", "calculator", "inventory", "unit", "bookmark"]), ("Money", &["finance", "money", "wallet", "market", "budget", "shopping"]),
    ("Health and food", &["health", "workout", "diet", "food", "recipe", "sports"]), ("Read and learn", &["reading", "ebook", "news", "translation", "educat", "science", "religion", "dictionary"]),
    ("Safety", &["security", "password", "vpn", "encryption", "dns", "firewall", "vault"]), ("Looks", &["launcher", "theming", "wallpaper", "icon", "keyboard", "wellbeing"]),
    ("Files and sharing", &["file", "cloud", "download", "remote", "clipboard"]), ("Internet", &["browser", "internet", "network", "connectivity"]),
];
const OTHER: &str = "Tools";

#[derive(Clone, Debug, Default, Serialize, Deserialize, PartialEq)]
pub struct App {
    pub id: String, pub name: String, pub sum: String, pub kind: String, pub shop: String,
    /// The file, its fingerprint and its size, and which keys may have signed it.
    pub file: String, pub sha: String, pub size: u64, pub keys: Vec<String>, pub code: i64, pub ver: String,
    pub icon: String, pub new: i64, pub up: i64,
    /// How much care went into it: languages and pictures. Nobody counts downloads there, and this tells known apps from unknown ones well.
    pub rank: u32,
    /// What people may dislike, in F-Droid's own words.
    pub warn: Vec<String>,
    /// Where the long text is in the second file.
    pub at: u64, pub len: u32,
}
#[derive(Debug, Default, Serialize, Deserialize)]
pub struct Long { pub text: String, pub shots: Vec<String>, pub site: String, pub source: String, pub licence: String, pub news: String }

type Words = BTreeMap<String, String>;
#[derive(Deserialize, Default)] #[serde(default)] struct Pic { name: String }
#[derive(Deserialize, Default)] #[serde(default, rename_all = "camelCase")]
struct Meta { added: i64, last_updated: i64, categories: Vec<String>, name: Words, summary: Words, description: Words, icon: BTreeMap<String, Pic>, screenshots: Shots, web_site: Option<String>, source_code: Option<String>, license: Option<String>, preferred_signer: Option<String> }
#[derive(Deserialize, Default)] #[serde(default)] struct Shots { phone: BTreeMap<String, Vec<Pic>> }
#[derive(Deserialize, Default)] #[serde(default)] struct Blob { name: String, sha256: String, size: u64 }
#[derive(Deserialize, Default)] #[serde(default, rename_all = "camelCase")] struct Sdk { min_sdk_version: u32 }
#[derive(Deserialize, Default)] #[serde(default)] struct Signer { sha256: Vec<String> }
#[derive(Deserialize, Default)] #[serde(default, rename_all = "camelCase")] struct Manifest { version_name: String, version_code: i64, uses_sdk: Option<Sdk>, nativecode: Vec<String>, signer: Option<Signer>, features: Vec<IgnoredName>, }
#[derive(Deserialize, Default)] #[serde(default)] struct IgnoredName { name: String }
#[derive(Deserialize, Default)] #[serde(default, rename_all = "camelCase")]
struct Version { file: Blob, manifest: Manifest, release_channels: Vec<String>, anti_features: BTreeMap<String, IgnoredAny>, whats_new: Words }
#[derive(Deserialize)] struct Package { metadata: Meta, versions: BTreeMap<String, Version> }

/// The words in the person's language, else in English, else in any.
fn say(w: &Words, lang: &str) -> String { let s = lang.split(['-', '_']).next().unwrap_or("en");
    w.get(lang).or_else(|| w.iter().find(|(k, _)| k.split('-').next() == Some(s)).map(|x| x.1)).or_else(|| w.get("en-US")).or_else(|| w.iter().find(|(k, _)| k.starts_with("en")).map(|x| x.1)).or_else(|| w.values().next()).map(|t| t.trim().to_string()).unwrap_or_default() }
fn one<T>(w: &BTreeMap<String, T>) -> Option<&T> { w.get("en-US").or_else(|| w.iter().find(|(k, _)| k.starts_with("en")).map(|x| x.1)).or_else(|| w.values().next()) }
fn kind(c: &[String]) -> &'static str { let l: Vec<String> = c.iter().map(|x| x.to_lowercase()).collect(); KINDS.iter().find(|(_, w)| l.iter().any(|x| w.iter().any(|k| x.contains(k)))).map_or(OTHER, |x| x.0) }
/// Texts come with bits of HTML. Only the words stay.
fn plain(t: &str) -> String {
    let (mut o, mut tag) = (String::with_capacity(t.len()), None::<String>);
    for c in t.replace('\u{ad}', "").replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").chars() { match (&mut tag, c) {
        (None, '<') => tag = Some(String::new()),
        (None, c) => o.push(c),
        (Some(n), '>') => { let n = n.to_lowercase(); if n == "/li" {} else if n.starts_with("li") { if !o.ends_with("• ") { o.push_str("\n• ") } } else if ["br", "p", "/p", "h", "/h", "/ul", "ul"].iter().any(|x| n.starts_with(x)) { o.push('\n') } tag = None }
        (Some(n), '<') => { o.push('<'); o.push_str(n); n.clear() }
        (Some(n), c) => n.push(c),
    } }
    if let Some(n) = tag { o.push('<'); o.push_str(&n) }
    let mut r = String::new(); let mut gap = 0; for l in o.replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").lines() { let l = l.trim(); if l.is_empty() { gap += 1; continue } if !r.is_empty() { r.push_str(if gap > 0 { "\n\n" } else { "\n" }) } r.push_str(l); gap = 0 } r
}
fn short(t: &str, n: usize) -> String { if t.chars().count() <= n { t.into() } else { t.chars().take(n).collect::<String>() + "…" } }

/// What the phone is able to run.
pub struct Phone<'a> { pub abi: &'a str, pub sdk: u32, pub lang: &'a str }
fn shrink(id: &str, p: Package, shop: &str, on: &Phone) -> Option<(App, Long)> {
    let m = p.metadata;
    let fits = |v: &&Version| (v.manifest.nativecode.is_empty() || v.manifest.nativecode.iter().any(|x| x == on.abi)) && v.manifest.uses_sdk.as_ref().is_none_or(|s| s.min_sdk_version <= on.sdk) && v.release_channels.is_empty() && !v.manifest.features.iter().any(|f| f.name == "android.hardware.type.watch" || f.name == "android.software.leanback_only");
    let keys = |v: &Version| v.manifest.signer.as_ref().map(|s| s.sha256.clone()).unwrap_or_default();
    // The same version can be there twice, signed by its maker and by the shop. The shop says which one to take.
    let v = p.versions.values().filter(fits).filter(|v| !keys(v).is_empty() && v.file.sha256.len() == 64).max_by_key(|v| (m.preferred_signer.as_ref().is_none_or(|k| keys(v).contains(k)), v.manifest.version_code))?;
    let name = say(&m.name, on.lang).replace('\u{ad}', ""); let text = plain(&say(&m.description, on.lang)); let shots: Vec<String> = one(&m.screenshots.phone).map(|l| l.iter().take(6).map(|x| x.name.clone()).collect()).unwrap_or_default();
    let trial = { let n = name.to_lowercase(); ["test", "beta", "dev", "nightly", "debug", "alpha", "reproducible", "legacy"].iter().any(|w| n.split(|c: char| !c.is_alphanumeric()).any(|x| x.starts_with(w))) };
    let stale = trial || v.anti_features.contains_key("KnownVuln") || v.anti_features.contains_key("NSFW") || v.anti_features.contains_key("NoSourceSince") || v.anti_features.contains_key("SourceArchived");
    let rank = (m.summary.len().max(m.description.len()).min(60) as u32) * 2 + shots.len() as u32 * 3 + if one(&m.icon).is_some() { 8 } else { 0 };
    Some((App { id: id.into(), name: short(if name.is_empty() { id } else { &name }, 60), sum: short(&plain(&say(&m.summary, on.lang)).replace('\n', " "), 120), kind: kind(&m.categories).into(), shop: shop.into(), file: v.file.name.clone(), sha: v.file.sha256.to_lowercase(), size: v.file.size, keys: keys(v).into_iter().chain((shop == MICROG).then(|| MICROG_KEY.to_string())).collect(), code: v.manifest.version_code,
        ver: short(&v.manifest.version_name, 30), icon: one(&m.icon).map(|x| x.name.clone()).unwrap_or_default(), new: m.added / 86_400_000, up: m.last_updated / 86_400_000, rank: if stale { rank / 3 } else { rank }, warn: v.anti_features.keys().cloned().collect(), at: 0, len: 0 },
        Long { text: short(&text, 4000), shots, site: m.web_site.unwrap_or_default(), source: m.source_code.unwrap_or_default(), licence: m.license.unwrap_or_default(), news: short(&plain(&say(&v.whats_new, on.lang)), 800) }))
}

/// Reads one catalogue app by app, so 80 MB of it never sit in memory at once.
pub fn read(r: impl Read, f: &mut dyn FnMut(&str, serde_json::Value)) -> serde_json::Result<()> {
    struct Top<'a>(&'a mut dyn FnMut(&str, serde_json::Value)); struct All<'a>(&'a mut dyn FnMut(&str, serde_json::Value));
    impl<'de> DeserializeSeed<'de> for Top<'_> { type Value = (); fn deserialize<D: Deserializer<'de>>(self, d: D) -> Result<(), D::Error> { d.deserialize_map(self) } }
    impl<'de> Visitor<'de> for Top<'_> { type Value = (); fn expecting(&self, f: &mut fmt::Formatter) -> fmt::Result { f.write_str("a catalogue") }
        fn visit_map<M: MapAccess<'de>>(self, mut m: M) -> Result<(), M::Error> { while let Some(k) = m.next_key::<String>()? { if k == "packages" { m.next_value_seed(All(&mut *self.0))? } else { m.next_value::<IgnoredAny>()?; } } Ok(()) } }
    impl<'de> DeserializeSeed<'de> for All<'_> { type Value = (); fn deserialize<D: Deserializer<'de>>(self, d: D) -> Result<(), D::Error> { d.deserialize_map(self) } }
    impl<'de> Visitor<'de> for All<'_> { type Value = (); fn expecting(&self, f: &mut fmt::Formatter) -> fmt::Result { f.write_str("apps") }
        fn visit_map<M: MapAccess<'de>>(self, mut m: M) -> Result<(), M::Error> { while let Some(k) = m.next_key::<String>()? { let v = m.next_value()?; (self.0)(&k, v) } Ok(()) } }
    let mut d = serde_json::Deserializer::from_reader(r); Top(f).deserialize(&mut d)
}

/// Makes the small catalogue out of the long ones. `from` names a shop and the file that came from it. An old small catalogue stays until the new one is complete.
pub fn make(dir: &Path, from: &[(String, std::path::PathBuf)], on: &Phone) -> io::Result<usize> {
    fs::create_dir_all(dir)?; let (lp, tp) = (dir.join("list.new"), dir.join("texts.new")); let mut texts = BufWriter::new(File::create(&tp)?); let (mut at, mut list, mut had) = (0u64, Vec::<App>::new(), std::collections::HashSet::new());
    for (shop, file) in from {
        let mut bad = None; let start = list.len();
        read(BufReader::with_capacity(1 << 18, File::open(file)?), &mut |id, v| {
            // One app with an odd entry is no reason to lose the others.
            if had.contains(id) || !id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'_') { return } let Ok(p) = serde_json::from_value::<Package>(v) else { return };
            if let Some((mut a, l)) = shrink(id, p, shop, on) { let b = serde_json::to_vec(&l).unwrap_or_default(); (a.at, a.len) = (at, b.len() as u32); at += b.len() as u64; if let Err(e) = texts.write_all(&b) { bad = Some(e) } had.insert(id.to_string()); list.push(a) }
        }).map_err(io::Error::other)?;
        if let Some(e) = bad { return Err(e) } if list.len() == start { return Err(io::Error::other(format!("The catalogue of {shop} is empty"))) }
    }
    texts.into_inner().map_err(|e| e.into_error())?.sync_all()?; let mut f = File::create(&lp)?; f.write_all(&serde_json::to_vec(&list)?)?; f.sync_all()?;
    fs::rename(&tp, dir.join("texts"))?; fs::rename(&lp, dir.join("list"))?; Ok(list.len())
}
pub fn sum(p: &Path) -> io::Result<String> { let (mut f, mut h, mut b) = (File::open(p)?, Sha256::new(), vec![0; 1 << 17]); loop { let n = f.read(&mut b)?; if n == 0 { break } h.update(&b[..n]) } Ok(h.finalize().iter().map(|x| format!("{x:02x}")).collect()) }

pub struct Market { dir: std::path::PathBuf, pub list: Vec<App>, low: Vec<(String, String)>, by: HashMap<String, usize> }
/// Small letters without accents, so "cafe" finds "Café".
fn fold(s: &str) -> String { s.chars().flat_map(char::to_lowercase).map(|c| match c { 'á' | 'à' | 'â' | 'ä' | 'ã' | 'å' => 'a', 'é' | 'è' | 'ê' | 'ë' | 'ě' => 'e', 'í' | 'ì' | 'î' | 'ï' => 'i', 'ó' | 'ò' | 'ô' | 'ö' | 'õ' => 'o', 'ú' | 'ù' | 'û' | 'ü' | 'ů' => 'u', 'č' | 'ç' => 'c', 'š' => 's', 'ž' => 'z', 'ř' => 'r', 'ý' => 'y', 'ň' | 'ñ' => 'n', 'ľ' | 'ĺ' => 'l', 'ť' => 't', 'ď' => 'd', c => c }).collect() }
/// At most one wrong, missing or extra letter.
fn near(a: &str, b: &str) -> bool { let (a, b): (Vec<char>, Vec<char>) = (a.chars().collect(), b.chars().collect()); if a.len().abs_diff(b.len()) > 1 { return false } let i = a.iter().zip(&b).take_while(|x| x.0 == x.1).count(); let (x, y) = (&a[i..], &b[i..]); if x.is_empty() || y.is_empty() { return true }
    x[1..] == y[1..] || x[1..] == *y || *x == y[1..] || x.len() > 1 && y.len() > 1 && x[0] == y[1] && x[1] == y[0] && x[2..] == y[2..] }
impl Market {
    pub fn open(dir: &Path) -> io::Result<Market> { let list: Vec<App> = serde_json::from_slice(&fs::read(dir.join("list"))?)?; let low = list.iter().map(|a| (fold(&a.name), fold(&a.sum))).collect(); let by = list.iter().enumerate().map(|(i, a)| (a.id.clone(), i)).collect(); Ok(Market { dir: dir.into(), list, low, by }) }
    pub fn get(&self, id: &str) -> Option<&App> { self.by.get(id).map(|i| &self.list[*i]) }
    pub fn long(&self, a: &App) -> io::Result<Long> { let mut f = File::open(self.dir.join("texts"))?; f.seek(SeekFrom::Start(a.at))?; let mut b = vec![0; a.len as usize]; f.read_exact(&mut b)?; Ok(serde_json::from_slice(&b)?) }
    pub fn search(&self, q: &str, n: usize) -> Vec<&App> {
        let q = fold(q.trim()); let words: Vec<&str> = q.split_whitespace().collect(); if words.is_empty() { return vec![] }
        let mut r: Vec<(u32, usize)> = self.low.iter().enumerate().filter(|x| self.list[x.0].shop != MICROG).filter_map(|(i, (name, sum))| {
            let id = self.list[i].id.to_lowercase(); let mut s = 0;
            if *name == q { s += 1000 } else if name.starts_with(&q) { s += 500 } else if id == q { s += 900 }
            for w in &words { s += if name.split(|c: char| !c.is_alphanumeric()).any(|x| x == *w) { 220 } else if name.split(|c: char| !c.is_alphanumeric()).any(|x| x.starts_with(w)) { 160 } else if w.len() > 2 && name.contains(w) { 90 } else if sum.split(|c: char| !c.is_alphanumeric()).any(|x| x.starts_with(w)) { 60 } else if w.len() > 3 && id.contains(w) { 40 } else if w.len() > 4 && name.split(' ').any(|x| near(x, w)) { 50 } else { return None } }
            Some((s + self.list[i].rank.min(140), i)) }).collect();
        r.sort_unstable_by(|a, b| b.0.cmp(&a.0).then(a.1.cmp(&b.1))); r.into_iter().take(n).map(|x| &self.list[x.1]).collect()
    }
    /// One kind of apps: the best known ones first, or the newest.
    pub fn kind(&self, k: &str, newest: bool, n: usize) -> Vec<&App> { let mut l: Vec<&App> = self.list.iter().filter(|a| a.shop != MICROG && (k.is_empty() || a.kind == k)).collect(); if newest { l.sort_by_key(|a| std::cmp::Reverse((a.new, a.rank))) } else { l.sort_by_key(|a| std::cmp::Reverse((a.rank, a.up))) } l.truncate(n); l }
    pub fn kinds(&self) -> Vec<(String, usize)> { KINDS.iter().map(|x| x.0).chain([OTHER]).map(|k| (k.to_string(), self.list.iter().filter(|a| a.shop != MICROG && a.kind == k).count())).filter(|x| x.1 > 0).collect() }
    /// Newer versions of what is installed. Only where the key is the same: Android would refuse all others.
    pub fn newer(&self, have: &HashMap<String, (i64, Vec<String>)>) -> Vec<&App> { let mut l: Vec<&App> = have.iter().filter_map(|(p, (v, k))| self.get(p).filter(|a| a.code > *v && a.keys.iter().any(|x| k.contains(x)))).collect(); l.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase())); l }
}

#[cfg(test)]
mod tests {
    use super::*;
    const INDEX: &str = r#"{"repo":{"name":{"en-US":"x"}},"packages":{
        "org.a.maps":{"metadata":{"added":86400000,"lastUpdated":172800000,"categories":["Navigation"],"name":{"en-US":"Café Maps"},"summary":{"en-US":"Finds <b>places</b>","de":"Findet Orte"},"description":{"en-US":"One<br>two<ul><li>a</li><li>b</li></ul> 1 &lt; 2"},"icon":{"en-US":{"name":"/i.png"}},"preferredSigner":"KK"},
            "versions":{"1":{"file":{"name":"/a3.apk","sha256":"AA","size":5},"manifest":{"versionName":"3","versionCode":3,"signer":{"sha256":["KK"]}}},
            "2":{"file":{"name":"/a2.apk","sha256":"SUM","size":5},"manifest":{"versionName":"2","versionCode":2,"nativecode":["arm64-v8a"],"usesSdk":{"minSdkVersion":21},"signer":{"sha256":["KK"]}},"antiFeatures":{"Ads":{"en-US":"x"}}},
            "3":{"file":{"name":"/a9.apk","sha256":"SUM","size":5},"manifest":{"versionName":"9","versionCode":9,"signer":{"sha256":["KK"]}},"releaseChannels":["Beta"]},
            "4":{"file":{"name":"/x86.apk","sha256":"SUM","size":5},"manifest":{"versionName":"8","versionCode":8,"nativecode":["x86"],"signer":{"sha256":["KK"]}}}}},
        "org.b.chess":{"metadata":{"added":2,"lastUpdated":3,"categories":["Board Game"],"name":{"en-US":"Chess"}},"versions":{"1":{"file":{"name":"/b.apk","sha256":"SUM","size":5},"manifest":{"versionName":"1","versionCode":1,"signer":{"sha256":["ZZ"]}}}}},
        "bad/../id":{"metadata":{},"versions":{}}, "org.odd":{"metadata":7,"versions":[]}}}"#;
    fn market(n: &str) -> Market { let d = std::env::temp_dir().join(format!("market-{n}-{}", std::process::id())); fs::create_dir_all(&d).unwrap(); let f = d.join("in.json"); fs::write(&f, INDEX.replace("SUM", &"ab".repeat(32))).unwrap(); assert_eq!(make(&d, &[("f".into(), f)], &Phone { abi: "arm64-v8a", sdk: 37, lang: "de-DE" }).unwrap(), 2); Market::open(&d).unwrap() }
    #[test] fn picks_the_right_file() { let m = market("a"); let a = m.get("org.a.maps").unwrap(); assert_eq!((a.file.as_str(), a.code, a.kind.as_str(), a.sum.as_str(), a.warn.len()), ("/a2.apk", 2, "Maps and travel", "Findet Orte", 1)); let l = m.long(a).unwrap(); assert_eq!(l.text, "One\ntwo\n\n• a\n• b\n1 < 2"); fs::remove_dir_all(&m.dir).unwrap() }
    #[test] fn finds() { let m = market("b"); let f = |q| m.search(q, 9).iter().map(|a| a.name.clone()).collect::<Vec<_>>(); assert_eq!(f("cafe"), ["Café Maps"]); assert_eq!(f("chses"), ["Chess"]); assert_eq!(f("ma ca"), ["Café Maps"]); assert!(f("zebra").is_empty() && f(" ").is_empty()); assert_eq!(m.kind("Games", false, 5).len(), 1); fs::remove_dir_all(&m.dir).unwrap() }
    #[test] fn updates_need_the_same_key() { let m = market("c"); let h = |k: &str| HashMap::from([("org.a.maps".to_string(), (1i64, vec![k.to_string()]))]); assert_eq!(m.newer(&h("KK")).len(), 1); assert!(m.newer(&h("OTHER")).is_empty()); fs::remove_dir_all(&m.dir).unwrap() }
    #[test] fn a_broken_catalogue_keeps_the_old_one() { let m = market("d"); let f = m.dir.join("cut.json"); fs::write(&f, &INDEX[..900]).unwrap(); assert!(make(&m.dir, &[("f".into(), f)], &Phone { abi: "arm64-v8a", sdk: 37, lang: "en" }).is_err()); assert_eq!(Market::open(&m.dir).unwrap().list.len(), 2); fs::remove_dir_all(&m.dir).unwrap() }
}
