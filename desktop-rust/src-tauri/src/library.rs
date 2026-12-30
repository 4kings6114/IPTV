//! Playlist library for Phase 1.
//!
//! Responsibilities:
//! - classify a user-supplied playlist source (http(s) URL, `file://` URL or
//!   plain filesystem path) - pure and unit-tested;
//! - read local playlist files with a hard size cap (metadata check first,
//!   so a huge file is never loaded into memory);
//! - cache the parsed channels in memory and serve group-filtered,
//!   Persian-aware search results to the frontend.
//!
//! Fetching remote playlists lives in `lib.rs` (it needs the async HTTP
//! client); everything here is synchronous and non-blocking for the UI
//! thread: parsing happens inside the Tauri command, never on the webview
//! thread.

use fourkings_core::playlist::{parse_m3u, Channel};
use fourkings_core::text::{normalize_search_text, rank_search_matches};
use serde::Serialize;
use std::path::PathBuf;

/// Hard cap for playlist payloads (local file or HTTP body): 32 MiB.
/// Real-world M3U lists are a few hundred KB to a few MB; anything bigger
/// is almost certainly not a playlist.
pub const MAX_PLAYLIST_BYTES: u64 = 32 * 1024 * 1024;

/// Maximum channel rows returned to the frontend per query. Rendering more
/// DOM rows than this would risk UI jank for no benefit - narrow by group
/// or search instead.
pub const MAX_LIST_ROWS: usize = 500;

/// HTTP timeout for playlist downloads.
pub const FETCH_TIMEOUT_SECS: u64 = 20;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SourceKind {
    Url(String),
    File(PathBuf),
}

/// Classifies a playlist source string. Accepts `http(s)://` URLs,
/// `file://` URLs (including the Windows `file:///C:/...` form) and plain
/// filesystem paths (absolute or relative).
pub fn classify_source(input: &str) -> Result<SourceKind, String> {
    let src = input.trim();
    if src.is_empty() {
        return Err("playlist source is empty".to_string());
    }
    let lower = src.to_ascii_lowercase();
    if lower.starts_with("http://") || lower.starts_with("https://") {
        return Ok(SourceKind::Url(src.to_string()));
    }
    if lower.starts_with("file://") {
        // Byte index 7 is just past "file://" in the original string
        // (the scheme prefix is ASCII, so slicing is safe).
        let mut path = src[7..].to_string();
        let bytes = path.as_bytes();
        // file:///C:/list.m3u -> path "/C:/list.m3u" -> "C:/list.m3u"
        if bytes.len() >= 3 && bytes[0] == b'/' && bytes[2] == b':' {
            path.remove(0);
        }
        return Ok(SourceKind::File(PathBuf::from(path)));
    }
    Ok(SourceKind::File(PathBuf::from(src)))
}

/// Reads a local playlist file as text, enforcing `MAX_PLAYLIST_BYTES`
/// via metadata before reading. Decoding is lossy UTF-8: Persian/Arabic
/// playlists are UTF-8 in practice, and undecodable bytes degrade to
/// replacement characters instead of failing the whole load.
pub fn read_local_text(path: &std::path::Path) -> Result<String, String> {
    let meta = std::fs::metadata(path)
        .map_err(|e| format!("cannot stat {}: {}", path.display(), e))?;
    if meta.len() > MAX_PLAYLIST_BYTES {
        return Err(format!(
            "playlist file too large: {} bytes (limit {})",
            meta.len(),
            MAX_PLAYLIST_BYTES
        ));
    }
    let bytes = std::fs::read(path)
        .map_err(|e| format!("cannot read {}: {}", path.display(), e))?;
    Ok(String::from_utf8_lossy(&bytes).into_owned())
}

/// Frontend-facing channel row. Headers travel as `[name, value]` pairs so
/// the player commands can apply them to the selected engine.
#[derive(Debug, Clone, Serialize, PartialEq, Eq)]
pub struct ChannelDto {
    pub name: String,
    pub url: String,
    pub group: String,
    pub logo: String,
    pub headers: Vec<(String, String)>,
}

