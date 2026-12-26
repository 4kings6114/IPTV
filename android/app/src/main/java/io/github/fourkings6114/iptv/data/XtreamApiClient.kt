package io.github.fourkings6114.iptv.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** One movie entry in an Xtream VOD catalog (direct stream URL already built). */
data class XtreamVodItem(
    val id: String,
    val name: String,
    val posterUrl: String,
    val containerExtension: String,
    val rating: String,
    val year: String,
    val categoryName: String,
    val url: String,
)

/** One series entry in an Xtream catalog (episodes are fetched on demand). */
data class XtreamSeriesItem(
    val id: String,
    val name: String,
    val posterUrl: String,
    val categoryName: String,
    val rating: String,
    val year: String,
    val plot: String,
)

/** One playable episode of an Xtream series. */
data class XtreamEpisode(
    val id: String,
    val title: String,
    val season: Int,
    val episode: Int,
    val posterUrl: String,
    val url: String,
)

/** Movies + series fetched from one Xtream account. */
data class XtreamCatalog(
    val movies: List<XtreamVodItem>,
    val series: List<XtreamSeriesItem>,
)

/**
 * Minimal Xtream Codes API client (player_api.php) used for native Xtream login,
 * live-pack materialization and the VOD library. All functions are blocking and must
 * be called from a background dispatcher. Every payload is size-capped and parsed
 * defensively: malformed entries are skipped, never fatal.
 */
class XtreamApiClient(private val client: OkHttpClient) {

    /** True when the server accepts the credentials (user_info.auth == 1). */
    fun authenticate(server: String, username: String, password: String): Boolean {
        val url = buildApiUrl(server, username, password, emptyMap()) ?: return false
        val json = getJsonObject(url) ?: return false
        val auth = json.optJSONObject("user_info")?.opt("auth") ?: return false
        return auth.toString() == "1"
    }

    /** Live streams as regular playlist entries so the existing channel pipeline applies. */
    fun fetchLiveEntries(server: String, username: String, password: String): List<RawM3uEntry> {
        val categories = fetchCategories(server, username, password, "get_live_categories")
        val streams = getJsonArray(
            buildApiUrl(server, username, password, mapOf("action" to "get_live_streams")) ?: return emptyList(),
        ) ?: return emptyList()
        val out = ArrayList<RawM3uEntry>(streams.length().coerceAtMost(MAX_ITEMS))
        val seenStreamIds = HashSet<Int>()
        for (i in 0 until streams.length()) {
            if (out.size >= MAX_ITEMS) break
            val item = streams.optJSONObject(i) ?: continue
            val streamId = item.optInt("stream_id", 0)
            val name = item.optString("name").trim()
            if (streamId <= 0 || name.isEmpty()) continue
            if (!seenStreamIds.add(streamId)) continue
            val extension = item.optString("container_extension").trim().ifBlank { "ts" }
            out.add(
                RawM3uEntry(
                    name = name,
                    group = categories[item.optString("category_id")].orEmpty(),
                    tvgId = item.optString("epg_channel_id").trim(),
                    originalTvgId = "",
                    tvgName = name,
                    logoUrl = item.optString("stream_icon").trim(),
                    country = "",
                    language = "",
                    quality = "",
                    number = null,
                    url = buildStreamUrl(server, "live", username, password, streamId, extension) ?: continue,
                    userAgent = "",
                    referer = "",
                    origin = "",
                ),
            )
        }
        return out
    }

