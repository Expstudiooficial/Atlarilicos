//! Fathom: runs language models that are bigger than the phone's memory.
pub mod engine;
pub mod gemma;
pub mod gen;
pub mod gguf;
pub mod pool;
pub mod quant;
pub mod store;
pub mod token;
pub mod vision;
pub use engine::{Config, Engine};
pub use gen::{Opts, Stats};
