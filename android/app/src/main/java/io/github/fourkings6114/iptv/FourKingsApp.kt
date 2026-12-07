package io.github.fourkings6114.iptv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import io.github.fourkings6114.iptv.data.AppPrefs
import io.github.fourkings6114.iptv.data.IptvRepository
import io.github.fourkings6114.iptv.data.LocalDatabase
import io.github.fourkings6114.iptv.data.SyncWorker
import io.github.fourkings6114.iptv.reminder.ReminderScheduler
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class FourKingsApp : Application(), ImageLoaderFactory {
    lateinit var okHttpClient: OkHttpClient
        private set
    lateinit var streamHttpClient: OkHttpClient
        private set
    lateinit var database: LocalDatabase
        private set
    lateinit var prefs: AppPrefs
        private set
    lateinit var repository: IptvRepository
        private set

    override fun onCreate() {
        super.onCreate()
        okHttpClient = OkHttpClient.Builder()
            .cache(Cache(File(cacheDir, "http_cache"), 48L * 1024 * 1024))
            .connectTimeout(18, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()

        streamHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()

        database = LocalDatabase(this)
        prefs = AppPrefs(this)
        repository = IptvRepository(okHttpClient, database)

        ReminderScheduler.ensureNotificationChannel(this)
        SyncWorker.schedule(this, prefs.current.autoRefreshHours)
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient(okHttpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.22)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "logo_cache"))
                    .maxSizeBytes(120L * 1024 * 1024)
                    .build()
            }
            .crossfade(true)
            .respectCacheHeaders(false)
            .build()
}