    /** Movies + series catalogs for the VOD library (categories resolved to names). */
    fun fetchCatalog(server: String, username: String, password: String): XtreamCatalog {
        val movieCategories = fetchCategories(server, username, password, "get_vod_categories")
        val movies = ArrayList<XtreamVodItem>()
        val seenMovieIds = HashSet<Int>()
        val movieArray = buildApiUrl(server, username, password, mapOf("action" to "get_vod_streams"))
            ?.let { getJsonArray(it) }
        if (movieArray != null) {
            for (i in 0 until movieArray.length()) {
                if (movies.size >= MAX_ITEMS) break
                val item = movieArray.optJSONObject(i) ?: continue
                val streamId = item.optInt("stream_id", 0)
                val name = item.optString("name").trim()
                if (streamId <= 0 || name.isEmpty()) continue
                if (!seenMovieIds.add(streamId)) continue
                val extension = item.optString("container_extension").trim().ifBlank { "mp4" }
                movies.add(
                    XtreamVodItem(
                        id = streamId.toString(),
                        name = name,
                        posterUrl = item.optString("stream_icon").trim(),
                        containerExtension = extension,
                        rating = item.optString("rating").trim(),
                        year = item.optString("releasedate").trim().take(4),
                        categoryName = movieCategories[item.optString("category_id")]
                            ?: UNCATEGORIZED,
                        url = buildStreamUrl(server, "movie", username, password, streamId, extension)
                            ?: continue,
                    ),
                )
            }
        }

        val seriesCategories = fetchCategories(server, username, password, "get_series_categories")
        val series = ArrayList<XtreamSeriesItem>()
        val seenSeriesIds = HashSet<Int>()
        val seriesArray = buildApiUrl(server, username, password, mapOf("action" to "get_series"))
            ?.let { getJsonArray(it) }
        if (seriesArray != null) {
            for (i in 0 until seriesArray.length()) {
                if (series.size >= MAX_ITEMS) break
                val item = seriesArray.optJSONObject(i) ?: continue
                val seriesId = item.optInt("series_id", 0)
                val name = item.optString("name").trim()
                if (seriesId <= 0 || name.isEmpty()) continue
                if (!seenSeriesIds.add(seriesId)) continue
                series.add(
                    XtreamSeriesItem(
                        id = seriesId.toString(),
                        name = name,
                        posterUrl = item.optString("cover").trim().ifBlank { item.optString("stream_icon").trim() },
                        categoryName = seriesCategories[item.optString("category_id")]
                            ?: UNCATEGORIZED,
                        rating = item.optString("rating").trim(),
                        year = item.optString("releaseDate").trim().take(4)
                            .ifBlank { item.optString("releasedate").trim().take(4) },
                        plot = item.optString("plot").trim().take(500),
                    ),
                )
            }
        }
        return XtreamCatalog(movies = movies, series = series)
    }

    /** Episodes of one series, flattened across seasons and sorted by season/episode. */
    fun fetchEpisodes(
        server: String,
        username: String,
        password: String,
        seriesId: String,
    ): List<XtreamEpisode> {
        val sid = seriesId.trim().toIntOrNull() ?: return emptyList()
        val root = getJsonObject(
            buildApiUrl(
                server, username, password,
                mapOf("action" to "get_series_info", "series_id" to sid.toString()),
            ) ?: return emptyList(),
        ) ?: return emptyList()
        val episodesBySeason = root.optJSONObject("episodes") ?: return emptyList()
        val out = ArrayList<XtreamEpisode>()
        val seenEpisodeIds = HashSet<Int>()
        val seasonKeys = episodesBySeason.keys()
        while (seasonKeys.hasNext()) {
            val seasonKey = seasonKeys.next()
            val seasonNumber = seasonKey.toIntOrNull() ?: continue
            val seasonArray = episodesBySeason.optJSONArray(seasonKey) ?: continue
            for (i in 0 until seasonArray.length()) {
                val item = seasonArray.optJSONObject(i) ?: continue
                val episodeId = item.optInt("id", 0)
                if (episodeId <= 0) continue
                if (!seenEpisodeIds.add(episodeId)) continue
                val extension = item.optString("container_extension").trim().ifBlank { "mp4" }
                val info = item.optJSONObject("info")
                out.add(
                    XtreamEpisode(
                        id = episodeId.toString(),
                        title = item.optString("title").trim()
                            .ifBlank { "Episode ${item.optInt("episode_num", i + 1)}" },
                        season = seasonNumber,
                        episode = item.optInt("episode_num", i + 1),
                        posterUrl = info?.optString("movie_image")?.trim().orEmpty(),
                        url = buildStreamUrl(server, "series", username, password, episodeId, extension)
                            ?: continue,
                    ),
                )
            }
        }
        return out.sortedWith(compareBy<XtreamEpisode> { it.season }.thenBy { it.episode })
    }

