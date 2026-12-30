//! Buffer profiles: faithful port of `desktop/renderer/buffer-profile-policy.js`.
//!
//! The numeric presets are the exact values the v2.1.0 app feeds to HLS.js;
//! the Rust engines map them onto libmpv (`cache`/`demuxer-readahead-secs`)
//! and libVLC (`network-caching`) equivalents.

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum BufferProfile {
    Low,
    Medium,
    High,
}

impl BufferProfile {
    pub fn as_str(self) -> &'static str {
        match self {
            BufferProfile::Low => "low",
            BufferProfile::Medium => "medium",
            BufferProfile::High => "high",
        }
    }

    /// JS `normalizeBufferProfile` incl. aliases (`weak`, `balanced`, `stable`...).
    /// Unknown values become `Medium`.
    pub fn normalize(value: &str) -> BufferProfile {
        match value.trim().to_ascii_lowercase().as_str() {
            "low" | "low-latency" | "weak" => BufferProfile::Low,
            "high" | "stable" => BufferProfile::High,
            _ => BufferProfile::Medium,
        }
    }
}

/// HLS.js option values (kept identical to v2.1.0 presets).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct HlsBufferConfig {
    pub max_buffer_length: u32,
    pub max_max_buffer_length: u32,
    pub live_sync_duration_count: u32,
    pub back_buffer_length: u32,
    pub frag_loading_max_retry: u32,
    pub manifest_loading_max_retry: u32,
    pub level_loading_max_retry: u32,
    pub manifest_loading_time_out_ms: u32,
    pub level_loading_time_out_ms: u32,
    pub frag_loading_time_out_ms: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct BufferOptions {
    pub profile: BufferProfile,
    pub anti_lag: bool,
    pub weak_network: bool,
    pub low_data: bool,
    pub battery_saver: bool,
    pub timeshift_ram: bool,
}

