//! Every feature in the list must have code, and code may only use features in the list.
use std::{collections::{BTreeMap, BTreeSet}, fs, path::Path};

fn sources(dir: &Path, out: &mut String) { for e in fs::read_dir(dir).into_iter().flatten().flatten() { let p = e.path(); if p.is_dir() { sources(&p, out) } else if p.extension().is_some_and(|x| x == "kt") { out.push_str(&fs::read_to_string(p).unwrap()); } } }

#[test]
fn every_listed_feature_has_code() {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("../.."); let list = fs::read_to_string(root.join("features/features.tsv")).unwrap();
    let mut code = BTreeMap::new();
    for a in ["kit", "shore", "harbor", "reef", "tide", "fathom", "beacon", "macros", "forge"] { let mut s = String::new(); sources(&root.join("android").join(a).join("src/main/java"), &mut s); assert!(!s.is_empty(), "{a}"); code.insert(a, s); }
    let (mut keys, mut missing, mut titles) = (BTreeSet::new(), vec![], BTreeSet::new());
    for l in list.lines().filter(|l| !l.starts_with('#') && !l.is_empty()) {
        let c: Vec<_> = l.split('\t').collect(); if c[0] == "app" { continue; } assert!(c.len() >= 7, "{l}"); let (app, key, title) = (c[0], c[2], c[6]);
        assert!(keys.insert((app, key)), "{app}.{key} is listed twice"); assert!(titles.insert((app, c[1], title)), "{app}: {title:?} is listed twice");
        let q = format!("\"{key}\""); if !code[app].contains(&q) && !code["kit"].contains(&q) { missing.push(format!("{app}.{key}")); }
    }
    assert!(missing.is_empty(), "{} of {} have no code: {}", missing.len(), keys.len(), missing.join(", "));
    for (a, s) in &code { for f in ["P.b(\"", "P.i(\"", "P.s(\""] { for part in s.split(f).skip(1) { let k = part.split('"').next().unwrap(); assert!(keys.iter().any(|x| x.1 == k && (*a == "kit" || x.0 == *a)), "{a} uses {k:?}, which is not in the list"); } } }
    assert!(keys.len() >= 300, "only {}", keys.len()); println!("{} features", keys.len());
}
