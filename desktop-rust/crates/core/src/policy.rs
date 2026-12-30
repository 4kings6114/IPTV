//! Deterministic playback-engine selection policies.
//!
//! Faithful ports of the v2.1.0 renderer modules
//! (`playback-engine-policy.js`, `channel-playback-engine-policy.js`,
//! `video-fit-policy.js`), extended with libmpv as the new primary engine
//! and an [`EngineAffinity`] memory (which engine tends to succeed for a
//! channel). Behavioural equivalence with the JavaScript versions is locked
//! in by the tests at the bottom of this file.

use std::collections::{HashMap, VecDeque};

pub const MAX_CHANNELS: usize = 500;
pub const MAX_KEY_LENGTH: usize = 240;

/// Physical playback engines. The first three are real backends in the Rust
/// architecture; `Html5Native` exists for policy parity with v2.1.0.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum EngineKind {
    LibMpv,
    LibVlc,
    HlsJs,
    Html5Native,
}

impl EngineKind {
    pub fn as_str(self) -> &'static str {
        match self {
            EngineKind::LibMpv => "libmpv",
            EngineKind::LibVlc => "libvlc",
            EngineKind::HlsJs => "hls.js",
            EngineKind::Html5Native => "html5-native",
        }
    }

    /// Global automatic fallback order (skipping already-tried engines).
    pub fn fallback_order() -> [EngineKind; 3] {
        [EngineKind::LibMpv, EngineKind::LibVlc, EngineKind::HlsJs]
    }
}

/// Why a playback attempt failed. Only some reasons may trigger automatic
/// failover to a mirror / another engine.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum FailureReason {
    StartupTimeout,
    Stalled,
    Media,
    Unsupported,
    Network,
    Cancelled,
    Unknown,
}

impl FailureReason {
    pub fn as_str(self) -> &'static str {
        match self {
            FailureReason::StartupTimeout => "startup-timeout",
            FailureReason::Stalled => "stalled",
            FailureReason::Media => "media",
            FailureReason::Unsupported => "unsupported",
            FailureReason::Network => "network",
            FailureReason::Cancelled => "cancelled",
            FailureReason::Unknown => "unknown",
        }
    }

    /// Whether switching mirror/engine automatically is sensible.
    /// `Cancelled` (user navigated away) and `Network` (everything will fail
    /// the same way) must never trigger a blind engine switch.
    pub fn allows_failover(self) -> bool {
        matches!(
            self,
            FailureReason::StartupTimeout
                | FailureReason::Stalled
                | FailureReason::Media
                | FailureReason::Unsupported
        )
    }
}

/// User preference. `Auto` is the default; `LibMpv` is the new explicit
/// choice added by the Rust architecture (v2.1.0 had auto/libvlc/browser).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum EnginePreference {
    Auto,
    LibVlc,
    LibMpv,
    Browser,
}

impl EnginePreference {
    pub fn as_str(self) -> &'static str {
        match self {
            EnginePreference::Auto => "auto",
            EnginePreference::LibVlc => "libvlc",
            EnginePreference::LibMpv => "libmpv",
            EnginePreference::Browser => "browser",
        }
    }

    pub fn parse_exact(value: &str) -> Option<EnginePreference> {
        match value.trim().to_ascii_lowercase().as_str() {
            "libvlc" => Some(EnginePreference::LibVlc),
            "libmpv" | "mpv" => Some(EnginePreference::LibMpv),
            "browser" => Some(EnginePreference::Browser),
            "auto" => Some(EnginePreference::Auto),
            _ => None,
        }
    }

    /// JS `normalizeEnginePreference`: anything unknown becomes `Auto`.
    pub fn normalize(value: &str) -> EnginePreference {
        EnginePreference::parse_exact(value).unwrap_or(EnginePreference::Auto)
    }
}

pub fn normalize_engine_preference(value: &str) -> EnginePreference {
    EnginePreference::normalize(value)
}

fn marker_at_boundary(haystack: &str, marker: &str) -> bool {
    // JS: /(?:marker)(?:[?#]|$)/i — marker must end the URL or precede ? / #.
    let mut start = 0usize;
    while let Some(rel) = haystack[start..].find(marker) {
        let after = start + rel + marker.len();
        if after >= haystack.len() {
            return true;
        }
        let next = haystack.as_bytes()[after];
        if next == b'?' || next == b'#' {
            return true;
        }
        start = after;
    }
    false
}

