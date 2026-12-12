# 4Kings TV - Windows WPF (MVP)

This folder contains the **native Windows IPTV desktop app** built with **C# / .NET 8 / WPF / LibVLCSharp**.

## Current features (v0.2.0)
- Soft Minimal dark UI (sidebar + channel list + player)
- Playlist pack selector (Main, Persian, Movies, Sports, News, Music)
- Loads M3U playlists from the repo's GitHub raw URLs
- Channel search and filter modes: **All / Favorites / Recent**
- Video playback via LibVLCSharp (HLS/stream playback)
- Player controls: Play, Pause, Stop, Mute, Volume, Next mirror
- **Automatic mirror failover** when a stream errors/ends
- **Favorites** (saved locally)
- **Recent channels** (saved locally)
- **Settings persistence** (last playlist, last channel, volume, mute, filter mode)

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

## Local settings file
Saved at:

`%AppData%\4KingsTV-WPF\state.json`

## Notes
- WPF is Windows-only, so build/publish must run on Windows (or GitHub Actions `windows-latest`).
- This is an MVP. Next planned steps: better EPG, stronger error handling/reconnect, playlist caching, installer polish, and UI redesign parity with the selected Soft Minimal sample.
