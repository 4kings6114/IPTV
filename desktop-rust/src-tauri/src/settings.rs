//! Settings persisted beside the executable (`fourkings-settings.json`).
//!
//! Holds the last used playlist source and the per-channel engine
//! preferences. The engine map reuses the core `ChannelEnginePreferences`
//! so the proven bounds (at most 500 entries, sanitized/truncated keys,
//! oldest evicted) apply unchanged. Writes are atomic via a temp file +
//! rename; a corrupt or missing settings file yields defaults instead of
//! ever blocking startup.

use fourkings_core::policy::{ChannelEnginePreferences, EnginePreference};
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
struct PersistedSettings {
    #[serde(default)]
    last_source: String,
    #[serde(default)]
    engine_pairs: Vec<(String, String)>,
}

#[derive(Debug, Default)]
pub struct Settings {
    last_source: String,
    engines: ChannelEnginePreferences,
}

impl Settings {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn last_source(&self) -> &str {
        &self.last_source
    }

    pub fn set_last_source(&mut self, source: &str) {
        self.last_source = source.trim().to_string();
    }

    pub fn engine_for(&self, channel_url: &str) -> Option<EnginePreference> {
        self.engines.get(channel_url)
    }

    pub fn remember_engine(&mut self, channel_url: &str, pref: EnginePreference) {
        self.engines.set(channel_url, pref);
    }

    pub fn engine_count(&self) -> usize {
        self.engines.len()
    }

    /// Loads settings from `path`; any read/parse problem yields defaults.
    pub fn load(path: &Path) -> Settings {
        match std::fs::read_to_string(path) {
            Ok(text) => match serde_json::from_str::<PersistedSettings>(&text) {
                Ok(p) => Settings {
                    last_source: p.last_source,
                    engines: ChannelEnginePreferences::from_pairs(p.engine_pairs),
                },
                Err(_) => Settings::new(),
            },
            Err(_) => Settings::new(),
        }
    }

    /// Persists settings atomically (temp file in the same directory +
    /// rename), so a crash mid-write can never corrupt the last good file.
    pub fn save(&self, path: &Path) -> Result<(), String> {
        let persisted = PersistedSettings {
            last_source: self.last_source.clone(),
            engine_pairs: self.engines.to_pairs(),
        };
        let text = serde_json::to_string_pretty(&persisted)
            .map_err(|e| format!("settings serialize: {e}"))?;
        let tmp = path.with_extension("json.tmp");
        std::fs::write(&tmp, text)
            .map_err(|e| format!("settings write {}: {}", tmp.display(), e))?;
        std::fs::rename(&tmp, path)
            .map_err(|e| format!("settings rename {}: {}", path.display(), e))?;
        Ok(())
    }
}

/// Default location: next to the executable, so the whole install folder
/// stays self-contained and portable.
pub fn default_path() -> PathBuf {
    crate::engines::exe_dir().join("fourkings-settings.json")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_path(name: &str) -> PathBuf {
        std::env::temp_dir().join(format!(
            "fourkings-settings-test-{}-{}.json",
            std::process::id(),
            name
        ))
    }

    #[test]
    fn round_trip_preserves_source_and_engines() {
        let path = temp_path("roundtrip");
        let mut settings = Settings::new();
        settings.set_last_source("  https://example.com/list.m3u  ");
        settings.remember_engine("http://example.com/a.m3u8", EnginePreference::LibMpv);
        settings.remember_engine("http://example.com/b.mkv", EnginePreference::LibVlc);
        settings.save(&path).expect("save");

        let loaded = Settings::load(&path);
        assert_eq!(loaded.last_source(), "https://example.com/list.m3u");
        assert_eq!(
            loaded.engine_for("http://example.com/a.m3u8"),
            Some(EnginePreference::LibMpv)
        );
        assert_eq!(
            loaded.engine_for("http://example.com/b.mkv"),
            Some(EnginePreference::LibVlc)
        );
        assert_eq!(loaded.engine_count(), 2);
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn missing_and_corrupt_files_yield_defaults() {
        let missing = temp_path("missing");
        let loaded = Settings::load(&missing);
        assert!(loaded.last_source().is_empty());
        assert_eq!(loaded.engine_count(), 0);

        let corrupt = temp_path("corrupt");
        std::fs::write(&corrupt, "{not json at all").expect("write corrupt file");
        let loaded = Settings::load(&corrupt);
        assert!(loaded.last_source().is_empty());
        assert_eq!(loaded.engine_count(), 0);
        let _ = std::fs::remove_file(&corrupt);
    }

    #[test]
    fn unknown_engine_names_are_dropped_on_load() {
        let path = temp_path("unknown");
        std::fs::write(
            &path,
            r#"{"last_source":"x","engine_pairs":[["u1","bogus"],["u2","libmpv"],["u3","mpv"],["u4","vlc"],["u5","libvlc"]]}"#,
        )
        .expect("write settings");
        let loaded = Settings::load(&path);
        // Core semantics: only stored forms survive - "libmpv"/"libvlc"
        // (plus the "mpv" alias in parse_exact); "bogus" and the "vlc"
        // shorthand are dropped, exactly like the JS normalize step.
        assert_eq!(loaded.engine_count(), 3);
        assert_eq!(loaded.engine_for("u1"), None);
        assert_eq!(loaded.engine_for("u2"), Some(EnginePreference::LibMpv));
        assert_eq!(loaded.engine_for("u3"), Some(EnginePreference::LibMpv));
        assert_eq!(loaded.engine_for("u4"), None);
        assert_eq!(loaded.engine_for("u5"), Some(EnginePreference::LibVlc));
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn save_replaces_atomically_and_leaves_no_temp() {
        let path = temp_path("atomic");
        let mut settings = Settings::new();
        settings.set_last_source("one");
        settings.save(&path).expect("first save");
        settings.set_last_source("two");
        settings.save(&path).expect("second save");
        let loaded = Settings::load(&path);
        assert_eq!(loaded.last_source(), "two");
        let tmp = path.with_extension("json.tmp");
        assert!(!tmp.exists(), "temp file must be renamed away");
        let _ = std::fs::remove_file(&path);
    }
}
