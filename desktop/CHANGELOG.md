# 4Kings TV Desktop changelog

## 2.1.0 — Windows release

- Smarter sync: the TV guide is now fetched as small per-day files (yesterday through the day after tomorrow), each verified against the publication manifest (SHA-256) before use, and unchanged metadata (the build summary) is no longer re-downloaded on every launch. Any verification or network failure falls back to the previously downloaded data or the full guide automatically.
- Includes all fixes from 2.0.0 (libVLC playback reliability, stream recorder packaging, Kalemeh mirrors, global-search layout).

## 1.19.0 — Windows release

- Faster startup sync: the cached playlist is now verified against the publication manifest (SHA-256), so unchanged playlist files are no longer re-downloaded on every launch — only files whose content changed are fetched.

## 1.18.0 — Windows test release

- Fixed Kalemeh TV alternative and backup mirror attachment on Windows Desktop by matching Android's quality-only ID variants and cleaned channel names, while preserving saved channel keys and distinct regional feeds.
- Fixed the global-search button layout so it stays beside the search input instead of overlapping its text.

## 1.17.0 — Windows test release

Global search
- A «Search everywhere» button next to the channel search opens one dialog that searches channels (current pack, favorites, recents) and the Xtream movies and series libraries together, with exact/prefix/substring/fuzzy ranking. Kids mode and hidden channels are respected.

Catch-up (Xtream archive)
- Archive-enabled live channels show «Watch past programmes» in the channel info panel: the finished programmes of the last days come from the guide and play from their `utc/lutc` window (HLS first, TS second). The start is clamped to the channel's advertised archive duration; archive windows never enter favorites or recents.

Recording (DVR)
- A ⏺ button on the player records the current stream to `Videos\4KingsTV-Recordings` from the main process, independent of playback (switching channels does not stop it). Direct streams are byte-copied; HLS playlists are polled and their MPEG-TS segments appended. Encrypted or fMP4 playlists are refused instead of producing a broken file. Each recording is capped at 4 hours / 8 GiB.
- Reminders can be flagged «⏺ Record» in the reminders list: the whole programme is recorded automatically at air time, even while another channel is on screen, and stops after the programme end. Locked channels are never recorded. Scheduled recordings also honor the 4-hour cap; programmes that cannot fit are refused with a warning instead of being silently truncated.
- Backup import preserves reminder record flags and Xtream archive metadata, and scheduled stop reasons are passed through to the recorder.

Playback fixes
- Direct files the browser engine cannot demux (Matroska, MPEG-TS, AVI, ...) now start libVLC directly instead of failing in HTML5 first and moving on after an error round-trip.

## 1.16.0 — Windows release

Xtream (Xtream Codes API)
- New «Add Xtream account»: server address, username and password from the IPTV provider replace (or join) an M3U link. The live list arrives with the panel's own category names and the account appears as its own pack.
- The account's XMLTV guide (`xmltv.php`) is loaded automatically, so now/next, the programme search, reminders and the guide panel all work for those channels.
- Catalogs are synced through a bounded main-process fetcher (timeout, byte cap, redirect cap) because panel servers send no CORS headers; the same fetcher now also serves custom playlist EPG URLs that were silently blocked before.
- The synced catalog is cached on disk and re-synced when older than 6 hours; when the server is unreachable, the saved channels open from the cache and the sync status says so.
- Live channels get an HLS link first and an MPEG-TS mirror second, so the existing engine and mirror failover applies unchanged.

Movies & series (VOD)
- A «Movies & Series» panel opens for accounts that publish VOD: poster grid, category chips, search, ratings, paged loading.
- Series open a detail view with plot, metadata, season chips and an episode list; every episode plays like a channel.
- «Continue watching»: the position of a movie or episode is saved while playing and restored on the next start, on both the browser engines and libVLC (new get-time/get-length libVLC controls). Finished items are removed from the list and can be forgotten from the row.

Storage and safety
- Accounts and watch positions are stored in the app settings (positions capped at 400 entries); deleting an account removes its catalog cache, watch positions and panel data.
- The panel fetcher validates the address (http/https only, no credentials inside the URL authority) and never logs credentials.

## 1.15.5 — Windows release

