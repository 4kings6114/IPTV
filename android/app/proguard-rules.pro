# Keep Jellyfin Media3 FFmpeg audio extension discovered via reflection by DefaultRenderersFactory.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keepclassmembers class androidx.media3.decoder.ffmpeg.** { *; }

# Keep Media3 reflection-instantiated extensions and constructors.
-keep class androidx.media3.exoplayer.hls.HlsMediaSource$Factory { <init>(androidx.media3.datasource.DataSource$Factory); }
-keep class androidx.media3.exoplayer.dash.DashMediaSource$Factory { <init>(androidx.media3.datasource.DataSource$Factory); }
-keep class androidx.media3.exoplayer.smoothstreaming.SsMediaSource$Factory { <init>(androidx.media3.datasource.DataSource$Factory); }
-keep class androidx.media3.exoplayer.rtsp.RtspMediaSource$Factory { <init>(); }
-keep class androidx.media3.datasource.rtmp.RtmpDataSource { public <init>(); }
# Ant Media's RTMP client exposes JNI native methods resolved by their Java class/method names.
-keep class io.antmedia.rtmp_client.** { *; }

# Keep Coil ImageLoaderFactory & SVG/GIF decoders so custom User-Agent / SVG logo loading survives R8.
-keep class io.github.fourkings6114.iptv.FourKingsApp { *; }
-keep class * implements coil.ImageLoaderFactory { *; }
-keep class coil.decode.** { *; }
-keep class com.caverock.androidsvg.** { *; }

# Suppress benign optional native/JVM platform warnings.
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
-dontwarn javax.annotation.**
-dontwarn java.lang.invoke.**
-dontwarn com.caverock.androidsvg.**
