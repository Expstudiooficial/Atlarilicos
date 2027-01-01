//! Runs before Android's own init inside a virtual machine, and then hands over to it.
//!
//! QEMU's USB tablet says "left button" where a touchscreen says "touch", and Android ignores a device that
//! has places but no touch. The kernel lets that one name be changed, so a finger on the phone outside is a finger inside.
#![no_main]
use std::ffi::{c_char, c_int, c_ulong, c_void};
use std::{fs, ptr, thread, time::Duration};

unsafe extern "C" {
    fn mount(from: *const c_char, at: *const c_char, kind: *const c_char, flags: c_ulong, data: *const c_void) -> c_int;
    fn umount(at: *const c_char) -> c_int;
    fn mknod(at: *const c_char, mode: u32, dev: u64) -> c_int;
    fn open(at: *const c_char, flags: c_int, ...) -> c_int;
    fn close(fd: c_int) -> c_int;
    fn ioctl(fd: c_int, what: c_int, ...) -> c_int;
    fn execv(at: *const c_char, args: *const *const c_char) -> c_int;
}
const SET_KEY: c_int = 0x4008_4504; // EVIOCSKEYCODE
const LEFT_BUTTON: u32 = 0x0009_0001; // As USB names it.
const TOUCH: u32 = 0x14a; // BTN_TOUCH

/// Looks once for the tablet. True when it is a touchscreen now.
fn tablet() -> bool {
    let Ok(all) = fs::read_dir("/vm-sys/class/input") else { return false };
    for e in all.flatten() {
        let p = e.path();
        if !e.file_name().to_string_lossy().starts_with("event") || !fs::read_to_string(p.join("device/name")).is_ok_and(|n| n.contains("USB Tablet")) { continue }
        let Some((a, b)) = fs::read_to_string(p.join("dev")).ok().and_then(|d| { let (a, b) = d.trim().split_once(':')?; Some((a.parse::<u64>().ok()?, b.parse::<u64>().ok()?)) }) else { continue };
        let map = [LEFT_BUTTON, TOUCH];
        let done = unsafe {
            mknod(c"/vm-event".as_ptr(), 0o020600, a << 8 | b & 0xff | (b & !0xff) << 12);
            let f = open(c"/vm-event".as_ptr(), 2);
            let ok = f >= 0 && ioctl(f, SET_KEY, map.as_ptr()) == 0;
            if f >= 0 { close(f); }
            ok
        };
        let _ = fs::remove_file("/vm-event");
        if done { return true }
    }
    false
}

#[unsafe(no_mangle)]
pub extern "C" fn main(_: c_int, args: *const *const c_char) -> c_int {
    let _ = fs::create_dir("/vm-sys");
    unsafe {
        if mount(c"sysfs".as_ptr(), c"/vm-sys".as_ptr(), c"sysfs".as_ptr(), 0, ptr::null()) == 0 {
            // USB needs a moment, more of it on a slow phone.
            for _ in 0..150 { if tablet() { break } thread::sleep(Duration::from_millis(100)); }
            umount(c"/vm-sys".as_ptr());
        }
        let _ = fs::remove_dir("/vm-sys");
        execv(c"/init".as_ptr(), args)
    }
}