fn contains_hls_marker(lower_url: &str) -> bool {
    [".m3u8", ".m3u", "format=m3u8", "output=m3u8"]
        .iter()
        .any(|m| marker_at_boundary(lower_url, m))
}

/// Direct files the browser engine cannot demux (Matroska, MPEG-TS, ...)
/// would always fail in HTML5 first and only reach libVLC after an error
/// round-trip. Preferring a native engine for these extensions saves that
/// black-screen delay. Port of `directFilePrefersLibVlc`.
pub fn direct_file_prefers_libvlc(url: &str) -> bool {
    let lower = url.to_ascii_lowercase();
    if !(lower.starts_with("http://") || lower.starts_with("https://")) {
        return false;
    }
    if contains_hls_marker(&lower) {
        return false; // the HLS engine chain handles playlists
    }
    let path_end = lower
        .find(|c| c == '?' || c == '#')
        .unwrap_or(lower.len());
    let path = &lower[..path_end];
    const EXTS: &[&str] = &[
        ".mkv", ".avi", ".wmv", ".flv", ".mpg", ".mpeg", ".m2ts", ".ts", ".vob", ".3gp", ".ogv",
    ];
    EXTS.iter().any(|ext| path.ends_with(ext))
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct InitialEngineInput {
    pub force_native_fallback: bool,
    pub preference: EnginePreference,
    pub direct_file_needs_vlc: bool,
    pub libvlc_available: bool,
    pub is_hls: bool,
    pub hls_supported: bool,
}

/// Port of `selectInitialEngine`, with libmpv inserted as an explicit
/// preference. The user's explicit browser/libmpv choice wins over the
/// container heuristic, exactly like the JS `browser` rule.
pub fn select_initial_engine(input: &InitialEngineInput) -> EngineKind {
    if input.force_native_fallback {
        return EngineKind::Html5Native;
    }
    let pref = input.preference;
    if input.direct_file_needs_vlc
        && input.libvlc_available
        && pref != EnginePreference::Browser
        && pref != EnginePreference::LibMpv
    {
        return EngineKind::LibVlc;
    }
    if pref == EnginePreference::LibVlc && input.libvlc_available {
        return EngineKind::LibVlc;
    }
    if pref == EnginePreference::LibMpv {
        return EngineKind::LibMpv;
    }
    if input.is_hls && input.hls_supported {
        return EngineKind::HlsJs;
    }
    EngineKind::Html5Native
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct AlternativeEngineInput {
    pub auto_failover: bool,
    pub preference: EnginePreference,
    pub is_hls: bool,
    pub active_engine: EngineKind,
    pub alternative_already_tried: bool,
    pub reason: FailureReason,
}

/// Port of `shouldAttemptAlternativeEngine`. HLS may switch between native
/// HLS-capable engines; other streams that started in the browser engine may
/// only move to a native engine. In the Rust architecture libmpv counts as
/// HLS-capable, and a stall is treated like a media failure.
pub fn should_attempt_alternative_engine(input: &AlternativeEngineInput) -> bool {
    if !input.auto_failover {
        return false;
    }
    if input.preference == EnginePreference::Browser {
        return false;
    }
    let engine_ok = if input.is_hls {
        matches!(
            input.active_engine,
            EngineKind::HlsJs | EngineKind::LibVlc | EngineKind::LibMpv
        )
    } else {
        input.active_engine == EngineKind::Html5Native
    };
    engine_ok
        && !input.alternative_already_tried
        && matches!(
            input.reason,
            FailureReason::StartupTimeout
                | FailureReason::Stalled
                | FailureReason::Media
                | FailureReason::Unsupported
        )
}

fn sanitize_key(raw: &str) -> Option<String> {
    // JS: trim, slice(0, 240), reject empty / control characters.
    let taken: String = raw.trim().chars().take(MAX_KEY_LENGTH).collect();
    if taken.is_empty() {
        return None;
    }
    if taken.chars().any(|c| (c as u32) < 0x20 || (c as u32) == 0x7f) {
        return None;
    }
    Some(taken)
}

/// Per-channel engine preferences with the same bounds as the JS version:
/// at most 500 entries (oldest evicted), keys truncated to 240 chars,
/// control characters rejected.
#[derive(Debug, Clone, Default)]
pub struct ChannelEnginePreferences {
    map: HashMap<String, EnginePreference>,
    order: VecDeque<String>,
}

impl ChannelEnginePreferences {
    pub fn new() -> Self {
        Self::default()
    }

    /// JS `normalizePreferences`: only the first 500 entries are considered,
    /// unknown engine values are dropped.
    pub fn from_pairs<I>(pairs: I) -> Self
    where
        I: IntoIterator<Item = (String, String)>,
    {
        let mut prefs = Self::new();
        for (raw_key, raw_engine) in pairs.into_iter().take(MAX_CHANNELS) {
            if let (Some(key), Some(pref)) = (
                sanitize_key(&raw_key),
                EnginePreference::parse_exact(&raw_engine),
            ) {
                prefs.set_key_value(key, pref);
            }
        }
        prefs
    }

    fn set_key_value(&mut self, key: String, pref: EnginePreference) {
        if !self.map.contains_key(&key) {
            if self.map.len() >= MAX_CHANNELS {
                if let Some(oldest) = self.order.pop_front() {
                    self.map.remove(&oldest);
                }
            }
            self.order.push_back(key.clone());
        }
        self.map.insert(key, pref);
    }

    pub fn get(&self, channel_key: &str) -> Option<EnginePreference> {
        sanitize_key(channel_key).and_then(|key| self.map.get(&key).copied())
    }

    pub fn engine_for_channel(
        &self,
        channel_key: &str,
        fallback: EnginePreference,
    ) -> EnginePreference {
        self.get(channel_key).unwrap_or(fallback)
    }

    pub fn set(&mut self, channel_key: &str, pref: EnginePreference) {
        if let Some(key) = sanitize_key(channel_key) {
            self.set_key_value(key, pref);
        }
    }

    pub fn clear(&mut self, channel_key: &str) {
        if let Some(key) = sanitize_key(channel_key) {
            self.map.remove(&key);
            self.order.retain(|k| k != &key);
        }
    }

    pub fn len(&self) -> usize {
        self.map.len()
    }

    pub fn is_empty(&self) -> bool {
        self.map.is_empty()
    }

    /// All entries as `(channel_key, engine.as_str())` in insertion order.
    /// Inverse of `from_pairs` (round-trips through persistence), bounded
    /// by construction to at most `MAX_CHANNELS` entries.
    pub fn to_pairs(&self) -> Vec<(String, String)> {
        self.order
            .iter()
            .filter_map(|key| {
                self.map
                    .get(key)
                    .map(|pref| (key.clone(), pref.as_str().to_string()))
            })
            .collect()
    }
}

/// Per-channel video-fit mode (`contain` / `cover` / `fill`).
/// Port of `video-fit-policy.js` with the same bounds as above.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum VideoFitMode {
    Contain,
    Cover,
    Fill,
}

impl VideoFitMode {
    pub fn as_str(self) -> &'static str {
        match self {
            VideoFitMode::Contain => "contain",
            VideoFitMode::Cover => "cover",
            VideoFitMode::Fill => "fill",
        }
    }

    pub fn parse_exact(value: &str) -> Option<VideoFitMode> {
        match value.trim().to_ascii_lowercase().as_str() {
            "contain" => Some(VideoFitMode::Contain),
            "cover" => Some(VideoFitMode::Cover),
            "fill" => Some(VideoFitMode::Fill),
            _ => None,
        }
    }

    /// JS `normalizeVideoFitMode(value, fallback)`.
    pub fn normalize(value: &str, fallback: VideoFitMode) -> VideoFitMode {
        VideoFitMode::parse_exact(value).unwrap_or(fallback)
    }
}

