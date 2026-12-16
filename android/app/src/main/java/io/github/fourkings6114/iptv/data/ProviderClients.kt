package io.github.fourkings6114.iptv.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.util.Locale

/** App-owned reference URL persisted in channel rows instead of URLs containing provider secrets. */
data class ProviderStreamReference(
    val kind: Kind,
    val sourceId: String,
    val mediaType: String,
    val mediaId: String,
    val extension: String = "",
) {
    enum class Kind { XTREAM_STREAM, XTREAM_SERIES, STALKER_CHANNEL }

    fun toUrl(): String = when (kind) {
        Kind.XTREAM_STREAM -> "xtream-stream://$sourceId/$mediaType/$mediaId.$extension"
        Kind.XTREAM_SERIES -> "xtream-series://$sourceId/$mediaId"
        Kind.STALKER_CHANNEL -> "stalker-channel://$sourceId/$mediaId"
    }

    companion object {
        fun parse(raw: String): ProviderStreamReference? {
            val value = raw.trim()
            val scheme = value.substringBefore("://", "").lowercase(Locale.ROOT)
            if (scheme !in setOf("xtream-stream", "xtream-series", "stalker-channel")) return null
            val remainder = value.substringAfter("://", "")
            val sourceId = remainder.substringBefore('/').trim()
            if (!Regex("^[a-z0-9_-]{3,32}$").matches(sourceId)) return null
            val path = remainder.substringAfter('/', "")
            return when (scheme) {
                "xtream-stream" -> {
                    val type = path.substringBefore('/').lowercase(Locale.ROOT)
                    val file = path.substringAfter('/', "")
                    val id = file.substringBeforeLast('.', "").trim()
                    val ext = file.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (type !in setOf("live", "movie", "series") || !id.matches(Regex("[A-Za-z0-9_-]{1,32}")) ||
                        !ext.matches(Regex("[A-Za-z0-9]{1,8}"))
                    ) null else ProviderStreamReference(Kind.XTREAM_STREAM, sourceId, type, id, ext)
                }
                "xtream-series" -> path.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,32}")) }
                    ?.let { ProviderStreamReference(Kind.XTREAM_SERIES, sourceId, "", it) }
                else -> path.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) }
                    ?.let { ProviderStreamReference(Kind.STALKER_CHANNEL, sourceId, "", it) }
            }
        }
    }
}

data class XtreamEpisode(
    val id: String,
    val title: String,
    val season: Int,
    val episodeNumber: Int,
    val extension: String,
) {
    val displayTitle: String
        get() = "S${season.toString().padStart(2, '0')}E${episodeNumber.toString().padStart(2, '0')} · $title"
}

