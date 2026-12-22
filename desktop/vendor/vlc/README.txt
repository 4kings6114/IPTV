The VLC runtime is staged here only for a Windows build; binary files are ignored by Git.

From the desktop directory on Windows, run:

  npm run stage:vlc

The script pins VLC 3.0.24 x64, downloads the official VideoLAN ZIP, verifies its SHA-256 against the pinned VideoLAN.VLC entry in microsoft/winget-pkgs, copies libVLC, required DLLs, plugins and available license notices, then writes VLC-RUNTIME-NOTICE.txt.

If the hash/layout checks fail, the build must stop; do not disable verification or substitute an unverified runtime.
