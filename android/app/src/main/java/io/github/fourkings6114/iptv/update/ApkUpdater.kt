package io.github.fourkings6114.iptv.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import io.github.fourkings6114.iptv.BuildConfig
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
 * - **Signing certificate & package-name verification**: checks that the downloaded release
 *   APK matches `applicationId` and shares a SHA-256 signing certificate with the installed app
 *   before launching Android's installer (catching accidental key mismatches and guiding legacy
 *   `-ci` users to back up JSON before the one-time reinstall).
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
            val staging = File(dir, "$safeName.verify.apk").canonicalFile
            if (target.parentFile != dirCanonical ||
                part.parentFile != dirCanonical ||
                staging.parentFile != dirCanonical
            ) {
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

                // Stage with a `.apk` suffix so OEM PackageManager implementations always parse it cleanly.
                if (staging.exists()) staging.delete()
                if (!part.renameTo(staging)) {
                    part.delete()
                    throw IOException("Could not stage APK for signature verification")
                }

                // Verify APK package ID and signing certificate against the currently installed build.
                val sigCheck = verifyApkSignatureMatchesInstalled(appContext, staging)
                if (sigCheck == SignatureCheckResult.PACKAGE_MISMATCH) {
                    staging.delete()
                    _state.value = UpdateDownloadState(
                        phase = UpdateDownloadPhase.ERROR,
                        errorFa = "خطای امنیتی: شناسه بسته (applicationId) فایل APK با 4Kings TV مطابقت ندارد.",
                        errorEn = "Security check failed: downloaded APK package name does not match 4Kings TV.",
                    )
                    return@launch
                }
                if (sigCheck == SignatureCheckResult.INVALID_ARCHIVE) {
                    staging.delete()
                    _state.value = UpdateDownloadState(
                        phase = UpdateDownloadPhase.ERROR,
                        errorFa = "خطا: فایل APK دانلودشده معتبر نیست یا امضای دیجیتال آن قابل خواندن نیست.",
                        errorEn = "Error: downloaded APK archive is invalid or lacks readable signing certificates.",
                    )
                    return@launch
                }
                if (sigCheck == SignatureCheckResult.SIGNER_MISMATCH && !BuildConfig.DEBUG) {
                    staging.delete()
                    _state.value = UpdateDownloadState(
                        phase = UpdateDownloadPhase.ERROR,
                        errorFa = "امضای دیجیتال این نسخه با اپ نصب‌شده متفاوت است. اگر هنوز روی نسخه قدیمی -ci هستید، ابتدا بکاپ JSON بگیرید، اپ فعلی را یک‌بار حذف کنید و سپس نسخه رسمی را از دکمه «مرورگر» نصب کنید.",
                        errorEn = "APK signing certificate differs from the installed app. If upgrading from an older -ci build, export a JSON backup first, uninstall once, then install the official APK via Browser.",
                    )
                    return@launch
                }

                if (target.exists()) target.delete()
                if (!staging.renameTo(target)) {
                    staging.delete()
                    throw IOException("Could not finalize APK file")
                }

                val canInstall = canInstallPackages(appContext)
                _state.value = UpdateDownloadState(
                    phase = if (canInstall) UpdateDownloadPhase.READY else UpdateDownloadPhase.NEEDS_PERMISSION,
                    downloadedBytes = target.length(),
                    totalBytes = target.length(),
                    progress = 1f,
                    sha256Verified = true,
                    signatureVerified = sigCheck == SignatureCheckResult.MATCHED,
                    apkFilePath = target.absolutePath,
                )
                if (canInstall) {
                    onReadyToInstall(target)
                }
            } catch (_: CancellationException) {
                part.delete()
                staging.delete()
                _state.value = UpdateDownloadState(phase = UpdateDownloadPhase.IDLE)
            } catch (t: Throwable) {
                part.delete()
                staging.delete()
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

    enum class SignatureCheckResult {
        MATCHED,
        SIGNER_MISMATCH,
        PACKAGE_MISMATCH,
        INVALID_ARCHIVE,
    }

    companion object {
        private val SAFE_APK_NAME_RE = Regex("[^A-Za-z0-9._-]")
        private val SHA256_HEX_RE = Regex("^[0-9a-f]{64}$")
        private const val MIN_APK_BYTES = 100_000L
        private const val MAX_APK_BYTES = 80L * 1024L * 1024L
        private const val MAX_SUMS_BYTES = 64 * 1024

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        /**
         * Constant-time intersection test across normalized 64-hex SHA-256 signing certificate
         * digests (supporting Android v3 key rotation history when multiple digests exist).
         */
        fun hasMatchingSignerDigest(installedSha256: Set<String>, candidateSha256: Set<String>): Boolean {
            val left = installedSha256.map { it.trim().lowercase() }.filter { SHA256_HEX_RE.matches(it) }
            val right = candidateSha256.map { it.trim().lowercase() }.filter { SHA256_HEX_RE.matches(it) }
            if (left.isEmpty() || right.isEmpty()) return false
            var matched = false
            for (l in left) {
                val lb = l.toByteArray(Charsets.US_ASCII)
                for (r in right) {
                    val rb = r.toByteArray(Charsets.US_ASCII)
                    if (MessageDigest.isEqual(lb, rb)) matched = true
                }
            }
            return matched
        }

        private fun extractSignerDigests(info: PackageInfo?): Set<String> {
            if (info == null) return emptySet()
            val out = LinkedHashSet<String>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val si = info.signingInfo
                if (si != null) {
                    si.apkContentsSigners?.forEach { sig -> out.add(sha256Hex(sig.toByteArray())) }
                    si.signingCertificateHistory?.forEach { sig -> out.add(sha256Hex(sig.toByteArray())) }
                }
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.forEach { sig -> out.add(sha256Hex(sig.toByteArray())) }
            }
            return out
        }

        fun verifyApkSignatureMatchesInstalled(context: Context, apkFile: File): SignatureCheckResult {
            val pm = context.packageManager
            val installedInfo = runCatching {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                        pm.getPackageInfo(
                            context.packageName,
                            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                        )
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    else ->
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                }
            }.getOrNull() ?: return SignatureCheckResult.INVALID_ARCHIVE

            val archiveInfo = runCatching {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                        pm.getPackageArchiveInfo(
                            apkFile.absolutePath,
                            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                        )
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
                        @Suppress("DEPRECATION")
                        pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
                    else ->
                        @Suppress("DEPRECATION")
                        pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
                }
            }.getOrNull() ?: return SignatureCheckResult.INVALID_ARCHIVE

            val expectedPkg = context.packageName.removeSuffix(".debug")
            val archivePkg = archiveInfo.packageName.orEmpty()
            if (archivePkg != context.packageName && !(BuildConfig.DEBUG && archivePkg == expectedPkg)) {
                return SignatureCheckResult.PACKAGE_MISMATCH
            }

            val installedDigests = extractSignerDigests(installedInfo)
            val candidateDigests = extractSignerDigests(archiveInfo)
            if (installedDigests.isEmpty() || candidateDigests.isEmpty()) {
                return SignatureCheckResult.INVALID_ARCHIVE
            }
            return if (hasMatchingSignerDigest(installedDigests, candidateDigests)) {
                SignatureCheckResult.MATCHED
            } else {
                SignatureCheckResult.SIGNER_MISMATCH
            }
        }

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
                    "package:${context.packageName}".toUri(),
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
