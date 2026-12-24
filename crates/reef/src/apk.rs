//! What an app is able to do, read from the APK itself before it is ever installed.
use std::collections::HashSet;
use zipkit::Zip;

#[derive(Default, Debug)]
pub struct Manifest { pub package: String, pub permissions: HashSet<String>, pub guards: HashSet<String>, pub actions: HashSet<String>, pub launcher: bool, pub debuggable: bool }

fn u16a(b: &[u8], i: usize) -> Option<usize> { Some(u16::from_le_bytes(b.get(i..i + 2)?.try_into().ok()?) as usize) }
fn u32a(b: &[u8], i: usize) -> Option<usize> { Some(u32::from_le_bytes(b.get(i..i + 4)?.try_into().ok()?) as usize) }

/// Android's binary XML. Returns None when damaged beyond reading.
pub fn manifest(b: &[u8]) -> Option<Manifest> {
    let (mut strs, mut ids): (Vec<String>, Vec<usize>) = (vec![], vec![]);
    let mut m = Manifest::default();
    let mut at = u16a(b, 2)?;
    while at + 8 <= b.len() {
        let (t, size) = (u16a(b, at)?, u32a(b, at + 4)?);
        if size < 8 || at + size > b.len() { break; }
        let c = &b[at..at + size];
        match t {
            1 => {
                let (n, utf8, start) = (u32a(c, 8)?, u32a(c, 16)? & 0x100 != 0, u32a(c, 20)?);
                for i in 0..n.min(c.len() / 4) {
                    let mut p = start.checked_add(u32a(c, 28 + i * 4)?)?;
                    let s = if utf8 {
                        p += if *c.get(p)? & 0x80 != 0 { 2 } else { 1 };
                        let l0 = *c.get(p)? as usize;
                        let l = if l0 & 0x80 != 0 { p += 2; (l0 & 0x7f) << 8 | *c.get(p - 1)? as usize } else { p += 1; l0 };
                        String::from_utf8_lossy(c.get(p..p + l)?).into_owned()
                    } else {
                        let l = u16a(c, p)?; p += 2;
                        let u: Vec<u16> = c.get(p..p + l * 2)?.chunks_exact(2).map(|x| u16::from_le_bytes([x[0], x[1]])).collect();
                        String::from_utf16_lossy(&u)
                    };
                    strs.push(s);
                }
            }
            0x180 => ids = c[8..].chunks_exact(4).map(|x| u32::from_le_bytes(x.try_into().unwrap()) as usize).collect(),
            0x102 => {
                let tag = strs.get(u32a(c, 20)?).cloned().unwrap_or_default();
                let (start, step, n) = (u16a(c, 24)?, u16a(c, 26)?.max(20), u16a(c, 28)?);
                for i in 0..n {
                    let a = 16 + start + i * step;
                    let name = u32a(c, a + 4)?;
                    // Packers blank the attribute names; the resource id still tells the truth.
                    let key = match ids.get(name) { Some(0x01010003) => "name", Some(0x01010006) => "permission", Some(0x0101000f) => "debuggable", _ => strs.get(name).map_or("", |s| s) }.to_string();
                    let (ty, data) = (*c.get(a + 15)?, u32a(c, a + 16)?);
                    let val = if ty == 3 { strs.get(data).cloned().unwrap_or_default() } else { String::new() };
                    match (&tag[..], &key[..]) {
                        ("manifest", "package") => m.package = val,
                        ("uses-permission" | "uses-permission-sdk-23", "name") => { m.permissions.insert(val); }
                        ("service" | "receiver" | "provider" | "activity", "permission") => { m.guards.insert(val); }
                        ("action", "name") => { m.actions.insert(val); }
                        ("category", "name") if val.ends_with(".LAUNCHER") => m.launcher = true,
                        ("application", "debuggable") => m.debuggable = data != 0,
                        _ => {}
                    }
                }
            }
            _ => {}
        }
        at += size;
    }
    (!m.package.is_empty()).then_some(m)
}

const FAMOUS: &[&str] = &["com.whatsapp", "com.facebook.katana", "com.facebook.orca", "com.instagram.android", "org.telegram.messenger", "com.google.android.youtube", "com.google.android.gms", "com.android.vending", "com.android.chrome", "com.snapchat.android", "com.zhiliaoapp.musically", "com.spotify.music", "com.netflix.mediaclient", "com.paypal.android.p2pmobile", "com.binance.dev", "com.discord", "org.thoughtcrime.securesms", "com.twitter.android", "com.roblox.client", "com.mojang.minecraftpe"];

