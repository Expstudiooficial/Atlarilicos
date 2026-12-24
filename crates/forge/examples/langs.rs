//! Prints the language list, for the Android app and for tests.
fn main() { println!("{}", serde_json::json!({ "languages": forge::lang::LANGS, "extra": forge::lang::EXTRA })); }