Playlists
- New "East Asia" regional pack: channels of South Korea, Taiwan, Thailand, Hong Kong, China, Japan and Mongolia, grouped by country with Persian labels and a dedicated EPG guide. The main playlist is unchanged.

## 1.15.4 — Windows release

Playback
- One failed segment or playlist request no longer ends an HLS channel; it is tried again first.
- A channel that was playing well and loses its connection is reconnected up to three times before the app gives up. After a refused link, all mirrors get another chance.
- The audio menu lists the audio tracks of HLS channels, and starts from the channel's own default.
- Automatic quality stays automatic: it is now limited, not fixed to one level.
- `rtsp`, `rtmp`, `udp` and `rtp` links play through libVLC. An invalid link moves on to the next mirror.
- Fullscreen with libVLC covers the whole screen instead of only the window.
- Apply settings restarts the channel only when a playback setting changed.
- A finished recording no longer starts again by itself.
- Double-clicking a channel no longer restarts it.

Channel list
- The list no longer looks empty after a search or group change made while scrolled down.
- Refreshing keeps the group, the scroll position and the selected channel.
- A saved country or quality filter that the list does not have no longer hides every channel.
- Channel-number entry works for playlists without channel numbers.
- The channel details follow the channel that is opened, and "now/next" stays current.
- Favorites and recents receive the new links when their playlist changes.

Playlists, guide and backup
- `#EXTGRP` groups and single-quoted attributes are read; the address of a single HLS stream can be added as a playlist.
- Exported playlists keep the User-Agent and Referer a channel needs.
- The guide follows the active playlist, accepts programmes without an end time and `.gz` links with a query, and a slow guide server can no longer hold it forever.
- Manual guide matches are part of the backup. Playlist update totals count more than 200 changes.

Parental lock and privacy
- An active lock also covers mirrors, copying the link, opening it elsewhere, and importing a backup.
- Copied diagnostics no longer contain full stream links.

## 1.15.3 — Windows release

- Fixed the whole application freezing after libVLC failed to show a channel and playback moved on: stopping a stream now happens off the window's own thread, so a server that never answers can no longer hold it.
- A channel that libVLC opens but never plays no longer stays black for good; after the start-up timeout the next engine or mirror is tried, and an error is shown when none works.
- Late events of a previous libVLC stream are no longer taken for the current one.
- Updated the HLS engine, hls.js, from 1.5.18 to 1.7.5.

## 1.15.2 — Windows release

- Fixed Settings sections and Apply settings that did not react to the mouse: the native libVLC video window stayed on top of the page, even when it was not in use, and took every click in the player area.
- Fixed the black picture on HLS channels, which played underneath that same window.
- The libVLC picture now makes way for Settings, dialogs and menus, and returns afterwards.
- libVLC is loaded on first use instead of at every start, and ships with a plugin index so it loads faster.
- Fixed the freeze a few seconds after start-up: the TV guide is now read once, in a background thread, instead of twice on the window's own thread.
- HLS streams with a video format the browser engine cannot decode, such as MPEG-2, now move on to libVLC.
- The Windows build now starts the packaged app and checks it with real mouse input and test streams.

## 1.15.1 — Windows release

- Fixed Settings opening empty: two stray closing tags pushed the Settings view outside the visible window.
- Made the settings tiles compact and bring the chosen section into view, so its options are visible in small windows.
- Replaced the native text prompt, which Electron does not support, with an in-app dialog. Channel actions (rename, pin, hide, lock, reminder), source and profile naming, and channel-number entry work again.
- Pinned channels are now listed first, and channel numbers of favorites and recents are kept.
- Play works again after Stop or a failed attempt.
- Streams the browser engine cannot open, such as raw MPEG-TS, now fall back to the embedded libVLC engine in Auto mode.
- An active parental lock can no longer be cleared, replaced, or disabled without the PIN.
- The update check ignores test pre-releases and looks past the 10 newest releases.
- A local playlist too large for permanent storage no longer stops other settings from being saved.
- Dropped files are validated before they are added; XMLTV times without seconds are accepted; duplicate reminders with an EPG offset are prevented.
- Fixed channel-list scroll drift, the unreadable language button, two untranslated settings labels, and the missing active state on the Settings button.
- The TV guide is refreshed from the network after start-up, and Refresh EPG no longer reloads the old disk cache. An XMLTV file you imported is still kept.
- Keyboard shortcuts and channel numbers work after clicking a button, and both Pin controls share one state.
- Starting the app twice focuses the running window instead of opening a copy whose settings are not saved.
- Opening VLC reports a launch failure instead of raising an unhandled error, and the remaining main-process handlers verify the calling page.

