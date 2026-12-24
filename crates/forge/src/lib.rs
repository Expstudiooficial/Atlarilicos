//! Forge: builds and runs code natively on the phone, for apps that ask and users who agree.
//! `lang` knows the languages, `check` reads code before it may run, and the `forge` program does the work in a sandbox.
pub mod check;
pub mod lang;
#[cfg(target_os = "linux")]
pub mod wire;