/** Standard Xtream Codes player_api.php integration; secrets are only used to build requests. */
internal class XtreamApiClient(private val downloader: CustomSourceDownloader) {
    fun fetchEntries(source: CustomSource, credentials: ProviderCredentials): List<RawM3uEntry> {
        validate(source, credentials)
        val root = fetchObject(apiUrl(source, credentials))
        val userInfo = root.optJSONObject("user_info")
        if (userInfo != null && userInfo.has("auth") && jsonString(userInfo, "auth") == "0") {
            throw IOException("Xtream authentication failed")
        }
        if (userInfo != null && userInfo.optString("status").equals("Disabled", ignoreCase = true)) {
            throw IOException("Xtream account is disabled")
        }

        val liveCategories = categoryNames(fetchArray(apiUrl(source, credentials, "get_live_categories")))
        val vodCategories = categoryNames(fetchArray(apiUrl(source, credentials, "get_vod_categories")))
        val seriesCategories = categoryNames(fetchArray(apiUrl(source, credentials, "get_series_categories")))
        val entries = ArrayList<RawM3uEntry>()

        fetchArray(apiUrl(source, credentials, "get_live_streams")).take(MAX_ITEMS).forEach { item ->
            val id = jsonString(item, "stream_id").takeIf(::validMediaId) ?: return@forEach
            val name = displayName(item, "Live channel $id")
            val categoryId = jsonString(item, "category_id")
            val category = liveCategories[categoryId].orEmpty().ifBlank { "Uncategorized" }
            val logo = safeLogo(jsonString(item, "stream_icon"))
            val epgId = jsonString(item, "epg_channel_id").ifBlank { jsonString(item, "tvg_id") }
            val extension = safeExtension(jsonString(item, "container_extension"), "ts")
            entries += rawEntry(
                name = name,
                group = "Live / $category",
                tvgId = epgId,
                originalTvgId = "xtream-live:$id",
                logoUrl = logo,
                number = jsonString(item, "num").toIntOrNull(),
                url = ProviderStreamReference(ProviderStreamReference.Kind.XTREAM_STREAM, source.id, "live", id, extension).toUrl(),
            )
        }

        fetchArray(apiUrl(source, credentials, "get_vod_streams")).take(MAX_ITEMS).forEach { item ->
            val id = jsonString(item, "stream_id").takeIf(::validMediaId) ?: return@forEach
            val name = displayName(item, "Movie $id")
            val category = vodCategories[jsonString(item, "category_id")].orEmpty().ifBlank { "Uncategorized" }
            val extension = safeExtension(jsonString(item, "container_extension"), "mp4")
            entries += rawEntry(
                name = name,
                group = "Movies / $category",
                originalTvgId = "xtream-vod:$id",
                logoUrl = safeLogo(jsonString(item, "stream_icon")),
                url = ProviderStreamReference(ProviderStreamReference.Kind.XTREAM_STREAM, source.id, "movie", id, extension).toUrl(),
            )
        }

        fetchArray(apiUrl(source, credentials, "get_series")).take(MAX_ITEMS).forEach { item ->
            val id = jsonString(item, "series_id").takeIf(::validMediaId) ?: return@forEach
            val name = displayName(item, "Series $id")
            val category = seriesCategories[jsonString(item, "category_id")].orEmpty().ifBlank { "Uncategorized" }
            entries += rawEntry(
                name = name,
                group = "Series / $category",
                originalTvgId = "xtream-series:$id",
                logoUrl = safeLogo(jsonString(item, "cover")),
                url = ProviderStreamReference(ProviderStreamReference.Kind.XTREAM_SERIES, source.id, "", id).toUrl(),
            )
        }
        if (entries.isEmpty()) throw IOException("Xtream returned no playable items")
        return entries
    }

    fun fetchEpisodes(source: CustomSource, credentials: ProviderCredentials, seriesId: String): List<XtreamEpisode> {
        validate(source, credentials)
        if (!validMediaId(seriesId)) throw IOException("Invalid Xtream series ID")
        val root = fetchObject(apiUrl(source, credentials, "get_series_info", "series_id" to seriesId))
        val episodes = root.optJSONObject("episodes") ?: throw IOException("Xtream series has no episode list")
        val out = ArrayList<XtreamEpisode>()
        val seasonKeys = episodes.keys().asSequence().toList()
            .sortedWith(compareBy<String> { it.toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it })
        for (seasonKey in seasonKeys) {
            val seasonItems = episodes.optJSONArray(seasonKey) ?: continue
            val season = seasonKey.toIntOrNull()?.coerceAtLeast(0) ?: 0
            for (index in 0 until seasonItems.length()) {
                if (out.size >= MAX_EPISODES) break
                val episode = seasonItems.optJSONObject(index) ?: continue
                val id = jsonString(episode, "id").takeIf(::validMediaId) ?: continue
                val episodeNumber = jsonString(episode, "episode_num").toIntOrNull()
                    ?: jsonString(episode, "episode_number").toIntOrNull() ?: (index + 1)
                out += XtreamEpisode(
                    id = id,
                    title = displayName(episode, "Episode $episodeNumber"),
                    season = jsonString(episode, "season").toIntOrNull()?.coerceAtLeast(0) ?: season,
                    episodeNumber = episodeNumber.coerceAtLeast(1),
                    extension = safeExtension(jsonString(episode, "container_extension"), "mp4"),
                )
            }
        }
        return out.sortedWith(compareBy<XtreamEpisode> { it.season }.thenBy { it.episodeNumber }.thenBy { it.id })
    }

