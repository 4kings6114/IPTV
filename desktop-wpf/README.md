# 4Kings TV - Windows WPF (MVP scaffold)

This folder contains the **WPF (.NET 8) Windows desktop** version roadmap implementation (Phase 0/1 starter).

## Stack
- C# / .NET 8
- WPF
- LibVLCSharp (`LibVLCSharp.WPF` + `VideoLAN.LibVLC.Windows`)

## Current MVP scaffold
- Soft Minimal dark UI shell
- Playlist pack selector (main/persian/movies/sports/news/music)
- M3U loader (from GitHub raw URLs)
- Channel search/filter
- Video playback via LibVLCSharp
- Basic controls (Play/Pause/Stop/Mute/Volume/Next mirror)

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
dotnet publish -c Release -r win-x64 --self-contained true /p:PublishSingleFile=true /p:IncludeNativeLibrariesForSelfExtract=true
```

Output will be under `bin/Release/net8.0-windows/win-x64/publish/`.

## Notes
- WPF is Windows-only, so build/publish must run on Windows (or GitHub Actions `windows-latest`).
- This is a Phase 0/1 MVP scaffold; next steps are favorites/recent, better failover, EPG, settings persistence, and release packaging.
