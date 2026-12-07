package io.github.fourkings6114.iptv.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

/**
 * WAL-mode SQLite store with prepared bulk inserts so ~5,000 channels and 150k+ XMLTV
 * programmes sync in ~1-2s with low peak memory and instant offline cold startup.
 */
class LocalDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.execSQL("PRAGMA synchronous = NORMAL")
        db.execSQL("PRAGMA temp_store = MEMORY")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE channels (
                pack_id TEXT NOT NULL,
                channel_key TEXT NOT NULL,
                chno INTEGER,
                name TEXT NOT NULL,
                clean_name TEXT NOT NULL,
                group_title TEXT NOT NULL,
                tvg_id TEXT NOT NULL,
                orig_tvg_id TEXT NOT NULL,
                canonical_id TEXT NOT NULL,
                logo_url TEXT NOT NULL,
                country TEXT NOT NULL,
                language TEXT NOT NULL,
                quality TEXT NOT NULL,
                sources_json TEXT NOT NULL,
                sort_order INTEGER NOT NULL,
                PRIMARY KEY (pack_id, channel_key)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_channels_pack_order ON channels (pack_id, sort_order)")
        db.execSQL("CREATE INDEX idx_channels_pack_group ON channels (pack_id, group_title)")

        db.execSQL(
            """
            CREATE TABLE programmes (
                epg_scope TEXT NOT NULL,
                channel_id_key TEXT NOT NULL,
                start_ms INTEGER NOT NULL,
                stop_ms INTEGER NOT NULL,
                title TEXT NOT NULL,
                description TEXT NOT NULL,
                category TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX idx_prog_scope_ch_time ON programmes (epg_scope, channel_id_key, start_ms, stop_ms)"
        )
        db.execSQL(
            "CREATE INDEX idx_prog_scope_window ON programmes (epg_scope, start_ms, stop_ms)"
        )

        db.execSQL(
            """
            CREATE TABLE favorites (
                channel_key TEXT PRIMARY KEY,
                pinned_at INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE watch_history (
                channel_key TEXT PRIMARY KEY,
                last_watched_ms INTEGER NOT NULL,
                watch_count INTEGER NOT NULL,
                last_mirror_idx INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_history_recent ON watch_history (last_watched_ms DESC)")

        db.execSQL(
            """
            CREATE TABLE reminders (
                id TEXT PRIMARY KEY,
                channel_key TEXT NOT NULL,
                channel_name TEXT NOT NULL,
                channel_logo TEXT NOT NULL,
                pack_id TEXT NOT NULL,
                title TEXT NOT NULL,
                start_ms INTEGER NOT NULL,
                stop_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE sync_meta (
                meta_key TEXT PRIMARY KEY,
                meta_value TEXT NOT NULL
            )
            """.trimIndent()
        )

        createV2Tables(db)
    }

    private fun createV2Tables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS favorite_folders (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                color_hex INTEGER NOT NULL,
                sort_order INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS folder_channels (
                folder_id TEXT NOT NULL,
                channel_key TEXT NOT NULL,
                added_at INTEGER NOT NULL,
                PRIMARY KEY (folder_id, channel_key)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_folder_channels_folder ON folder_channels (folder_id, added_at)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pinned_channels (
                channel_key TEXT PRIMARY KEY,
                sort_order INTEGER NOT NULL DEFAULT 0,
                pinned_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createV2Tables(db)
        }
    }

    fun replaceChannels(packId: String, channels: List<Channel>) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("channels", "pack_id = ?", arrayOf(packId))
            val stmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO channels (
                    pack_id, channel_key, chno, name, clean_name, group_title,
                    tvg_id, orig_tvg_id, canonical_id, logo_url, country,
                    language, quality, sources_json, sort_order
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            try {
                for (ch in channels) {
                    stmt.clearBindings()
                    stmt.bindString(1, packId)
                    stmt.bindString(2, ch.key)
                    if (ch.number != null) stmt.bindLong(3, ch.number.toLong()) else stmt.bindNull(3)
                    stmt.bindString(4, ch.name)
                    stmt.bindString(5, ch.cleanName)
                    stmt.bindString(6, ch.group)
                    stmt.bindString(7, ch.tvgId)
                    stmt.bindString(8, ch.originalTvgId)
                    stmt.bindString(9, ch.canonicalId)
                    stmt.bindString(10, ch.logoUrl)
                    stmt.bindString(11, ch.country)
                    stmt.bindString(12, ch.language)
                    stmt.bindString(13, ch.quality)
                    stmt.bindString(14, encodeSources(ch.sources))
                    stmt.bindLong(15, ch.sortOrder.toLong())
                    stmt.executeInsert()
                }
            } finally {
                stmt.close()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getChannels(packId: String): List<Channel> {
        val db = readableDatabase
        val out = ArrayList<Channel>(256)
        db.rawQuery(
            """
            SELECT channel_key, chno, name, clean_name, group_title, tvg_id, orig_tvg_id,
                   canonical_id, logo_url, country, language, quality, sources_json, sort_order
            FROM channels
            WHERE pack_id = ?
            ORDER BY sort_order ASC
            """.trimIndent(),
            arrayOf(packId),
        ).use { c ->
            while (c.moveToNext()) {
                val sources = decodeSources(c.getString(12))
                if (sources.isEmpty()) continue
                out.add(
                    Channel(
                        key = c.getString(0),
                        packId = packId,
                        number = if (c.isNull(1)) null else c.getInt(1),
                        name = c.getString(2),
                        cleanName = c.getString(3),
                        group = c.getString(4),
                        tvgId = c.getString(5),
                        originalTvgId = c.getString(6),
                        canonicalId = c.getString(7),
                        logoUrl = c.getString(8),
                        country = c.getString(9),
                        language = c.getString(10),
                        quality = c.getString(11),
                        sources = sources,
                        sortOrder = c.getInt(13),
                    )
                )
            }
        }
        return out
    }

    fun replaceProgrammesStreaming(
        epgScope: String,
        writer: (insertBatch: (List<EpgProgramme>) -> Unit) -> Unit,
    ) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("programmes", "epg_scope = ?", arrayOf(epgScope))
            val stmt = db.compileStatement(
                """
                INSERT INTO programmes (
                    epg_scope, channel_id_key, start_ms, stop_ms, title, description, category
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            try {
                writer { batch ->
                    for (p in batch) {
                        stmt.clearBindings()
                        stmt.bindString(1, epgScope)
                        stmt.bindString(2, p.channelIdKey)
                        stmt.bindLong(3, p.startMs)
                        stmt.bindLong(4, p.stopMs)
                        stmt.bindString(5, p.title)
                        stmt.bindString(6, p.description)
                        stmt.bindString(7, p.category)
                        stmt.executeInsert()
                    }
                }
            } finally {
                stmt.close()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clearProgrammes() {
        writableDatabase.delete("programmes", null, null)
    }

    /**
     * Loads Now & Next EPG slots for all channels active in [nowMs, nowMs + 6h] in a single scan.
     */
    fun getNowNextMap(epgScope: String, nowMs: Long): Map<String, NowNext> {
        val db = readableDatabase
        val horizon = nowMs + 8L * 3_600_000L
        val nowMap = HashMap<String, EpgProgramme>(2_048)
        val nextMap = HashMap<String, EpgProgramme>(2_048)
        db.rawQuery(
            """
            SELECT channel_id_key, start_ms, stop_ms, title, description, category
            FROM programmes
            WHERE epg_scope = ? AND stop_ms > ? AND start_ms <= ?
            ORDER BY channel_id_key ASC, start_ms ASC
            """.trimIndent(),
            arrayOf(epgScope, nowMs.toString(), horizon.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val chKey = c.getString(0)
                val start = c.getLong(1)
                val stop = c.getLong(2)
                if (start <= nowMs && stop > nowMs) {
                    if (chKey !in nowMap) {
                        nowMap[chKey] = EpgProgramme(
                            chKey, start, stop, c.getString(3), c.getString(4), c.getString(5)
                        )
                    }
                } else if (start > nowMs && chKey !in nextMap) {
                    nextMap[chKey] = EpgProgramme(
                        chKey, start, stop, c.getString(3), c.getString(4), c.getString(5)
                    )
                }
            }
        }
        val allKeys = HashSet<String>(nowMap.size + nextMap.size).apply {
            addAll(nowMap.keys)
            addAll(nextMap.keys)
        }
        val result = HashMap<String, NowNext>(allKeys.size)
        for (k in allKeys) {
            result[k] = NowNext(now = nowMap[k], next = nextMap[k])
        }
        return result
    }

    fun getProgrammesForKeys(
        epgScope: String,
        channelIdKeys: Collection<String>,
        windowStartMs: Long,
        windowEndMs: Long,
    ): Map<String, List<EpgProgramme>> {
        if (channelIdKeys.isEmpty()) return emptyMap()
        val db = readableDatabase
        val out = HashMap<String, MutableList<EpgProgramme>>()
        val distinct = channelIdKeys.distinct()
        val chunkSize = 400
        var offset = 0
        while (offset < distinct.size) {
            val chunk = distinct.subList(offset, minOf(offset + chunkSize, distinct.size))
            val placeholders = chunk.joinToString(",") { "?" }
            val args = ArrayList<String>(chunk.size + 3).apply {
                add(epgScope)
                add(windowEndMs.toString())
                add(windowStartMs.toString())
                addAll(chunk)
            }
            db.rawQuery(
                """
                SELECT channel_id_key, start_ms, stop_ms, title, description, category
                FROM programmes
                WHERE epg_scope = ? AND start_ms < ? AND stop_ms > ?
                  AND channel_id_key IN ($placeholders)
                ORDER BY start_ms ASC
                """.trimIndent(),
                args.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(0)
                    out.getOrPut(key) { ArrayList() }.add(
                        EpgProgramme(
                            key, c.getLong(1), c.getLong(2),
                            c.getString(3), c.getString(4), c.getString(5),
                        )
                    )
                }
            }
            offset += chunkSize
        }
        return out
    }

    fun getFavoriteKeys(): Set<String> {
        val out = LinkedHashSet<String>()
        readableDatabase.rawQuery(
            "SELECT channel_key FROM favorites ORDER BY pinned_at DESC", null
        ).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    fun setFavorite(channelKey: String, favorite: Boolean) {
        val db = writableDatabase
        if (favorite) {
            val cv = ContentValues().apply {
                put("channel_key", channelKey)
                put("pinned_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("favorites", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } else {
            db.delete("favorites", "channel_key = ?", arrayOf(channelKey))
        }
    }

    fun replaceFavorites(keys: Collection<String>) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("favorites", null, null)
            var ts = System.currentTimeMillis()
            for (k in keys.distinct()) {
                if (k.isBlank()) continue
                val cv = ContentValues().apply {
                    put("channel_key", k)
                    put("pinned_at", ts--)
                }
                db.insert("favorites", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun recordWatch(channelKey: String, mirrorIndex: Int = 0) {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.execSQL(
            """
            INSERT INTO watch_history (channel_key, last_watched_ms, watch_count, last_mirror_idx)
            VALUES (?, ?, 1, ?)
            ON CONFLICT(channel_key) DO UPDATE SET
                last_watched_ms = excluded.last_watched_ms,
                watch_count = watch_history.watch_count + 1,
                last_mirror_idx = excluded.last_mirror_idx
            """.trimIndent(),
            arrayOf(channelKey, now, mirrorIndex),
        )
    }

    fun getHistory(limit: Int = 100): List<HistoryEntry> {
        val out = ArrayList<HistoryEntry>()
        readableDatabase.rawQuery(
            """
            SELECT channel_key, last_watched_ms, watch_count, last_mirror_idx
            FROM watch_history
            ORDER BY last_watched_ms DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(HistoryEntry(c.getString(0), c.getLong(1), c.getInt(2), c.getInt(3)))
            }
        }
        return out
    }

    fun clearHistory() {
        writableDatabase.delete("watch_history", null, null)
    }

    fun saveReminder(r: ProgrammeReminder) {
        val cv = ContentValues().apply {
            put("id", r.id)
            put("channel_key", r.channelKey)
            put("channel_name", r.channelName)
            put("channel_logo", r.channelLogo)
            put("pack_id", r.packId)
            put("title", r.title)
            put("start_ms", r.startMs)
            put("stop_ms", r.stopMs)
        }
        writableDatabase.insertWithOnConflict("reminders", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteReminder(id: String) {
        writableDatabase.delete("reminders", "id = ?", arrayOf(id))
    }

    fun getReminders(minStopMs: Long = 0L): List<ProgrammeReminder> {
        val out = ArrayList<ProgrammeReminder>()
        readableDatabase.rawQuery(
            """
            SELECT id, channel_key, channel_name, channel_logo, pack_id, title, start_ms, stop_ms
            FROM reminders
            WHERE stop_ms > ?
            ORDER BY start_ms ASC
            """.trimIndent(),
            arrayOf(minStopMs.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ProgrammeReminder(
                        id = c.getString(0),
                        channelKey = c.getString(1),
                        channelName = c.getString(2),
                        channelLogo = c.getString(3),
                        packId = c.getString(4),
                        title = c.getString(5),
                        startMs = c.getLong(6),
                        stopMs = c.getLong(7),
                    )
                )
            }
        }
        return out
    }

    fun getMeta(key: String): String? {
        readableDatabase.rawQuery(
            "SELECT meta_value FROM sync_meta WHERE meta_key = ?", arrayOf(key)
        ).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun putMeta(key: String, value: String) {
        val cv = ContentValues().apply {
            put("meta_key", key)
            put("meta_value", value)
        }
        writableDatabase.insertWithOnConflict("sync_meta", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // --- Custom Favorite Folders (schema v2) ---

    fun getFolders(): List<FavoriteFolder> {
        val out = ArrayList<FavoriteFolder>()
        readableDatabase.rawQuery(
            """
            SELECT id, name, color_hex, sort_order, created_at
            FROM favorite_folders
            ORDER BY sort_order ASC, created_at ASC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    FavoriteFolder(
                        id = c.getString(0),
                        name = c.getString(1),
                        colorHex = c.getLong(2),
                        sortOrder = c.getInt(3),
                        createdAt = c.getLong(4),
                    )
                )
            }
        }
        return out
    }

    fun upsertFolder(folder: FavoriteFolder) {
        val cv = ContentValues().apply {
            put("id", folder.id)
            put("name", folder.name)
            put("color_hex", folder.colorHex)
            put("sort_order", folder.sortOrder)
            put("created_at", folder.createdAt)
        }
        writableDatabase.insertWithOnConflict(
            "favorite_folders", null, cv, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun deleteFolder(folderId: String) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("folder_channels", "folder_id = ?", arrayOf(folderId))
            db.delete("favorite_folders", "id = ?", arrayOf(folderId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getFolderChannelMap(): Map<String, Set<String>> {
        val map = LinkedHashMap<String, MutableSet<String>>()
        readableDatabase.rawQuery(
            "SELECT folder_id, channel_key FROM folder_channels ORDER BY added_at ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val fid = c.getString(0)
                val ckey = c.getString(1)
                map.getOrPut(fid) { LinkedHashSet() }.add(ckey)
            }
        }
        return map
    }

    fun setChannelInFolder(folderId: String, channelKey: String, member: Boolean) {
        if (member) {
            val cv = ContentValues().apply {
                put("folder_id", folderId)
                put("channel_key", channelKey)
                put("added_at", System.currentTimeMillis())
            }
            writableDatabase.insertWithOnConflict(
                "folder_channels", null, cv, SQLiteDatabase.CONFLICT_REPLACE
            )
        } else {
            writableDatabase.delete(
                "folder_channels",
                "folder_id = ? AND channel_key = ?",
                arrayOf(folderId, channelKey),
            )
        }
    }

    fun replaceFoldersAndMembers(folders: List<FavoriteFolder>, members: Map<String, List<String>>) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("folder_channels", null, null)
            db.delete("favorite_folders", null, null)
            val now = System.currentTimeMillis()
            for ((idx, f) in folders.withIndex()) {
                val cv = ContentValues().apply {
                    put("id", f.id)
                    put("name", f.name)
                    put("color_hex", f.colorHex)
                    put("sort_order", idx)
                    put("created_at", if (f.createdAt > 0L) f.createdAt else now)
                }
                db.insertWithOnConflict("favorite_folders", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                val keys = members[f.id].orEmpty()
                for (ck in keys) {
                    val mcv = ContentValues().apply {
                        put("folder_id", f.id)
                        put("channel_key", ck)
                        put("added_at", now)
                    }
                    db.insertWithOnConflict("folder_channels", null, mcv, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // --- Pinned Home Channels (schema v2) ---

    fun getPinnedKeys(): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT channel_key FROM pinned_channels ORDER BY sort_order ASC, pinned_at ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    fun setPinned(channelKey: String, pinned: Boolean) {
        if (pinned) {
            val cv = ContentValues().apply {
                put("channel_key", channelKey)
                put("sort_order", getPinnedKeys().size)
                put("pinned_at", System.currentTimeMillis())
            }
            writableDatabase.insertWithOnConflict(
                "pinned_channels", null, cv, SQLiteDatabase.CONFLICT_REPLACE
            )
        } else {
            writableDatabase.delete("pinned_channels", "channel_key = ?", arrayOf(channelKey))
        }
    }

    fun replacePinnedKeys(keys: List<String>) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("pinned_channels", null, null)
            val now = System.currentTimeMillis()
            keys.distinct().forEachIndexed { idx, ck ->
                val cv = ContentValues().apply {
                    put("channel_key", ck)
                    put("sort_order", idx)
                    put("pinned_at", now)
                }
                db.insertWithOnConflict("pinned_channels", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun encodeSources(sources: List<StreamSource>): String {
        val arr = JSONArray()
        for (s in sources) {
            arr.put(
                JSONObject().apply {
                    put("u", s.url)
                    put("l", s.label)
                    if (s.quality.isNotEmpty()) put("q", s.quality)
                    if (s.userAgent.isNotEmpty()) put("ua", s.userAgent)
                    if (s.referer.isNotEmpty()) put("ref", s.referer)
                    if (s.origin.isNotEmpty()) put("org", s.origin)
                    if (s.isBackup) put("b", true)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeSources(raw: String): List<StreamSource> {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<StreamSource>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("u", "")
            if (url.isEmpty()) continue
            out.add(
                StreamSource(
                    url = url,
                    label = o.optString("l", "Stream #${i + 1}"),
                    quality = o.optString("q", ""),
                    userAgent = o.optString("ua", ""),
                    referer = o.optString("ref", ""),
                    origin = o.optString("org", ""),
                    isBackup = o.optBoolean("b", false),
                )
            )
        }
        return out
    }

    companion object {
        private const val DB_NAME = "fourkings_tv.db"
        private const val DB_VERSION = 2
    }
}
