# Android TV vs Windows (Electron Desktop) — Feature Comparison (code audit)

Audit date: 2026-12-10 (repo `4kings6114/IPTV`, branch `arena/59866359-iptv`)
Sources inspected:
- Android: `android/app/src/main/AndroidManifest.xml`, `data/AppPrefs.kt`, `data/Models.kt`, `ui/MainViewModel.kt`, `ui/player/PlayerActivity.kt` (symbols), `ui/i18n/Strings.kt`, `ui/screens/*`, `ui/components/*`, `dvr/*`, `reminder/*`, `cast/*`, `tv/*`, `README.fa.md`, `TECHNICAL_REVIEW.fa.md`
- Windows: `desktop/main.js`, `desktop/preload.js`, `desktop/renderer/index.html`, `desktop/renderer/app.js`, `desktop/renderer/styles.css`

Legend: ✅ Present | ⚠️ Partial | ❌ Missing | N/A Not applicable to Windows desktop

| Area | Feature (Android TV/app) | Android (this repo) | Windows (current v1.5.0) | v1.6.0 action |
|---|---|---:|---:|---|
| Platform/runtime | Native Android app (mobile/tablet/Android TV) | ✅ Kotlin + Compose + Media3/ExoPlayer | ⚠️ Electron + HTML5/HLS.js (Windows desktop app) | Keep Electron; implement equivalent UX/features |
| Install/update | Installable APK, in-app APK updater (SHA256 verify, arch-aware, signature/package verify) | ✅ | ⚠️ Installable EXE + "check update/open release" only | Keep Windows release flow; add in-app update check metadata + download/open + version compare (no Android APK logic) |
| Launchers | Leanback launcher + mobile launcher + deep link `fourkingstv://play` | ✅ | ⚠️ Desktop app/shortcut only | Add command-line/deep-link arg handling (`fourkingstv://`/channel key) where feasible |
| Language/i18n | Persian (RTL) / English (LTR), localized strings | ✅ | ✅ fa/en + RTL/LTR | Keep; extend to new features |
| Theme/UI | True OLED dark UI, accent presets (16), font scale (88-152%) | ✅ | ⚠️ Dark themes + accent presets + font sizes (not Android-identical set) | Add Android-like font-scale options (incl. large/XL range) and richer accent/theme parity |
| Home | Minimal home: continue watching, favorites row, quick playlist tiles, recent | ✅ HomeScreen | ⚠️ Basic home cards/sections (not full parity) | Add/align continue-watching card + pinned/favorites row + recent row + quick pack tiles |
| Channel browsing | Channel list/grid/compact views, group filters, country/quality filters, search | ✅ (list/grid/compact, filters) | ⚠️ List + groups + search + sort; no grid/compact/country filter | Add grid/compact view, country filter, quality filter, only-with-EPG/only-with-backup filters |
| Search | Persian/Latin normalized search, custom name search | ✅ | ⚠️ Basic search (local normalize) + voice search EN | Improve normalized search (fa/en, custom names) and keep voice search |
| Voice search | Voice search (Android speech), English query behavior in player search | ✅ | ⚠️ Web Speech API (en-US), depends on runtime | Keep + harden errors; add explicit mic/status diagnostics |
| Channel metadata | Channel number, quality, group, logo, source count, geo/health badges | ✅ | ⚠️ number/logo/group/quality/mirrors shown; no health/geo badges | Add health status, geo-blocked marker, hidden/pin/lock indicators |
| Playback engine | ExoPlayer/Media3, FFmpeg audio mode, smart failover, reconnect, weak-network policy | ✅ | ⚠️ HTML5 video + HLS.js, failover/watchdog | Keep; add smarter mirror scoring, reconnect policy, weak-network mode, quality cap |
| Quality/audio/subtitles | ABR quality cap, audio track, subtitle track/style/size/delay, preferred audio/sub lang | ✅ | ⚠️ quality/audio select, no subtitle controls/prefs | Add subtitle track/style/size/delay and preferred audio/subtitle language settings |
| Player controls | Play/pause/seek, prev/next channel, CH+/CH-, numeric channel jump, aspect, zoom | ✅ | ⚠️ prev/next/play/stop/seek basics, aspect/zoom; no numeric channel jump/CH OSD | Add channel number jump + on-screen CH input/OSD + remote-friendly shortcuts |
| Player tools | Audio-only, boost/loudness (Android), brightness/volume gestures, lock, sleep timer, stats HUD | ✅ | ⚠️ audio-only, sleep timer, stats, volume; no boost/lock/gestures HUD | Add audio-only toggle parity, lock controls, brightness-like overlay not applicable; add volume boost where possible, stats HUD |
| Multi-view | 2x/4x multi-view, slot focus audio, swap/open fullscreen, saved layout | ✅ MultiViewActivity | ❌ Removed from Windows desktop by request; single-player playback only | Keep the single-player experience simple and reliable |
| PiP/floating | Native PiP + floating overlay service + draggable/resizable | ✅ | ⚠️ Browser PiP + mini/always-on-top window | Improve mini-player/PiP controls and restore flow; true Android overlay N/A |
| EPG | XMLTV EPG, now/next, full guide grid/timeline, reminders, catchup, EPG offset | ✅ | ⚠️ Basic now/next only | Add EPG guide view (timeline/list), EPG offset, reminder markers, catchup badge/open when URL exists |
| DVR/Timeshift | Live recording, scheduled recording, timeshift, recordings library | ✅ | ❌ | Add Windows-adapted recording (stream record to file) + scheduled recording list (best-effort while app running) + timeshift buffer (feasible limited) |
| Favorites/library | Favorites, custom folders, pinned channels, reorder, rename, hide/unhide | ✅ | ⚠️ favorites/recent/hide/pin basics (partial) | Add folders/tags, pin/reorder, rename channel, hidden manager, pinned home row |
| Favorites transfer (Android ↔ Windows) | Shared favorites-only JSON (`4kings-tv-favorites` schema 1): export on either device, import merges (never replaces) | ✅ Settings → Privacy → «خروجی مشترک علاقه‌مندی‌ها»; import via «بازیابی JSON» | ✅ Settings → Data → «خروجی علاقه‌مندی‌ها JSON (اندروید)»; import via «ورود JSON» | Shared format shipped; keep schema backward-compatible |
| Parental/Kids | PIN lock, locked groups/folders/channels, kids mode | ✅ | ❌ | Add local parental PIN, lock groups/channels, kids mode filter/profile |
| Reminders/alerts | Program reminders, keyword alerts, notifications | ✅ | ❌ | Add in-app reminders/keyword alerts + desktop notifications (Windows) |
| Profiles/sync | Multi profiles, WebDAV backup sync, JSON backup import/export (v6) | ✅ | ⚠️ export/import basic JSON | Add local profiles, backup schema upgrade, WebDAV sync (optional) |
| Custom sources | Add M3U URL/local file, optional XMLTV, rename/reorder/delete | ✅ | ⚠️ add URL/file, list/delete basic | Add rename/reorder, XMLTV URL per source, source metadata |
| Network diagnostics | DNS/TLS/CDN/IPv4/IPv6/VPN/TTFF/QoS, per-host stats | ✅ | ⚠️ basic diagnostics text/logs | Add diagnostics panel: endpoint checks, HLS errors, TTFF, mirror latency/history |
| Health/Geo | Mirror health check, geo-block detection, hide geo-blocked | ✅ | ⚠️ mirror health check basic; no geo classification/filter | Add geo-block/error classification, hide-geo filter, health badges |
| Android TV integration | TV Input Framework, Home channels publishing, remote keys, D-pad focus loop | ✅ | N/A/⚠️ | N/A for TIF/Home channels; add keyboard/remote-friendly navigation, CH+/-, number input, focus-visible controls |
| Cast | Google Cast + DLNA + external cast | ✅ (standard/foss split) | ❌ | Add "open in VLC/external player" already exists; add DLNA/cast best-effort only if feasible (not guaranteed) |
| Widgets/notifications | Home widget, update/reminder notifications, media session | ✅ | ⚠️ tray/media session partial OS integration | Add tray actions + desktop notifications for reminders/update; widgets N/A |
| Data/cache | Cache clear, local DB, logo cache, backup/restore | ✅ | ⚠️ local storage/cache clear basic | Add structured local store, cache controls, backup/import/export v2 schema |

## Porting priority (this pass)
1. **Core parity (feasible now):** grid/compact view, country/quality/EPG/backup/geo filters, channel number jump + CH+/-, rename/hide/pin management, EPG guide panel (timeline/list) + EPG offset + reminder local notifications, subtitle/audio prefs, max quality cap, weak-network/battery-saver toggles, diagnostics/QoS.
2. **Windows-adapted equivalents:** desktop notifications (reminders/update), local profiles, improved backup/import, recording (best-effort) / open record folder.
3. **Not 1:1 portable:** Android TV Input Framework, Leanback launcher, home screen widget, Google Cast SDK internals, Android foreground services, APK updater/signature verification, exact ExoPlayer behavior.
