# 4Kings TV - Windows WPF (MVP)

This folder contains the **native Windows IPTV desktop app** built with **C# / .NET 8 / WPF / LibVLCSharp**.

## Current features (v0.61.0)
- **Windows installer (Setup EXE)** via Inno Setup (plus portable ZIP release asset)
- **LibVLC runtime fix**: publish is folder-based (not single-file) so the `libvlc/` native runtime is shipped next to the app (fixes “Player engine is not ready” / no-video playback on single-file builds); startup also probes common libvlc paths and logs detailed init diagnostics
- **Soft Minimal UI redesign pass** (sample-05 direction): redesigned sidebar/channels/player layout, polished Now Watching hero (logo + cleaner badges/metadata), live playback state badge/overlay (connecting/buffering/playing/reconnecting/error/paused), channel cards with logos + currently-playing highlight, clearer volume/mute UX, channel-list empty states, cleaner cards/spacing/controls/settings sections
- **Cleaner player layout (v0.59.0+)**: true fullscreen (video-only, hides header/controls/info panels), visible Exit/Back overlay button in fullscreen/compact mode (fixes hidden back control), decluttered controls (primary row + collapsible More controls), scrollable playback info panel with collapsible Audio/Subtitles and EPG Guide sections to give video more space
- **Performance/responsiveness (v0.60.0)**: debounced channel switching, non-blocking VLC event callbacks (prevents UI deadlock/Not Responding), background media dispose, lighter logo loading, async logo decode with in-memory cache (`IsAsync` binding + frozen bitmaps), ListBox virtualization/pixel scrolling for smoother channel browsing
- **Hang/lag fixes (v0.60.0+)**: throttle rapid Prev/Next channel navigation, limit concurrent logo downloads (prevents threadpool starvation during fast scrolling), debounce search input, and avoid repeated radio-toggle restarts
- **Persian/English UI (v0.61.0)**: language switch (English/فارسی) with RTL layout for Persian and localized main UI labels
- **Curated categories (v0.61.0)**: vertical category list with photo-style names (All Channels / Persian TV / Persian Music / Persian Movies & Series / News Persian / News English & Others) and no generic extra category clutter
- **Playback continuity (v0.61.0)**: switching categories no longer restarts/stops the currently playing stream
- **Faster failover + anti-lag (v0.61.0)**: shorter timeout when alternate mirrors exist, faster default failover delay, larger default network cache, and VLC reconnect/clock options for weak/unstable internet
- **Stability (v0.59.0+)**: global UI exception handler (logs to `app.log` and prevents hard crash), defensive settings handlers, safer async UI event handling
- **Radio mode (v0.59.0+)**: audio-only playback toggle for weak internet / radio-style listening (disables video decoding and restarts stream with `:no-video`); toggling off restarts stream with video enabled
- **Resume behavior (v0.59.0)**: Play resumes paused playback instantly instead of reopening the stream
- **UI declutter (v0.60.0)**: custom playlist source URL/path hidden by default inside an expander (main repo playlist stays built in)
- **Repo categories/discovery (v0.59.0)**: expanded built-in categories/profiles and automatic GitHub repo category discovery (picks up new `.m3u` categories such as Persian/English news when added to the repo)
- **Repo read optimization (v0.59.0)**: playlist fetch uses HTTP conditional requests (ETag/If-Modified-Since + local cache metadata) so unchanged playlists/EPG sources are revalidated quickly
- **Stability/diagnostics**: in-app recent log + `app.log`, richer diagnostics (includes recent log), cancelable playlist loading (`Reload` becomes `Cancel load`), clearer playback opening/recovery logging
- **Playback resilience / error insights**: connect/buffer watchdog timeout (uses load/connect timeout), clearer classified load/EPG/playback errors (timeout/DNS/connection/HTTP/TLS), per-channel failed-state badge + last error details, `Errors` filter, `Hide failed` toggle (persisted), `Healthy first` sort, clear all/filtered channel errors, copy failed channels, and quick retry from selected failed channel
- **Channel actions**: right-click channel menu (Play / Toggle favorite / Copy stream URL / Copy channel details / Open in VLC / Clear channel error), quick Open in VLC / Copy details buttons
- **Diagnostics/logging**: in-app recent log + `app.log`, VLC warning/error logs captured for playback troubleshooting, explicit player-init/play diagnostics, richer diagnostics copy
- **EPG**: multi-source XMLTV EPG with local cache, Now/Next + guide, guide filter (title/description) + jump-to-now, selected-program details/description panel, clearer no-match/no-current-data status with match debug, Copy EPG debug action, scheduled auto-refresh (stale > 6h) with auto-retry backoff on failure, Now-program labels on channel cards, improved channel-name matching, EPG match debug in diagnostics/copy-details
- **Playlist management**: save/load/delete custom playlists, default main playlist URL prefill, edit selected saved playlist, `Paste + load` from clipboard, drag-drop `.m3u/.m3u8` files (or dropped URL text), normalized M3U source input (trim/quotes/`www.`/`file://`), `Test source` (check URL/file and detect channel count/preview/EPG hint without replacing current list), M3U `url-tvg`/`x-tvg-url` EPG hint detection (auto-applies when EPG is empty/default), clearer invalid-source/no-channels error messages, clear recent/favorites, copy/export filtered channels as M3U, last playlist load status in UI, automatic last-successful playlist backup + manual/auto load-backup recovery
- **Playback controls polish**: aspect ratio selector (Default/16:9/4:3/1:1/21:9/Fill, persisted), playback speed control (persisted), snapshot capture to Pictures, audio/subtitle track selection, audio/subtitle delay controls (persisted), clearer buffering/reconnecting status details, `Ctrl+Up/Down` and mouse-wheel volume control, fullscreen/compact mode hint overlay
- **Filter/navigation UX**: active `All/Favorites/Recent/Errors` filter highlighting with counts, active filter summary, `Enter` to play selected channel, `Ctrl+F` to focus search, `Prev ch`/`Next ch`/`Next healthy` buttons and `Ctrl+Left/Right` to switch channels
- **Channel list polish**: clearer selected/playing card highlight, preserved selection during filter/search rebuild, auto-scroll to selected channel, channel/group counts
- **Playlist loading fix**: manual playlist loads reset stale filters (group/favorites/recent) to avoid empty results; M3U parser strips UTF-8 BOM
- Playlist pack selector with expanded repo categories/profiles (Main, Persian, Movies, Sports, News, Music, Kids, Gaming, Indian, profiles, and auto-discovered repo `.m3u` categories)
- **Custom playlist source**: load M3U from URL or local file
- **Saved custom playlists**: save/name/delete/reload custom sources
- Loads M3U playlists from the repo's GitHub raw URLs
- **Local playlist cache fallback** (uses last cached playlist when network fetch fails)
- Channel search + **group filter** + **sort** (Default / Name / GroupName) + modes (**All / Favorites / Recent**)
- **EPG (XMLTV / .xml.gz, multi-source)**:
  - multiple EPG URLs (one per line)
  - local EPG cache (reused when fresh; refresh forces download)
  - Now/Next display for selected channel with local time and progress %
  - **EPG guide list** for selected channel (now/upcoming programs)
  - improved best-effort channel matching (tvg-id + normalized name variants)
