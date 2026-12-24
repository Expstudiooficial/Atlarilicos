//! Talks to Bambu Lab printers in the home network: finding, watching, sending prints.
//! The way it works is known from the community's notes; nothing here is made or approved by Bambu Lab.
//! Every connection is encrypted, and Maker remembers a printer's certificate from the first visit on.
mod camera;
mod find;
mod ftp;
pub mod hub;
#[cfg(feature = "android")]
mod jni;
mod mqtt;
mod tls;

pub use hub::Hub;
pub(crate) type Say = std::sync::Arc<dyn Fn(serde_json::Value) + Send + Sync>;
pub(crate) type R<T> = Result<T, String>;

/// Ports of a printer. Only the tests use others.
#[derive(Clone, Copy)]
pub struct Ports { pub mqtt: u16, pub ftp: u16, pub camera: u16 }
impl Default for Ports { fn default() -> Self { Self { mqtt: 8883, ftp: 990, camera: 6000 } } }

/// The model is written in the first three characters of the serial number.
pub fn model(serial: &str) -> Option<(&'static str, &'static str)> {
    Some(match serial.get(..3)? { "00M" => ("x1c", "X1 Carbon"), "00W" => ("x1c", "X1"), "03W" => ("x1e", "X1E"), "01S" => ("p1p", "P1P"), "01P" => ("p1s", "P1S"), "030" => ("a1mini", "A1 mini"), "039" => ("a1", "A1"), "094" => ("h2d", "H2D"), "22E" => ("p2s", "P2S"), _ => return None })
}
