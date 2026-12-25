//! The buttons on the glass: which keys exist, where buttons sit, and what a stick means.
use serde::{Deserialize, Serialize};

/// Keys a button can press: its name, the words on it and what the invisible screen calls it.
pub const KEYS: &[(&str, &str, u32)] = &[("space", "Space", 0x20), ("enter", "Enter", 0xff0d), ("esc", "Esc", 0xff1b), ("tab", "Tab", 0xff09), ("back", "⌫", 0xff08), ("shift", "Shift", 0xffe1), ("ctrl", "Ctrl", 0xffe3), ("alt", "Alt", 0xffe9), ("win", "Win", 0xffeb), ("up", "↑", 0xff52), ("down", "↓", 0xff54), ("left", "←", 0xff51), ("right", "→", 0xff53), ("del", "Del", 0xffff), ("ins", "Ins", 0xff63), ("home", "Home", 0xff50), ("end", "End", 0xff57), ("pgup", "PgUp", 0xff55), ("pgdn", "PgDn", 0xff56), ("caps", "Caps", 0xffe5), ("f1", "F1", 0xffbe), ("f2", "F2", 0xffbf), ("f3", "F3", 0xffc0), ("f4", "F4", 0xffc1), ("f5", "F5", 0xffc2), ("f6", "F6", 0xffc3), ("f7", "F7", 0xffc4), ("f8", "F8", 0xffc5), ("f9", "F9", 0xffc6), ("f10", "F10", 0xffc7), ("f11", "F11", 0xffc8), ("f12", "F12", 0xffc9)];
/// Things a button can be that are no key.
pub const MORE: &[(&str, &str)] = &[("wasd", "Stick: W A S D"), ("arrows", "Stick: arrows"), ("mouse_left", "Left click"), ("mouse_right", "Right click"), ("mouse_middle", "Middle click"), ("wheel_up", "Wheel up"), ("wheel_down", "Wheel down"), ("keyboard", "Keyboard")];

/// The number for a key's name. One letter or sign stands for itself.
pub fn sym(k: &str) -> Option<u32> { KEYS.iter().find(|x| x.0 == k).map(|x| x.2).or_else(|| { let mut c = k.chars(); let a = c.next()?; if c.next().is_some() { None } else { Some(of(a)) } }) }
pub fn of(c: char) -> u32 { match c { '\n' | '\r' => 0xff0d, '\t' => 0xff09, '\u{8}' => 0xff08, c if (c as u32) < 0x100 => c as u32, c => 0x0100_0000 | c as u32 } }
/// What Android calls a key, for real keyboards.
pub fn android(code: u32) -> Option<u32> {
    Some(match code { 7..=16 => 0x30 + code - 7, 29..=54 => 0x61 + code - 29, 131..=142 => 0xffbe + code - 131, 144..=153 => 0xffb0 + code - 144, 19 => 0xff52, 20 => 0xff54, 21 => 0xff51, 22 => 0xff53, 57 => 0xffe9, 58 => 0xffea, 59 => 0xffe1, 60 => 0xffe2, 61 => 0xff09, 62 => 0x20, 66 | 160 => 0xff0d, 67 => 0xff08, 92 => 0xff55, 93 => 0xff56, 111 => 0xff1b, 112 => 0xffff, 113 => 0xffe3, 114 => 0xffe4, 115 => 0xffe5, 116 => 0xff14, 117 => 0xffeb, 118 => 0xffec, 120 => 0xff61, 121 => 0xff13, 122 => 0xff50, 123 => 0xff57, 124 => 0xff63, 143 => 0xff7f, 154 => 0xffaf, 155 => 0xffaa, 156 => 0xffad, 157 => 0xffab, 158 => 0xffae, 55 => 0x2c, 56 => 0x2e, 68 => 0x60, 69 => 0x2d, 70 => 0x3d, 71 => 0x5b, 72 => 0x5d, 73 => 0x5c, 74 => 0x3b, 75 => 0x27, 76 => 0x2f, _ => return None })
}

/// One button. Its middle is a part of the glass from 0 to 1, so a layout fits every phone; its size is in dp.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Button { pub key: String, pub x: f32, pub y: f32, pub size: f32 }
pub const STICKS: [&str; 2] = ["wasd", "arrows"];
pub fn name(k: &str) -> String { KEYS.iter().find(|x| x.0 == k).map(|x| x.1.to_string()).or_else(|| MORE.iter().find(|x| x.0 == k).map(|x| match x.0 { "mouse_left" => "Left", "mouse_right" => "Right", "mouse_middle" => "Mid", "wheel_up" => "▲", "wheel_down" => "▼", "keyboard" => "⌨", _ => "" }.to_string())).unwrap_or_else(|| k.to_uppercase()) }

