//! EngineSupervisor: the anti-freeze playback state machine.
//!
//! The supervisor is driven exclusively by [`EngineSupervisor::tick`] with a
//! caller-supplied logical clock (milliseconds). `tick` never sleeps, never
//! waits on locks and processes at most `max_events_per_tick` engine events,
//! so the UI thread can call it from its event loop without any risk of
//! freezing — even when an engine floods events or stalls forever.
//!
//! Failover order (deterministic, mirrors the v2.1.0 behaviour):
//! 1. next mirror URL on the same engine,
//! 2. next untried engine in `EngineKind::fallback_order()`,
//! 3. terminal `Failed` state.
//! Only reasons for which [`FailureReason::allows_failover`] holds may
//! trigger steps 1-2, and only while auto-failover is enabled.
//!
//! HWND ownership is single-writer: the supervisor always stops the current
//! engine before opening another one, and every attempt gets a fresh
//! monotonically increasing `attempt_id` so stale events are dropped.

use crate::{
    EngineError, EngineKind, EngineStats, EventKind, FailureReason, PlaybackEngine,
    PlaybackRequest,
};
use fourkings_core::buffer::BufferProfile;
use fourkings_core::policy::EngineAffinity;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SupervisorState {
    Idle,
    Starting,
    Playing,
    Stalling,
    Switching,
    Failed(FailureReason),
    Stopped,
}

impl SupervisorState {
    pub fn is_playing(self) -> bool {
        self == SupervisorState::Playing
    }

    pub fn is_terminal(self) -> bool {
        matches!(
            self,
            SupervisorState::Failed(_) | SupervisorState::Stopped | SupervisorState::Idle
        )
    }
}

#[derive(Debug, Clone, Copy)]
pub struct SupervisorConfig {
    pub startup_timeout_ms: u64,
    pub stall_timeout_ms: u64,
    pub max_events_per_tick: usize,
}

impl Default for SupervisorConfig {
    fn default() -> Self {
        SupervisorConfig {
            startup_timeout_ms: 4_000,
            stall_timeout_ms: 5_000,
            max_events_per_tick: 32,
        }
    }
}

pub struct EngineSupervisor {
    engines: Vec<Box<dyn PlaybackEngine>>,
    config: SupervisorConfig,
    state: SupervisorState,
    current: Option<usize>,
    current_attempt: u64,
    next_attempt: u64,
    channel_key: String,
    urls: Vec<String>,
    url_index: usize,
    tried_engines: Vec<EngineKind>,
    buffer_profile: BufferProfile,
    started_at_ms: u64,
    stall_since_ms: Option<u64>,
    ignored_stale_events: u64,
    affinity: EngineAffinity,
    last_stats: EngineStats,
    auto_failover: bool,
}

impl EngineSupervisor {
    /// Attaches every engine to `surface`; engines that refuse the surface
    /// are dropped from the pool instead of failing construction.
    pub fn new(
        engines: Vec<Box<dyn PlaybackEngine>>,
        surface: u64,
        config: SupervisorConfig,
    ) -> EngineSupervisor {
        let mut kept: Vec<Box<dyn PlaybackEngine>> = Vec::new();
        for mut engine in engines {
            if engine.attach(surface).is_ok() {
                kept.push(engine);
            }
        }
        EngineSupervisor {
            engines: kept,
            config,
            state: SupervisorState::Idle,
            current: None,
            current_attempt: 0,
            next_attempt: 0,
            channel_key: String::new(),
            urls: Vec::new(),
            url_index: 0,
            tried_engines: Vec::new(),
            buffer_profile: BufferProfile::Medium,
            started_at_ms: 0,
            stall_since_ms: None,
            ignored_stale_events: 0,
            affinity: EngineAffinity::new(),
            last_stats: EngineStats::default(),
            auto_failover: true,
        }
    }

    pub fn set_auto_failover(&mut self, enabled: bool) {
        self.auto_failover = enabled;
    }

    pub fn state(&self) -> SupervisorState {
        self.state
    }

    pub fn current_attempt(&self) -> u64 {
        self.current_attempt
    }

    pub fn current_engine(&self) -> Option<EngineKind> {
        self.current.map(|idx| self.engines[idx].id())
    }