    fun streamUrl(source: CustomSource, credentials: ProviderCredentials, reference: ProviderStreamReference): String {
        validate(source, credentials)
        require(reference.sourceId == source.id && reference.kind == ProviderStreamReference.Kind.XTREAM_STREAM)
        val base = apiBase(source)
        return base.newBuilder()
            .addPathSegment(reference.mediaType)
            .addPathSegment(credentials.username)
            .addPathSegment(credentials.password)
            .addPathSegment("${reference.mediaId}.${safeExtension(reference.extension, "ts")}")
            .build()
            .toString()
    }

    fun xmltvUrl(source: CustomSource, credentials: ProviderCredentials): String {
        validate(source, credentials)
        return apiFileUrl(source, "xmltv.php")
            .newBuilder()
            .addQueryParameter("username", credentials.username)
            .addQueryParameter("password", credentials.password)
            .build()
            .toString()
    }

    fun <T> withXmltv(source: CustomSource, credentials: ProviderCredentials, consume: (Response) -> T): T =
        downloader.execute(
            rawUrl = xmltvUrl(source, credentials),
            accept = "application/gzip, application/xml, */*",
            sameOriginRedirectsOnly = true,
            consumeBody = consume,
        )

    private fun fetchObject(url: String): JSONObject = readJson(url) as? JSONObject
        ?: throw IOException("Invalid Xtream API response")

