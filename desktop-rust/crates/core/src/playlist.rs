//! M3U/M3U8 parsing with inline stream headers.
//!
//! Covers the v2.1.0 parser behaviour that matters downstream:
//! `#EXTINF` attributes (`tvg-id`, `tvg-logo`, `group-title`), the channel
//! name after the first unquoted comma, `#EXTVLCOPT:http-user-agent=...`
//! style headers, and pipe-suffixed URLs
//! (`url|User-Agent=...&Referer=...`) whose header values keep their
//! percent-decoded form while `&` inside a Referer query is preserved
//! (split only at recognised header names, like the JS `parseInlineHeaders`).

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Channel {
    pub name: String,
    pub url: String,
    pub group: String,
    pub tvg_id: String,
    pub logo: String,
    /// Stream headers in `[(name, value)]` form, already percent-decoded.
    pub headers: Vec<(String, String)>,
}

fn attr_value(attrs: &[(String, String)], key: &str) -> String {
    attrs
        .iter()
        .find(|(k, _)| k == key)
        .map(|(_, v)| v.clone())
        .unwrap_or_default()
}

/// Parses `key="value"` attribute pairs (JS regex equivalent).
fn parse_attributes(section: &str) -> Vec<(String, String)> {
    let chars: Vec<char> = section.chars().collect();
    let mut out: Vec<(String, String)> = Vec::new();
    let mut i = 0usize;
    while i < chars.len() {
        while i < chars.len()
            && !(chars[i].is_ascii_alphanumeric() || chars[i] == '-' || chars[i] == '_')
        {
            i += 1;
        }
        let key_start = i;
        while i < chars.len()
            && (chars[i].is_ascii_alphanumeric() || chars[i] == '-' || chars[i] == '_')
        {
            i += 1;
        }
        if key_start == i {
            break;
        }
        let key: String = chars[key_start..i].iter().collect::<String>().to_lowercase();
        if i >= chars.len() || chars[i] != '=' {
            continue;
        }
        i += 1;
        while i < chars.len() && chars[i] == ' ' {
            i += 1;
        }
        if i >= chars.len() || chars[i] != '"' {
            continue;
        }
        i += 1;
        let value_start = i;
        while i < chars.len() && chars[i] != '"' {
            i += 1;
        }
        let value: String = chars[value_start..i].iter().collect();
        if i < chars.len() {
            i += 1; // closing quote
        }
        out.push((key, value));
    }
    out
}

/// Percent-decodes a header value (`%XX` -> byte, `+` -> space), mirroring
/// the JS test expectations. Invalid `%` sequences stay literal.
pub fn percent_decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out: Vec<u8> = Vec::with_capacity(bytes.len());
    let mut i = 0usize;
    while i < bytes.len() {
        match bytes[i] {
            b'%' if i + 2 < bytes.len() => {
                let hex = std::str::from_utf8(&bytes[i + 1..i + 3]).unwrap_or("");
                match u8::from_str_radix(hex, 16) {
                    Ok(byte) => {
                        // JS parseInlineHeaders decodes %2B to a space (the
                        // decoded '+' is then treated like a literal '+').
                        out.push(if byte == b'+' { b' ' } else { byte });
                        i += 3;
                    }
                    Err(_) => {
                        out.push(b'%');
                        i += 1;
                    }
                }
            }
            b'+' => {
                out.push(b' ');
                i += 1;
            }
            b => {
                out.push(b);
                i += 1;
            }
        }
    }
    String::from_utf8_lossy(&out).into_owned()
}

const KNOWN_HEADER_NAMES: [&str; 4] = ["User-Agent", "Referer", "Origin", "Cookie"];