    pub fn current_url(&self) -> Option<&str> {
        self.urls.get(self.url_index).map(|u| u.as_str())
    }

    pub fn ignored_stale_events(&self) -> u64 {
        self.ignored_stale_events
    }

    pub fn last_stats(&self) -> EngineStats {
        self.last_stats
    }

    pub fn engine_count(&self) -> usize {
        self.engines.len()
    }

    pub fn affinity_score(&self, channel_key: &str, engine: EngineKind) -> i64 {
        self.affinity.score(channel_key, engine)
    }

    pub fn preferred_engine_order(
        &self,
        channel_key: &str,
        candidates: &[EngineKind],
    ) -> Vec<EngineKind> {
        self.affinity.preferred_order(channel_key, candidates)
    }

    fn engine_index(&self, id: EngineKind) -> Option<usize> {
        self.engines.iter().position(|e| e.id() == id)
    }

    fn stop_current_engine(&mut self) {
        if let Some(idx) = self.current {
            let _ = self.engines[idx].stop();
        }
    }

    fn open_current(&mut self, now_ms: u64) -> Result<(), EngineError> {
        let idx = self.current.ok_or_else(|| {
            EngineError::new(FailureReason::Unsupported, "no engine selected")
        })?;
        self.next_attempt += 1;
        let attempt = self.next_attempt;
        self.current_attempt = attempt;
        self.started_at_ms = now_ms;
        self.stall_since_ms = None;
        let request = PlaybackRequest {
            attempt_id: attempt,
            channel_key: self.channel_key.clone(),
            url: self.urls.get(self.url_index).cloned().unwrap_or_default(),
            engine: self.engines[idx].id(),
            buffer_profile: self.buffer_profile,
        };
        self.engines[idx].open(&request)
    }

    /// Starts playback of `channel_key` from `urls` (mirrors in order) using
    /// `first_engine`. Returns the attempt id of the live attempt.
    pub fn play(
        &mut self,
        channel_key: &str,
        urls: Vec<String>,
        first_engine: EngineKind,
        buffer_profile: BufferProfile,
        now_ms: u64,
    ) -> u64 {
        self.stop_current_engine();
        self.channel_key = channel_key.to_string();
        self.urls = urls;
        self.url_index = 0;
        self.tried_engines = vec![first_engine];
        self.buffer_profile = buffer_profile;
        self.stall_since_ms = None;
        self.started_at_ms = now_ms;

        if self.urls.is_empty() {
            self.next_attempt += 1;
            self.current_attempt = self.next_attempt;
            self.current = None;
            self.state = SupervisorState::Failed(FailureReason::Media);
            return self.current_attempt;
        }

        match self.engine_index(first_engine) {
            Some(idx) => {
                self.current = Some(idx);
                match self.open_current(now_ms) {
                    Ok(()) => {
                        self.state = SupervisorState::Starting;
                    }
                    Err(_) => {
                        self.failover(FailureReason::Media, now_ms);
                    }
                }
            }
            None => {
                self.next_attempt += 1;
                self.current_attempt = self.next_attempt;
                self.current = None;
                self.state = SupervisorState::Failed(FailureReason::Unsupported);
            }
        }
        self.current_attempt
    }

    /// Stops playback unconditionally. Never blocks beyond the engine's own
    /// (contractually quick) `stop`.
    pub fn stop(&mut self) {
        self.stop_current_engine();
        self.current = None;
        self.stall_since_ms = None;
        self.state = SupervisorState::Stopped;
    }

    fn next_engine_candidate(&self) -> Option<EngineKind> {
        EngineKind::fallback_order()
            .into_iter()
            .find(|cand| {
                !self.tried_engines.contains(cand) && self.engine_index(*cand).is_some()
            })
    }

    fn failover_next_engine(&mut self, reason: FailureReason, now_ms: u64) -> bool {
        match self.next_engine_candidate() {
            Some(next) => {
                self.stop_current_engine();
                self.tried_engines.push(next);
                self.current = self.engine_index(next);
                self.state = SupervisorState::Switching;
                match self.open_current(now_ms) {
                    Ok(()) => {
                        self.state = SupervisorState::Starting;
                        true
                    }
                    // Recursion is bounded by the number of engines.
                    Err(_) => self.failover_next_engine(reason, now_ms),
                }
            }
            None => {
                self.state = SupervisorState::Failed(reason);
                self.current = None;
                false
            }
        }
    }