impl From<&Channel> for ChannelDto {
    fn from(ch: &Channel) -> Self {
        ChannelDto {
            name: ch.name.clone(),
            url: ch.url.clone(),
            group: ch.group.clone(),
            logo: ch.logo.clone(),
            headers: ch.headers.clone(),
        }
    }
}

/// In-memory parsed playlist + derived group index (first-seen order).
#[derive(Debug, Default)]
pub struct Library {
    channels: Vec<Channel>,
    groups: Vec<(String, usize)>,
    source: String,
}

impl Library {
    pub fn load(&mut self, text: &str, source: &str) {
        self.channels = parse_m3u(text);
        self.source = source.trim().to_string();
        let mut groups: Vec<(String, usize)> = Vec::new();
        for ch in &self.channels {
            if let Some(entry) = groups.iter_mut().find(|(g, _)| *g == ch.group) {
                entry.1 += 1;
            } else {
                groups.push((ch.group.clone(), 1));
            }
        }
        self.groups = groups;
    }

    pub fn source(&self) -> &str {
        &self.source
    }

    pub fn len(&self) -> usize {
        self.channels.len()
    }

    pub fn is_empty(&self) -> bool {
        self.channels.is_empty()
    }

    pub fn groups(&self) -> &[(String, usize)] {
        &self.groups
    }

