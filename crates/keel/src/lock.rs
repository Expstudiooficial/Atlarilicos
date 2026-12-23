//! Lets the kernel itself refuse a file to every app. SELinux decides on each open and read by the file's label, on every
//! Android phone. Keel gives a harmful file a label that no app may read. It stays with the file across restarts.
use std::{ffi::CString, fs, io, os::unix::ffi::OsStrExt, path::Path};

const NAME: &std::ffi::CStr = c"security.selinux";
const BLOCKED: &[u8] = b"u:object_r:keel_blocked_file:s0";
pub struct Lock(());

fn get(p: &Path) -> io::Result<Vec<u8>> {
    let (c, mut b) = (CString::new(p.as_os_str().as_bytes())?, [0u8; 512]);
    // SAFETY: both strings end in zero and the buffer has the given length.
    let n = unsafe { libc::lgetxattr(c.as_ptr(), NAME.as_ptr(), b.as_mut_ptr().cast(), b.len()) };
    if n < 0 { return Err(io::Error::last_os_error()); }
    Ok(b[..n as usize].split(|x| *x == 0).next().unwrap_or(&[]).to_vec())
}
fn set(p: &Path, label: &[u8]) -> io::Result<()> {
    let (c, l) = (CString::new(p.as_os_str().as_bytes())?, CString::new(label)?);
    // SAFETY: both strings end in zero; the length includes that zero.
    if unsafe { libc::lsetxattr(c.as_ptr(), NAME.as_ptr(), l.as_ptr().cast(), label.len() + 1, 0) } < 0 { Err(io::Error::last_os_error()) } else { Ok(()) }
}
impl Lock {
    /// Tries the label on a file of our own, so a phone without this policy is noticed at the start and not at the first threat.
    pub fn new(state: &Path) -> io::Result<Lock> {
        if fs::read_to_string("/sys/fs/selinux/enforce").map_err(|e| io::Error::new(e.kind(), format!("SELinux is not running: {e}")))?.trim() != "1" { return Err(io::Error::other("SELinux only watches here and does not refuse anything")); }
        let p = state.join("try-lock"); fs::write(&p, "")?;
        let r = set(&p, BLOCKED).and_then(|_| get(&p)); let _ = fs::remove_file(&p);
        if r? == BLOCKED { Ok(Lock(())) } else { Err(io::Error::other("the label did not stay")) }
    }
    /// Returns the label the file had, or nothing if it was blocked already.
    pub fn block(&self, p: &Path) -> io::Result<Option<String>> { let old = get(p)?; if old == BLOCKED { return Ok(None); } set(p, BLOCKED)?; Ok(Some(String::from_utf8_lossy(&old).into_owned())) }
    pub fn free(&self, p: &Path, label: &str) -> io::Result<()> { set(p, label.as_bytes()) }
}