/// Edit distance, giving up past `max`.
fn distance(a: &str, b: &str, max: usize) -> usize {
    if a.len().abs_diff(b.len()) > max { return max + 1; }
    let mut p: Vec<usize> = (0..=b.len()).collect();
    for (i, x) in a.bytes().enumerate() {
        let mut d = p[0]; p[0] = i + 1;
        for (j, y) in b.bytes().enumerate() { let n = (d + (x != y) as usize).min(p[j] + 1).min(p[j + 1] + 1); d = p[j + 1]; p[j + 1] = n; }
    }
    p[b.len()]
}

pub struct Finding { pub points: u32, pub exploit: bool, pub why: String }

pub fn inspect(z: &mut Zip) -> (Option<Manifest>, Vec<Finding>) {
    let mut f = vec![];
    let mut add = |points, exploit, why: &str| f.push(Finding { points, exploit, why: why.into() });
    let count = |n: &str| z.entries.iter().filter(|e| e.name == n).count();
    if count("AndroidManifest.xml") > 1 || count("classes.dex") > 1 { add(100, true, "Holds two copies of its own code, a trick to get past Android's signature check."); }
    if z.entries.iter().any(|e| zipkit::safe_join(std::path::Path::new("/x"), &e.name).is_none()) { add(60, false, "Holds files with names that try to escape their folder."); }
    let me = z.find("AndroidManifest.xml");
    let m = me.as_ref().and_then(|e| z.read(e, 8 << 20).ok()).and_then(|b| manifest(&b));
    let Some(m) = m else { add(40, false, "Its manifest is damaged or hidden, so the antivirus cannot tell what it is allowed to do."); return (None, f) };
    let p = |s: &str| m.permissions.contains(&format!("android.permission.{s}"));
    let g = |s: &str| m.guards.contains(&format!("android.permission.{s}"));
    let (net, sms, screen, overlay) = (p("INTERNET"), p("RECEIVE_SMS") || p("READ_SMS"), g("BIND_ACCESSIBILITY_SERVICE"), p("SYSTEM_ALERT_WINDOW"));
    let (install, boot, admin) = (p("REQUEST_INSTALL_PACKAGES"), p("RECEIVE_BOOT_COMPLETED"), g("BIND_DEVICE_ADMIN"));
    let packed = z.entries.iter().any(|e| (e.name.starts_with("assets/") || e.name.starts_with("res/")) && [".apk", ".dex", ".jar"].iter().any(|x| e.name.to_lowercase().ends_with(x)));
    if net && sms && screen { add(60, false, "Can read your text messages and control your screen. Banking trojans need exactly this."); }
    if net && screen && overlay && install { add(45, false, "Can cover other apps, press buttons for you and install more apps."); }
    if net && sms && g("BIND_NOTIFICATION_LISTENER_SERVICE") { add(25, false, "Can read both your text messages and your notifications."); }
    if !m.launcher && admin { add(40, false, "Has no icon but asks to become a device administrator."); }
    if !m.launcher && boot && net && (sms || screen) { add(35, false, "Has no icon, starts with the phone and can read private data."); }
    if packed && install { add(25, false, "Carries another app inside and can install it."); }
    if let Some(real) = FAMOUS.iter().find(|r| **r != m.package && distance(&m.package, r, 2) <= if r.len() > 14 { 2 } else { 1 }) { add(50, false, &format!("Its name copies {real} with a small change.")); }
    if m.debuggable { add(5, false, "Was built as a test version."); }
    (Some(m), f)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn distances() { assert_eq!(distance("com.whatsap", "com.whatsapp", 2), 1); assert_eq!(distance("abc", "abd", 2), 1); assert_eq!(distance("abcdef", "a", 2), 3); }
    #[test]
    fn damaged_manifests_do_not_crash() {
        let mut s = 7u64;
        for _ in 0..2000 {
            let mut b: Vec<u8> = (0..160).map(|_| { s = s.wrapping_mul(6364136223846793005).wrapping_add(1); (s >> 60) as u8 }).collect();
            b[2] = 8; b[3] = 0; b[8] = 1; b[9] = 0; b[12] = 80; b[88] = 2; b[89] = 1; b[92] = 60; b[93..96].fill(0); b[13..16].fill(0);
            let _ = manifest(&b);
        }
    }
}
