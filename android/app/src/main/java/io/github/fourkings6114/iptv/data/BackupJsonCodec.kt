package io.github.fourkings6114.iptv.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JSON codec for 4Kings TV local & WebDAV backup files (schema v7).
 * Reads legacy schema v1–v6 backups. Provider account credentials are included only when the caller
 * explicitly requests them for an encrypted envelope; local M3U blobs remain device-local.
 * (local imported `.m3u` blobs remain device-local and are not duplicated inside small JSON backups).
 */
object BackupJsonCodec {
    const val CURRENT_SCHEMA = 7
    const val MAX_BACKUP_BYTES = 2 * 1024 * 1024

    fun validateSize(raw: String) {
        require(raw.length <= MAX_BACKUP_BYTES && raw.toByteArray(Charsets.UTF_8).size <= MAX_BACKUP_BYTES) {
            "Backup exceeds 2 MiB safety limit"
        }
    }

    fun export(
        db: LocalDatabase,
        appVersion: String,
        settings: UserSettings? = null,
        includeProviders: Boolean = false,
        providerCredentials: Map<String, ProviderCredentials> = emptyMap(),
    ): String {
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
        val credentialedProviderIds = if (includeProviders) customSources.filter { source ->
            val credential = providerCredentials[source.id] ?: return@filter false
            when (source.type) {
                CustomSourceType.XTREAM -> credential.username.isNotBlank() && credential.password.isNotBlank()
                CustomSourceType.STALKER -> credential.macAddress.matches(Regex("^(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$"))
                CustomSourceType.M3U -> false
            }
        }.map { it.id }.toSet() else emptySet()
        val backupSources = CustomSourceStore.encodeBackupList(
            sources = customSources,
            includeProviders = includeProviders,
            providerCredentialSourceIds = credentialedProviderIds,
        )
        val includedIds = LinkedHashSet<String>()
        for (i in 0 until backupSources.sources.length()) {
            backupSources.sources.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let(includedIds::add)
        }
        val providerSecrets = JSONArray()
        if (includeProviders) {
            for (source in customSources) {
                if (source.id !in includedIds || source.type == CustomSourceType.M3U) continue
                val credentials = providerCredentials[source.id] ?: continue
                providerSecrets.put(JSONObject().apply {
                    put("source_id", source.id)
                    put("username", credentials.username)
                    put("password", credentials.password)
                    put("mac_address", credentials.macAddress)
                })
            }
        }
        val obj = JSONObject().apply {
            put("schema", CURRENT_SCHEMA)
            if (settings != null) put("settings", BackupSettingsCodec.encode(settings))
            put(
                "excludes",
                JSONArray(
                    listOf(
                        "local_m3u_files",
                        "webdav_credentials",
                        "parental_security",
                        "device_permissions",
                        "provider_credentials_in_plaintext",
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
            if (providerSecrets.length() > 0) put("provider_credentials", providerSecrets)
        }
        return obj.toString(2).also(::validateSize)
    }

    fun import(db: LocalDatabase, raw: String, allowProviderSources: Boolean = false): Int {
        validateSize(raw)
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

        // Optional remote M3U / XMLTV and encrypted provider sources; preserve device-local files.
        obj.optJSONArray("custom_sources")?.let { csArr ->
            val credentialIds = if (allowProviderSources) decodeProviderCredentials(obj).keys else emptySet()
            val importedRemote = CustomSourceStore.decodeArray(csArr, allowLocal = false)
                .filter { it.type == CustomSourceType.M3U || it.id in credentialIds }
            val existingLocal = CustomSourceStore.decodeList(db.getMeta(CustomSourceStore.META_KEY))
                .filter { it.isLocal }
            val merged = (existingLocal + importedRemote)
                .distinctBy { it.id }
                .take(CustomSourceStore.MAX_SOURCES)
            db.putMeta(CustomSourceStore.META_KEY, CustomSourceStore.encodeList(merged).toString())
        }
        return keys.size
    }

    /** Only the caller that authenticated an encrypted envelope may persist these credentials. */
    fun decodeProviderCredentials(obj: JSONObject): Map<String, ProviderCredentials> {
        val sources = CustomSourceStore.decodeArray(obj.optJSONArray("custom_sources") ?: JSONArray(), allowLocal = false)
            .filter { it.type != CustomSourceType.M3U }
            .associateBy { it.id }
        val secrets = obj.optJSONArray("provider_credentials") ?: return emptyMap()
        val result = LinkedHashMap<String, ProviderCredentials>()
        for (i in 0 until secrets.length()) {
            val item = secrets.optJSONObject(i) ?: continue
            val id = item.optString("source_id", "").trim()
            val source = sources[id] ?: continue
            if (id in result) continue
            val username = item.optString("username", "")
            val password = item.optString("password", "")
            val mac = item.optString("mac_address", "")
            val clean = when (source.type) {
                CustomSourceType.XTREAM -> {
                    if (username.isBlank() || password.isBlank() ||
                        !isSafeCredential(username) || !isSafeCredential(password)
                    ) continue
                    ProviderCredentials(username = username, password = password)
                }
                CustomSourceType.STALKER -> {
                    if (!mac.matches(Regex("^(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$"))) continue
                    ProviderCredentials(macAddress = mac.uppercase())
                }
                CustomSourceType.M3U -> continue
            }
            result[id] = clean
        }
        return result
    }

    private fun isSafeCredential(value: String): Boolean =
        value.length <= 512 && value.none { it.code < 32 || it.code == 127 }
}