impl Default for BufferOptions {
    fn default() -> Self {
        BufferOptions {
            profile: BufferProfile::Medium,
            anti_lag: false,
            weak_network: false,
            low_data: false,
            battery_saver: false,
            timeshift_ram: false,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct BufferResolution {
    pub requested_profile: BufferProfile,
    pub effective_profile: BufferProfile,
    pub target_buffer_seconds: u32,
    pub low_latency_mode: bool,
    pub weak_network: bool,
    pub battery_saver: bool,
    pub hls: HlsBufferConfig,
}

fn preset(profile: BufferProfile) -> HlsBufferConfig {
    match profile {
        BufferProfile::Low => HlsBufferConfig {
            max_buffer_length: 8,
            max_max_buffer_length: 16,
            live_sync_duration_count: 2,
            back_buffer_length: 15,
            frag_loading_max_retry: 2,
            manifest_loading_max_retry: 0,
            level_loading_max_retry: 2,
            manifest_loading_time_out_ms: 5000,
            level_loading_time_out_ms: 5000,
            frag_loading_time_out_ms: 6000,
        },
        BufferProfile::Medium => HlsBufferConfig {
            max_buffer_length: 20,
            max_max_buffer_length: 40,
            live_sync_duration_count: 3,
            back_buffer_length: 30,
            frag_loading_max_retry: 2,
            manifest_loading_max_retry: 0,
            level_loading_max_retry: 2,
            manifest_loading_time_out_ms: 6000,
            level_loading_time_out_ms: 6000,
            frag_loading_time_out_ms: 8000,
        },
        BufferProfile::High => HlsBufferConfig {
            max_buffer_length: 30,
            max_max_buffer_length: 60,
            live_sync_duration_count: 4,
            back_buffer_length: 45,
            frag_loading_max_retry: 3,
            manifest_loading_max_retry: 1,
            level_loading_max_retry: 3,
            manifest_loading_time_out_ms: 8000,
            level_loading_time_out_ms: 8000,
            frag_loading_time_out_ms: 10000,
        },
    }
}

/// Port of `getHlsBufferConfig`. Order matters: weak-network caps first,
/// then anti-lag caps, then battery-saver caps, then the back-buffer rule
/// (RAM timeshift keeps 60s; otherwise back buffer is capped at 15s).
pub fn resolve_buffer_config(options: &BufferOptions) -> BufferResolution {
    let requested_profile = options.profile;
    let anti_lag = options.anti_lag;
    let weak = options.weak_network || options.low_data || anti_lag;
    let saver = options.battery_saver;
    let profile = if weak {
        BufferProfile::Low
    } else {
        requested_profile
    };

    let mut hls = preset(profile);
    if weak {
        hls.max_buffer_length = hls.max_buffer_length.min(12);
        hls.max_max_buffer_length = hls.max_max_buffer_length.min(24);
        hls.back_buffer_length = hls.back_buffer_length.min(20);
        hls.manifest_loading_time_out_ms = hls.manifest_loading_time_out_ms.min(5000);
        hls.level_loading_time_out_ms = hls.level_loading_time_out_ms.min(5000);
        hls.frag_loading_time_out_ms = hls.frag_loading_time_out_ms.min(6000);
        hls.manifest_loading_max_retry = 0;
    }
    if anti_lag {
        hls.max_buffer_length = hls.max_buffer_length.min(8);
        hls.max_max_buffer_length = hls.max_max_buffer_length.min(16);
        hls.back_buffer_length = hls.back_buffer_length.min(10);
        hls.live_sync_duration_count = 2;
        hls.manifest_loading_time_out_ms = hls.manifest_loading_time_out_ms.min(4000);
        hls.level_loading_time_out_ms = hls.level_loading_time_out_ms.min(4000);
        hls.frag_loading_time_out_ms = hls.frag_loading_time_out_ms.min(5000);
    }
    if saver {
        hls.max_buffer_length = hls.max_buffer_length.min(8);
        hls.max_max_buffer_length = hls.max_max_buffer_length.min(16);
        hls.back_buffer_length = hls.back_buffer_length.min(15);
    }
    if options.timeshift_ram {
        hls.back_buffer_length = 60;
    } else {
        hls.back_buffer_length = hls.back_buffer_length.min(15);
    }
    if saver {
        hls.back_buffer_length = hls.back_buffer_length.min(15);
    }

    BufferResolution {
        requested_profile,
        effective_profile: profile,
        target_buffer_seconds: hls.max_buffer_length,
        low_latency_mode: profile == BufferProfile::Low || weak || anti_lag,
        weak_network: weak,
        battery_saver: saver,
        hls,
    }
}

/// Port of `bufferAheadSeconds`: seconds buffered ahead of `now` inside the
/// range that contains (or nearly contains, +0.25s tolerance) `now`.
pub fn buffer_ahead_seconds(ranges: &[(f64, f64)], now: f64) -> f64 {
    if !now.is_finite() {
        return 0.0;
    }
    for &(start, end) in ranges {
        if !start.is_finite() || !end.is_finite() {
            continue;
        }
        if start <= now + 0.25 && end >= now {
            return (end - now).max(0.0);
        }
    }
    0.0
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BufferMeterLevel {
    Unknown,
    Low,
    Medium,
    High,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct BufferMeter {
    pub available: bool,
    pub seconds: Option<f64>,
    pub max_seconds: f64,
    pub percent: u32,
    pub level: BufferMeterLevel,
}

fn valid_max(max_seconds: f64) -> f64 {
    if max_seconds.is_finite() && max_seconds > 0.0 {
        max_seconds
    } else {
        30.0
    }
}

/// Port of `bufferMeterState` for a numeric value (`NaN` means unavailable,
/// mirroring the JS non-finite check).
pub fn buffer_meter_state(seconds: f64, max_seconds: f64) -> BufferMeter {
    let max = valid_max(max_seconds);
    if !seconds.is_finite() || seconds < 0.0 {
        return BufferMeter {
            available: false,
            seconds: None,
            max_seconds: max,
            percent: 0,
            level: BufferMeterLevel::Unknown,
        };
    }
    let percent = (seconds.min(max) / max * 100.0).round() as u32;
    let level = if seconds < 5.0 {
        BufferMeterLevel::Low
    } else if seconds < 15.0 {
        BufferMeterLevel::Medium
    } else {
        BufferMeterLevel::High
    };
    BufferMeter {
        available: true,
        seconds: Some(seconds),
        max_seconds: max,
        percent,
        level,
    }
}

/// Parses the textual meter form accepted by the JS ("12", "12s", "7.5").
pub fn parse_buffer_meter_text(text: &str) -> Option<f64> {
    let trimmed = text.trim();
    let numeric = trimmed
        .strip_suffix('s')
        .or_else(|| trimmed.strip_suffix('S'))
        .unwrap_or(trimmed)
        .trim();
    let value: f64 = numeric.parse().ok()?;
    if value.is_finite() {
        Some(value)
    } else {
        None
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn profile_aliases_match_js() {
        assert_eq!(BufferProfile::normalize("low"), BufferProfile::Low);
        assert_eq!(BufferProfile::normalize("low-latency"), BufferProfile::Low);
        assert_eq!(BufferProfile::normalize("weak"), BufferProfile::Low);
        assert_eq!(BufferProfile::normalize("balanced"), BufferProfile::Medium);
        assert_eq!(BufferProfile::normalize("medium"), BufferProfile::Medium);
        assert_eq!(BufferProfile::normalize("stable"), BufferProfile::High);
        assert_eq!(BufferProfile::normalize(" HIGH "), BufferProfile::High);
        assert_eq!(BufferProfile::normalize(""), BufferProfile::Medium);
        assert_eq!(BufferProfile::normalize("bogus"), BufferProfile::Medium);
    }

    #[test]
    fn presets_match_js_values() {
        let low = resolve_buffer_config(&BufferOptions {
            profile: BufferProfile::Low,
            ..Default::default()
        });
        assert_eq!(low.hls.max_buffer_length, 8);
        assert_eq!(low.hls.max_max_buffer_length, 16);
        assert_eq!(low.hls.frag_loading_time_out_ms, 6000);
        assert!(low.low_latency_mode);

        let medium = resolve_buffer_config(&BufferOptions::default());
        assert_eq!(medium.requested_profile, BufferProfile::Medium);
        assert_eq!(medium.effective_profile, BufferProfile::Medium);
        assert_eq!(medium.hls.max_buffer_length, 20);
        assert_eq!(medium.hls.back_buffer_length, 15); // 30 capped to 15 by the back-buffer rule
        assert!(!medium.low_latency_mode);

        let high = resolve_buffer_config(&BufferOptions {
            profile: BufferProfile::High,
            ..Default::default()
        });
        assert_eq!(high.hls.max_buffer_length, 30);
        assert_eq!(high.hls.manifest_loading_max_retry, 1);
        assert_eq!(high.hls.back_buffer_length, 15); // 45 capped to 15
    }

    #[test]
    fn weak_network_forces_low_profile() {
        let res = resolve_buffer_config(&BufferOptions {
            profile: BufferProfile::High,
            weak_network: true,
            ..Default::default()
        });
        assert_eq!(res.requested_profile, BufferProfile::High);
        assert_eq!(res.effective_profile, BufferProfile::Low);
        assert!(res.weak_network);
        assert!(res.low_latency_mode);
        assert_eq!(res.hls.max_buffer_length, 8); // low preset, under the weak cap of 12
        assert_eq!(res.hls.manifest_loading_max_retry, 0);

        let res = resolve_buffer_config(&BufferOptions {
            profile: BufferProfile::High,
            low_data: true,
            ..Default::default()
        });
        assert_eq!(res.effective_profile, BufferProfile::Low);
    }

    #[test]
    fn anti_lag_and_battery_caps() {
        let res = resolve_buffer_config(&BufferOptions {
            profile: BufferProfile::High,
            anti_lag: true,
            ..Default::default()
        });
        assert_eq!(res.hls.max_buffer_length, 8);
        assert_eq!(res.hls.max_max_buffer_length, 16);
        assert_eq!(res.hls.back_buffer_length, 10);
        assert_eq!(res.hls.live_sync_duration_count, 2);
        assert_eq!(res.hls.manifest_loading_time_out_ms, 4000);
        assert_eq!(res.hls.frag_loading_time_out_ms, 5000);

        let res = resolve_buffer_config(&BufferOptions {
            profile: BufferProfile::High,
            battery_saver: true,
            ..Default::default()
        });
        assert!(res.battery_saver);
        assert_eq!(res.hls.max_buffer_length, 8);
        assert_eq!(res.hls.back_buffer_length, 15);
    }

    #[test]
    fn timeshift_ram_keeps_sixty_second_back_buffer() {
        let res = resolve_buffer_config(&BufferOptions {
            profile: BufferProfile::Medium,
            timeshift_ram: true,
            ..Default::default()
        });
        assert_eq!(res.hls.back_buffer_length, 60);

        // Battery saver still wins over the RAM-timeshift back buffer (JS order).
        let res = resolve_buffer_config(&BufferOptions {
            profile: BufferProfile::Medium,
            timeshift_ram: true,
            battery_saver: true,
            ..Default::default()
        });
        assert_eq!(res.hls.back_buffer_length, 15);
    }

    #[test]
    fn buffer_ahead_matches_js() {
        let ranges = [(0.0, 10.0), (12.0, 20.0)];
        assert_eq!(buffer_ahead_seconds(&ranges, 5.0), 5.0);
        assert_eq!(buffer_ahead_seconds(&ranges, 10.1), 0.0);
        assert_eq!(buffer_ahead_seconds(&ranges, 14.0), 6.0);
        assert_eq!(buffer_ahead_seconds(&ranges, f64::NAN), 0.0);
        assert_eq!(buffer_ahead_seconds(&[], 3.0), 0.0);
        // 0.25s tolerance: a range starting just after `now` still counts.
        assert_eq!(buffer_ahead_seconds(&[(5.2, 9.0)], 5.0), 4.0);
    }

    #[test]
    fn buffer_meter_matches_js() {
        let meter = buffer_meter_state(3.0, 30.0);
        assert!(meter.available);
        assert_eq!(meter.percent, 10);
        assert_eq!(meter.level, BufferMeterLevel::Low);

        let meter = buffer_meter_state(20.0, 30.0);
        assert_eq!(meter.percent, 67);
        assert_eq!(meter.level, BufferMeterLevel::High);

        let meter = buffer_meter_state(10.0, 30.0);
        assert_eq!(meter.level, BufferMeterLevel::Medium);

        let meter = buffer_meter_state(-1.0, 30.0);
        assert!(!meter.available);
        assert_eq!(meter.level, BufferMeterLevel::Unknown);

        let meter = buffer_meter_state(f64::NAN, 0.0);
        assert!(!meter.available);
        assert_eq!(meter.max_seconds, 30.0); // invalid max falls back to 30 like JS

        assert_eq!(parse_buffer_meter_text("12s"), Some(12.0));
        assert_eq!(parse_buffer_meter_text(" 7.5 "), Some(7.5));
        assert_eq!(parse_buffer_meter_text("abc"), None);
        assert_eq!(parse_buffer_meter_text(""), None);
        assert_eq!(parse_buffer_meter_text("inf"), None);
    }
}
