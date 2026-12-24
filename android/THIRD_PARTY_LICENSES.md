# Third-Party Open-Source Licenses (`android/`)

- **AndroidX / Jetpack Compose / Material 3 / Media3 (ExoPlayer, UI, Session) / WorkManager** (+ **MediaRouter** in `standard` flavor only): Apache License 2.0
- **Jellyfin Media3 FFmpeg Decoder (`org.jellyfin.media3:media3-ffmpeg-decoder`)**: GNU General Public License v3.0 (GPL-3.0) — built from `https://github.com/jellyfin/jellyfin-androidx-media`
- **Google Play Services Cast Framework (`com.google.android.gms:play-services-cast-framework`, `standard` flavor ONLY — excluded from pure GPL-3.0 `foss` flavor)**: Android Software Development Kit License Agreement (Google APIs)
- **VideoLAN LibVLC engine (`org.videolan.android:libvlc-all`, bundled by default from Maven Central; a local `android/app/libs/libvlc-all.aar` takes precedence, disable with `-PlibVlcEnabled=false`)**: VideoLAN identifies the LibVLC engine as LGPL-2.1; verify the exact selected artifact's included license notices and redistribution terms before distributing a build that contains it. See [the integration guide](LIBVLC_OPTIONAL_INTEGRATION.md).
- **OkHttp (`com.squareup.okhttp3:okhttp`)**: Apache License 2.0
- **Coil (`io.coil-kt:coil-compose`, `coil-svg`, `coil-gif`)**: Apache License 2.0 (includes transitive **AndroidSVG**, Apache License 2.0)
- **Vazirmatn Font (`res/font/vazirmatn_*.ttf`)**: SIL Open Font License 1.1 (OFL-1.1) — `https://github.com/rastikerdar/vazirmatn`
