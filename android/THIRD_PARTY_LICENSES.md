# Third-Party Open-Source Licenses (`android/`)

- **AndroidX / Jetpack Compose / Material 3 / Media3 (ExoPlayer, UI, Session) / WorkManager** (+ **MediaRouter** in `standard` flavor only): Apache License 2.0
- **Jellyfin Media3 FFmpeg Decoder (`org.jellyfin.media3:media3-ffmpeg-decoder`)**: GNU General Public License v3.0 (GPL-3.0) — built from `https://github.com/jellyfin/jellyfin-androidx-media`
- **Google Play Services Cast Framework (`com.google.android.gms:play-services-cast-framework`, `standard` flavor only; excluded from the FOSS flavor)**: Android Software Development Kit License Agreement (Google APIs)
- **VideoLAN LibVLC (`org.videolan.android:libvlc-all:3.7.8` in official CI/release builds; opt-in for local builds)**: VideoLAN's [`libvlc-3.7.8` publishing metadata](https://github.com/videolan/vlc-android/blob/libvlc-3.7.8/buildsystem/publish.gradle) declares LGPL-2.1 for the Android `libvlcjni` artifact. The license text is in [`licenses/LGPL-2.1.txt`](licenses/LGPL-2.1.txt). The exact Maven AAR's notices and bundled native components still require review before redistribution; see [the integration guide](LIBVLC_OPTIONAL_INTEGRATION.md).
- **OkHttp (`com.squareup.okhttp3:okhttp`)**: Apache License 2.0
- **Coil (`io.coil-kt:coil-compose`, `coil-svg`, `coil-gif`)**: Apache License 2.0 (includes transitive **AndroidSVG**, Apache License 2.0)
- **Vazirmatn Font (`res/font/vazirmatn_*.ttf`)**: SIL Open Font License 1.1 (OFL-1.1) — `https://github.com/rastikerdar/vazirmatn`
