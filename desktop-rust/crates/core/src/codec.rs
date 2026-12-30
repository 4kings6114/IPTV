//! Codec capability helpers: port of `desktop/renderer/codec-capability-policy.js`.
//!
//! Used to decide whether a stream's reported codec families are likely to
//! be decodable by a given engine class, and to summarise browser capability
//! probes (kept for parity with the v2.1.0 tests).

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum CodecId {
    Avc,
    Hevc,
    Vp9,
    Av1,
    Aac,
    Ac3,
    Eac3,
    Opus,
}

impl CodecId {
    pub fn as_str(self) -> &'static str {
        match self {
            CodecId::Avc => "avc",
            CodecId::Hevc => "hevc",
            CodecId::Vp9 => "vp9",
            CodecId::Av1 => "av1",
            CodecId::Aac => "aac",
            CodecId::Ac3 => "ac3",
            CodecId::Eac3 => "eac3",
            CodecId::Opus => "opus",
        }
    }

    pub fn label(self) -> &'static str {
        match self {
            CodecId::Avc => "H.264 / AVC",
            CodecId::Hevc => "H.265 / HEVC",
            CodecId::Vp9 => "VP9",
            CodecId::Av1 => "AV1",
            CodecId::Aac => "AAC",
            CodecId::Ac3 => "Dolby Digital / AC-3",
            CodecId::Eac3 => "Dolby Digital Plus / E-AC-3",
            CodecId::Opus => "Opus",
        }
    }

    /// MIME prefixes recognised in reported codec strings (JS table).
    pub fn mime_prefixes(self) -> &'static [&'static str] {
        match self {
            CodecId::Avc => &["avc1", "avc3"],
            CodecId::Hevc => &["hvc1", "hev1"],
            CodecId::Vp9 => &["vp09", "vp9"],
            CodecId::Av1 => &["av01"],
            CodecId::Aac => &["mp4a"],
            CodecId::Ac3 => &["ac-3"],
            CodecId::Eac3 => &["ec-3"],
            CodecId::Opus => &["opus"],
        }
    }

    pub const ALL: [CodecId; 8] = [
        CodecId::Avc,
        CodecId::Hevc,
        CodecId::Vp9,
        CodecId::Av1,
        CodecId::Aac,
        CodecId::Ac3,
        CodecId::Eac3,
        CodecId::Opus,
    ];
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CanPlayType {
    Probably,
    Maybe,
    No,
}

/// JS `normalizeCanPlayType`.
pub fn normalize_can_play_type(value: &str) -> CanPlayType {
    match value.trim().to_ascii_lowercase().as_str() {
        "probably" => CanPlayType::Probably,
        "maybe" => CanPlayType::Maybe,
        _ => CanPlayType::No,
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Capability {
    Supported,
    Possible,
    Unsupported,
    Unknown,
}

/// JS `summarizeCapability({ mse, html5, mediaCapabilities })`.
/// `html5` is the normalized can-play string ("probably" / "maybe" / "no").
pub fn summarize_capability(
    mse: Option<bool>,
    html5: &str,
    media_capabilities: Option<bool>,
) -> Capability {
    if media_capabilities == Some(true) {
        return Capability::Supported;
    }
    if mse == Some(true) || html5 == "probably" {
        return Capability::Supported;
    }
    if html5 == "maybe" {
        return Capability::Possible;
    }
    if mse == Some(false) && html5 == "no" && media_capabilities == Some(false) {
        return Capability::Unsupported;
    }
    Capability::Unknown
}

/// JS `matchReportedCodecFamilies`: split a reported codec string on
/// commas / slashes / semicolons / whitespace, strip surrounding quotes,
/// and return the known families in table order.
pub fn match_reported_codec_families(value: &str) -> Vec<CodecId> {
    let tokens: Vec<String> = value
        .to_lowercase()
        .split(|c: char| c == ',' || c == '/' || c == ';' || c.is_whitespace())
        .map(|t| t.trim_matches(|c| c == '"' || c == '\'').to_string())
        .filter(|t| !t.is_empty())
        .collect();

    CodecId::ALL
        .iter()
        .copied()
        .filter(|codec| {
            tokens.iter().any(|token| {
                codec.mime_prefixes().iter().any(|prefix| {
                    let prefix_dot = format!("{}.", prefix);
                    token.as_str() == *prefix || token.as_str().starts_with(prefix_dot.as_str())
                })
            })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn can_play_normalization_matches_js() {
        assert_eq!(normalize_can_play_type("probably"), CanPlayType::Probably);
        assert_eq!(normalize_can_play_type(" Probably "), CanPlayType::Probably);
        assert_eq!(normalize_can_play_type("maybe"), CanPlayType::Maybe);
        assert_eq!(normalize_can_play_type(""), CanPlayType::No);
        assert_eq!(normalize_can_play_type("yes"), CanPlayType::No);
    }

    #[test]
    fn capability_summary_matches_js() {
        assert_eq!(
            summarize_capability(None, "no", Some(true)),
            Capability::Supported
        );
        assert_eq!(
            summarize_capability(Some(true), "no", None),
            Capability::Supported
        );
        assert_eq!(
            summarize_capability(None, "probably", None),
            Capability::Supported
        );
        assert_eq!(
            summarize_capability(None, "maybe", None),
            Capability::Possible
        );
        assert_eq!(
            summarize_capability(Some(false), "no", Some(false)),
            Capability::Unsupported
        );
        assert_eq!(summarize_capability(None, "no", None), Capability::Unknown);
        assert_eq!(
            summarize_capability(Some(false), "no", None),
            Capability::Unknown
        );
    }

    #[test]
    fn codec_family_matching_matches_js() {
        assert_eq!(
            match_reported_codec_families("video/mp4; codecs=\"avc1.42E01E\""),
            vec![CodecId::Avc]
        );
        assert_eq!(
            match_reported_codec_families("avc1.640028, mp4a.40.2"),
            vec![CodecId::Avc, CodecId::Aac]
        );
        assert_eq!(
            match_reported_codec_families("hvc1.1.6.L93.B0"),
            vec![CodecId::Hevc]
        );
        assert_eq!(
            match_reported_codec_families("hev1.1.6.L123"),
            vec![CodecId::Hevc]
        );
        assert_eq!(
            match_reported_codec_families("avc3.42001f"),
            vec![CodecId::Avc]
        );
        assert_eq!(
            match_reported_codec_families("vp09.00.10.08, opus"),
            vec![CodecId::Vp9, CodecId::Opus]
        );
        assert_eq!(
            match_reported_codec_families("av01.0.04M.08"),
            vec![CodecId::Av1]
        );
        assert_eq!(
            match_reported_codec_families("audio/mp4; codecs=\"ec-3\""),
            vec![CodecId::Eac3]
        );
        assert_eq!(match_reported_codec_families("unknown-codec"), Vec::<CodecId>::new());
        assert_eq!(match_reported_codec_families(""), Vec::<CodecId>::new());
        // Prefix boundary: "avc" alone must not match the "avc1" family.
        assert_eq!(match_reported_codec_families("avc"), Vec::<CodecId>::new());
    }
}
