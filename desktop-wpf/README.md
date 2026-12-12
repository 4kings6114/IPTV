# 4Kings TV - Windows WPF (MVP)

This folder contains the **native Windows IPTV desktop app** built with **C# / .NET 8 / WPF / LibVLCSharp**.

## Current features (v0.9.0)
- **Soft Minimal UI redesign pass** (sample-05 direction): redesigned sidebar/channels/player layout, Now Watching hero block, cleaner cards/spacing/controls/settings sections
- Playlist pack selector (Main, Persian, Movies, Sports, News, Music)
- **Custom playlist source**: load M3U from URL or local file
- **Saved custom playlists**: save/name/delete/reload custom sources
- Loads M3U playlists from the repo's GitHub raw URLs
- **Local playlist cache fallback** (uses last cached playlist when network fetch fails)
- Channel search + **group filter** + **sort** (Default / Name / GroupName) + modes (**All / Favorites / Recent**)
- **Basic EPG (XMLTV / .xml.gz)**: loads EPG in background and shows Now/Next for the selected channel (configurable EPG URL + Refresh EPG)
- Video playback via LibVLCSharp (HLS/stream playback)
- Player controls: Play, Pause, Stop, Retry, Next mirror, Compact, Fullscreen, Copy URL, Copy diagnostics, Mute, Volume
- Double-click channel to play; double-click video area to toggle fullscreen
- **Compact mode** and **Fullscreen** mode (ESC exits fullscreen/compact)
- **Always on top** option
- **Automatic mirror failover** when a stream errors/ends (configurable)
- **Favorites** and **Recent channels** (saved locally)
- **Advanced settings**: auto-play last channel, auto-failover, always-on-top, network caching, failover delay, playlist load timeout, User-Agent, EPG URL
- **Settings persistence** (last source/channel/group/sort, custom playlists, volume, mute, filters, layout/playback/network settings, EPG URL)
- Channel logo preview (sidebar + hero)
- Playback status summary (mode/mirror/volume/source) and last error display
- Buttons to open settings folder and clear playlist cache

## Build locally (Windows)
```powershell
cd desktop-wpf/4KingsTvWpf
dotnet restore
dotnet build -c Release
dotnet run -c Release
```

## Publish EXE (Windows)
```powershell
cd desktop-wpf/4KingsTvWpf
dotnet publish -c Release -r win-x64 --self-contained true `
  /p:PublishSingleFile=true `
  /p:IncludeNativeLibrariesForSelfExtract=true `
  /p:EnableCompressionInSingleFile=true
```

Output will be under `bin/Release/net8.0-windows/win-x64/publish/`.

## Local files
- Settings/state: `%AppData%\4KingsTV-WPF\state.json`
- Playlist cache: `%AppData%\4KingsTV-WPF\cache\*.m3u`

## Notes
- WPF is Windows-only, so build/publish must run on Windows (or GitHub Actions `windows-latest`).
- EPG matching is best-effort (tvg-id / name normalization) and currently uses one configured XMLTV source at a time.
- This is an MVP. Next planned steps: richer EPG guide view, reconnect diagnostics, more UI polish, installer packaging, and more player controls.