    fn failover(&mut self, reason: FailureReason, now_ms: u64) -> bool {
        if !self.auto_failover || !reason.allows_failover() {
            self.state = SupervisorState::Failed(reason);
            self.current = None;
            return false;
        }
        if let Some(idx) = self.current {
            let engine = self.engines[idx].id();
            self.affinity.record_failure(&self.channel_key, engine);
        }
        // Step 1: next mirror on the same engine.
        if self.url_index + 1 < self.urls.len() {
            self.stop_current_engine();
            self.url_index += 1;
            self.state = SupervisorState::Switching;
            return match self.open_current(now_ms) {
                Ok(()) => {
                    self.state = SupervisorState::Starting;
                    true
                }
                Err(_) => self.failover_next_engine(reason, now_ms),
            };
        }
        // Step 2: next untried engine.
        self.failover_next_engine(reason, now_ms)
    }

    /// Advances the state machine. Bounded work: one non-blocking
    /// `poll_events(max_events_per_tick)` plus O(1) watchdog checks.
    /// This method must never sleep or wait — that is what keeps the UI
    /// thread freeze-proof.
    pub fn tick(&mut self, now_ms: u64) -> SupervisorState {
        // Terminal states are inert: never poll a dead engine again, so a
        // late Playing event can never resurrect a failed attempt.
        if matches!(
            self.state,
            SupervisorState::Failed(_) | SupervisorState::Stopped
        ) {
            return self.state;
        }
        let Some(idx) = self.current else {
            return self.state;
        };
        let events = self.engines[idx].poll_events(self.config.max_events_per_tick);
        for event in events {
            if event.attempt_id != self.current_attempt || event.engine != self.engines[idx].id()
            {
                self.ignored_stale_events += 1;
                continue;
            }
            match event.kind {
                EventKind::Playing => {
                    self.state = SupervisorState::Playing;
                    self.stall_since_ms = None;
                    let engine = self.engines[idx].id();
                    self.affinity.record_success(&self.channel_key, engine);
                }
                EventKind::Started => {}
                EventKind::Stalled => {
                    if matches!(
                        self.state,
                        SupervisorState::Playing | SupervisorState::Stalling
                    ) {
                        self.state = SupervisorState::Stalling;
                        if self.stall_since_ms.is_none() {
                            self.stall_since_ms = Some(now_ms);
                        }
                    }
                }
                EventKind::Stats(stats) => {
                    self.last_stats = stats;
                }
                EventKind::Failed(reason) => {
                    self.failover(reason, now_ms);
                    break; // remaining events belong to the dead attempt
                }
                EventKind::Stopped => {
                    // Spontaneous stop of the live attempt: treat as media failure.
                    self.failover(FailureReason::Media, now_ms);
                    break;
                }
            }
        }

        if self.current.is_some() {
            match self.state {
                SupervisorState::Starting
                    if now_ms.saturating_sub(self.started_at_ms)
                        > self.config.startup_timeout_ms =>
                {
                    self.failover(FailureReason::StartupTimeout, now_ms);
                }
                SupervisorState::Stalling => {
                    if let Some(since) = self.stall_since_ms {
                        if now_ms.saturating_sub(since) > self.config.stall_timeout_ms {
                            self.failover(FailureReason::Stalled, now_ms);
                        }
                    }
                }
                _ => {}
            }
        }
        self.state
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{MockEngine, MockStep};
    use std::sync::{Arc, Mutex};
    use std::time::{Duration, Instant};

    fn boxed(engine: MockEngine) -> Box<dyn PlaybackEngine> {
        Box::new(engine)
    }

    fn make_supervisor(
        mpv_steps: Vec<MockStep>,
        vlc_steps: Vec<MockStep>,
        log: Arc<Mutex<Vec<String>>>,
        config: SupervisorConfig,
    ) -> EngineSupervisor {
        let mpv = MockEngine::new(EngineKind::LibMpv)
            .with_script(mpv_steps)
            .with_log(log.clone());
        let vlc = MockEngine::new(EngineKind::LibVlc)
            .with_script(vlc_steps)
            .with_log(log);
        EngineSupervisor::new(vec![boxed(mpv), boxed(vlc)], 42, config)
    }

    fn default_supervisor(
        mpv_steps: Vec<MockStep>,
        vlc_steps: Vec<MockStep>,
    ) -> (EngineSupervisor, Arc<Mutex<Vec<String>>>) {
        let log = Arc::new(Mutex::new(Vec::new()));
        let sup = make_supervisor(
            mpv_steps,
            vlc_steps,
            log.clone(),
            SupervisorConfig::default(),
        );
        (sup, log)
    }

    fn log_lines(log: &Arc<Mutex<Vec<String>>>) -> Vec<String> {
        log.lock().expect("log lock").clone()
    }

    fn find_line(lines: &[String], needle: &str) -> Option<usize> {
        lines.iter().position(|l| l.contains(needle))
    }

    #[test]
    fn plays_on_first_engine() {
        let (mut sup, _log) = default_supervisor(vec![MockStep::Plays], vec![]);
        let attempt = sup.play(
            "ch1",
            vec!["https://x.example/1.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert!(attempt > 0);
        assert_eq!(sup.state(), SupervisorState::Starting);
        assert_eq!(sup.tick(10), SupervisorState::Playing);
        assert_eq!(sup.current_engine(), Some(EngineKind::LibMpv));
        assert_eq!(sup.last_stats().width, 1920);
        assert!(sup.last_stats().hardware_decoding);
        assert!(sup.affinity_score("ch1", EngineKind::LibMpv) > 0);
    }

    #[test]
    fn startup_timeout_switches_engine_after_stop() {
        let (mut sup, log) = default_supervisor(
            vec![MockStep::Silent, MockStep::Silent],
            vec![MockStep::Plays],
        );
        sup.play(
            "ch1",
            vec!["https://x.example/1.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert_eq!(sup.tick(10), SupervisorState::Starting);
        // 5000ms > 4000ms startup watchdog: failover to libVLC opens this tick.
        assert_eq!(sup.tick(5_000), SupervisorState::Starting);
        assert_eq!(sup.current_engine(), Some(EngineKind::LibVlc));
        assert_eq!(sup.tick(5_010), SupervisorState::Playing);
        assert_eq!(sup.current_engine(), Some(EngineKind::LibVlc));

        // Single-writer HWND discipline: mpv stopped before vlc opened.
        let lines = log_lines(&log);
        let stop_at = find_line(&lines, "libmpv:stop").expect("mpv stop logged");
        let vlc_open_at = find_line(&lines, "libvlc:open:").expect("vlc open logged");
        assert!(stop_at < vlc_open_at, "log order: {:?}", lines);
        assert!(sup.affinity_score("ch1", EngineKind::LibMpv) < 0);
        assert!(sup.affinity_score("ch1", EngineKind::LibVlc) > 0);
    }

    #[test]
    fn stall_recovers_on_same_engine_without_switch() {
        let (mut sup, log) = default_supervisor(
            vec![MockStep::Plays, MockStep::Stalls, MockStep::Plays],
            vec![MockStep::Plays],
        );
        sup.play(
            "ch1",
            vec!["https://x.example/1.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert_eq!(sup.tick(10), SupervisorState::Playing);
        assert_eq!(sup.tick(20), SupervisorState::Stalling);
        assert_eq!(sup.tick(30), SupervisorState::Playing);
        assert_eq!(sup.current_engine(), Some(EngineKind::LibMpv));
        let lines = log_lines(&log);
        assert!(find_line(&lines, "libvlc:open:").is_none());
    }

    #[test]
    fn stall_timeout_prefers_next_mirror_on_same_engine() {
        let (mut sup, log) = default_supervisor(
            vec![
                MockStep::Plays,
                MockStep::Stalls,
                MockStep::Silent,
                MockStep::Plays,
            ],
            vec![MockStep::Plays],
        );
        sup.play(
            "ch1",
            vec![
                "https://x.example/mirror1.m3u8".to_string(),
                "https://x.example/mirror2.m3u8".to_string(),
            ],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert_eq!(sup.tick(10), SupervisorState::Playing);
        assert_eq!(sup.tick(20), SupervisorState::Stalling);
        // Stall began at 20ms; at 6010ms it exceeds the 5000ms stall watchdog.
        assert_eq!(sup.tick(6_010), SupervisorState::Starting);
        assert_eq!(sup.current_engine(), Some(EngineKind::LibMpv));
        assert_eq!(
            sup.current_url(),
            Some("https://x.example/mirror2.m3u8")
        );
        assert_eq!(sup.tick(6_020), SupervisorState::Playing);

        let lines = log_lines(&log);
        assert!(find_line(&lines, "mirror2.m3u8").is_some());
        assert!(find_line(&lines, "libvlc:open:").is_none());
    }

    #[test]
    fn stale_attempt_events_are_ignored() {
        let (mut sup, _log) = default_supervisor(
            vec![
                MockStep::Plays,
                MockStep::StalePlaying,
                MockStep::Plays,
            ],
            vec![],
        );
        sup.play(
            "chA",
            vec!["https://x.example/a.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert_eq!(sup.tick(10), SupervisorState::Playing);
        let first_attempt = sup.current_attempt();

        sup.play(
            "chB",
            vec!["https://x.example/b.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            20,
        );
        assert!(sup.current_attempt() > first_attempt);
        // The mock now emits a delayed Playing for the OLD attempt.
        assert_eq!(sup.tick(30), SupervisorState::Starting);
        assert_eq!(sup.ignored_stale_events(), 1);
        // The real event for the current attempt still lands.
        assert_eq!(sup.tick(40), SupervisorState::Playing);
    }

    #[test]
    fn non_eligible_failure_does_not_switch_engine() {
        let (mut sup, log) = default_supervisor(
            vec![MockStep::Fails(FailureReason::Cancelled)],
            vec![MockStep::Plays],
        );
        sup.play(
            "ch1",
            vec!["https://x.example/1.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert_eq!(
            sup.tick(10),
            SupervisorState::Failed(FailureReason::Cancelled)
        );
        let lines = log_lines(&log);
        assert!(find_line(&lines, "libvlc:open:").is_none());
    }

    #[test]
    fn both_engines_failing_end_in_terminal_state() {
        let (mut sup, _log) = default_supervisor(
            vec![MockStep::Fails(FailureReason::Media)],
            vec![MockStep::Fails(FailureReason::Media)],
        );
        sup.play(
            "ch1",
            vec!["https://x.example/1.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        // mpv fails -> automatic switch to vlc (still Starting this tick).
        assert_eq!(sup.tick(10), SupervisorState::Starting);
        assert_eq!(sup.current_engine(), Some(EngineKind::LibVlc));
        // vlc fails -> nothing left to try.
        assert_eq!(
            sup.tick(20),
            SupervisorState::Failed(FailureReason::Media)
        );
    }

    #[test]
    fn late_playing_after_terminal_failure_cannot_resurrect_attempt() {
        // Regression: after both engines fail, a delayed Playing event from
        // the dead engine must not flip the supervisor back to Playing.
        let (mut sup, _log) = default_supervisor(
            vec![MockStep::Fails(FailureReason::Media)],
            vec![MockStep::Fails(FailureReason::Media), MockStep::Plays],
        );
        sup.play(
            "ch1",
            vec!["https://x.example/1.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert_eq!(sup.tick(10), SupervisorState::Starting);
        assert_eq!(
            sup.tick(20),
            SupervisorState::Failed(FailureReason::Media)
        );
        assert_eq!(sup.current_engine(), None);
        assert_eq!(
            sup.tick(30),
            SupervisorState::Failed(FailureReason::Media)
        );
        assert_eq!(
            sup.tick(40),
            SupervisorState::Failed(FailureReason::Media)
        );
    }

    #[test]
    fn auto_failover_can_be_disabled() {
        let (mut sup, log) = default_supervisor(
            vec![MockStep::Fails(FailureReason::Media)],
            vec![MockStep::Plays],
        );
        sup.set_auto_failover(false);
        sup.play(
            "ch1",
            vec!["https://x.example/1.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert_eq!(
            sup.tick(10),
            SupervisorState::Failed(FailureReason::Media)
        );
        let lines = log_lines(&log);
        assert!(find_line(&lines, "libvlc:open:").is_none());
    }

    #[test]
    fn tick_never_blocks_when_engine_floods() {
        // 10_000 queued events: each tick processes at most 32 and must
        // return almost instantly. This is the core anti-freeze guarantee.
        let (mut sup, _log) = default_supervisor(vec![MockStep::Flood(10_000)], vec![]);
        sup.play(
            "ch1",
            vec!["https://x.example/1.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        let overall_start = Instant::now();
        let mut max_tick = Duration::from_millis(0);
        for _ in 0..100 {
            let tick_start = Instant::now();
            sup.tick(10);
            let elapsed = tick_start.elapsed();
            if elapsed > max_tick {
                max_tick = elapsed;
            }
        }
        assert!(
            overall_start.elapsed() < Duration::from_secs(2),
            "100 ticks took too long: {:?}",
            overall_start.elapsed()
        );
        assert!(
            max_tick < Duration::from_millis(50),
            "a single tick blocked for {:?}",
            max_tick
        );
    }

    #[test]
    fn attach_failure_drops_engine_from_pool() {
        let log = Arc::new(Mutex::new(Vec::new()));
        let bad = MockEngine::new(EngineKind::LibMpv)
            .with_fail_attach(true)
            .with_log(log.clone());
        let good = MockEngine::new(EngineKind::LibVlc)
            .with_script(vec![MockStep::Plays])
            .with_log(log);
        let mut sup = EngineSupervisor::new(
            vec![boxed(bad), boxed(good)],
            42,
            SupervisorConfig::default(),
        );
        assert_eq!(sup.engine_count(), 1);
        // Asking for the dropped engine fails cleanly instead of panicking.
        sup.play(
            "ch1",
            vec!["https://x.example/1.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert_eq!(
            sup.state(),
            SupervisorState::Failed(FailureReason::Unsupported)
        );
    }

    #[test]
    fn switching_to_new_channel_stops_previous_engine_first() {
        let (mut sup, log) = default_supervisor(
            vec![MockStep::Plays, MockStep::Plays],
            vec![],
        );
        sup.play(
            "ch1",
            vec!["https://x.example/1.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert_eq!(sup.tick(10), SupervisorState::Playing);
        let first_attempt = sup.current_attempt();

        sup.play(
            "ch2",
            vec!["https://x.example/2.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            20,
        );
        assert!(sup.current_attempt() > first_attempt);
        let lines = log_lines(&log);
        let stop_at = find_line(&lines, "libmpv:stop").expect("stop logged");
        let second_open_at = lines
            .iter()
            .rposition(|l| l.contains("libmpv:open:"))
            .expect("second open logged");
        assert!(stop_at < second_open_at, "log order: {:?}", lines);
        assert_eq!(sup.tick(30), SupervisorState::Playing);
    }

    #[test]
    fn empty_url_list_fails_cleanly_without_panic() {
        let (mut sup, _log) = default_supervisor(vec![MockStep::Plays], vec![]);
        sup.play(
            "ch1",
            Vec::new(),
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert_eq!(sup.state(), SupervisorState::Failed(FailureReason::Media));
        // Ticking a terminal supervisor is a cheap no-op.
        assert_eq!(
            sup.tick(1_000),
            SupervisorState::Failed(FailureReason::Media)
        );
    }

    #[test]
    fn stop_is_terminal_and_idempotent() {
        let (mut sup, _log) = default_supervisor(vec![MockStep::Plays], vec![]);
        sup.play(
            "ch1",
            vec!["https://x.example/1.m3u8".to_string()],
            EngineKind::LibMpv,
            BufferProfile::Medium,
            0,
        );
        assert_eq!(sup.tick(10), SupervisorState::Playing);
        sup.stop();
        assert_eq!(sup.state(), SupervisorState::Stopped);
        assert!(sup.state().is_terminal());
        sup.stop();
        assert_eq!(sup.state(), SupervisorState::Stopped);
        assert_eq!(sup.tick(20), SupervisorState::Stopped);
    }
}
