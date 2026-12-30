//! Pure video-rectangle geometry and engine-choice helpers.
//!
//! Kept dependency-free (except the core policy port) so the placement math
//! is unit-testable on any platform.

use fourkings_core::policy::direct_file_prefers_libvlc;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct VideoRect {
    pub x: i32,
    pub y: i32,
    pub width: i32,
    pub height: i32,
}

impl VideoRect {
    pub fn new(x: i32, y: i32, width: i32, height: i32) -> VideoRect {
        VideoRect {
            x: x.max(0),
            y: y.max(0),
            width: width.clamp(0, 16_384),
            height: height.clamp(0, 16_384),
        }
    }

    pub fn is_empty(self) -> bool {
        self.width <= 0 || self.height <= 0
    }
}

/// Converts CSS pixels to physical pixels for a window scale factor.
pub fn physical_from_css(css: f64, scale: f64) -> i32 {
    if !css.is_finite() || !scale.is_finite() || scale <= 0.0 {
        return 0;
    }
    (css * scale).round() as i32
}

/// Initial placement before the frontend reports the real placeholder rect:
/// full width, starting below the ~84 CSS px toolbar.
pub fn default_rect(window_width: i32, window_height: i32, scale: f64) -> VideoRect {
    let top = physical_from_css(84.0, scale);
    VideoRect::new(
        0,
        top,
        window_width.max(0),
        (window_height - top).max(0),
    )
}

/// Resolves the frontend engine preference (`auto` / `mpv` / `vlc`) to a
/// concrete engine id (`"libmpv"` / `"libvlc"`). Auto mirrors the v2.1.0
/// heuristic: direct native-only files go straight to libVLC, everything
/// else starts on libmpv.
pub fn choose_engine(url: &str, preference: &str) -> &'static str {
    match preference.trim().to_ascii_lowercase().as_str() {
        "libvlc" | "vlc" => "libvlc",
        "libmpv" | "mpv" => "libmpv",
        _ => {
            if direct_file_prefers_libvlc(url) {
                "libvlc"
            } else {
                "libmpv"
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn physical_conversion_scales_and_guards() {
        assert_eq!(physical_from_css(100.0, 1.0), 100);
        assert_eq!(physical_from_css(100.0, 1.5), 150);
        assert_eq!(physical_from_css(33.0, 1.25), 41);
        assert_eq!(physical_from_css(f64::NAN, 1.0), 0);
        assert_eq!(physical_from_css(10.0, 0.0), 0);
        assert_eq!(physical_from_css(10.0, f64::INFINITY), 0);
    }

    #[test]
    fn default_rect_sits_below_toolbar() {
        let rect = default_rect(1180, 760, 1.0);
        assert_eq!(rect, VideoRect { x: 0, y: 84, width: 1180, height: 676 });
        let rect2x = default_rect(2360, 1520, 2.0);
        assert_eq!(rect2x.y, 168);
        assert_eq!(rect2x.height, 1520 - 168);
        // Degenerate windows never produce negative sizes.
        let tiny = default_rect(100, 50, 1.0);
        assert_eq!(tiny.height, 0);
        assert!(tiny.is_empty());
    }

    #[test]
    fn rect_new_clamps_to_sane_bounds() {
        let r = VideoRect::new(-5, -10, 99_999, 20);
        assert_eq!(r.x, 0);
        assert_eq!(r.y, 0);
        assert_eq!(r.width, 16_384);
        assert_eq!(r.height, 20);
    }

    #[test]
    fn engine_choice_respects_preference_then_heuristic() {
        assert_eq!(choose_engine("https://x.example/a.m3u8", "vlc"), "libvlc");
        assert_eq!(choose_engine("https://x.example/a.mkv", "mpv"), "libmpv");
        assert_eq!(choose_engine("https://x.example/a.mkv", "auto"), "libvlc");
        assert_eq!(choose_engine("https://x.example/a.m3u8", "auto"), "libmpv");
        assert_eq!(
            choose_engine(
                "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4",
                ""
            ),
            "libmpv"
        );
    }
}