    private fun fetchArray(url: String): List<JSONObject> {
        val json = readJson(url)
        val array = when (json) {
            is JSONArray -> json
            is JSONObject -> json.optJSONArray("data") ?: json.optJSONArray("categories")
                ?: throw IOException("Invalid Xtream list response")
            else -> throw IOException("Invalid Xtream list response")
        }
        if (array.length() > MAX_ITEMS) throw IOException("Xtream response exceeds item limit")
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    private fun readJson(url: String): Any = downloader.execute(
        rawUrl = url,
        accept = "application/json, text/plain, */*",
        sameOriginRedirectsOnly = true,
    ) { response ->
        val body = response.body ?: throw IOException("Empty Xtream response")
        val text = body.byteStream().use { CustomSourceStore.readBoundedUtf8(it, MAX_JSON_BYTES) }
        val trimmed = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (trimmed.startsWith("[")) JSONArray(trimmed) else {
            val objectValue = JSONObject(trimmed)
            val error = objectValue.optString("error")
            if (error.isNotBlank() && error != "null") throw IOException("Xtream API rejected the request")
            objectValue
        }
    }

    private fun categoryNames(categories: List<JSONObject>): Map<String, String> =
        categories.mapNotNull { item ->
            val id = jsonString(item, "category_id").ifBlank { jsonString(item, "id") }
            val name = jsonString(item, "category_name").ifBlank { jsonString(item, "name") }
            if (id.isBlank() || name.isBlank()) null else id to cleanText(name, 80)
        }.toMap()

    private fun apiUrl(source: CustomSource, credentials: ProviderCredentials, action: String? = null, vararg extra: Pair<String, String>): String {
        val builder = apiFileUrl(source, "player_api.php").newBuilder()
            .addQueryParameter("username", credentials.username)
            .addQueryParameter("password", credentials.password)
        if (!action.isNullOrBlank()) builder.addQueryParameter("action", action)
        extra.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build().toString()
    }

    private fun apiFileUrl(source: CustomSource, fileName: String): HttpUrl {
        val base = apiBase(source)
        if (base.encodedPathSegments.lastOrNull().equals(fileName, ignoreCase = true)) return base
        return base.newBuilder().addPathSegment(fileName).build()
    }

    private fun apiBase(source: CustomSource): HttpUrl {
        if (source.type != CustomSourceType.XTREAM || !CustomSourceStore.isSafeProviderEndpoint(source.serverUrl)) {
            throw IOException("Invalid Xtream server URL")
        }
        return source.serverUrl.trimEnd('/').toHttpUrlOrNull() ?: throw IOException("Invalid Xtream server URL")
    }

    private fun validate(source: CustomSource, credentials: ProviderCredentials) {
        apiBase(source)
        if (credentials.username.isBlank() || credentials.password.isBlank() ||
            credentials.username.length > MAX_CREDENTIAL_CHARS || credentials.password.length > MAX_CREDENTIAL_CHARS
        ) throw IOException("Xtream username or password is missing")
    }

    private fun rawEntry(
        name: String,
        group: String,
        tvgId: String = "",
        originalTvgId: String = "",
        logoUrl: String = "",
        number: Int? = null,
        url: String,
    ) = RawM3uEntry(
        name = cleanText(name, 160).ifBlank { "IPTV item" },
        group = cleanText(group, 120).ifBlank { "Uncategorized" },
        tvgId = cleanText(tvgId, 160),
        originalTvgId = cleanText(originalTvgId, 160),
        tvgName = "",
        logoUrl = logoUrl,
        country = "",
        language = "",
        quality = "",
        number = number,
        url = url,
        userAgent = "",
        referer = "",
        origin = "",
    )

    private fun safeLogo(raw: String): String {
        val url = raw.trim()
        return if (url.length <= 1024 && (url.startsWith("https://", true) || url.startsWith("http://", true))) url else ""
    }

    private fun safeExtension(raw: String, fallback: String): String =
        raw.trim().lowercase(Locale.ROOT).takeIf { it.matches(Regex("[a-z0-9]{1,8}")) } ?: fallback

    private fun displayName(item: JSONObject, fallback: String): String =
        cleanText(jsonString(item, "name").ifBlank { jsonString(item, "title") }.ifBlank { fallback }, 160)

    companion object {
        private const val MAX_ITEMS = 20_000
        private const val MAX_EPISODES = 10_000
        private const val MAX_JSON_BYTES = 32 * 1024 * 1024
        private const val MAX_CREDENTIAL_CHARS = 512

        private fun validMediaId(value: String): Boolean = value.matches(Regex("[A-Za-z0-9_-]{1,32}"))

        internal fun jsonString(obj: JSONObject, key: String): String {
            val value = obj.opt(key) ?: return ""
            return when (value) {
                JSONObject.NULL -> ""
                is String -> value.trim()
                is Number -> value.toString()
                is Boolean -> value.toString()
                else -> ""
            }
        }

        private fun cleanText(value: String, max: Int): String =
            value.filter { it.code >= 32 && it.code != 127 }.trim().take(max)
    }
}

/** Stalker/MAG portal client. MAC and bearer token are supplied per request and never persisted in URLs. */
internal class StalkerPortalClient(private val downloader: CustomSourceDownloader) {
    fun fetchEntries(source: CustomSource, credentials: ProviderCredentials): List<RawM3uEntry> {
        validate(source, credentials)
        val portal = portalUrl(source)
        val mac = normalizeMac(credentials.macAddress)
        val token = handshake(portal, mac)
        val categories = categoryNames(call(portal, mac, token, "itv", "get_genres"))
        val channels = call(portal, mac, token, "itv", "get_all_channels")
        if (channels.size > MAX_CHANNELS) throw IOException("Stalker channel list exceeds item limit")
        val entries = channels.mapNotNull { item ->
            val id = XtreamApiClient.jsonString(item, "id").ifBlank { XtreamApiClient.jsonString(item, "ch_id") }
            if (!id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) return@mapNotNull null
            val name = XtreamApiClient.jsonString(item, "name").ifBlank { "Channel $id" }
            val genreId = XtreamApiClient.jsonString(item, "tv_genre_id").ifBlank { XtreamApiClient.jsonString(item, "genre_id") }
            val group = categories[genreId].orEmpty().ifBlank { "TV" }
            val logo = XtreamApiClient.jsonString(item, "logo")
                .takeIf { it.length <= 1024 && (it.startsWith("https://", true) || it.startsWith("http://", true)) }.orEmpty()
            RawM3uEntry(
                name = name.filter { it.code >= 32 }.trim().take(160).ifBlank { "Channel $id" },
                group = group.filter { it.code >= 32 }.trim().take(120).ifBlank { "TV" },
                tvgId = XtreamApiClient.jsonString(item, "xmltv_id").take(160),
                originalTvgId = "stalker:$id",
                tvgName = "",
                logoUrl = logo,
                country = "",
                language = "",
                quality = "",
                number = XtreamApiClient.jsonString(item, "number").toIntOrNull(),
                url = ProviderStreamReference(ProviderStreamReference.Kind.STALKER_CHANNEL, source.id, "", id).toUrl(),
                userAgent = "",
                referer = "",
                origin = "",
            )
        }
        if (entries.isEmpty()) throw IOException("Stalker portal returned no channels")
        return entries
    }

