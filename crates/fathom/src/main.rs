use fathom::{Config, Engine, Opts};
use std::{io::Write, path::Path, time::Instant};

fn main() {
    if let Err(e) = run() { eprintln!("fathom: {e}"); std::process::exit(1); }
}
fn peak_rss() -> String { std::fs::read_to_string("/proc/self/status").ok().and_then(|s| s.lines().find(|l| l.starts_with("VmHWM")).map(|l| l[6..].trim().to_string())).unwrap_or_default() }

fn run() -> Result<(), Box<dyn std::error::Error>> {
    let a: Vec<String> = std::env::args().skip(1).collect();
    let opt = |k: &str| a.iter().position(|x| x == k).and_then(|i| a.get(i + 1)).cloned();
    let num = |k: &str, d: f64| -> Result<f64, String> { opt(k).map_or(Ok(d), |v| v.parse().map_err(|_| format!("{k} needs a number"))) };
    let Some(model) = a.first().filter(|x| !x.starts_with('-')) else {
        println!("fathom MODEL.gguf -p PROMPT [options]\n\n  --ram MB      memory for keeping weights loaded (default 0: stream everything)\n  --full        keep the whole model in RAM (fast mode)\n  --helper F    small model of the same family that guesses ahead\n  --guess N     most tokens guessed per pass (default 8, 0 = off)\n  -n N          longest reply (default 256)\n  --temp T      0 = always the most likely word (default 0.7)\n  --ctx N       context window (default 4096)\n  --threads N   --system TEXT   --think   --no-cache");
        return Ok(());
    };
    let mut c = Config { budget: (num("--ram", 0.0)? * 1048576.0) as u64, ctx: num("--ctx", 4096.0)? as usize, drop_cache: a.iter().any(|x| x == "--no-cache"), ..Default::default() };
    if a.iter().any(|x| x == "--full") { c.budget = u64::MAX; }
    c.threads = num("--threads", c.threads as f64)? as usize;
    let t = Instant::now();
    let mut e = Engine::open(Path::new(model), &c)?;
    let mut helper = opt("--helper").map(|h| Engine::open(Path::new(&h), &Config { budget: u64::MAX, ..c.clone() })).transpose()?;
    eprintln!("[{}: {:.1} GB file, {}, ready in {:.1}s]", e.name, e.file_len as f64 / 1e9, if e.streaming() { "streaming" } else { "all in RAM" }, t.elapsed().as_secs_f64());
    let sys = opt("--system");
    let user = opt("-p").unwrap_or_else(|| "Say hello.".into());
    let mut msgs = vec![];
    if let Some(s) = &sys { msgs.push(("system", &s[..])); }
    msgs.push(("user", &user[..]));
    let mut prompt = e.tok.chat(&msgs, a.iter().any(|x| x == "--think"));
    // A picture as plain bytes: --eye FILE.gguf --see FILE.ppm
    if let (Some(eye), Some(pic)) = (opt("--eye"), opt("--see")) {
        e.open_eye(Path::new(&eye), true)?;
        let (b, t) = (std::fs::read(pic)?, Instant::now());
        let head: Vec<&[u8]> = b.splitn(4, |c| c.is_ascii_whitespace()).collect();
        let n = |i: usize| -> Result<usize, String> { head.get(i).and_then(|v| std::str::from_utf8(v).ok()).and_then(|v| v.parse().ok()).ok_or("that is not a P6 picture".to_string()) };
        let (w, h) = (n(1)?, n(2)?);
        let ids = e.look(&b[b.len() - w * h * 3..], w, h, num("--detail", 280.0)? as usize)?;
        eprintln!("[picture {w}x{h}: {} places in {:.1}s]", ids.len(), t.elapsed().as_secs_f64());
        prompt = vec![];
        e.tok.control("<bos><|turn>user\n<|image>", &mut prompt); prompt.extend(ids); e.tok.control("<image|>", &mut prompt); e.tok.encode(&user, &mut prompt); e.tok.control("<turn|>\n<|turn>model\n", &mut prompt);
    }
    if a.iter().any(|x| x == "--tokens") { eprintln!("{prompt:?}"); }
    let o = Opts { max: num("-n", 256.0)? as usize, temp: num("--temp", 0.7)? as f32, guess: num("--guess", 8.0)? as usize, repeat: num("--repeat", 1.05)? as f32, ..Default::default() };
    let read0 = e.bytes_read();
    let mut out = std::io::stdout().lock();
    let s = e.generate(&prompt, &o, helper.as_mut(), |_, _| (), |b| { let _ = out.write_all(b); let _ = out.flush(); true })?;
    let (h, m) = e.expert_hits();
    eprintln!("\n[prompt {} tokens in {:.1}s | {} tokens, {:.2} tok/s | {} passes, {}/{} guesses right | read {:.1} GB, waited on storage {:.1}s | weights in RAM {} MB, chat memory {} MB, peak process {} | expert cache {h}/{}]",
        s.prompt, s.prompt_time.as_secs_f64(), s.tokens, s.tokens as f64 / s.gen_time.as_secs_f64(), s.passes, s.accepted, s.guessed, (e.bytes_read() - read0) as f64 / 1e9, e.io_wait().as_secs_f64(), e.weight_ram() >> 20, e.kv_ram() >> 20, peak_rss(), h + m);
    Ok(())
}
