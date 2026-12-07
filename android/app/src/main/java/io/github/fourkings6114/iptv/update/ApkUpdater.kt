package io.github.fourkings6114.iptv.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import io.github.fourkings6114.iptv.data.BuildSummaryParser
import io.github.fourkings6114.iptv.data.IptvRepository
import io.github.fourkings6114.iptv.data.UpdateDownloadPhase
import io.github.fourkings6114.iptv.data.UpdateDownloadState
import io.github.fourkings6114.iptv.data.UpdateInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * In-app APK updater backed by FileProvider:
 * - Downloads the ABI-matched release APK from GitHub Releases over HTTPS with live progress.
 * - Verifies SHA-256 against the release's SHA256SUMS.txt when available (rejects mismatched files).
 * - Checks `canRequestPackageInstalls()` on Android 8+ and hands off to the system installer.
 */
class ApkUpdater(
    private val appContext: Context,
    private val httpClient: OkHttpClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    private val _state = MutableStateFlow(UpdateDownloadState())
    val state: StateFlow<UpdateDownloadState> = _state.asStateFlow()

    private fun updatesDir(): File = File(appContext.cacheDir, "updates").apply { mkdirs() }

    fun cleanupOldApks() {
        runCatching {
            val dir = File(appContext.cacheDir, "updates")
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { f ->
                    if (f.name.endsWith(".apk") || f.name.endsWith(".part")) f.delete()
                }
            }
        }
    }

    fun startDownloadAndVerify(info: UpdateInfo, onReadyToInstall: (File) -> Unit) {
        val url = info.apkDownloadUrl ?: return
        if (!url.startsWith("https://")) return
        activeJob?.cancel()
        activeJob = scope.launch {
            val safeName = info.apkFileName
                .ifBlank { url.substringAfterLast('/').substringBefore('?') }
                .replace(SAFE_APK_NAME_RE, "_")
                .let { if (it.endsWith(".apk")) it else "4kings-tv-${info.versionName}.apk" }

            val target = File(updatesDir(), safeName)
            val part = File(updatesDir(), "$safeName.part")
            try {
                cleanupOldApks()
                _state.value = UpdateDownloadState(
                    phase = UpdateDownloadPhase.DOWNLOADING,
                    totalBytes = info.apkSizeBytes,
                )

                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", IptvRepository.APP_USER_AGENT)
                    .build()

                val digest = MessageDigest.getInstance("SHA-256")
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    val body = resp.body ?: throw IOException("Empty response body")
                    val total = body.contentLength().takeIf { it > 0L } ?: info.apkSizeBytes
                    var downloaded = 0L
                    var lastEmitMs = 0L
                    val buf = ByteArray(32 * 1024)
                    body.byteStream().use { input ->
                        FileOutputStream(part).use { out ->
                            while (isActive) {
                                val read = input.read(buf)
                                if (read == -1) break
                                out.write(buf, 0, read)
                                digest.update(buf, 0, read)
                                downloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 120L || downloaded == total) {
                                    lastEmitMs = now
                                    val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                                    _state.value = UpdateDownloadState(
                                        phase = UpdateDownloadPhase.DOWNLOADING,
                                        downloadedBytes = downloaded,
                                        totalBytes = total,
                                        progress = frac,
                                    )
                                }
                            }
                        }
                    }
                    if (!isActive) {
                        part.delete()
                        return@launch
                    }
                    if (downloaded < 100_000L) throw IOException("APK file unexpectedly small")
                }

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                var verified = false
                val sumsUrl = info.sha256SumsUrl
                if (!sumsUrl.isNullOrBlank() && sumsUrl.startsWith("https://")) {
                    _state.value = _state.value.copy(phase = UpdateDownloadPhase.VERIFYING, progress = 1f)
                    val sumsReq = Request.Builder()
                        .url(sumsUrl)
                        .header("User-Agent", IptvRepository.APP_USER_AGENT)
                        .build()
                    val sumsText = runCatching {
                        httpClient.newCall(sumsReq).execute().use { r ->
                            if (r.isSuccessful) r.body?.string() else null
                        }
                    }.getOrNull()
                    val expected = sumsText?.let { BuildSummaryParser.parseSha256ForFile(it, safeName) }
                    if (expected != null) {
                        if (!expected.equals(actualSha, ignoreCase = true)) {
                            part.delete()
                            _state.value = UpdateDownloadState(
                                phase = UpdateDownloadPhase.ERROR,
                                errorFa = "خطای امنیتی: هش SHA-256 فایل دانلودشده مطابقت ندارد!",
                                errorEn = "Security check failed: downloaded APK SHA-256 mismatch!",
                            )
                            return@launch
                        }
                        verified = true
                    }
                }

                if (target.exists()) target.delete()
                if (!part.renameTo(target)) throw IOException("Could not finalize APK file")

                val canInstall = canInstallPackages(appContext)
                _state.value = UpdateDownloadState(
                    phase = if (canInstall) UpdateDownloadPhase.READY else UpdateDownloadPhase.NEEDS_PERMISSION,
                    downloadedBytes = target.length(),
                    totalBytes = target.length(),
                    progress = 1f,
                    sha256Verified = verified,
                    apkFilePath = target.absolutePath,
                )
                if (canInstall) {
                    onReadyToInstall(target)
                }
            } catch (_: CancellationException) {
                part.delete()
                _state.value = UpdateDownloadState(phase = UpdateDownloadPhase.IDLE)
            } catch (t: Throwable) {
                part.delete()
                _state.value = UpdateDownloadState(
                    phase = UpdateDownloadPhase.ERROR,
                    errorFa = "خطا در دانلود آپدیت (${t.message ?: "Network error"})",
                    errorEn = "Update download failed (${t.message ?: "Network error"})",
                )
            }
        }
    }

    fun cancel() {
        activeJob?.cancel()
        activeJob = null
        _state.value = UpdateDownloadState(phase = UpdateDownloadPhase.IDLE)
    }

    fun reset() {
        _state.value = UpdateDownloadState(phase = UpdateDownloadPhase.IDLE)
    }

    companion object {
        private val SAFE_APK_NAME_RE = Regex("[^A-Za-z0-9._-]")

        fun canInstallPackages(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.packageManager.canRequestPackageInstalls()
            } else {
                true
            }

        fun openInstallPermissionSettings(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
            }
        }

        fun launchInstaller(context: Context, apkFile: File): Boolean {
            if (!apkFile.isFile) return false
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }
    }
}
