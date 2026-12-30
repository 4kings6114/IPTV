//! Persian/Arabic-aware search text handling.
//!
//! Faithful port of `normalizeText` / `normalizeSearchText` and the fuzzy +
//! semantic search helpers from `desktop/renderer/app.js` (v2.1.0), plus the
//! ranking rules of `global-search-policy.js`.
//!
//! Normalization rules (identical to the JS):
//! - lowercase, Arabic ي (U+064A) -> ی (U+06CC), Arabic ك (U+0643) -> ک (U+06A9)
//! - ZWNJ/RLM/LRM/NBSP -> space, Arabic diacritics (U+064B..U+065F) removed
//! - Persian (U+06F0..) and Arabic-Indic (U+0660..) digits -> Persian digits
//! - any run of non letter/number characters -> single space

const PERSIAN_DIGITS: [char; 10] = ['۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹'];

/// Port of `normalizeText` in app.js.
pub fn normalize_text(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for ch in value.chars() {
        match ch {
            '\u{064A}' => out.push('\u{06CC}'), // ي -> ی
            '\u{0643}' => out.push('\u{06A9}'), // ك -> ک
            '\u{200C}' | '\u{200F}' | '\u{200E}' | '\u{00A0}' => out.push(' '),
            '\u{064B}'..='\u{065F}' => {} // diacritics removed
            '\u{06F0}'..='\u{06F9}' => {
                out.push(PERSIAN_DIGITS[(ch as u32 - 0x06F0) as usize])
            }
            '\u{0660}'..='\u{0669}' => {
                out.push(PERSIAN_DIGITS[(ch as u32 - 0x0660) as usize])
            }
            _ if ch.is_alphanumeric() => {
                for lc in ch.to_lowercase() {
                    out.push(lc);
                }
            }
            _ => out.push(' '),
        }
    }
    out.split_whitespace().collect::<Vec<&str>>().join(" ")
}

/// Port of `normalizeSearchText`: normalized text with synonym folding
/// (شبکه/کانال/چنل -> channel, تلویزیون/سیما -> tv, رادیو -> radio).
pub fn normalize_search_text(value: &str) -> String {
    normalize_text(value)
        .split_whitespace()
        .map(|token| match token {
            "channel" | "channels" | "شبکه" | "کانال" | "چنل" => "channel",
            "television" | "tv" | "تلویزیون" | "تلوزیون" | "سیما" => "tv",
            "radio" | "رادیو" | "راديو" => "radio",
            other => other,
        })
        .collect::<Vec<&str>>()
        .join(" ")
}

/// Damerau-Levenshtein distance check, port of `editDistanceWithin`
/// (full matrix version; search tokens are tiny).
pub fn edit_distance_within(a: &str, b: &str, limit: usize) -> bool {
    let aa: Vec<char> = a.chars().collect();
    let bb: Vec<char> = b.chars().collect();
    if aa.len().abs_diff(bb.len()) > limit {
        return false;
    }
    let mut m = vec![vec![0usize; bb.len() + 1]; aa.len() + 1];
    for (i, row) in m.iter_mut().enumerate() {
        row[0] = i;
    }
    for (j, cell) in m[0].iter_mut().enumerate() {
        *cell = j;
    }
    for i in 1..=aa.len() {
        for j in 1..=bb.len() {
            let cost = if aa[i - 1] == bb[j - 1] { 0 } else { 1 };
            let mut best = (m[i - 1][j] + 1)
                .min(m[i][j - 1] + 1)
                .min(m[i - 1][j - 1] + cost);
            if i > 1 && j > 1 && aa[i - 1] == bb[j - 2] && aa[i - 2] == bb[j - 1] {
                best = best.min(m[i - 2][j - 2] + 1);
            }
            m[i][j] = best;
        }
    }
    m[aa.len()][bb.len()] <= limit
}

