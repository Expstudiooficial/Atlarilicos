fn main() {
    println!("cargo:rerun-if-changed=app.ico"); println!("cargo:rerun-if-changed=../ui");
    if !std::path::Path::new("../ui/engine.wasm").exists() { panic!("Run build-ui.sh first: ui/engine.wasm is missing."); }
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows") { let mut r = winresource::WindowsResource::new(); r.set_icon("app.ico").set("ProductName", "Maker").set("FileDescription", "Maker").set("CompanyName", "Exp_Studio").set("LegalCopyright", "Apache-2.0"); if let Err(e) = r.compile() { println!("cargo:warning=no icon: {e}"); } }
}
