# 4Kings TV - Windows WPF (MVP)

This folder contains the **native Windows IPTV desktop app** built with **C# / .NET 8 / WPF / LibVLCSharp**.

## Current features (v0.4.0)
- Soft Minimal dark UI (sidebar + channel list + player)
- Playlist pack selector (Main, Persian, Movies, Sports, News, Music)
- **Custom playlist source**: load M3U from URL or local file
- Loads M3U playlists from the repo's GitHub raw URLs
- **Local playlist cache fallback** (uses last cached playlist when network fetch fails)
- Channel search + **group filter** + filter modes (**All / Favorites / Recent**)
- Video playback via LibVLCSharp (HLS/stream playback)
- Player controls: Play, Pause, Stop, Retry, Next mirror, Mute, Volume
- Double-click channel to play
- **Automatic mirror failover** when a stream errors/ends (can be disabled in settings)
- **Favorites** and **Recent channels** (saved locally)
- **Settings persistence** (last source/channel/group, volume, mute, filter mode, auto-play, auto-failover, network caching)
- Channel logo preview (when available)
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
- This is an MVP. Next planned steps: better reconnect/buffering UX, EPG, UI polish, installer packaging, and more player/network options.