    private fun fetchCategories(
        server: String,
        username: String,
        password: String,
        action: String,
    ): Map<String, String> {
        val array = getJsonArray(
            buildApiUrl(server, username, password, mapOf("action" to action)) ?: return emptyMap(),
        ) ?: return emptyMap()
        val out = HashMap<String, String>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("category_id").trim()
            val name = item.optString("category_name").trim()
            if (id.isNotEmpty() && name.isNotEmpty()) out[id] = name
        }
        return out
    }

    private fun getJsonArray(url: HttpUrl): JSONArray? {
        val text = getBody(url) ?: return null
        return runCatching { JSONArray(text) }.getOrNull()
    }

    private fun getJsonObject(url: HttpUrl): JSONObject? {
        val text = getBody(url) ?: return null
        return runCatching { JSONObject(text) }.getOrNull()
    }

    private fun getBody(url: HttpUrl): String? {
        val request = Request.Builder().url(url).header("User-Agent", IptvRepository.APP_USER_AGENT).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Xtream HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty Xtream response")
            val length = body.contentLength()
            if (length > MAX_RESPONSE_BYTES) throw IOException("Xtream response too large")
            // Content-Length can be absent/dishonest; bound the actual stream too.
            return body.byteStream().use { BoundedTextReader.read(it, MAX_RESPONSE_BYTES.toInt()) }
        }
    }

    companion object {
        const val UNCATEGORIZED = "Uncategorized"
        private const val MAX_ITEMS = 20_000
        private const val MAX_RESPONSE_BYTES = 48L * 1024 * 1024

        /** Normalizes a server base URL (trailing slash removed) or returns null when unsafe. */
        fun normalizeServer(raw: String): String? {
            var clean = raw.trim().substringBefore('?').substringBefore('#').trimEnd('/')
            // Users often paste the full player_api.php endpoint; the client appends it itself.
            if (clean.endsWith("/player_api.php", ignoreCase = true)) {
                clean = clean.dropLast("/player_api.php".length).trimEnd('/')
            }
            if (clean.isEmpty() || clean.length > 2_048) return null
            if (!CustomSourceStore.isSafeRemoteSourceUrl(clean)) return null
            return clean
        }

        fun buildApiUrl(
            server: String,
            username: String,
            password: String,
            params: Map<String, String>,
        ): HttpUrl? {
            val base = normalizeServer(server)?.toHttpUrlOrNull() ?: return null
            val builder = base.newBuilder()
                .addPathSegment("player_api.php")
                .addQueryParameter("username", username)
                .addQueryParameter("password", password)
            params.forEach { (key, value) -> builder.addQueryParameter(key, value) }
            return builder.build()
        }

        /** Xtream direct stream URL: /{kind}/{username}/{password}/{id}.{extension} */
        fun buildStreamUrl(
            server: String,
            kind: String,
            username: String,
            password: String,
            streamId: Int,
            extension: String,
        ): String? {
            val base = normalizeServer(server)?.toHttpUrlOrNull() ?: return null
            val safeExtension = extension.trim().trimStart('.')
                .takeWhile { it.isLetterOrDigit() }.take(8).ifBlank { "ts" }
            return base.newBuilder()
                .addPathSegment(kind)
                .addPathSegment(username)
                .addPathSegment(password)
                .addPathSegment("$streamId.$safeExtension")
                .build()
                .toString()
        }
    }
}