    fun resolveChannel(source: CustomSource, credentials: ProviderCredentials, channelId: String): String {
        validate(source, credentials)
        if (!channelId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) throw IOException("Invalid Stalker channel ID")
        val portal = portalUrl(source)
        val mac = normalizeMac(credentials.macAddress)
        val token = handshake(portal, mac)
        val channel = call(portal, mac, token, "itv", "get_all_channels")
            .firstOrNull { item ->
                XtreamApiClient.jsonString(item, "id").ifBlank { XtreamApiClient.jsonString(item, "ch_id") } == channelId
            }
        val command = channel?.let { XtreamApiClient.jsonString(it, "cmd") }
            ?.takeIf { it.isNotBlank() }
            ?: "ffrt http://localhost/ch/${channelId}_"
        val response = call(portal, mac, token, "itv", "create_link", "cmd" to command)
        val rawCommand = response.firstOrNull()?.let { XtreamApiClient.jsonString(it, "cmd") }
            ?: response.firstOrNull()?.let { XtreamApiClient.jsonString(it, "url") }.orEmpty()
        val streamUrl = cleanStalkerCommand(rawCommand)
        val scheme = PlaybackProtocolSupport.schemeOf(streamUrl)
        if (scheme !in setOf("http", "https", "rtsp", "rtmp", "udp") || streamUrl.length > 4096) {
            throw IOException("Stalker portal returned an unsupported stream link")
        }
        return streamUrl
    }

    private fun handshake(portal: HttpUrl, mac: String): String {
        val data = request(portal, mac, "", "stb", "handshake")
        val rawJs = data.opt("js")
        val jsObject = when (rawJs) {
            is JSONObject -> rawJs
            is String -> runCatching { JSONObject(rawJs) }.getOrNull()
            else -> null
        }
        val token = data.optJSONObject("meta")?.let { XtreamApiClient.jsonString(it, "token") }.orEmpty()
            .ifBlank { jsObject?.let { XtreamApiClient.jsonString(it, "token") }.orEmpty() }
            .ifBlank { XtreamApiClient.jsonString(data, "token") }
        if (token.isBlank() || token.length > 2048) throw IOException("Stalker handshake failed")
        return token
    }

    private fun call(portal: HttpUrl, mac: String, token: String, type: String, action: String, vararg extra: Pair<String, String>): List<JSONObject> {
        val root = request(portal, mac, token, type, action, *extra)
        val js = root.opt("js")
        val data = when (js) {
            is JSONObject -> js.optJSONArray("data") ?: if (js.has("id") || js.has("cmd")) JSONArray().put(js) else JSONArray()
            is JSONArray -> js
            is String -> runCatching { JSONObject(js).optJSONArray("data") }.getOrNull() ?: JSONArray()
            else -> root.optJSONArray("data") ?: JSONArray()
        }
        if (data.length() > MAX_CHANNELS) throw IOException("Stalker response exceeds item limit")
        return (0 until data.length()).mapNotNull { data.optJSONObject(it) }
    }

