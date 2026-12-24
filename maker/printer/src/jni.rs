//! The door for Kotlin: `object Native { external fun call(q: ByteArray): ByteArray; external fun news(): ByteArray?; external fun file(id: Long): ByteArray? }`
use crate::Hub;
use jni_sys::*;
use serde_json::{Value, json};
use std::sync::OnceLock;
use std::time::Duration;

fn hub() -> &'static Hub { static H: OnceLock<Hub> = OnceLock::new(); H.get_or_init(Hub::default) }
fn catch<T>(or: T, f: impl FnOnce() -> T) -> T { std::panic::catch_unwind(std::panic::AssertUnwindSafe(f)).unwrap_or(or) }
unsafe fn out(env: *mut JNIEnv, b: &[u8]) -> jbyteArray { unsafe { let f = &(**env).v1_6; let a = (f.NewByteArray)(env, b.len() as i32); if !a.is_null() { (f.SetByteArrayRegion)(env, a, 0, b.len() as i32, b.as_ptr().cast()); } a } }
/// `{"call", "with"}` in, `{"ok"}` or `{"error"}` out.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_expstudio_maker_Native_call(env: *mut JNIEnv, _: jclass, q: jbyteArray) -> jbyteArray {
    let b = unsafe { let f = &(**env).v1_6; let n = (f.GetArrayLength)(env, q); let mut b = vec![0u8; n.max(0) as usize]; (f.GetByteArrayRegion)(env, q, 0, n, b.as_mut_ptr().cast()); b };
    let a = catch(json!({"error": "Something went wrong. Try again."}), || match serde_json::from_slice::<Value>(&b) { Ok(v) => match hub().call(v["call"].as_str().unwrap_or(""), &v["with"]) { Ok(o) => json!({"ok": o}), Err(e) => json!({"error": e}) }, Err(e) => json!({"error": e.to_string()}) });
    unsafe { out(env, a.to_string().as_bytes()) }
}
/// Waits up to a second for news. Call it from a thread of its own.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_expstudio_maker_Native_news(env: *mut JNIEnv, _: jclass) -> jbyteArray { match catch(None, || hub().news(Duration::from_secs(1))) { Some(v) => unsafe { out(env, v.to_string().as_bytes()) }, None => std::ptr::null_mut() } }
/// Takes a file the screens handed over: two bytes length of the name, the name, the content.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_com_expstudio_maker_Native_file(env: *mut JNIEnv, _: jclass, id: jlong) -> jbyteArray { match catch(None, || hub().file(id as u64)) { Some((n, d)) => { let mut b = (n.len() as u16).to_be_bytes().to_vec(); b.extend(n.as_bytes()); b.extend(d); unsafe { out(env, &b) } } None => std::ptr::null_mut() } }