## 1.15.0 — Windows test release

- Applied the selected Aurora settings redesign: full-width grouped section tiles above the active settings panel, teal focus/selection states, and refreshed gradient cards with theme-aware light styling.

## 1.14.9 — Windows test release

- Fixed Settings opening so its navigation and active panel paint before saved preferences and optional summaries are synchronized; large detail lists render after the settings shell is visible.
- Removed the dedicated Indian playlist from the Windows desktop catalog and clear its legacy cached playlist on upgrade. The repository's Indian playlist remains available to other clients.
- Migrates installs that last selected the retired Indian desktop pack back to the main playlist.

## 1.14.8 — Windows test release

- Prevented renderer hangs while opening large playlists by yielding between M3U parsing chunks, including primary, mirror, local-cache, local-file, and playlist-diff processing.
- Made the Settings view paint before building its data-heavy summaries and accelerated repeated channel lookups.
- Fixed the volume slider/reset-button overlap with a dedicated responsive layout track.
- Includes the 1.14.7 player/settings redesign and libVLC fullscreen and mini-player layout synchronization fix.

## 1.14.7 — Windows test release

- Reorganized the player controls so channel transport and volume have a balanced, prominent layout; less-frequent playback options now live in an accessible expandable panel grouped by purpose.
- Refined the settings inspector with a responsive section navigator, visible keyboard focus/active state, and a localized appearance preview while preserving the existing visual palette.
- Includes the libVLC fullscreen and mini-player native layout synchronization fix from 1.14.6.

## 1.14.6 — Windows test release

- Fixed libVLC fullscreen to use the native player layout API instead of fullscreening only the DOM container.
- Resyncs native libVLC video bounds after entering or leaving mini-player mode, and exits libVLC fullscreen correctly with Escape.

## 1.14.5 — Windows test release

- Added observed-buffer guidance after real playback stalls; suggestions never change buffer settings automatically.
- Added local codec-family comparison between reported HLS codecs and device-declared capabilities; no stream probing or automatic codec installation.
- Added a session-local playback summary for play time, stalls, and time by playback engine; stream URLs are not recorded.

## 1.14.4 — Windows release

- Added an explicit playback-engine preference and visible active-engine state, with bounded same-source fallback between supported engines for eligible media errors; no background stream probing is used.
- Added scheme-checked native media URLs while preserving signed query bytes and ordering, plus regression coverage for unsafe URL schemes.
- Added a versioned, bounded data-only import-adapter API for local M3U/XMLTV data and improved repository synchronization diagnostics and safety.

## 1.14.3 — Windows release

- Updated Electron to 45.8.2 and the Windows build toolchain; removed the unused Electron Packager route and applied safe overrides for vulnerable build-time archive dependencies.
- Reduced the shared brand/app PNG from 1024×1024 (783 KB) to 512×512 (207 KB) while preserving the existing Windows multi-resolution ICO.
- Changed channel artwork to `object-fit: contain` so wide/tall station marks are not cropped; lazy image decoding now keeps logo work off the initial render path.
- Includes source-scoped per-URL User-Agent, Referer and Origin settings with explicit host restrictions and a warning about local unencrypted storage and unsupported libVLC Origin.
- Added policy checks for logo dimensions, asset size, rendering behavior, and stream-header isolation.

## 1.14.2 — Windows release

