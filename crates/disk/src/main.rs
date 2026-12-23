use std::fs::File;
fn run() -> std::io::Result<()> {
    let a: Vec<String> = std::env::args().skip(1).collect();
    match a.iter().map(|s| s.as_str()).collect::<Vec<_>>()[..] {
        ["list", d] => { let mut f = File::open(d)?; for (n, at, len) in disk::gpt(&mut f)? { println!("{n} {at} {len}"); if n == "super" { for p in disk::Super::open(&mut f, at, len)?.partitions { println!("  {} {}", p.name, p.len()); } } } Ok(()) }
        ["install", base, system, out] => { let mut last = 0; disk::install(&mut File::open(base)?, &mut File::open(system)?, &["product", "system_ext"], &mut File::create(out)?, &mut |d, t| { let p = d * 10 / t.max(1); if p != last { last = p; eprint!("{}% ", p * 10); } })?; eprintln!(); Ok(()) }
        _ => { eprintln!("disk list DISK\ndisk install BASE_DISK SYSTEM_IMAGE NEW_DISK"); std::process::exit(2) }
    }
}
fn main() { if let Err(e) = run() { eprintln!("{e}"); std::process::exit(1) } }
