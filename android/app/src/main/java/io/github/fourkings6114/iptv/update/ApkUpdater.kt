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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Hardened in-app APK updater backed by FileProvider:
 * - Restricts APK and `SHA256SUMS.txt` downloads (and every redirect hop) strictly to HTTPS
 *   on official GitHub Release hosts (`github.com` / `*.githubusercontent.com`).
 * - Enforces bounded download sizes (80 MiB APK cap, 64 KiB checksum manifest cap).
 * - **Fail-closed SHA-256 verification**: refuses to finalize or launch the installer if
 *   `SHA256SUMS.txt` is missing, unreachable, lacks the APK entry, or mismatches the digest.
 * - Verifies canonical destination path stays inside `cacheDir/updates/`.
 */
class ApkUpdater(
    private val appContext: Context,
    httpClient: OkHttpClient,
) {
    private val updaterClient: OkHttpClient = httpClient.newBuilder()
        .followRedirects(true)
        .followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val url = chain.request().url
            if (!url.isHttps || !BuildSummaryParser.isTrustedGitHubDownloadHost(url.host)) {
                throw IOException("Blocked untrusted update host: ${url.host}")
            }
            chain.proceed(chain.request())
        }
        .build()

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
        if (!BuildSummaryParser.isTrustedReleaseAssetUrl(url)) {
            _state.value = UpdateDownloadState(
                phase = UpdateDownloadPhase.ERROR,
                errorFa = "خطای امنیتی: آدرس دانلود آپدیت متعلق به ریلیز رسمی GitHub نیست.",
                errorEn = "Security check failed: update URL is not a trusted GitHub release asset.",
            )
            return
        }
        val sumsUrl = info.sha256SumsUrl
        if (!BuildSummaryParser.isTrustedReleaseAssetUrl(sumsUrl)) {
            _state.value = UpdateDownloadState(
                phase = UpdateDownloadPhase.ERROR,
                errorFa = "خطای امنیتی: فایل تأیید SHA256SUMS.txt در این ریلیز موجود نیست؛ نصب خودکار متوقف شد.",
                errorEn = "Security check failed: release SHA256SUMS.txt is missing; automatic install blocked.",
            )
            return
        }

        activeJob?.cancel()
        activeJob = scope.launch {
            val safeName = sanitizeApkName(info.apkFileName, url, info.versionName)
            val dir = updatesDir()
            val dirCanonical = dir.canonicalFile
            val target = File(dir, safeName).canonicalFile
            val part = File(dir, "$safeName.part").canonicalFile
            if (target.parentFile != dirCanonical || part.parentFile != dirCanonical) {
                _state.value = UpdateDownloadState(
                    phase = UpdateDownloadPhase.ERROR,
                    errorFa = "خطای امنیتی: نام فایل آپدیت نامعتبر است.",
                    errorEn = "Security check failed: invalid update filename.",
                )
                return@launch
            }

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
                updaterClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    val body = resp.body ?: throw IOException("Empty response body")
                    val contentLen = body.contentLength()
                    if (contentLen > MAX_APK_BYTES) {
                        throw IOException("APK exceeds ${MAX_APK_BYTES / (1024 * 1024)} MiB safety cap")
                    }
                    val total = contentLen.takeIf { it > 0L } ?: info.apkSizeBytes
                    var downloaded = 0L
                    var lastEmitMs = 0L
                    val buf = ByteArray(32 * 1024)
                    body.byteStream().use { input ->
                        FileOutputStream(part).use { out ->
                            while (isActive) {
                                val read = input.read(buf)
                                if (read == -1) break
                                downloaded += read
                                if (downloaded > MAX_APK_BYTES) {
                                    throw IOException("APK exceeds ${MAX_APK_BYTES / (1024 * 1024)} MiB safety cap")
                                }
                                out.write(buf, 0, read)
                                digest.update(buf, 0, read)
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
                    if (downloaded < MIN_APK_BYTES) throw IOException("APK file unexpectedly small")
                }

                // Fail-closed SHA-256 verification against the release's SHA256SUMS.txt
                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                _state.value = _state.value.copy(phase = UpdateDownloadPhase.VERIFYING, progress = 1f)
                val sumsReq = Request.Builder()
                    .url(sumsUrl!!)
                    .header("User-Agent", IptvRepository.APP_USER_AGENT)
                    .build()
                val sumsText = updaterClient.newCall(sumsReq).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("SHA256SUMS HTTP ${r.code}")
                    val body = r.body ?: throw IOException("Empty SHA256SUMS")
                    readBoundedText(body.byteStream(), MAX_SUMS_BYTES)
                }
                val expected = BuildSummaryParser.parseSha256ForFile(sumsText, safeName)
                if (expected == null) {
                    part.delete()
                    _state.value = UpdateDownloadState(
                        phase = UpdateDownloadPhase.ERROR,
                        errorFa = "خطای امنیتی: هش SHA-256 فایل $safeName در SHA256SUMS.txt یافت نشد.",
                        errorEn = "Security check failed: no SHA-256 entry found for $safeName.",
                    )
                    return@launch
                }
                val expectedBytes = expected.lowercase().toByteArray(Charsets.US_ASCII)
                val actualBytes = actualSha.lowercase().toByteArray(Charsets.US_ASCII)
                if (!MessageDigest.isEqual(expectedBytes, actualBytes)) {
                    part.delete()
                    _state.value = UpdateDownloadState(
                        phase = UpdateDownloadPhase.ERROR,
                        errorFa = "خطای امنیتی: هش SHA-256 فایل دانلودشده مطابقت ندارد!",
                        errorEn = "Security check failed: downloaded APK SHA-256 mismatch!",
                    )
                    return@launch
                }

                if (target.exists()) target.delete()
                if (!part.renameTo(target)) throw IOException("Could not finalize APK file")

                val canInstall = canInstallPackages(appContext)
                _state.value = UpdateDownloadState(
                    phase = if (canInstall) UpdateDownloadPhase.READY else UpdateDownloadPhase.NEEDS_PERMISSION,
                    downloadedBytes = target.length(),
                    totalBytes = target.length(),
                    progress = 1f,
                    sha256Verified = true,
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
                    errorFa = "خطا در دانلود/تأیید آپدیت (${t.message ?: "Network error"})",
                    errorEn = "Update download/verify failed (${t.message ?: "Network error"})",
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
        private const val MIN_APK_BYTES = 100_000L
        private const val MAX_APK_BYTES = 80L * 1024L * 1024L
        private const val MAX_SUMS_BYTES = 64 * 1024

        fun sanitizeApkName(apkFileName: String, url: String, versionName: String): String {
            val base = apkFileName
                .ifBlank { url.substringAfterLast('/').substringBefore('?') }
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .replace("..", "_")
                .replace(SAFE_APK_NAME_RE, "_")
                .trimStart('.')
            val safeVer = versionName.replace(SAFE_APK_NAME_RE, "_").ifBlank { "update" }
            return if (base.endsWith(".apk") && base.length > 4) base else "4kings-tv-$safeVer.apk"
        }

        private fun readBoundedText(input: InputStream, maxBytes: Int): String {
            val out = ByteArrayOutputStream(minOf(maxBytes, 4096))
            val buf = ByteArray(4096)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                total += n
                if (total > maxBytes) throw IOException("SHA256SUMS exceeds $maxBytes bytes")
                out.write(buf, 0, n)
            }
            return out.toString(Charsets.UTF_8.name())
        }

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
            val updatesCanonical = File(context.cacheDir, "updates").canonicalFile
            val fileCanonical = runCatching { apkFile.canonicalFile }.getOrNull() ?: return false
            if (fileCanonical.parentFile != updatesCanonical) return false
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                fileCanonical,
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
