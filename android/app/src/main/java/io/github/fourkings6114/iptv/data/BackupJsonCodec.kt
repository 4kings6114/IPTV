package io.github.fourkings6114.iptv.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JSON codec for 4Kings TV local & WebDAV backup files (schema v6).
 * Backward-compatible with schema v1–v5 backups; includes only remote [CustomSource] URLs that
 * pass the credential-like URL filter. Local M3U blobs and sensitive-looking URLs are omitted.
 * (local imported `.m3u` blobs remain device-local and are not duplicated inside small JSON backups).
 */
object BackupJsonCodec {
    const val CURRENT_SCHEMA = 6
    const val MAX_BACKUP_BYTES = 2 * 1024 * 1024

    /** Small cross-platform favorites-only file shared with 4Kings TV Desktop (Windows). */
    const val SHARED_FAVORITES_FORMAT = "4kings-tv-favorites"
    const val SHARED_FAVORITES_SCHEMA = 1
    const val MAX_SHARED_FAVORITES = 5000

    fun validateSize(raw: String) {
        require(raw.length <= MAX_BACKUP_BYTES && raw.toByteArray(Charsets.UTF_8).size <= MAX_BACKUP_BYTES) {
            "Backup exceeds 2 MiB safety limit"
        }
    }

    fun export(db: LocalDatabase, appVersion: String, settings: UserSettings? = null): String {
        val keys = db.getFavoriteKeys()
        val folders = db.getFolders()
        val members = db.getFolderChannelMap()
        val pinned = db.getPinnedKeys()
        val overrides = db.getChannelOverridesMap().values
        val folderArr = JSONArray()
        for (f in folders) {
            folderArr.put(
                JSONObject().apply {
                    put("id", f.id)
                    put("name", f.name)
                    put("color_hex", f.colorHex)
                    put("is_locked", f.isLocked)
                    put("channels", JSONArray(members[f.id]?.toList().orEmpty()))
                }
            )
        }
        val ovArr = JSONArray()
        for (ov in overrides) {
            ovArr.put(
                JSONObject().apply {
                    put("channel_key", ov.channelKey)
                    if (ov.customName.isNotBlank()) put("custom_name", ov.customName)
                    if (ov.hidden) put("hidden", true)
                    if (ov.locked) put("locked", true)
                    if (ov.aspectId.isNotBlank()) put("aspect_id", ov.aspectId)
                    if (ov.audioLang.isNotBlank()) put("audio_lang", ov.audioLang)
                    if (ov.subtitleLang.isNotBlank()) put("subtitle_lang", ov.subtitleLang)
                    if (ov.audioBoostPct != 100) put("audio_boost_pct", ov.audioBoostPct)
                    if (ov.preferLibVlc) put("prefer_lib_vlc", true)
                    if (ov.bufferPresetId.isNotBlank()) put("buffer_preset", ov.bufferPresetId)
                }
            )
        }
        val alertArr = JSONArray()
        for (a in db.getKeywordAlerts()) {
            alertArr.put(
                JSONObject().apply {
                    put("id", a.id)
                    put("keyword", a.keyword)
                    put("auto_remind", a.autoRemind)
                    put("enabled", a.enabled)
                    put("created_at", a.createdAt)
                }
            )
        }
        val profileArr = JSONArray()
        for (pr in db.getUserProfiles()) {
            val snap = db.loadProfileSnapshot(pr.id)
            profileArr.put(
                JSONObject().apply {
                    put("id", pr.id)
                    put("name", pr.name)
                    put("color_hex", pr.colorHex)
                    put("is_kids", pr.isKids)
                    put("default_pack_id", pr.defaultPackId)
                    put("created_at", pr.createdAt)
                    if (snap != null) {
                        put("favorites", JSONArray(snap.first))
                        put("pinned", JSONArray(snap.second))
                    }
                }
            )
        }
        val customSources = CustomSourceStore.decodeList(db.getMeta(CustomSourceStore.META_KEY))
        val backupSources = CustomSourceStore.encodeBackupList(customSources)
        val obj = JSONObject().apply {
            put("schema", CURRENT_SCHEMA)
            if (settings != null) put("settings", BackupSettingsCodec.encode(settings))
            put(
                "excludes",
                JSONArray(
                    listOf(
                        "local_m3u_files",
                        "credentials",
                        "credentialed_custom_source_urls",
                        "parental_security",
                        "device_permissions",
                    )
                ),
            )
            put("omitted_custom_source_count", backupSources.omittedCredentialedSources)
            put("app", "4Kings TV")
            put("version", appVersion)
            put("exported_at_ms", System.currentTimeMillis())
            put("favorites", JSONArray(keys.toList()))
            put("pinned", JSONArray(pinned))
            put("folders", folderArr)
            put("overrides", ovArr)
            put("keyword_alerts", alertArr)
            put("profiles", profileArr)
            put("custom_sources", backupSources.sources)
        }
        return obj.toString(2).also(::validateSize)
    }