- Improved repository playlist delivery with shorter bounded retries, schema-1 publication-manifest SHA-256/size/channel-count verification, strict last-good cache validation, and a cache size cap that includes the main playlist.
- Made playlist refresh transactional: the displayed catalog and active stream stay in place until a verified replacement is ready; added endpoint/revision/integrity/cache status, complete IndexedDB caching for primary and alternate playlists, and concise actionable sync errors.
- Recommendation votes now influence local programme ranking, and each personalized suggestion shows why it was selected.
- Added selectable 7/30/90-day windows to the local mirror stability trend report.
- Added a review/remove list for user-approved EPG mappings and filtered playlist change details for added, removed, or updated entries; stream URLs are never shown in the change list.
- Kept home recommendations collapsed until requested, compacted the header/player controls, removed the internal category-pill scrollbar, and expanded the About explanation.
- Added Node-based UI/button smoke tests.

## 1.13.0 — 2026-12-16

- Added local mirror quality estimates from playback startup/failure history, manually measured latency, available HLS bandwidth estimates, and buffer-mode history; mirror selection no longer launches automatic network probes. Reports explain CORS and inconclusive results.
- Added local helpful/not-helpful feedback for home suggestions with a setting to disable feedback collection.
- Added suggested EPG channel mappings for channels without IDs; each mapping requires individual user approval and no automatic mapping is applied.
- Added hidden playlist duplicate detection by EPG ID or identical source URL; suggestions never merge channels.
- Added a local mirror stability trend report with explicit limits on bandwidth/latency evidence and CORS.
- Backup exports omit recent-channel history and viewing habits by default; a separate confirmation is required to include them, including in encrypted exports.
- Added early buffering/dropped-frame warnings and richer mirror-versus-network troubleshooting.
- Added a user-confirmed cleaned-playlist export, equivalent-channel suggestions, and optional daily structural health reports.
- Added local semantic EPG topic search and taste-aware programme recommendations.
- Added password-encrypted portable backup/sync using PBKDF2 and AES-GCM; import merges user data and no cloud service is involved.

## 1.12.0 — 2026-12-16

- Added an opt-in playlist link tester with bounded concurrency, clear 404/410 and server-error reporting, and explicit inconclusive states for opaque/CORS/network results.
- Improved mirror selection by combining endpoint responsiveness with locally stored successful-start and failure history; no stream URLs are stored in playback diagnostics.
- Added local, per-profile time-of-day watch habits to recommendations, with a toggle to disable personalization.
- Added Persian/English alias and typo-tolerant search for channels and EPG programmes.
- Added EPG reminder overlap notices that name the conflicting programmes.
- Added concise troubleshooting guidance for network, media, timeout, and invalid-source playback failures.
- Added a compact personalized home panel for favorites, recent channels, and programmes starting in the next six hours.
- Added bilingual update/EPG notices and playlist quality audit reporting.

## 1.11.1 — 2026-12-16

- Enlarged the 16:9 playback stage and separated it visually from the controls.
- Removed the featured-channel hero card to reduce initial-screen clutter.
- Collapsed channel diagnostics behind an accessible disclosure, hidden on first view.
- Rendered mirror health-check results with text nodes instead of HTML interpolation.

## 1.11.0 — 2026-12-16

- Added a first-run setup wizard for language, starting playlist, and Resource Saver.
- Added Electron process CPU/RAM telemetry with rolling samples and separate idle/playback CPU averages.
- Added optional HLS adaptive quality adjustments based on dropped video frames, with gradual recovery and existing quality caps respected.
- Replaced incremental channel accumulation with a viewport-windowed list in list/compact modes; grid mode retains chunked rendering.
- Separated profile settings, language, volume, playback mode, playlists, favorites, history, and related channel data; backup import/export includes profile snapshots.
- Clarified that Audio-only mode hides video but cannot turn a video stream into a true audio-only stream.
- Made mirror health checks concurrent in batches with a shorter per-mirror timeout.
- Added local XMLTV import and compressed disk cache, used as an offline EPG fallback; remote EPG results are cached too.
- Added in-app Windows installer download progress and SHA-256 verification against the official release checksum file before explicit user-approved launch.

## 1.10.1 — 2026-12-16

- Reduced HLS live/back-buffer defaults; removed misleading 15/30-minute “disk” modes that actually retained media in RAM.
- Enabled Resource Saver by default (including for existing installs), with a bounded buffer and a 720p HLS cap; users can turn it off or choose a higher quality.
- Fixed dark/light settings selects, option menus, and accessible toggle controls for readable contrast.
- Resource Saver disables costly glass blur and perpetual live-indicator animation.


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