/// Port of `matchesFuzzySearch`. Inputs are expected to be normalized
/// (call [`normalize_search_text`] / [`normalize_text`] first).
pub fn matches_fuzzy_search(query: &str, haystack: &str) -> bool {
    if query.is_empty() {
        return true;
    }
    if haystack.contains(query) {
        return true;
    }
    let hay_tokens: Vec<&str> = haystack.split_whitespace().collect();
    let query_tokens: Vec<&str> = query.split_whitespace().collect();
    !query_tokens.is_empty()
        && query_tokens.iter().all(|term| {
            let term_len = term.chars().count();
            hay_tokens.iter().any(|token| {
                token.contains(term)
                    || (term_len >= 4
                        && edit_distance_within(
                            term,
                            token,
                            if term_len >= 8 { 2 } else { 1 },
                        ))
            })
        })
}

const SEMANTIC_GROUPS: &[&[&str]] = &[
    &["football", "soccer", "match", "league", "futbol", "فوتبال", "مسابقه", "لیگ"],
    &["sports", "sport", "athletics", "ورزشی", "ورزش"],
    &["movie", "film", "cinema", "feature", "فیلم", "سینما"],
    &["news", "breaking", "current affairs", "اخبار", "خبر", "خبری"],
    &["documentary", "docu", "wildlife", "history", "مستند", "حیات وحش", "تاریخ"],
    &["kids", "children", "cartoon", "animation", "کودک", "کارتون", "انیمیشن"],
    &["music", "song", "concert", "موسیقی", "آهنگ", "کنسرت"],
    &["cooking", "food", "recipe", "culinary", "آشپزی", "غذا", "دستور پخت"],
    &["series", "drama", "tv show", "سریال", "درام"],
];

fn semantic_group_for(term: &str) -> Option<&'static [&'static str]> {
    SEMANTIC_GROUPS.iter().copied().find(|group| {
        group.iter().any(|t| normalize_search_text(t) == term)
    })
}

/// Port of `semanticSearchMatches`: every query term must either fuzzy-match
/// the haystack or have a semantic alias present in it.
pub fn semantic_search_matches(query: &str, haystack: &str) -> bool {
    let normalized_query = normalize_search_text(query);
    let normalized_haystack = normalize_search_text(haystack);
    let terms: Vec<&str> = normalized_query.split_whitespace().collect();
    if terms.is_empty() {
        return true;
    }
    let groups: Vec<Option<&'static [&'static str]>> =
        terms.iter().map(|t| semantic_group_for(t)).collect();
    if !groups.iter().any(|g| g.is_some()) {
        return false;
    }
    for (term, group) in terms.iter().zip(groups.iter()) {
        if matches_fuzzy_search(term, &normalized_haystack) {
            continue;
        }
        let alias_found = match group {
            Some(aliases) => {
                let mut found = false;
                for alias in aliases.iter() {
                    if normalized_haystack.contains(normalize_search_text(alias).as_str()) {
                        found = true;
                        break;
                    }
                }
                found
            }
            None => false,
        };
        if !alias_found {
            return false;
        }
    }
    true
}

pub const MIN_QUERY_LENGTH: usize = 2;
pub const MAX_PER_SECTION: usize = 14;