    /**
     * Pure builder for the small cross-platform favorites file (Android <-> Windows).
     * Only channel keys travel; names/URLs stay device-local on purpose.
     */
    fun buildSharedFavorites(
        keys: Collection<String>,
        appVersion: String,
        platform: String,
        exportedAtMs: Long,
    ): String {
        val arr = JSONArray()
        val seen = LinkedHashSet<String>()
        for (raw in keys) {
            val key = raw.trim()
            if (key.isEmpty() || key.length > 256) continue
            if (!seen.add(key)) continue
            arr.put(key)
            if (seen.size >= MAX_SHARED_FAVORITES) break
        }
        val obj = JSONObject().apply {
            put("format", SHARED_FAVORITES_FORMAT)
            put("schema", SHARED_FAVORITES_SCHEMA)
            put("app", "4Kings TV")
            put("platform", platform)
            put("version", appVersion)
            put("exported_at_ms", exportedAtMs)
            put("favorites", arr)
        }
        return obj.toString(2).also(::validateSize)
    }

    fun exportSharedFavorites(db: LocalDatabase, appVersion: String): String =
        buildSharedFavorites(db.getFavoriteKeys(), appVersion, "android", System.currentTimeMillis())

    /**
     * Pure parser for the shared favorites format. Returns the cleaned key list when [raw]
     * is a shared-favorites file, null when it is some other JSON (e.g. a full backup).
     */
    fun parseSharedFavorites(raw: String): List<String>? {
        val obj = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return null
        }
        if (obj.optString("format") != SHARED_FAVORITES_FORMAT) return null
        val schema = obj.optInt("schema", 1)
        require(schema in 1..SHARED_FAVORITES_SCHEMA) { "Unsupported shared favorites schema" }
        val arr = obj.optJSONArray("favorites")
            ?: throw IllegalArgumentException("Invalid shared favorites JSON")
        val keys = ArrayList<String>(arr.length())
        val seen = HashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
            val key = arr.optString(i, "").trim()
            if (key.isEmpty() || key.length > 256) continue
            if (seen.add(key)) keys.add(key)
            if (keys.size >= MAX_SHARED_FAVORITES) break
        }
        return keys
    }

    fun import(db: LocalDatabase, raw: String): Int {
        validateSize(raw)
        // Cross-platform favorites file (Android <-> Windows): merge, never replace,
        // so importing from the other device cannot wipe local favorites.
        parseSharedFavorites(raw)?.let { shared ->
            val merged = LinkedHashSet(db.getFavoriteKeys())
            val before = merged.size
            for (key in shared) {
                merged.add(key)
                if (merged.size >= MAX_SHARED_FAVORITES * 4) break
            }
            db.replaceFavorites(merged)
            return merged.size - before
        }
        val obj = JSONObject(raw)
        require(obj.optInt("schema", 1) in 1..CURRENT_SCHEMA) { "Unsupported backup schema" }
        val arr = obj.optJSONArray("favorites") ?: obj.optJSONArray("channels")
            ?: throw IllegalArgumentException("Invalid favorites JSON")
        val keys = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optString(i, "").trim()
            if (item.isNotEmpty() && item.length <= 256) keys.add(item)
        }
        db.replaceFavorites(keys)

        obj.optJSONArray("pinned")?.let { pinArr ->
            val pins = ArrayList<String>(pinArr.length())
            for (i in 0 until pinArr.length()) {
                val p = pinArr.optString(i, "").trim()
                if (p.isNotEmpty() && p.length <= 256) pins.add(p)
            }
            db.replacePinnedKeys(pins)
        }

        obj.optJSONArray("folders")?.let { fArr ->
            val folders = ArrayList<FavoriteFolder>(fArr.length())
            val members = LinkedHashMap<String, List<String>>()
            for (i in 0 until fArr.length()) {
                val fo = fArr.optJSONObject(i) ?: continue
                val id = fo.optString("id", "").trim().take(64)
                val name = fo.optString("name", "").trim().take(48)
                if (id.isEmpty() || name.isEmpty()) continue
                val color = fo.optLong("color_hex", 0xFF38BDF8L)
                val isLocked = fo.optBoolean("is_locked", false)
                folders.add(FavoriteFolder(id = id, name = name, colorHex = color, sortOrder = i, isLocked = isLocked))
                val chArr = fo.optJSONArray("channels")
                val chList = ArrayList<String>()
                if (chArr != null) {
                    for (j in 0 until chArr.length()) {
                        val ck = chArr.optString(j, "").trim()
                        if (ck.isNotEmpty() && ck.length <= 256) chList.add(ck)
                    }
                }
                members[id] = chList
            }
            db.replaceFoldersAndMembers(folders, members)
        }

        obj.optJSONArray("overrides")?.let { ovArr ->
            val list = ArrayList<ChannelOverride>(ovArr.length())
            for (i in 0 until ovArr.length()) {
                val o = ovArr.optJSONObject(i) ?: continue
                val ck = o.optString("channel_key", "").trim()
                if (ck.isEmpty() || ck.length > 256) continue
                list.add(
                    ChannelOverride(
                        channelKey = ck,
                        customName = o.optString("custom_name", "").trim().take(80),
                        hidden = o.optBoolean("hidden", false),
                        locked = o.optBoolean("locked", false),
                        aspectId = o.optString("aspect_id", "").trim().take(24),
                        audioLang = o.optString("audio_lang", "").trim().take(16),
                        subtitleLang = o.optString("subtitle_lang", "").trim().take(16),
                        audioBoostPct = o.optInt("audio_boost_pct", 100).coerceIn(100, 200),
                        preferLibVlc = o.optBoolean("prefer_lib_vlc", false),
                        bufferPresetId = o.optString("buffer_preset", "").trim().take(16),
                    )
                )
            }
            db.replaceChannelOverrides(list)
        }

        obj.optJSONArray("keyword_alerts")?.let { kaArr ->
            val list = ArrayList<KeywordAlert>(kaArr.length())
            for (i in 0 until kaArr.length()) {
                val o = kaArr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim().take(48)
                val kw = o.optString("keyword", "").trim().take(64)
                if (id.isEmpty() || kw.length < 2) continue
                list.add(
                    KeywordAlert(
                        id = id,
                        keyword = kw,
                        autoRemind = o.optBoolean("auto_remind", true),
                        enabled = o.optBoolean("enabled", true),
                        createdAt = o.optLong("created_at", System.currentTimeMillis()),
                    )
                )
            }
            db.replaceKeywordAlerts(list)
        }

        obj.optJSONArray("profiles")?.let { pArr ->
            for (i in 0 until pArr.length()) {
                val o = pArr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim().take(48)
                val name = o.optString("name", "").trim().take(36)
                if (id.isEmpty() || name.isEmpty()) continue
                db.upsertUserProfile(
                    UserProfile(
                        id = id,
                        name = name,
                        colorHex = o.optLong("color_hex", 0xFF38BDF8L),
                        isKids = o.optBoolean("is_kids", false),
                        defaultPackId = o.optString("default_pack_id", "full").ifBlank { "full" },
                        createdAt = o.optLong("created_at", System.currentTimeMillis()),
                    )
                )
                val pf = o.optJSONArray("favorites")
                val pp = o.optJSONArray("pinned")
                if (pf != null || pp != null) {
                    val fList = if (pf != null) List(pf.length()) { pf.optString(it, "").trim() }.filter { it.isNotEmpty() } else emptyList()
                    val pList = if (pp != null) List(pp.length()) { pp.optString(it, "").trim() }.filter { it.isNotEmpty() } else emptyList()
                    db.saveProfileSnapshot(id, fList, pList)
                }
            }
        }

        // Optional v5 remote custom M3U / XMLTV sources (merge while preserving existing local file sources).
        obj.optJSONArray("custom_sources")?.let { csArr ->
            val importedRemote = CustomSourceStore.decodeArray(csArr, allowLocal = false)
            val existingLocal = CustomSourceStore.decodeList(db.getMeta(CustomSourceStore.META_KEY))
                .filter { it.isLocal }
            val merged = (existingLocal + importedRemote)
                .distinctBy { it.id }
                .take(CustomSourceStore.MAX_SOURCES)
            db.putMeta(CustomSourceStore.META_KEY, CustomSourceStore.encodeList(merged).toString())
        }
        return keys.size
    }
}
