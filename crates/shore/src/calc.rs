//! Answers typed straight into search: sums and unit conversions.
struct P<'a> { s: &'a [u8], i: usize, depth: u32 }
impl P<'_> {
    fn ws(&mut self) { while self.s.get(self.i) == Some(&b' ') { self.i += 1; } }
    fn eat(&mut self, c: u8) -> bool { self.ws(); if self.s.get(self.i) == Some(&c) { self.i += 1; true } else { false } }
    fn sum(&mut self) -> Option<f64> { let mut v = self.product()?; loop { if self.eat(b'+') { v += self.product()?; } else if self.eat(b'-') { v -= self.product()?; } else { return Some(v); } } }
    fn product(&mut self) -> Option<f64> { let mut v = self.unary()?; loop { if self.eat(b'*') { v *= self.unary()?; } else if self.eat(b'/') { v /= self.unary()?; } else if self.eat(b'%') { self.ws(); if self.s.get(self.i).is_some_and(|c| c.is_ascii_digit() || *c == b'(') { v %= self.unary()?; } else { v /= 100.0; } } else { return Some(v); } } }
    fn unary(&mut self) -> Option<f64> { self.depth += 1; if self.depth > 60 { return None; } let r = if self.eat(b'-') { self.unary().map(|v| -v) } else { let b = self.atom()?; if self.eat(b'^') { self.unary().map(|e| b.powf(e)) } else { Some(b) } }; self.depth -= 1; r }
    fn atom(&mut self) -> Option<f64> {
        if self.eat(b'(') { let v = self.sum()?; return self.eat(b')').then_some(v); }
        self.ws();
        let a = self.i;
        while self.s.get(self.i).is_some_and(|c| c.is_ascii_digit() || *c == b'.') { self.i += 1; }
        if self.i > a { return std::str::from_utf8(&self.s[a..self.i]).ok()?.parse().ok(); }
        while self.s.get(self.i).is_some_and(u8::is_ascii_alphabetic) { self.i += 1; }
        let w = std::str::from_utf8(&self.s[a..self.i]).ok()?;
        match w { "pi" => return Some(std::f64::consts::PI), "e" => return Some(std::f64::consts::E), "" => return None, _ => {} }
        if !self.eat(b'(') { return None; }
        let v = self.sum()?;
        if !self.eat(b')') { return None; }
        Some(match w { "sqrt" => v.sqrt(), "sin" => v.to_radians().sin(), "cos" => v.to_radians().cos(), "tan" => v.to_radians().tan(), "log" => v.log10(), "ln" => v.ln(), "abs" => v.abs(), "round" => v.round(), _ => return None })
    }
}
fn show(v: f64) -> String { if v == 0.0 { return "0".into(); } if v.abs() >= 1e15 || v.abs() < 1e-9 { return format!("{v:e}"); } let s = format!("{v:.10}"); s.trim_end_matches('0').trim_end_matches('.').into() }
/// (name, group, size in the group's base unit)
const UNITS: &[(&[&str], u8, f64)] = &[
    (&["mm"], 1, 0.001), (&["cm"], 1, 0.01), (&["m", "meter", "meters"], 1, 1.0), (&["km"], 1, 1000.0), (&["in", "inch", "inches"], 1, 0.0254), (&["ft", "foot", "feet"], 1, 0.3048), (&["yd", "yard", "yards"], 1, 0.9144), (&["mi", "mile", "miles"], 1, 1609.344),
    (&["g", "gram", "grams"], 2, 0.001), (&["kg", "kilo", "kilos"], 2, 1.0), (&["oz", "ounce", "ounces"], 2, 0.028349523125), (&["lb", "lbs", "pound", "pounds"], 2, 0.45359237), (&["ton", "tons", "t"], 2, 1000.0),
    (&["ml"], 3, 0.001), (&["l", "liter", "liters"], 3, 1.0), (&["cup", "cups"], 3, 0.2365882365), (&["pint", "pints"], 3, 0.473176473), (&["gal", "gallon", "gallons"], 3, 3.785411784),
    (&["b", "byte", "bytes"], 4, 1.0), (&["kb"], 4, 1e3), (&["mb"], 4, 1e6), (&["gb"], 4, 1e9), (&["tb"], 4, 1e12), (&["kib"], 4, 1024.0), (&["mib"], 4, 1048576.0), (&["gib"], 4, 1073741824.0),
    (&["s", "sec", "seconds"], 5, 1.0), (&["min", "minutes"], 5, 60.0), (&["h", "hr", "hour", "hours"], 5, 3600.0), (&["day", "days"], 5, 86400.0), (&["week", "weeks"], 5, 604800.0), (&["year", "years"], 5, 31557600.0),
    (&["kmh", "kph"], 6, 1.0 / 3.6), (&["mph"], 6, 0.44704), (&["ms"], 6, 1.0), (&["knot", "knots"], 6, 0.514444),
];
fn convert(q: &str) -> Option<String> {
    let w: Vec<&str> = q.split_whitespace().collect();
    let at = w.iter().rposition(|x| ["to", "in", "as"].contains(x)).filter(|&i| i > 0 && i + 2 == w.len())?;
    let left = w[..at].join(" ");
    let cut = left.find(|c: char| c.is_ascii_alphabetic() || c == '°')?;
    let (n, from, to) = (left[..cut].trim().parse::<f64>().ok()?, left[cut..].trim().trim_start_matches('°'), w[at + 1].trim_start_matches('°'));
    let c = match from { "c" | "celsius" => Some(n), "f" | "fahrenheit" => Some((n - 32.0) / 1.8), "k" | "kelvin" => Some(n - 273.15), _ => None };
    if let Some(c) = c { return Some(match to { "c" | "celsius" => format!("{} °C", show((c * 100.0).round() / 100.0)), "f" | "fahrenheit" => format!("{} °F", show(((c * 1.8 + 32.0) * 100.0).round() / 100.0)), "k" | "kelvin" => format!("{} K", show(((c + 273.15) * 100.0).round() / 100.0)), _ => return None }); }
    let u = |s: &str| UNITS.iter().find(|u| u.0.contains(&s));
    let (a, b) = (u(from)?, u(to)?);
    if a.1 != b.1 { return None; }
    let v = n * a.2 / b.2;
    Some(format!("{} {to}", show(if v.abs() >= 0.01 { (v * 1e4).round() / 1e4 } else { v })))
}
pub fn answer(q: &str) -> Option<String> {
    let q = q.trim().trim_end_matches('=').to_lowercase().replace('×', "*").replace('÷', "/").replace(',', "");
    if q.len() > 200 { return None; }
    if let Some(c) = convert(&q) { return Some(c); }
    if !q.contains(|c: char| c.is_ascii_digit()) || !q.contains(['+', '-', '*', '/', '^', '%', '(']) { return None; }
    let mut p = P { s: q.as_bytes(), i: 0, depth: 0 };
    let v = p.sum()?;
    p.ws();
    (p.i == q.len() && v.is_finite()).then(|| show(v))
}
#[cfg(test)]
mod tests {
    #[test]
    fn answers() {
        for (q, a) in [("2+2*3", "8"), ("(1+2)^2", "9"), ("-2^2", "-4"), ("50%", "0.5"), ("0.1+0.2", "0.3"), ("sqrt(16)+pi*0", "4"), ("10 km to miles", "6.2137 miles"), ("100 f to c", "37.78 °C"), ("5 ft in cm", "152.4 cm"), ("1,000*2 =", "2000"), ("7 % 4", "3")] { assert_eq!(super::answer(q).as_deref(), Some(a), "{q}"); }
        for q in ["", "whatsapp", "2048", "1/0", "2+", "10 km to kg", "app (2)", &"(".repeat(150), &"-".repeat(190)] { assert_eq!(super::answer(q), None, "{q}"); }
    }
}
