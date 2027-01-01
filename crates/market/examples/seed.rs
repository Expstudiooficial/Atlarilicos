//! Makes the catalogue that comes with the app, so the store is full on its first start. Usage: seed DIR ABI SDK f=F-DROID.json i=IZZY.json, or look DIR WORDS
use market::*;
fn main() { let a: Vec<String> = std::env::args().skip(1).collect();
    if a[0] == "look" { let t = std::time::Instant::now(); let m = Market::open(a[1].as_ref()).unwrap(); let o = t.elapsed(); let t = std::time::Instant::now(); let r = m.search(&a[2], 8); println!("open {o:?}, search {:?}", t.elapsed()); for x in r { println!("  {} | {} | {} | {} | {}", x.name, x.sum, x.kind, x.ver, x.rank) } for (k, n) in m.kinds() { println!("{k} {n}: {}", m.kind(&k, false, 6).iter().map(|x| x.name.as_str()).collect::<Vec<_>>().join(", ")) } return }
    let n = make(a[0].as_ref(), &a[3..].iter().map(|x| x.split_once('=').unwrap()).map(|(s, f)| (s.to_string(), f.into())).collect::<Vec<_>>(), &Phone { abi: &a[1], sdk: a[2].parse().unwrap(), lang: "en-US" }).unwrap(); println!("{n} apps") }
