# Keep Jellyfin Media3 FFmpeg audio extension discovered via reflection by DefaultRenderersFactory.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keepclassmembers class androidx.media3.decoder.ffmpeg.** { *; }

# Keep Media3 reflection-instantiated extensions and constructors.
-keep class androidx.media3.exoplayer.hls.HlsMediaSource$Factory { <init>(androidx.media3.datasource.DataSource$Factory); }
-keep class androidx.media3.exoplayer.dash.DashMediaSource$Factory { <init>(androidx.media3.datasource.DataSource$Factory); }
-keep class androidx.media3.exoplayer.smoothstreaming.SsMediaSource$Factory { <init>(androidx.media3.datasource.DataSource$Factory); }
-keep class androidx.media3.exoplayer.rtsp.RtspMediaSource$Factory { <init>(); }

# Keep Google Cast OptionsProvider discovered via manifest meta-data reflection.
-keep class io.github.fourkings6114.iptv.cast.CastOptionsProvider { *; }

# Suppress benign optional native/JVM platform warnings.
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
-dontwarn javax.annotation.**
-dontwarn java.lang.invoke.**
