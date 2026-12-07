package io.github.fourkings6114.iptv.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Optional, offline-first WebDAV JSON backup sync (Nextcloud, ownCloud, Synology NAS, Koofr, etc.).
 * Enforces HTTPS-only URLs so credentials and library backups are never sent in plaintext.
 */
class WebDavSyncClient(private val httpClient: OkHttpClient) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    fun resolveTargetUrl(serverUrl: String, fileName: String = DEFAULT_FILE_NAME): String {
        val clean = serverUrl.trim()
        require(clean.startsWith("https://", ignoreCase = true)) {
            "WebDAV URL must start with https://"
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
            val bytes = jsonPayload.toByteArray(Charsets.UTF_8)
            if (bytes.size > MAX_BACKUP_BYTES) {
                throw IOException("Backup exceeds 2 MiB safety limit")
            }
            val reqBuilder = Request.Builder()
                .url(target)
                .put(bytes.toRequestBody(jsonMediaType))
                .header("User-Agent", "FourKingsTV-Android/0.4.0")
            if (username.isNotBlank() || password.isNotBlank()) {
                reqBuilder.header("Authorization", Credentials.basic(username.trim(), password))
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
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
                .header("User-Agent", "FourKingsTV-Android/0.4.0")
                .header("Accept", "application/json, text/plain")
            if (username.isNotBlank() || password.isNotBlank()) {
                reqBuilder.header("Authorization", Credentials.basic(username.trim(), password))
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code} (${resp.message})")
                }
                val body = resp.body ?: throw IOException("Empty response")
                val len = body.contentLength()
                if (len > MAX_BACKUP_BYTES) {
                    throw IOException("Remote backup exceeds 2 MiB limit")
                }
                val raw = body.bytes()
                if (raw.size > MAX_BACKUP_BYTES) {
                    throw IOException("Remote backup exceeds 2 MiB limit")
                }
                raw.toString(Charsets.UTF_8)
            }
        }
    }

    companion object {
        const val DEFAULT_FILE_NAME = "4kings-tv-backup-v4.json"
        private const val MAX_BACKUP_BYTES = 2 * 1024 * 1024
    }
}
