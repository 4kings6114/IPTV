# 4Kings TV Desktop changelog

## 1.10.0 — 2026-12-16

- Enabled Chromium web security and renderer sandboxing; stream and logo URLs are strictly validated.
- Reduced hidden-window CPU use with background throttling and less frequent playback-stat updates.
- Fixed CSS URL escaping for featured channel artwork and removed an accumulating channel-list scroll handler.
- Improved contrast and visibility of settings navigation and controls.

## 1.9.0 — 2026-12-16

- Added an optional playlist-change summary after refresh, showing added, removed, and quality/link-updated channel counts.

## 1.8.0 — 2026-12-16

- Added desktop notifications for EPG reminders; clicking a notification returns to the related channel.
- Expanded the EPG guide to search programmes across filtered channels and show live programmes.
- Added per-mirror playback attempt timing and clearer HTTP, timeout, and inconclusive CORS diagnostics.
- Improved channel search with Persian/Arabic digit normalization, channel numbers, and M3U TVG aliases; added a favorites-only filter.
- Introduced validated schema-2 backups with an import preview, confirmation, and fuller state coverage.
- Removed Windows multi-view playback; single-player, PiP, and mini-player remain.

## 1.7.1

- Previous Windows Desktop release.