    private fun request(portal: HttpUrl, mac: String, token: String, type: String, action: String, vararg extra: Pair<String, String>): JSONObject {
        val builder = portal.newBuilder()
            .addQueryParameter("type", type)
            .addQueryParameter("action", action)
            .addQueryParameter("JsHttpRequest", "1-xml")
        extra.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        val headers = linkedMapOf(
            "User-Agent" to "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG250 stbapp ver: 2 rev: 250 Safari/533.3",
            "Cookie" to "mac=$mac; stb_lang=en; timezone=Europe%2FBerlin",
            "X-User-Agent" to "Model: MAG250; Link: Ethernet",
            "Referer" to portal.toString(),
            "Accept" to "application/json, text/javascript, */*; q=0.01",
        )
        if (token.isNotBlank()) headers["Authorization"] = "Bearer $token"
        return downloader.execute(
            rawUrl = builder.build().toString(),
            accept = "application/json, text/javascript, */*; q=0.01",
            requestHeaders = headers,
            sameOriginRedirectsOnly = true,
        ) { response ->
            val body = response.body ?: throw IOException("Empty Stalker response")
            val raw = body.byteStream().use { CustomSourceStore.readBoundedUtf8(it, MAX_JSON_BYTES) }
            val root = JSONObject(raw)
            val error = root.optString("error")
            if (error.isNotBlank() && error != "null") throw IOException("Stalker portal rejected the request")
            root
        }
    }

    private fun categoryNames(items: List<JSONObject>): Map<String, String> = items.mapNotNull { item ->
        val id = XtreamApiClient.jsonString(item, "id").ifBlank { XtreamApiClient.jsonString(item, "genre_id") }
        val name = XtreamApiClient.jsonString(item, "title").ifBlank { XtreamApiClient.jsonString(item, "name") }
        if (id.isBlank() || name.isBlank()) null else id to name.filter { it.code >= 32 }.trim().take(80)
    }.toMap()

    private fun cleanStalkerCommand(raw: String): String {
        val command = raw.trim().removePrefix("ffmpeg ").removePrefix("ffrt ").removePrefix("auto ").trim()
        val candidate = command.substringAfterLast(' ', command).trim().trim('"', '\'')
        return candidate.takeIf { it.contains("://") }.orEmpty()
    }

    private fun normalizeMac(value: String): String {
        val clean = value.trim().uppercase(Locale.ROOT)
        if (!MAC_REGEX.matches(clean)) throw IOException("Stalker MAC address must use the form 00:1A:79:XX:XX:XX")
        return clean
    }

    private fun portalUrl(source: CustomSource): HttpUrl {
        if (source.type != CustomSourceType.STALKER || !CustomSourceStore.isSafeProviderEndpoint(source.serverUrl)) {
            throw IOException("Invalid Stalker portal URL")
        }
        val base = source.serverUrl.trimEnd('/').toHttpUrlOrNull() ?: throw IOException("Invalid Stalker portal URL")
        val last = base.pathSegments.lastOrNull().orEmpty()
        if (last.equals("load.php", true) || last.equals("portal.php", true)) return base
        val builder = base.newBuilder()
        when {
            last.equals("server", true) -> builder.addPathSegment("load.php")
            last.equals("c", true) -> builder.addPathSegment("portal.php")
            else -> builder.addPathSegment("server").addPathSegment("load.php")
        }
        return builder.build()
    }

    private fun validate(source: CustomSource, credentials: ProviderCredentials) {
        portalUrl(source)
        normalizeMac(credentials.macAddress)
    }

    companion object {
        private const val MAX_CHANNELS = 30_000
        private const val MAX_JSON_BYTES = 32 * 1024 * 1024
        private val MAC_REGEX = Regex("^(?:[0-9A-F]{2}:){5}[0-9A-F]{2}$")
    }
}

private fun jsonString(obj: JSONObject, key: String): String = XtreamApiClient.jsonString(obj, key)