- Video playback via LibVLCSharp (HLS/stream playback)
- Player controls: Play, Pause, Stop, Retry, Reconnect, Next mirror, Compact, Fullscreen, Copy URL, Copy diagnostics, Mute, Volume
- Live stream info (resolution/fps/state) and periodic UI refresh for playback/EPG progress
- Double-click channel to play; double-click video area to toggle fullscreen
- **Compact mode** and **Fullscreen** mode (ESC exits fullscreen/compact)
- **Always on top** option
- **Automatic mirror failover** when a stream errors/ends (configurable), with last failover action recorded in diagnostics
- **Auto-reconnect with backoff** when mirrors are exhausted/single-mirror streams fail (configurable max attempts)
- **Optional auto-skip** to next healthy channel when a channel exhausts failover/reconnect attempts, plus manual `Next healthy` navigation
- **Favorites** and **Recent channels** (saved locally)
- **Advanced settings**: auto-play last channel, auto-failover, auto-skip failed channels, always-on-top, network caching, failover delay, max reconnect attempts, playlist load timeout, User-Agent, EPG URLs
- **Settings persistence** (last source/channel/group/sort, custom playlists, volume, mute, filters, layout/playback/network settings, EPG URLs)
- Channel logo preview (sidebar + hero)
- Playback status summary (mode/mirror/volume/source) and last error display
- **Keyboard shortcuts**: Space (play/pause), F (fullscreen), M (mute), N (next mirror), R (reconnect), Ctrl+Left/Right (previous/next channel), Esc (exit fullscreen/compact)
- **Export / Import settings** (JSON)
- Buttons to open settings folder and clear playlist cache

## Build locally (Windows)
```powershell
cd desktop-wpf/4KingsTvWpf
dotnet restore
dotnet build -c Release
dotnet run -c Release
```

## Publish (Windows, folder/self-contained)
```powershell
cd desktop-wpf/4KingsTvWpf
dotnet publish -c Release -r win-x64 --self-contained true `
  /p:Version=0.58.0 `
  -o ../../out-wpf
```

Output will be under `out-wpf/` (a folder containing `4KingsTV-WPF.exe`, .NET DLLs, and the `libvlc/` native runtime folder).

> Important: do **not** use `PublishSingleFile` for this app. LibVLCSharp/VideoLAN.LibVLC.Windows needs the `libvlc/` native folder on disk; single-file publish can prevent LibVLC from loading (player engine not ready / no video).

## Local files
- Settings/state: `%AppData%\4KingsTV-WPF\state.json`
- Playlist cache: `%AppData%\4KingsTV-WPF\cache\*.m3u`
- EPG cache: `%AppData%\4KingsTV-WPF\cache\epg\*`

## Release assets (GitHub Actions)
- `4KingsTV-WPF-Setup-<version>.exe` (Windows installer, Inno Setup)
- `4KingsTV-WPF-<version>-win-x64.zip` (portable, self-contained folder — extract and run `4KingsTV-WPF.exe`)
- `SHA256SUMS.txt`

## Notes
- Portable ZIP: extract the full ZIP (keep `libvlc/` folder next to `4KingsTV-WPF.exe`) then run `4KingsTV-WPF.exe`.
- WPF is Windows-only, so build/publish must run on Windows (or GitHub Actions `windows-latest`).
- EPG matching is best-effort (tvg-id / name normalization). Multiple sources are merged; failed sources are skipped with warnings.
- This is an MVP. Next planned steps: full EPG guide (day/grid view), reconnect diagnostics, more UI polish, and more player controls.
