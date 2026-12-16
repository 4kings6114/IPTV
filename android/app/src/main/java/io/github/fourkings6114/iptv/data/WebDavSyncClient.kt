package io.github.fourkings6114.iptv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Optional, offline-first WebDAV JSON backup sync (Nextcloud, ownCloud, Synology NAS, Koofr, etc.).
 * Enforces HTTPS-only URLs, disables automatic redirects (preventing credential/HTTPS downgrade),
 * and enforces a streaming 2 MiB byte cap even on chunked transfer responses.
 */
class WebDavSyncClient(httpClient: OkHttpClient) {
    private val client: OkHttpClient = httpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    fun resolveTargetUrl(serverUrl: String, fileName: String = DEFAULT_FILE_NAME): String {
        val clean = serverUrl.trim()
        require(clean.startsWith("https://", ignoreCase = true)) {
            "WebDAV URL must start with https://"
        }
        require(clean.none { it == '\r' || it == '\n' || it == '\u0000' }) {
            "Invalid characters in WebDAV URL"
        }
        return if (clean.endsWith(".json", ignoreCase = true)) {
            clean
        } else {
            clean.trimEnd('/') + "/" + fileName.trimStart('/')
        }
    }

    suspend fun uploadBackup(
        serverUrl: String,
        username: String,
        password: String,
        jsonPayload: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val target = resolveTargetUrl(serverUrl)
            if (!BackupEncryption.isEncrypted(jsonPayload)) {
                throw IOException("Refusing to upload an unencrypted backup")
            }
            val bytes = jsonPayload.toByteArray(Charsets.UTF_8)
            if (bytes.size > MAX_BACKUP_BYTES) {
                throw IOException("Backup exceeds 2 MiB safety limit")
            }
            val reqBuilder = Request.Builder()
                .url(target)
                .put(bytes.toRequestBody(jsonMediaType))
                .header("User-Agent", "FourKingsTV-Android/0.4.4")
            if (username.isNotBlank() || password.isNotBlank()) {
                reqBuilder.header("Authorization", Credentials.basic(username.trim(), password))
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isRedirect) {
                    throw IOException("WebDAV redirect blocked (HTTP ${resp.code}); enter the final HTTPS URL")
                }
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code} (${resp.message})")
                }
            }
            target
        }
    }

    suspend fun downloadBackup(
        serverUrl: String,
        username: String,
        password: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val target = resolveTargetUrl(serverUrl)
            val reqBuilder = Request.Builder()
                .url(target)
                .get()
                .header("User-Agent", "FourKingsTV-Android/0.4.4")
                .header("Accept", "application/json, text/plain")
            if (username.isNotBlank() || password.isNotBlank()) {
                reqBuilder.header("Authorization", Credentials.basic(username.trim(), password))
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isRedirect) {
                    throw IOException("WebDAV redirect blocked (HTTP ${resp.code}); enter the final HTTPS URL")
                }
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code} (${resp.message})")
                }
                val body = resp.body ?: throw IOException("Empty response")
                val len = body.contentLength()
                if (len > MAX_BACKUP_BYTES) {
                    throw IOException("Remote backup exceeds 2 MiB limit")
                }
                val raw = readBoundedBytes(body.byteStream(), MAX_BACKUP_BYTES)
                raw.toString(Charsets.UTF_8)
            }
        }
    }

    companion object {
        /** Stable remote path for existing WebDAV users; the JSON payload carries its own schema. */
        const val DEFAULT_FILE_NAME = "4kings-tv-backup-v4.json"
        const val MAX_BACKUP_BYTES = BackupJsonCodec.MAX_BACKUP_BYTES

        fun readBoundedBytes(input: InputStream, maxBytes: Int = MAX_BACKUP_BYTES): ByteArray {
            val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                total += n
                if (total > maxBytes) {
                    throw IOException("Payload exceeds ${maxBytes / (1024 * 1024)} MiB safety limit")
                }
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }
}
