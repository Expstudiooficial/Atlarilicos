//! New versions. Maker asks the releases of its own repository on GitHub and takes the program from there, never from anywhere else.
use serde_json::Value;
use sha2::{Digest, Sha256};
use std::{fs, os::windows::process::CommandExt, path::{Path, PathBuf}, process::Command, time::Duration};

const LIST: &str = "https://api.github.com/repos/Expstudiooficial/Atlarilicos/releases?per_page=40";
const FROM: &str = "https://github.com/Expstudiooficial/Atlarilicos/releases/download/";
const MOST: u64 = 80_000_000;

struct New { version: String, url: String, sum: String, size: u64 }
fn number(v: &str) -> Option<[u32; 3]> { let mut n = v.split('.').map(|x| x.parse().ok()); let r = [n.next()??, n.next()??, n.next()??]; if n.next().is_some() { None } else { Some(r) } }
/// The newest finished version in the list, if it is newer than this one.
fn choose(list: &Value, mine: &str) -> Option<New> {
    let best = list.as_array()?.iter().filter(|r| r["draft"] == false && r["prerelease"] == false).filter_map(|r| { let t = r["tag_name"].as_str()?; Some((number(t.strip_prefix("maker-v")?)?, t, r)) }).max_by_key(|x| x.0)?;
    if best.0 <= number(mine)? { return None; }
    let a = best.2["assets"].as_array()?.iter().find(|a| a["name"] == "Maker.exe")?; let (url, sum, size) = (a["browser_download_url"].as_str()?, a["digest"].as_str()?.strip_prefix("sha256:")?, a["size"].as_u64()?);
    if url != format!("{FROM}{}/Maker.exe", best.1) || sum.len() != 64 || size > MOST { return None; }
    Some(New { version: best.1.trim_start_matches("maker-v").into(), url: url.into(), sum: sum.into(), size })
}
/// Windows brings curl along. The full path, so a file next to Maker cannot take its place.
fn curl(args: &[&str]) -> Option<Vec<u8>> {
    let c = PathBuf::from(std::env::var_os("SystemRoot").unwrap_or("C:\\Windows".into())).join("System32\\curl.exe");
    let o = Command::new(c).args(["-fsSL", "--proto", "=https", "--proto-redir", "=https", "--retry", "3", "-A", "Maker"]).args(args).creation_flags(0x0800_0000).output().ok()?; o.status.success().then_some(o.stdout)
}
fn get(n: &New, to: &Path) -> Option<()> {
    let _ = fs::remove_file(to); curl(&["--max-time", "900", "--max-filesize", &MOST.to_string(), "-o", to.to_str()?, &n.url])?;
    let b = fs::read(to).ok()?; let sum: String = Sha256::digest(&b).iter().map(|x| format!("{x:02x}")).collect();
    if b.len() as u64 == n.size && sum == n.sum && b.starts_with(b"MZ") { Some(()) } else { let _ = fs::remove_file(to); None }
}
/// The new program takes the place of this one, which goes on running until it is closed.
fn swap(new: &Path) -> std::io::Result<()> {
    let me = std::env::current_exe()?; let (old, next) = (me.with_extension("old"), me.with_extension("new")); fs::copy(new, &next)?; let _ = fs::remove_file(&old);
    if let Err(e) = fs::rename(&me, &old) { let _ = fs::remove_file(&next); return Err(e); }
    if let Err(e) = fs::rename(&next, &me) { let _ = fs::rename(&old, &me); let _ = fs::remove_file(&next); return Err(e); } Ok(())
}
/// Looks at most twice a day. Without internet nothing happens and nothing is said.
pub fn look(folder: PathBuf, say: impl Fn(String) + Send + 'static) {
    std::thread::spawn(move || {
        if let Ok(me) = std::env::current_exe() { let old = me.with_extension("old"); for _ in 0..20 { if !old.exists() || fs::remove_file(&old).is_ok() { break; } std::thread::sleep(Duration::from_millis(300)); } }
        let mark = folder.join(concat!("looked-", env!("CARGO_PKG_VERSION"))); if fs::metadata(&mark).and_then(|m| m.modified()).ok().and_then(|t| t.elapsed().ok()).is_some_and(|t| t < Duration::from_secs(12 * 3600)) { return; }
        let _ = fs::create_dir_all(&folder); let Some(list) = curl(&["--max-time", "30", "--max-filesize", "5000000", LIST]).and_then(|b| serde_json::from_slice::<Value>(&b).ok()) else { return };
        let Some(n) = choose(&list, env!("CARGO_PKG_VERSION")) else { let _ = fs::write(&mark, ""); return };
        let file = folder.join("Maker-new.exe"); if get(&n, &file).is_none() { return; }
        let done = swap(&file); let _ = fs::remove_file(&file); let _ = fs::write(&mark, "");
        say(match done { Ok(()) => format!("Maker {} is here. You have it the next time you open Maker.", n.version), Err(_) => format!("Maker {} is out, but Windows does not let Maker change its own file here. Move Maker.exe to your desktop and open it again.", n.version) });
    });
}