/// Port of the JS `parseInlineHeaders` contract: split only at recognised
/// header names (preceded by start-or-`&`, followed by `=`) so a Referer
/// query containing `&` survives intact; values are percent-decoded.
pub fn parse_inline_headers(value: &str) -> Vec<(String, String)> {
    let lower = value.to_ascii_lowercase();
    let lower_bytes = lower.as_bytes();
    let mut hits: Vec<(usize, &'static str)> = Vec::new();
    for name in KNOWN_HEADER_NAMES {
        let pattern = name.to_ascii_lowercase();
        let mut start = 0usize;
        while let Some(rel) = lower[start..].find(pattern.as_str()) {
            let abs = start + rel;
            let before_ok = abs == 0 || lower_bytes[abs - 1] == b'&';
            let after = abs + pattern.len();
            let after_ok = after >= lower.len() || lower_bytes[after] == b'=';
            if before_ok && after_ok {
                hits.push((abs, name));
            }
            start = abs + pattern.len();
        }
    }
    hits.sort_by_key(|hit| hit.0);
    hits.dedup_by_key(|hit| hit.0);

    let mut out: Vec<(String, String)> = Vec::new();
    for (idx, (pos, name)) in hits.iter().enumerate() {
        let value_start = pos + name.len() + 1; // skip "Name="
        let mut value_end = value.len();
        if idx + 1 < hits.len() {
            let next_pos = hits[idx + 1].0;
            value_end = if next_pos > 0 && value.as_bytes()[next_pos - 1] == b'&' {
                next_pos - 1
            } else {
                next_pos
            };
        }
        if value_start <= value_end && value_end <= value.len() {
            let raw = &value[value_start..value_end];
            out.push(((*name).to_string(), percent_decode(raw.trim())));
        }
    }
    out
}

/// Splits `url|Header=...` pipe URLs into (url, headers).
pub fn split_pipe_url(line: &str) -> (String, Vec<(String, String)>) {
    match line.find('|') {
        Some(pos) => (
            line[..pos].trim().to_string(),
            parse_inline_headers(&line[pos + 1..]),
        ),
        None => (line.trim().to_string(), Vec::new()),
    }
}

fn normalize_header_key(key: &str) -> String {
    match key.trim().to_ascii_lowercase().as_str() {
        "http-user-agent" | "user-agent" => "User-Agent".to_string(),
        "http-referrer" | "referer" | "referrer" => "Referer".to_string(),
        "origin" => "Origin".to_string(),
        "cookie" => "Cookie".to_string(),
        other => other.to_string(),
    }
}

/// Parses an M3U/M3U8 document into channels. Entries without a following
/// URL line are dropped; bare URL lines become unnamed channels.
pub fn parse_m3u(text: &str) -> Vec<Channel> {
    let mut channels: Vec<Channel> = Vec::new();
    let mut pending: Option<Channel> = None;
    let mut pending_headers: Vec<(String, String)> = Vec::new();

    for raw_line in text.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }
        if let Some(body) = line.strip_prefix("#EXTINF:") {
            // Name = after the first comma outside quotes.
            let mut in_quotes = false;
            let mut comma_at: Option<usize> = None;
            for (byte_idx, ch) in body.char_indices() {
                if ch == '"' {
                    in_quotes = !in_quotes;
                } else if ch == ',' && !in_quotes {
                    comma_at = Some(byte_idx);
                    break;
                }
            }
            let (attr_part, name) = match comma_at {
                Some(ci) => (&body[..ci], body[ci + 1..].trim().to_string()),
                None => (body, String::new()),
            };
            let attrs = parse_attributes(attr_part);
            pending = Some(Channel {
                name,
                url: String::new(),
                group: attr_value(&attrs, "group-title"),
                tvg_id: attr_value(&attrs, "tvg-id"),
                logo: attr_value(&attrs, "tvg-logo"),
                headers: Vec::new(),
            });
            continue;
        }
        if let Some(body) = line.strip_prefix("#EXTVLCOPT:") {
            if let Some((key, value)) = body.split_once('=') {
                pending_headers.push((
                    normalize_header_key(key),
                    value.trim().to_string(),
                ));
            }
            continue;
        }
        if line.starts_with('#') {
            continue;
        }
        let (url, mut headers) = split_pipe_url(line);
        headers.extend(pending_headers.drain(..));
        let mut channel = pending.take().unwrap_or_default();
        channel.url = url;
        channel.headers = headers;
        if !channel.url.is_empty() {
            channels.push(channel);
        }
    }
    channels
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_extinf_attributes_headers_and_bare_urls() {
        let doc = "#EXTM3U\r\n\
            #EXTINF:-1 tvg-id=\"ch1\" tvg-logo=\"https://img.example/1.png\" group-title=\"ورزشی\",کانال یک\r\n\
            #EXTVLCOPT:http-user-agent=TestAgent/1.0\r\n\
            https://cdn.example/live1.m3u8\r\n\
            #EXTINF:-1 group-title=\"News\",Second Channel\r\n\
            https://cdn.example/2.ts?token=abc\r\n\
            https://cdn.example/bare.m3u8\r\n\
            #EXTINF:-1,Dropped Without Url\r\n";
        let channels = parse_m3u(doc);
        assert_eq!(channels.len(), 3);

        let first = &channels[0];
        assert_eq!(first.name, "کانال یک");
        assert_eq!(first.group, "ورزشی");
        assert_eq!(first.tvg_id, "ch1");
        assert_eq!(first.logo, "https://img.example/1.png");
        assert_eq!(first.url, "https://cdn.example/live1.m3u8");
        assert_eq!(
            first.headers,
            vec![("User-Agent".to_string(), "TestAgent/1.0".to_string())]
        );

        assert_eq!(channels[1].name, "Second Channel");
        assert_eq!(channels[1].group, "News");
        assert!(channels[1].headers.is_empty());

        assert_eq!(channels[2].url, "https://cdn.example/bare.m3u8");
        assert_eq!(channels[2].name, "");
    }

    #[test]
    fn inline_headers_preserve_query_separators() {
        // Exact case from desktop/tests/playback-engine-policy.test.js.
        let headers = parse_inline_headers(
            "User-Agent=Example%2F1&Referer=https://provider.example/live?sig=a%2Bb&part=2&Origin=https://provider.example/path",
        );
        assert_eq!(
            headers,
            vec![
                ("User-Agent".to_string(), "Example/1".to_string()),
                (
                    "Referer".to_string(),
                    "https://provider.example/live?sig=a b&part=2".to_string()
                ),
                (
                    "Origin".to_string(),
                    "https://provider.example/path".to_string()
                ),
            ]
        );
    }

    #[test]
    fn pipe_url_splitting() {
        let (url, headers) =
            split_pipe_url("https://h.example/v.m3u8|User-Agent=A%20B&Referer=https://r.example/?a=1&b=2");
        assert_eq!(url, "https://h.example/v.m3u8");
        assert_eq!(
            headers,
            vec![
                ("User-Agent".to_string(), "A B".to_string()),
                ("Referer".to_string(), "https://r.example/?a=1&b=2".to_string()),
            ]
        );

        let (url, headers) = split_pipe_url("https://h.example/plain.m3u8");
        assert_eq!(url, "https://h.example/plain.m3u8");
        assert!(headers.is_empty());
    }

    #[test]
    fn percent_decode_edge_cases() {
        assert_eq!(percent_decode("plain"), "plain");
        assert_eq!(percent_decode("a+b"), "a b");
        assert_eq!(percent_decode("%41%42"), "AB");
        assert_eq!(percent_decode("100%"), "100%");
        assert_eq!(percent_decode("%ZZ"), "%ZZ");
    }

    #[test]
    fn empty_and_comment_only_documents() {
        assert!(parse_m3u("").is_empty());
        assert!(parse_m3u("#EXTM3U\n# just a comment\n").is_empty());
    }
}
