//! `cargo run -p reef --example scan -- FILE...` says what the antivirus thinks of a file.
fn main() {
    let s = reef::Scanner::new(None).unwrap(); let mut bad = false;
    for f in std::env::args().skip(1) { match s.scan(f.as_ref()) { Ok(r) => { bad |= r.level != reef::Level::Clean; println!("{:?} {f} {}", r.level, r.why.join("; ")) } Err(e) => { bad = true; println!("{f}: {e}") } } }
    std::process::exit(bad as i32)
}