#[derive(Debug, Clone, Default)]
pub struct ChannelVideoFitPreferences {
    map: HashMap<String, VideoFitMode>,
    order: VecDeque<String>,
}

impl ChannelVideoFitPreferences {
    pub fn new() -> Self {
        Self::default()
    }

    /// JS `normalizeVideoFitPreferences`: unknown modes become `contain`.
    pub fn from_pairs<I>(pairs: I) -> Self
    where
        I: IntoIterator<Item = (String, String)>,
    {
        let mut prefs = Self::new();
        for (raw_key, raw_mode) in pairs.into_iter().take(MAX_CHANNELS) {
            if let Some(key) = sanitize_key(&raw_key) {
                let mode = VideoFitMode::normalize(&raw_mode, VideoFitMode::Contain);
                prefs.set_key_value(key, mode);
            }
        }
        prefs
    }

    fn set_key_value(&mut self, key: String, mode: VideoFitMode) {
        if !self.map.contains_key(&key) {
            if self.map.len() >= MAX_CHANNELS {
                if let Some(oldest) = self.order.pop_front() {
                    self.map.remove(&oldest);
                }
            }
            self.order.push_back(key.clone());
        }
        self.map.insert(key, mode);
    }

    pub fn get(&self, channel_key: &str) -> Option<VideoFitMode> {
        sanitize_key(channel_key).and_then(|key| self.map.get(&key).copied())
    }