pub fn preset(kind: &str) -> Vec<Button> {
    let b = |key: &str, x: f32, y: f32, size: f32| Button { key: key.into(), x, y, size };
    match kind {
        "mouse" => vec![b("mouse_right", 0.94, 0.62, 60.), b("mouse_left", 0.94, 0.82, 72.), b("wheel_up", 0.05, 0.62, 52.), b("wheel_down", 0.05, 0.82, 52.), b("esc", 0.05, 0.12, 48.), b("keyboard", 0.05, 0.36, 48.)],
        "game" => vec![b("wasd", 0.13, 0.72, 150.), b("space", 0.93, 0.82, 76.), b("shift", 0.82, 0.86, 60.), b("mouse_left", 0.84, 0.62, 66.), b("mouse_right", 0.94, 0.56, 58.), b("e", 0.74, 0.74, 52.), b("r", 0.75, 0.52, 52.), b("ctrl", 0.28, 0.88, 52.), b("tab", 0.05, 0.36, 46.), b("esc", 0.05, 0.12, 46.)],
        "arrows" => vec![b("arrows", 0.13, 0.72, 150.), b("space", 0.93, 0.82, 76.), b("enter", 0.93, 0.56, 62.), b("ctrl", 0.81, 0.84, 62.), b("shift", 0.81, 0.6, 56.), b("esc", 0.05, 0.12, 46.)],
        _ => vec![],
    }
}
/// A layout as it may be used: known keys only, everything on the glass, nothing tiny or huge.
pub fn tidy(l: Vec<Button>) -> Vec<Button> {
    l.into_iter().filter(|b| sym(&b.key).is_some() || MORE.iter().any(|m| m.0 == b.key)).take(40).map(|b| { let f = |v: f32, lo: f32, hi: f32| if v.is_finite() { v.clamp(lo, hi) } else { (lo + hi) / 2. }; Button { x: f(b.x, 0., 1.), y: f(b.y, 0., 1.), size: if STICKS.contains(&b.key.as_str()) { f(b.size, 90., 260.) } else { f(b.size, 32., 160.) }, key: b.key } }).collect()
}
/// Which keys a stick holds down when the finger is this far from its middle, in parts of its radius.
pub fn stick(kind: &str, dx: f32, dy: f32) -> Vec<&'static str> {
    if dx.hypot(dy) < 0.28 || !dx.is_finite() || !dy.is_finite() { return vec![]; } let k = if kind == "arrows" { ["up", "down", "left", "right"] } else { ["w", "s", "a", "d"] };
    // Eight directions, each an equal slice.
    let (c, s) = { let l = dx.hypot(dy); (dx / l, dy / l) }; let t = 0.3827; let mut v = vec![]; if s < -t { v.push(k[0]) } if s > t { v.push(k[1]) } if c < -t { v.push(k[2]) } if c > t { v.push(k[3]) } v
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn sticks_know_eight_directions() { assert_eq!(stick("wasd", 0., -1.), ["w"]); assert_eq!(stick("wasd", 0.7, 0.7), ["s", "d"]); assert_eq!(stick("arrows", -1., 0.1), ["left"]); assert!(stick("wasd", 0.1, 0.1).is_empty()); }
    #[test] fn layouts_are_made_safe() { let l = tidy(vec![Button { key: "space".into(), x: 9., y: f32::NAN, size: 9000. }, Button { key: "format c:".into(), x: 0., y: 0., size: 50. }]); assert_eq!(l, [Button { key: "space".into(), x: 1., y: 0.5, size: 160. }]); }
    #[test] fn presets_are_already_tidy() { for p in ["mouse", "game", "arrows"] { assert!(!preset(p).is_empty()); assert_eq!(tidy(preset(p)), preset(p)); } }
    #[test] fn keys_have_numbers() { assert_eq!(sym("w"), Some(0x77)); assert_eq!(sym("€"), Some(0x0100_20ac)); assert_eq!(sym("nonsense"), None); assert_eq!(android(29), Some(0x61)); assert_eq!(android(131), sym("f1")); }
}
