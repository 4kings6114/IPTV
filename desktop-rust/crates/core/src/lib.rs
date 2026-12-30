//! Pure Rust core for 4Kings TV Desktop.
//!
//! Everything in this crate is deterministic, synchronous and free of GUI,
//! network and thread dependencies, so it can be unit-tested everywhere and
//! reused by later shells (Tauri desktop, Android, ...).
//!
//! The policies here are faithful ports of the v2.1.0 renderer policies in
//! `desktop/renderer/`, extended with libmpv as the new primary engine:
//! - [`policy`]      engine selection, per-channel preferences, engine affinity
//! - [`buffer`]      buffer profiles (HLS.js config values + meter math)
//! - [`codec`]       codec family matching / capability summary
//! - [`text`]        Persian/Arabic search normalization, fuzzy + semantic search
//! - [`playlist`]    M3U/M3U8 parsing incl. inline stream headers

pub mod buffer;
pub mod codec;
pub mod playlist;
pub mod policy;
pub mod text;