    pub fn mode_for_channel(&self, channel_key: &str, fallback: VideoFitMode) -> VideoFitMode {
        self.get(channel_key).unwrap_or(fallback)
    }

    pub fn set(&mut self, channel_key: &str, mode: VideoFitMode) {
        if let Some(key) = sanitize_key(channel_key) {
            self.set_key_value(key, mode);
        }
    }

    pub fn clear(&mut self, channel_key: &str) {
        if let Some(key) = sanitize_key(channel_key) {
            self.map.remove(&key);
            self.order.retain(|k| k != &key);
        }
    }

    pub fn len(&self) -> usize {
        self.map.len()
    }

    pub fn is_empty(&self) -> bool {
        self.map.is_empty()
    }
}

/// Learns which engine tends to succeed for which channel and reorders the
/// candidate engines accordingly. New in the Rust architecture; the JS app
/// kept only a manual per-channel preference.
#[derive(Debug, Clone, Default)]
pub struct EngineAffinity {
    scores: HashMap<(String, String), i64>,
}

impl EngineAffinity {
    pub fn new() -> Self {
        Self::default()
    }

    fn add(&mut self, channel_key: &str, engine: EngineKind, delta: i64) {
        let entry = self
            .scores
            .entry((channel_key.trim().to_string(), engine.as_str().to_string()))
            .or_insert(0);
        *entry = entry.saturating_add(delta);
    }

    pub fn record_success(&mut self, channel_key: &str, engine: EngineKind) {
        self.add(channel_key, engine, 1);
    }

    pub fn record_failure(&mut self, channel_key: &str, engine: EngineKind) {
        self.add(channel_key, engine, -1);
    }

    pub fn score(&self, channel_key: &str, engine: EngineKind) -> i64 {
        self.scores
            .get(&(channel_key.trim().to_string(), engine.as_str().to_string()))
            .copied()
            .unwrap_or(0)
    }

