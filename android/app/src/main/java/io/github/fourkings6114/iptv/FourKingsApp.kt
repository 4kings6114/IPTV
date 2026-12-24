package io.github.fourkings6114.iptv

import android.app.Application
import android.os.Build
import android.os.PowerManager
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import io.github.fourkings6114.iptv.cast.CastController
import io.github.fourkings6114.iptv.data.AppPrefs
import io.github.fourkings6114.iptv.data.IptvRepository
import io.github.fourkings6114.iptv.data.LocalDatabase
import io.github.fourkings6114.iptv.data.LogoUrlHelper
import io.github.fourkings6114.iptv.data.SmartIpv4FirstDns
import io.github.fourkings6114.iptv.data.StreamCookieJar
import io.github.fourkings6114.iptv.data.StreamHeaderPolicy
import io.github.fourkings6114.iptv.data.StreamingTrafficGuard
import io.github.fourkings6114.iptv.data.SyncWorker
import io.github.fourkings6114.iptv.data.VideoPrioritySocketFactory
import io.github.fourkings6114.iptv.data.WebDavSyncClient
import io.github.fourkings6114.iptv.dvr.StreamRecorderService
import io.github.fourkings6114.iptv.dvr.TimeshiftBufferEngine
import io.github.fourkings6114.iptv.reminder.ReminderScheduler
import io.github.fourkings6114.iptv.update.ApkUpdater
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class FourKingsApp : Application(), ImageLoaderFactory {
    lateinit var okHttpClient: OkHttpClient
        private set
    lateinit var logoHttpClient: OkHttpClient
        private set
    lateinit var streamHttpClient: OkHttpClient
        private set
    lateinit var streamCookieJar: StreamCookieJar
        private set
    lateinit var database: LocalDatabase
        private set
    lateinit var prefs: AppPrefs
        private set
    lateinit var repository: IptvRepository
        private set
    lateinit var castController: CastController
        private set
    lateinit var apkUpdater: ApkUpdater
        private set
    lateinit var webDavSync: WebDavSyncClient
        private set
    lateinit var trafficGuard: StreamingTrafficGuard
        private set

    fun isEffectiveBatterySaver(): Boolean {
        if (prefs.current.batterySaver) return true
        return runCatching {
            getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        }.getOrDefault(false)
    }

    fun acquireStreamGuard(): StreamingTrafficGuard.SessionHandle {
        val s = prefs.current
        return trafficGuard.acquire(
            enableWifiLock = s.wifiPerfLock && !isEffectiveBatterySaver(),
            throttleBackground = s.pauseBgDuringPlayback,
        )
    }

    override fun onCreate() {
        super.onCreate()
        prefs = AppPrefs(this)
        okHttpClient = OkHttpClient.Builder()
            .cache(Cache(File(cacheDir, "http_cache"), 48L * 1024 * 1024))
            .connectTimeout(16, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()

        // Dedicated HTTP client for channel logos so large EPG/M3U syncs never stall icons,
        // and host-compliant User-Agent headers prevent Wikimedia (403) / Imgur (403/429) drops.
        // Compact pool & shorter idle keepalive minimize Wi-Fi/cellular radio tail drain.
        val logoDispatcher = Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 6
        }
        logoHttpClient = OkHttpClient.Builder()
            .dispatcher(logoDispatcher)
            .connectionPool(ConnectionPool(8, 45, TimeUnit.SECONDS))
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .callTimeout(14, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val orig = chain.request()
                val host = orig.url.host
                val req = orig.newBuilder()
                    .header("User-Agent", LogoUrlHelper.userAgentForHost(host))
                    .header("Accept", LogoUrlHelper.ACCEPT_IMAGE)
                    .removeHeader("Referer")
                    .removeHeader("Origin")
                    .build()
                // Do not sleep an OkHttp worker or immediately repeat a rate-limited request.
                // Let the image layer display its fallback; a later load can retry normally.
                chain.proceed(req)
            }
            .build()

        streamCookieJar = StreamCookieJar()
        val streamDispatcher = Dispatcher().apply {
            maxRequests = 24
            maxRequestsPerHost = 6
        }
        streamHttpClient = OkHttpClient.Builder()
            .dispatcher(streamDispatcher)
            .connectionPool(ConnectionPool(6, 60, TimeUnit.SECONDS))
            .socketFactory(
                VideoPrioritySocketFactory(
                    isDscpEnabled = { prefs.current.dscpVideoPriority },
                    receiveBufferBytes = VideoPrioritySocketFactory.DEFAULT_RCVBUF_BYTES,
                )
            )
            .dns(SmartIpv4FirstDns(isPreferIpv4 = { prefs.current.preferIpv4 }))
            .cookieJar(streamCookieJar)
            .addInterceptor(StreamHeaderPolicy.scopeTagInterceptor())
            .addNetworkInterceptor(StreamHeaderPolicy.credentialScopeInterceptor())
            .connectTimeout(18, TimeUnit.SECONDS)
            .readTimeout(32, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()

        trafficGuard = StreamingTrafficGuard(this, logoDispatcher)
        database = LocalDatabase(this)
        repository = IptvRepository(okHttpClient, database, filesDir, prefs)
        castController = CastController(this, okHttpClient)
        apkUpdater = ApkUpdater(this, okHttpClient)
        webDavSync = WebDavSyncClient(okHttpClient)

        // Register singleton Coil factory eagerly so release builds always pick up SVG/GIF + custom UA.
        Coil.setImageLoader(this)

        ReminderScheduler.ensureNotificationChannel(this)
        StreamRecorderService.ensureNotificationChannel(this)
        SyncWorker.ensureUpdateNotificationChannel(this)
        SyncWorker.schedule(this, prefs.current.autoRefreshHours, unmeteredOnly = prefs.current.mobileDataSaver)

        // Load cached self-hosted logo mirror manifest & defer disk cleanup off the main thread.
        Thread({
            runCatching { repository.hydrateCachedLogoManifest() }
            runCatching { apkUpdater.cleanupOldApks() }
            runCatching { TimeshiftBufferEngine.cleanupStaleFiles(this) }
        }, "fk-startup-cleanup").apply {
            isDaemon = true
            start()
        }
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient(logoHttpClient)
            .components {
                add(SvgDecoder.Factory())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.18)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "logo_cache"))
                    .maxSizeBytes(120L * 1024 * 1024)
                    .build()
            }
            .allowRgb565(true)
            .crossfade(120)
            .respectCacheHeaders(false)
            .build()

    fun clearLogoCache() {
        LogoUrlHelper.clearFailureCooldowns()
        val loader = Coil.imageLoader(this)
        loader.memoryCache?.clear()
        Thread({
            runCatching { loader.diskCache?.clear() }
        }, "fk-clear-logo-cache").apply {
            isDaemon = true
            start()
        }
    }
}