/// Ranking port of `searchItems` in global-search-policy.js:
/// exact name (0) < name prefix (1) < haystack contains (2) < fuzzy (3).
/// Stable: input order breaks ties. `limit == 0` means [`MAX_PER_SECTION`].
pub fn rank_search_matches<'a>(
    query: &str,
    items: &'a [(String, String)],
    limit: usize,
) -> Vec<&'a (String, String)> {
    let raw = query.trim();
    if raw.chars().count() < MIN_QUERY_LENGTH {
        return Vec::new();
    }
    let needle = normalize_search_text(raw);
    if needle.is_empty() {
        return Vec::new();
    }
    let effective_limit = if limit == 0 { MAX_PER_SECTION } else { limit };
    let mut scored: Vec<(u8, usize)> = Vec::new();
    for (idx, (name, group)) in items.iter().enumerate() {
        let norm_name = normalize_search_text(name);
        let haystack = normalize_search_text(&format!("{} {}", name, group));
        if norm_name.is_empty() && haystack.is_empty() {
            continue;
        }
        let score = if norm_name == needle {
            Some(0)
        } else if norm_name.starts_with(needle.as_str()) {
            Some(1)
        } else if haystack.contains(needle.as_str()) {
            Some(2)
        } else if matches_fuzzy_search(&needle, &haystack) {
            Some(3)
        } else {
            None
        };
        if let Some(score) = score {
            scored.push((score, idx));
        }
    }
    scored.sort_by_key(|entry| entry.0); // stable sort keeps input order on ties
    scored
        .into_iter()
        .take(effective_limit)
        .map(|(_, idx)| &items[idx])
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn persian_normalization_matches_js() {
        // Arabic ي + fatha diacritic + Arabic ك -> یک
        assert_eq!(
            normalize_text("\u{064A}\u{064E}\u{0643}"),
            "\u{06CC}\u{06A9}"
        );
        // ZWNJ (نیم‌فاصله) becomes a space.
        assert_eq!(
            normalize_text("می\u{200C}خواهم"),
            "می خواهم"
        );
        // Arabic-Indic digits become Persian digits.
        assert_eq!(
            normalize_text("\u{0661}\u{0662}\u{0663}"),
            "\u{06F1}\u{06F2}\u{06F3}"
        );
        // Persian digits stay Persian digits.
        assert_eq!(normalize_text("۰۱۲"), "۰۱۲");
        // Punctuation runs collapse to single spaces; latin lowercased.
        assert_eq!(normalize_text("  Hello,   WORLD!! "), "hello world");
        assert_eq!(normalize_text(""), "");
        assert_eq!(normalize_text("!!!"), "");
    }

    #[test]
    fn search_synonym_folding_matches_js() {
        assert_eq!(normalize_search_text("شبکه ورزشی"), "channel ورزشی");
        assert_eq!(normalize_search_text("کانال تلویزیون"), "channel tv");
        assert_eq!(normalize_search_text("channels"), "channel");
        assert_eq!(normalize_search_text("رادیو جوان"), "radio جوان");
        assert_eq!(normalize_search_text("سیما"), "tv");
    }

    #[test]
    fn edit_distance_with_transposition() {
        assert!(edit_distance_within("abcd", "abdc", 1)); // Damerau transposition
        assert!(edit_distance_within("abcd", "abxd", 1));
        assert!(!edit_distance_within("abcd", "abxy", 1));
        assert!(edit_distance_within("abcd", "abxy", 2));
        assert!(edit_distance_within("same", "same", 0));
        assert!(!edit_distance_within("short", "muchlongerword", 1));
    }

    #[test]
    fn fuzzy_search_matches_js_shape() {
        assert!(matches_fuzzy_search("", "anything"));
        assert!(matches_fuzzy_search("فوتبال", "فوتبال زنده"));
        assert!(!matches_fuzzy_search("فوتبال", "خبر ورزشی"));
        // One typo in a >=4 char token still matches (limit 1 under 8 chars).
        assert!(matches_fuzzy_search("فوتبا", "فوتبال"));
    }

    #[test]
    fn semantic_search_groups_work() {
        // English query, Persian haystack via alias group.
        assert!(semantic_search_matches("football", "ورزش فوتبال زنده"));
        assert!(semantic_search_matches("فیلم", "cinema movie night"));
        // Query without any semantic term never matches semantically.
        assert!(!semantic_search_matches("xyzqq", "فوتبال زنده"));
        // Empty query matches everything (JS guard).
        assert!(semantic_search_matches("", "هر چیزی"));
    }

    #[test]
    fn ranking_orders_exact_prefix_contains_fuzzy() {
        let items = vec![
            ("خبر ورزشی".to_string(), "عمومی".to_string()),
            ("ورزش".to_string(), "".to_string()),
            ("شبکه ورزش سه".to_string(), "ورزشی".to_string()),
        ];
        let ranked = rank_search_matches("ورزش", &items, 0);
        assert_eq!(ranked.len(), 3);
        // Exact name match first...
        assert_eq!(ranked[0].0, "ورزش");
        // ...then the remaining two (both contains-level) keep input order.
        assert_eq!(ranked[1].0, "خبر ورزشی");
        assert_eq!(ranked[2].0, "شبکه ورزش سه");

        // Too-short queries return nothing (JS MIN_QUERY_LENGTH).
        assert!(rank_search_matches("و", &items, 0).is_empty());
        assert!(rank_search_matches("  ", &items, 0).is_empty());
    }
}