    /// Channels for the frontend: filtered by exact group (`""` = all
    /// groups) and, when a query is present, ranked with the core
    /// Persian-aware search (exact < prefix < contains < fuzzy). Queries
    /// shorter than 2 characters fall back to normalized substring match,
    /// mirroring the JS search floor. Results are capped at
    /// `MAX_LIST_ROWS` so the UI thread never renders unbounded DOM.
    pub fn list(&self, group: &str, query: &str) -> Vec<ChannelDto> {
        let group = group.trim();
        let query = query.trim();
        let scoped: Vec<usize> = self
            .channels
            .iter()
            .enumerate()
            .filter(|(_, ch)| group.is_empty() || ch.group == group)
            .map(|(i, _)| i)
            .collect();

        if query.is_empty() {
            return scoped
                .into_iter()
                .take(MAX_LIST_ROWS)
                .map(|i| ChannelDto::from(&self.channels[i]))
                .collect();
        }

        if query.chars().count() < 2 {
            let needle = normalize_search_text(query);
            return scoped
                .into_iter()
                .filter(|&i| {
                    let ch = &self.channels[i];
                    normalize_search_text(&format!("{} {}", ch.name, ch.group))
                        .contains(&needle)
                })
                .take(MAX_LIST_ROWS)
                .map(|i| ChannelDto::from(&self.channels[i]))
                .collect();
        }

        let items: Vec<(String, String)> = scoped
            .iter()
            .map(|&i| {
                let ch = &self.channels[i];
                (ch.name.clone(), ch.group.clone())
            })
            .collect();
        rank_search_matches(query, &items, MAX_LIST_ROWS)
            .into_iter()
            .filter_map(|hit| items.iter().position(|it| std::ptr::eq(it, hit)))
            .map(|pos| ChannelDto::from(&self.channels[scoped[pos]]))
            .collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_m3u() -> String {
        let mut s = String::from("#EXTM3U\n");
        s.push_str("#EXTINF:-1 group-title=\"خبر\",خبر ورزشی\nhttp://example.com/sport.m3u8\n");
        s.push_str("#EXTINF:-1 group-title=\"خبر\",خبر\nhttp://example.com/news.m3u8\n");
        s.push_str("#EXTINF:-1 group-title=\"فیلم\",تلویزیون ملی\nhttp://example.com/movie.mkv\n");
        s.push_str("#EXTINF:-1,بدون گروه\nhttp://example.com/free.mp4\n");
        s
    }

    #[test]
    fn classify_urls_paths_and_file_urls() {
        assert_eq!(
            classify_source("  https://example.com/list.m3u ").unwrap(),
            SourceKind::Url("https://example.com/list.m3u".to_string())
        );
        assert_eq!(
            classify_source("http://example.com/a.m3u8").unwrap(),
            SourceKind::Url("http://example.com/a.m3u8".to_string())
        );
        assert_eq!(
            classify_source(r"C:\lists\my.m3u").unwrap(),
            SourceKind::File(PathBuf::from(r"C:\lists\my.m3u"))
        );
        assert_eq!(
            classify_source("file:///C:/lists/my.m3u").unwrap(),
            SourceKind::File(PathBuf::from("C:/lists/my.m3u"))
        );
        assert_eq!(
            classify_source("playlists/tv.m3u").unwrap(),
            SourceKind::File(PathBuf::from("playlists/tv.m3u"))
        );
        assert!(classify_source("   ").is_err());
    }

    #[test]
    fn load_builds_group_index_in_first_seen_order() {
        let mut lib = Library::default();
        lib.load(&sample_m3u(), "test");
        assert_eq!(lib.len(), 4);
        assert_eq!(
            lib.groups(),
            &[
                ("خبر".to_string(), 2),
                ("فیلم".to_string(), 1),
                (String::new(), 1),
            ]
        );
        assert_eq!(lib.source(), "test");
    }

    #[test]
    fn list_filters_by_group_and_returns_all_without_query() {
        let mut lib = Library::default();
        lib.load(&sample_m3u(), "test");
        assert_eq!(lib.list("", "").len(), 4);
        let news = lib.list("خبر", "");
        assert_eq!(news.len(), 2);
        assert!(news.iter().all(|c| c.group == "خبر"));
        assert!(lib.list("ناموجود", "").is_empty());
    }

    #[test]
    fn list_ranking_exact_beats_prefix() {
        let mut lib = Library::default();
        lib.load(&sample_m3u(), "test");
        let hits = lib.list("", "خبر");
        assert!(!hits.is_empty());
        assert_eq!(hits[0].name, "خبر"); // exact match ranks first
        assert!(hits.iter().any(|c| c.name == "خبر ورزشی"));
    }

    #[test]
    fn list_search_matches_arabic_query_against_persian_name() {
        let mut lib = Library::default();
        lib.load(&sample_m3u(), "test");
        // Arabic ي (U+064A) in the query must match Persian ی (U+06CC).
        let hits = lib.list("", "تلويزيون");
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].name, "تلویزیون ملی");
    }

    #[test]
    fn list_one_char_query_uses_substring_fallback() {
        let mut lib = Library::default();
        lib.load(&sample_m3u(), "test");
        let hits = lib.list("", "خ");
        assert!(hits.iter().any(|c| c.name.contains("خبر")));
    }

    #[test]
    fn list_caps_rows() {
        let mut text = String::from("#EXTM3U\n");
        for i in 0..(MAX_LIST_ROWS + 25) {
            text.push_str(&format!(
                "#EXTINF:-1 group-title=\"g\",ch{i}\nhttp://example.com/{i}.m3u8\n"
            ));
        }
        let mut lib = Library::default();
        lib.load(&text, "big");
        assert_eq!(lib.len(), MAX_LIST_ROWS + 25);
        assert_eq!(lib.list("", "").len(), MAX_LIST_ROWS);
    }

    #[test]
    fn read_local_text_round_trip_and_missing_file() {
        let path = std::env::temp_dir().join(format!(
            "fourkings-library-test-{}.m3u",
            std::process::id()
        ));
        std::fs::write(&path, "#EXTM3U\n#EXTINF:-1,یک\nhttp://example.com/1.m3u8\n")
            .expect("write temp playlist");
        let text = read_local_text(&path).expect("read back");
        assert!(text.contains("یک"));
        let _ = std::fs::remove_file(&path);

        let missing = std::env::temp_dir().join("fourkings-library-test-does-not-exist.m3u");
        let err = read_local_text(&missing).expect_err("missing file must error");
        assert!(err.contains("cannot stat"), "got: {err}");
    }
}
