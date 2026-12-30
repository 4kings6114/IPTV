//! Scripted, deterministic mock engine for tests and the Phase-0 harness.
//!
//! Each `poll_events` call consumes at most one script step (when no events
//! are already queued), so tests advance playback by ticking the supervisor
//! — never by sleeping. A shared call log (`Arc<Mutex<Vec<String>>>`) lets
//! tests assert cross-engine ordering such as "stop(A) before open(B)".

use crate::{
    EngineError, EngineEvent, EngineKind, EngineStats, EventKind, FailureReason, PlaybackEngine,
    PlaybackRequest,
};
use std::collections::VecDeque;
use std::sync::{Arc, Mutex};

#[derive(Debug, Clone, PartialEq)]
pub enum MockStep {
    /// Produce nothing this poll.
    Silent,
    /// Emit Playing + a 1080p hardware-decoding Stats event.
    Plays,
    /// Emit Playing with an older attempt_id (stale-event injection).
    StalePlaying,
    /// Emit Failed(reason).
    Fails(FailureReason),
    /// Emit Stalled.
    Stalls,
    /// Emit one Stats event with the given values.
    Stats(EngineStats),
    /// Fill the pending queue with N Stats events (flood/anti-freeze test).
    Flood(u32),
}

pub struct MockEngine {
    id: EngineKind,
    script: VecDeque<MockStep>,
    pending: VecDeque<EngineEvent>,
    current_attempt: u64,
    current_url: String,
    attached_surface: Option<u64>,
    fail_attach: bool,
    log: Option<Arc<Mutex<Vec<String>>>>,
    stats: EngineStats,
    pub open_count: u32,
    pub stop_count: u32,
}

impl MockEngine {
    pub fn new(id: EngineKind) -> MockEngine {
        MockEngine {
            id,
            script: VecDeque::new(),
            pending: VecDeque::new(),
            current_attempt: 0,
            current_url: String::new(),
            attached_surface: None,
            fail_attach: false,
            log: None,
            stats: EngineStats::default(),
            open_count: 0,
            stop_count: 0,
        }
    }

    pub fn with_script(mut self, steps: Vec<MockStep>) -> MockEngine {
        self.script = steps.into_iter().collect();
        self
    }

    pub fn with_log(mut self, log: Arc<Mutex<Vec<String>>>) -> MockEngine {
        self.log = Some(log);
        self
    }

    pub fn with_fail_attach(mut self, fail: bool) -> MockEngine {
        self.fail_attach = fail;
        self
    }

    pub fn current_url(&self) -> &str {
        &self.current_url
    }

    pub fn attached_surface(&self) -> Option<u64> {
        self.attached_surface
    }

    fn push_log(&self, line: String) {
        if let Some(log) = &self.log {
            if let Ok(mut guard) = log.lock() {
                guard.push(line);
            }
        }
    }

    fn event(&self, attempt_id: u64, kind: EventKind) -> EngineEvent {
        EngineEvent::new(attempt_id, self.id, kind)
    }

    fn run_step(&mut self, step: MockStep) {
        let attempt = self.current_attempt;
        match step {
            MockStep::Silent => {}
            MockStep::Plays => {
                let stats = EngineStats {
                    dropped_frames: 0,
                    buffer_seconds: 6.0,
                    width: 1920,
                    height: 1080,
                    hardware_decoding: true,
                };
                self.stats = stats;
                self.pending.push_back(self.event(attempt, EventKind::Playing));
                self.pending.push_back(self.event(attempt, EventKind::Stats(stats)));
            }
            MockStep::StalePlaying => {
                let stale = attempt.saturating_sub(1);
                self.pending.push_back(self.event(stale, EventKind::Playing));
            }
            MockStep::Fails(reason) => {
                self.pending.push_back(self.event(attempt, EventKind::Failed(reason)));
            }
            MockStep::Stalls => {
                self.pending.push_back(self.event(attempt, EventKind::Stalled));
            }
            MockStep::Stats(stats) => {
                self.stats = stats;
                self.pending.push_back(self.event(attempt, EventKind::Stats(stats)));
            }
            MockStep::Flood(count) => {
                for i in 0..count {
                    self.pending.push_back(self.event(
                        attempt,
                        EventKind::Stats(EngineStats {
                            dropped_frames: i as u64,
                            ..EngineStats::default()
                        }),
                    ));
                }
            }
        }
    }
}

impl PlaybackEngine for MockEngine {
    fn id(&self) -> EngineKind {
        self.id
    }

    fn attach(&mut self, surface: u64) -> Result<(), EngineError> {
        if self.fail_attach {
            return Err(EngineError::new(
                FailureReason::Unsupported,
                "mock attach failed",
            ));
        }
        self.attached_surface = Some(surface);
        self.push_log(format!("{}:attach:{}", self.id.as_str(), surface));
        Ok(())
    }

    fn open(&mut self, request: &PlaybackRequest) -> Result<(), EngineError> {
        self.current_attempt = request.attempt_id;
        self.current_url = request.url.clone();
        self.open_count += 1;
        self.pending.clear();
        self.push_log(format!(
            "{}:open:{}:{}",
            self.id.as_str(),
            request.attempt_id,
            request.url
        ));
        Ok(())
    }

    fn stop(&mut self) -> Result<(), EngineError> {
        self.stop_count += 1;
        self.pending.clear();
        self.push_log(format!("{}:stop", self.id.as_str()));
        Ok(())
    }

    fn poll_events(&mut self, max_events: usize) -> Vec<EngineEvent> {
        if self.pending.is_empty() {
            if let Some(step) = self.script.pop_front() {
                self.run_step(step);
            }
        }
        let take = max_events.min(self.pending.len());
        self.pending.drain(..take).collect()
    }

    fn stats(&self) -> EngineStats {
        self.stats
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::PlaybackRequest;

    fn request(attempt: u64) -> PlaybackRequest {
        let mut req = PlaybackRequest::new("ch", "https://x.example/a.m3u8", EngineKind::LibMpv);
        req.attempt_id = attempt;
        req
    }

    #[test]
    fn mock_honours_poll_bound_and_script_order() {
        let mut engine = MockEngine::new(EngineKind::LibMpv)
            .with_script(vec![MockStep::Flood(100), MockStep::Plays]);
        engine.attach(7).expect("attach");
        engine.open(&request(3)).expect("open");

        let first = engine.poll_events(32);
        assert_eq!(first.len(), 32); // bounded even with 100 queued
        assert!(first.iter().all(|e| e.attempt_id == 3));

        let second = engine.poll_events(32);
        assert_eq!(second.len(), 32);

        let rest = engine.poll_events(1000);
        assert_eq!(rest.len(), 36); // 100 - 64 remaining flood events

        let plays = engine.poll_events(10);
        assert_eq!(plays.len(), 2);
        assert_eq!(plays[0].kind, EventKind::Playing);

        // Script exhausted: steady silence.
        assert!(engine.poll_events(10).is_empty());
    }

    #[test]
    fn mock_stop_clears_pending_and_logs() {
        let log = Arc::new(Mutex::new(Vec::new()));
        let mut engine = MockEngine::new(EngineKind::LibVlc)
            .with_script(vec![MockStep::Plays])
            .with_log(log.clone());
        engine.open(&request(1)).expect("open");
        engine.poll_events(0); // generate the scripted events into the queue
        engine.stop().expect("stop");
        assert!(engine.poll_events(10).is_empty(), "stop must drop pending events");
        let lines = log.lock().expect("log lock").clone();
        assert!(lines.iter().any(|l| l == "libvlc:stop"));
    }
}