    /// Stable sort by descending score: equal scores keep the caller's order.
    pub fn preferred_order(
        &self,
        channel_key: &str,
        candidates: &[EngineKind],
    ) -> Vec<EngineKind> {
        let mut ordered = candidates.to_vec();
        ordered.sort_by(|a, b| {
            self.score(channel_key, *b)
                .cmp(&self.score(channel_key, *a))
        });
        ordered
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn initial(pref: EnginePreference) -> InitialEngineInput {
        InitialEngineInput {
            force_native_fallback: false,
            preference: pref,
            direct_file_needs_vlc: false,
            libvlc_available: true,
            is_hls: false,
            hls_supported: false,
        }
    }

    #[test]
    fn preference_normalization_matches_js() {
        assert_eq!(normalize_engine_preference("libvlc"), EnginePreference::LibVlc);
        assert_eq!(normalize_engine_preference(" LIBVLC "), EnginePreference::LibVlc);
        assert_eq!(normalize_engine_preference("browser"), EnginePreference::Browser);
        assert_eq!(normalize_engine_preference("mpv"), EnginePreference::LibMpv);
        assert_eq!(normalize_engine_preference("libmpv"), EnginePreference::LibMpv);
        assert_eq!(normalize_engine_preference(""), EnginePreference::Auto);
        assert_eq!(normalize_engine_preference("nonsense"), EnginePreference::Auto);
    }

    #[test]
    fn initial_engine_selection_matches_js() {
        let mut inp = initial(EnginePreference::Auto);
        inp.force_native_fallback = true;
        inp.direct_file_needs_vlc = true;
        assert_eq!(select_initial_engine(&inp), EngineKind::Html5Native);

        // Direct native-only files start in libVLC under auto...
        let mut inp = initial(EnginePreference::Auto);
        inp.direct_file_needs_vlc = true;
        assert_eq!(select_initial_engine(&inp), EngineKind::LibVlc);

        // ...but an explicit browser choice wins over the container heuristic.
        let mut inp = initial(EnginePreference::Browser);
        inp.direct_file_needs_vlc = true;
        assert_eq!(select_initial_engine(&inp), EngineKind::Html5Native);

        let mut inp = initial(EnginePreference::LibVlc);
        assert_eq!(select_initial_engine(&inp), EngineKind::LibVlc);
        inp.libvlc_available = false;
        assert_eq!(select_initial_engine(&inp), EngineKind::Html5Native);

        let inp = initial(EnginePreference::LibMpv);
        assert_eq!(select_initial_engine(&inp), EngineKind::LibMpv);

        let mut inp = initial(EnginePreference::Auto);
        inp.is_hls = true;
        inp.hls_supported = true;
        assert_eq!(select_initial_engine(&inp), EngineKind::HlsJs);

        assert_eq!(
            select_initial_engine(&initial(EnginePreference::Auto)),
            EngineKind::Html5Native
        );
    }

    #[test]
    fn direct_file_heuristic_matches_js() {
        assert!(direct_file_prefers_libvlc("https://cdn.example/movie.mkv"));
        assert!(direct_file_prefers_libvlc("https://cdn.example/movie.MKV?token=1"));
        assert!(direct_file_prefers_libvlc("https://cdn.example/live.ts#frag"));
        assert!(direct_file_prefers_libvlc("http://cdn.example/clip.m2ts"));
        assert!(!direct_file_prefers_libvlc("https://cdn.example/live.m3u8"));
        assert!(!direct_file_prefers_libvlc("https://cdn.example/live.m3u"));
        assert!(!direct_file_prefers_libvlc("https://cdn.example/movie.mkv?format=m3u8"));
        assert!(!direct_file_prefers_libvlc("rtsp://cdn.example/movie.ts"));
        assert!(!direct_file_prefers_libvlc("https://cdn.example/stream.ts/live"));
        assert!(!direct_file_prefers_libvlc("https://cdn.example/page.html"));
        assert!(!direct_file_prefers_libvlc(""));
    }

    #[test]
    fn alternative_engine_rule_matches_js() {
        let base = AlternativeEngineInput {
            auto_failover: true,
            preference: EnginePreference::Auto,
            is_hls: true,
            active_engine: EngineKind::LibVlc,
            alternative_already_tried: false,
            reason: FailureReason::Media,
        };
        assert!(should_attempt_alternative_engine(&base));

        let mut inp = base;
        inp.auto_failover = false;
        assert!(!should_attempt_alternative_engine(&inp));

        let mut inp = base;
        inp.preference = EnginePreference::Browser;
        assert!(!should_attempt_alternative_engine(&inp));

        let mut inp = base;
        inp.alternative_already_tried = true;
        assert!(!should_attempt_alternative_engine(&inp));

        let mut inp = base;
        inp.reason = FailureReason::Cancelled;
        assert!(!should_attempt_alternative_engine(&inp));

        let mut inp = base;
        inp.reason = FailureReason::StartupTimeout;
        assert!(should_attempt_alternative_engine(&inp));

        // HLS stream that started in the browser-native engine cannot switch.
        let mut inp = base;
        inp.active_engine = EngineKind::Html5Native;
        assert!(!should_attempt_alternative_engine(&inp));

        // Non-HLS browser playback may move to a native engine once.
        let mut inp = base;
        inp.is_hls = false;
        inp.active_engine = EngineKind::Html5Native;
        assert!(should_attempt_alternative_engine(&inp));
    }

    #[test]
    fn channel_engine_preferences_bounds_and_fallback() {
        let mut prefs = ChannelEnginePreferences::new();
        assert_eq!(
            prefs.engine_for_channel("ch1", EnginePreference::LibMpv),
            EnginePreference::LibMpv
        );
        prefs.set("ch1", EnginePreference::LibVlc);
        assert_eq!(
            prefs.engine_for_channel("ch1", EnginePreference::Auto),
            EnginePreference::LibVlc
        );
        prefs.clear("ch1");
        assert_eq!(
            prefs.engine_for_channel("ch1", EnginePreference::Auto),
            EnginePreference::Auto
        );

        // Unknown engine values are dropped by from_pairs (JS behaviour).
        let prefs = ChannelEnginePreferences::from_pairs(vec![
            ("a".to_string(), "libvlc".to_string()),
            ("b".to_string(), "bogus".to_string()),
            ("bad\u{1}key".to_string(), "libvlc".to_string()),
        ]);
        assert_eq!(prefs.len(), 1);
        assert_eq!(prefs.get("a"), Some(EnginePreference::LibVlc));
        assert_eq!(prefs.get("b"), None);

        // Keys are truncated to 240 chars like the JS slice.
        let mut prefs = ChannelEnginePreferences::new();
        let long_key = "k".repeat(300);
        prefs.set(&long_key, EnginePreference::LibVlc);
        let truncated = "k".repeat(240);
        assert_eq!(prefs.get(&truncated), Some(EnginePreference::LibVlc));
        assert_eq!(prefs.get(&long_key), Some(EnginePreference::LibVlc));

        // Oldest entry is evicted beyond 500 channels.
        let mut prefs = ChannelEnginePreferences::new();
        for i in 0..501 {
            prefs.set(&format!("ch{}", i), EnginePreference::LibVlc);
        }
        assert_eq!(prefs.len(), MAX_CHANNELS);
        assert_eq!(prefs.get("ch0"), None);
        assert_eq!(prefs.get("ch1"), Some(EnginePreference::LibVlc));
        assert_eq!(prefs.get("ch500"), Some(EnginePreference::LibVlc));
    }

    #[test]
    fn video_fit_preferences_match_js() {
        assert_eq!(
            VideoFitMode::normalize("cover", VideoFitMode::Contain),
            VideoFitMode::Cover
        );
        assert_eq!(
            VideoFitMode::normalize("bogus", VideoFitMode::Cover),
            VideoFitMode::Cover
        );
        assert_eq!(
            VideoFitMode::normalize("bogus", VideoFitMode::Contain),
            VideoFitMode::Contain
        );

        let mut prefs = ChannelVideoFitPreferences::new();
        assert_eq!(
            prefs.mode_for_channel("ch1", VideoFitMode::Cover),
            VideoFitMode::Cover
        );
        prefs.set("ch1", VideoFitMode::Fill);
        assert_eq!(
            prefs.mode_for_channel("ch1", VideoFitMode::Contain),
            VideoFitMode::Fill
        );
        prefs.clear("ch1");
        assert_eq!(
            prefs.mode_for_channel("ch1", VideoFitMode::Contain),
            VideoFitMode::Contain
        );

        // Unknown stored modes become `contain` (JS normalizeVideoFitPreferences).
        let prefs = ChannelVideoFitPreferences::from_pairs(vec![(
            "x".to_string(),
            "bogus".to_string(),
        )]);
        assert_eq!(prefs.get("x"), Some(VideoFitMode::Contain));
    }

    #[test]
    fn affinity_reorders_candidates_stably() {
        let mut affinity = EngineAffinity::new();
        let candidates = [EngineKind::LibMpv, EngineKind::LibVlc, EngineKind::HlsJs];
        assert_eq!(
            affinity.preferred_order("ch1", &candidates),
            candidates.to_vec()
        );

        affinity.record_failure("ch1", EngineKind::LibMpv);
        affinity.record_success("ch1", EngineKind::LibVlc);
        affinity.record_success("ch1", EngineKind::LibVlc);
        assert_eq!(
            affinity.preferred_order("ch1", &candidates),
            vec![EngineKind::LibVlc, EngineKind::HlsJs, EngineKind::LibMpv]
        );
        // HlsJs (score 0) stays ahead of LibMpv (-1); another channel unaffected.
        assert_eq!(
            affinity.preferred_order("ch2", &candidates),
            candidates.to_vec()
        );
        assert!(affinity.score("ch1", EngineKind::LibVlc) > affinity.score("ch1", EngineKind::LibMpv));
    }

    #[test]
    fn failure_reason_failover_eligibility() {
        assert!(FailureReason::StartupTimeout.allows_failover());
        assert!(FailureReason::Stalled.allows_failover());
        assert!(FailureReason::Media.allows_failover());
        assert!(FailureReason::Unsupported.allows_failover());
        assert!(!FailureReason::Network.allows_failover());
        assert!(!FailureReason::Cancelled.allows_failover());
        assert!(!FailureReason::Unknown.allows_failover());
    }
}
