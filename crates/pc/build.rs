use std::{env, path::PathBuf, process::Command};
fn main() {
    println!("cargo:rerun-if-changed=app.rc"); println!("cargo:rerun-if-changed=app.ico"); println!("cargo:rerun-if-env-changed=ATLARILIC_IMAGE_SHA256"); println!("cargo:rerun-if-env-changed=ATLARILIC_IMAGE_SIZE");
    println!("cargo:rerun-if-env-changed=ATLARILIC_RELEASE_URL");
    if env::var("CARGO_CFG_WINDOWS").is_err() { return; }
    let o = PathBuf::from(env::var("OUT_DIR").unwrap()).join("app.o"); let tool = if cfg!(windows) { "windres" } else { "x86_64-w64-mingw32-windres" };
    if Command::new(tool).args(["app.rc", "-O", "coff", "-o"]).arg(&o).status().is_ok_and(|s| s.success()) { println!("cargo:rustc-link-arg-bins={}", o.display()); } else { println!("cargo:warning=windres is missing, so the program has no icon"); }
}
