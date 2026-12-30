//! Non-blocking playback engine abstraction.
//!
//! Anti-freeze contract (the whole point of this crate):
//! - Engine implementations must never block the caller. `open` starts work
//!   and returns immediately; progress is reported through `poll_events`.
//! - `poll_events(max_events)` is non-blocking and returns at most
//!   `max_events` events, so a flooded engine can never starve the UI loop.
//! - Every playback attempt carries a monotonically increasing
//!   `attempt_id`. Events from older attempts are stale and ignored by the
//!   supervisor, so a slow engine can never corrupt a newer playback.
//!
//! Real backends (libmpv, libVLC) will live behind this same trait in the
//! next phase; the scripted [`MockEngine`] implements it deterministically
//! so switching/failover behaviour is testable without any media.

pub mod mock;
pub mod supervisor;

use fourkings_core::buffer::BufferProfile;
use fourkings_core::policy::{EngineKind, FailureReason};

pub use mock::{MockEngine, MockStep};
pub use supervisor::{EngineSupervisor, SupervisorConfig, SupervisorState};

pub type EngineId = EngineKind;

/// One playback attempt request handed to an engine.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PlaybackRequest {
    pub attempt_id: u64,
    pub channel_key: String,
    pub url: String,
    pub engine: EngineKind,
    pub buffer_profile: BufferProfile,
}

impl PlaybackRequest {
    pub fn new(channel_key: &str, url: &str, engine: EngineKind) -> PlaybackRequest {
        PlaybackRequest {
            attempt_id: 0,
            channel_key: channel_key.to_string(),
            url: url.to_string(),
            engine,
            buffer_profile: BufferProfile::Medium,
        }
    }
}

/// Periodic engine telemetry (dropped frames, buffered seconds, ...).
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct EngineStats {
    pub dropped_frames: u64,
    pub buffer_seconds: f32,
    pub width: u32,
    pub height: u32,
    pub hardware_decoding: bool,
}

/// Events an engine reports asynchronously via `poll_events`.
#[derive(Debug, Clone, PartialEq)]
pub enum EventKind {
    Started,
    Playing,
    Stalled,
    Failed(FailureReason),
    Stopped,
    Stats(EngineStats),
}

#[derive(Debug, Clone, PartialEq)]
pub struct EngineEvent {
    pub attempt_id: u64,
    pub engine: EngineKind,
    pub kind: EventKind,
}

impl EngineEvent {
    pub fn new(attempt_id: u64, engine: EngineKind, kind: EventKind) -> EngineEvent {
        EngineEvent {
            attempt_id,
            engine,
            kind,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct EngineError {
    pub reason: FailureReason,
    pub message: String,
}

impl EngineError {
    pub fn new(reason: FailureReason, message: impl Into<String>) -> EngineError {
        EngineError {
            reason,
            message: message.into(),
        }
    }
}

impl std::fmt::Display for EngineError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{}: {}", self.reason.as_str(), self.message)
    }
}

impl std::error::Error for EngineError {}

/// A playback backend.
///
/// Implementations must honour the anti-freeze contract documented at the
/// crate level: no blocking, no sleeping, bounded event production.
pub trait PlaybackEngine: Send {
    fn id(&self) -> EngineKind;

    /// Claims the native video surface (a window/handle id; on Windows this
    /// will be the child HWND the engine renders into).
    fn attach(&mut self, surface: u64) -> Result<(), EngineError>;

    /// Starts (or restarts) playback of `request`. Must return immediately.
    fn open(&mut self, request: &PlaybackRequest) -> Result<(), EngineError>;

    /// Stops the current attempt. Must return quickly; the supervisor relies
    /// on stop-before-open to keep HWND ownership single-writer.
    fn stop(&mut self) -> Result<(), EngineError>;

    /// Drains up to `max_events` pending events without blocking.
    fn poll_events(&mut self, max_events: usize) -> Vec<EngineEvent>;

    fn stats(&self) -> EngineStats;
}
