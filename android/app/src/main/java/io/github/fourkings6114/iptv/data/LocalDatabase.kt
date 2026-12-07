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
        db.execSQL("PRAGMA cache_size = -8192")
        runCatching { db.execSQL("PRAGMA mmap_size = 33554432") }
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
        createV3Tables(db)
        createV4Tables(db)
    }

    private fun createV2Tables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS favorite_folders (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                color_hex INTEGER NOT NULL,
                sort_order INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                is_locked INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS folder_channels (
                folder_id TEXT NOT NULL,
                channel_key TEXT NOT NULL,
                sort_order INTEGER NOT NULL DEFAULT 0,
                added_at INTEGER NOT NULL,
                PRIMARY KEY (folder_id, channel_key)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_folder_channels_folder ON folder_channels (folder_id, sort_order, added_at)"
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

    private fun createV3Tables(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("ALTER TABLE favorite_folders ADD COLUMN is_locked INTEGER NOT NULL DEFAULT 0")
        }
        runCatching {
            db.execSQL("ALTER TABLE folder_channels ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0")
        }
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS channel_health (
                channel_key TEXT PRIMARY KEY,
                status TEXT NOT NULL,
                http_code INTEGER,
                latency_ms INTEGER NOT NULL DEFAULT 0,
                checked_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS channel_overrides (
                channel_key TEXT PRIMARY KEY,
                custom_name TEXT NOT NULL DEFAULT '',
                hidden INTEGER NOT NULL DEFAULT 0,
                locked INTEGER NOT NULL DEFAULT 0,
                aspect_id TEXT NOT NULL DEFAULT '',
                audio_lang TEXT NOT NULL DEFAULT '',
                subtitle_lang TEXT NOT NULL DEFAULT '',
                audio_boost_pct INTEGER NOT NULL DEFAULT 100
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS recordings (
                id TEXT PRIMARY KEY,
                channel_key TEXT NOT NULL,
                channel_name TEXT NOT NULL,
                title TEXT NOT NULL,
                file_path TEXT NOT NULL,
                content_uri TEXT NOT NULL DEFAULT '',
                started_at INTEGER NOT NULL,
                duration_sec INTEGER NOT NULL DEFAULT 0,
                size_bytes INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'COMPLETED'
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS scheduled_recordings (
                id TEXT PRIMARY KEY,
                channel_key TEXT NOT NULL,
                channel_name TEXT NOT NULL,
                channel_logo TEXT NOT NULL DEFAULT '',
                pack_id TEXT NOT NULL,
                title TEXT NOT NULL,
                start_ms INTEGER NOT NULL,
                stop_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createV4Tables(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("ALTER TABLE channels ADD COLUMN catchup_mode TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE channels ADD COLUMN catchup_source TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE channels ADD COLUMN catchup_days INTEGER NOT NULL DEFAULT 0")
        }
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS keyword_alerts (
                id TEXT PRIMARY KEY,
                keyword TEXT NOT NULL,
                auto_remind INTEGER NOT NULL DEFAULT 1,
                enabled INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS host_qos (
                host TEXT PRIMARY KEY,
                ok_count INTEGER NOT NULL DEFAULT 0,
                error_count INTEGER NOT NULL DEFAULT 0,
                total_ttff_ms INTEGER NOT NULL DEFAULT 0,
                last_http_code INTEGER,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS user_profiles (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                color_hex INTEGER NOT NULL,
                is_kids INTEGER NOT NULL DEFAULT 0,
                default_pack_id TEXT NOT NULL DEFAULT 'full',
                favs_json TEXT NOT NULL DEFAULT '[]',
                pinned_json TEXT NOT NULL DEFAULT '[]',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createV2Tables(db)
        }
        if (oldVersion < 3) {
            createV3Tables(db)
        }
        if (oldVersion < 4) {
            createV4Tables(db)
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
                    language, quality, sources_json, sort_order,
                    catchup_mode, catchup_source, catchup_days
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
                    stmt.bindString(16, ch.catchupMode)
                    stmt.bindString(17, ch.catchupSource)
                    stmt.bindLong(18, ch.catchupDays.toLong())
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
        return db.rawQuery(
            """
            SELECT channel_key, chno, name, clean_name, group_title, tvg_id, orig_tvg_id,
                   canonical_id, logo_url, country, language, quality, sources_json, sort_order,
                   catchup_mode, catchup_source, catchup_days
            FROM channels
            WHERE pack_id = ?
            ORDER BY sort_order ASC
            """.trimIndent(),
            arrayOf(packId),
        ).use { c ->
            val out = ArrayList<Channel>(c.count.coerceAtLeast(16))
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
                        catchupMode = c.getString(14) ?: "",
                        catchupSource = c.getString(15) ?: "",
                        catchupDays = c.getInt(16),
                    )
                )
            }
            out
        }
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
            arrayOf<Any>(channelKey, now, mirrorIndex),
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
            SELECT id, name, color_hex, sort_order, created_at, is_locked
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
                        isLocked = c.getInt(5) != 0,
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
            put("is_locked", if (folder.isLocked) 1 else 0)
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
            "SELECT folder_id, channel_key FROM folder_channels ORDER BY sort_order ASC, added_at ASC",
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
            val currentSize = getFolderChannelMap()[folderId]?.size ?: 0
            val cv = ContentValues().apply {
                put("folder_id", folderId)
                put("channel_key", channelKey)
                put("sort_order", currentSize)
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

    fun replaceFolderMemberOrder(folderId: String, orderedKeys: List<String>) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val now = System.currentTimeMillis()
            db.delete("folder_channels", "folder_id = ?", arrayOf(folderId))
            orderedKeys.distinct().forEachIndexed { idx, ck ->
                val cv = ContentValues().apply {
                    put("folder_id", folderId)
                    put("channel_key", ck)
                    put("sort_order", idx)
                    put("added_at", now + idx)
                }
                db.insertWithOnConflict("folder_channels", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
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
                    put("is_locked", if (f.isLocked) 1 else 0)
                }
                db.insertWithOnConflict("favorite_folders", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                val keys = members[f.id].orEmpty()
                keys.distinct().forEachIndexed { mIdx, ck ->
                    val mcv = ContentValues().apply {
                        put("folder_id", f.id)
                        put("channel_key", ck)
                        put("sort_order", mIdx)
                        put("added_at", now + mIdx)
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

    // --- Channel Health / Geo-block Memory (schema v3) ---

    fun getChannelHealthMap(): Map<String, ChannelHealthRecord> {
        val out = HashMap<String, ChannelHealthRecord>()
        readableDatabase.rawQuery(
            "SELECT channel_key, status, http_code, latency_ms, checked_at FROM channel_health",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(0)
                val status = runCatching { ProbeStatus.valueOf(c.getString(1)) }.getOrDefault(ProbeStatus.ERROR)
                val code = if (c.isNull(2)) null else c.getInt(2)
                out[key] = ChannelHealthRecord(
                    channelKey = key,
                    status = status,
                    httpCode = code,
                    latencyMs = c.getLong(3),
                    checkedAtMs = c.getLong(4),
                )
            }
        }
        return out
    }

    fun upsertChannelHealth(record: ChannelHealthRecord) {
        val cv = ContentValues().apply {
            put("channel_key", record.channelKey)
            put("status", record.status.name)
            if (record.httpCode != null) put("http_code", record.httpCode) else putNull("http_code")
            put("latency_ms", record.latencyMs)
            put("checked_at", if (record.checkedAtMs > 0L) record.checkedAtMs else System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("channel_health", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun clearChannelHealth() {
        writableDatabase.delete("channel_health", null, null)
    }

    // --- Per-Channel Overrides & Preferences (schema v3) ---

    fun getChannelOverridesMap(): Map<String, ChannelOverride> {
        val out = HashMap<String, ChannelOverride>()
        readableDatabase.rawQuery(
            """
            SELECT channel_key, custom_name, hidden, locked, aspect_id, audio_lang, subtitle_lang, audio_boost_pct
            FROM channel_overrides
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(0)
                out[key] = ChannelOverride(
                    channelKey = key,
                    customName = c.getString(1) ?: "",
                    hidden = c.getInt(2) != 0,
                    locked = c.getInt(3) != 0,
                    aspectId = c.getString(4) ?: "",
                    audioLang = c.getString(5) ?: "",
                    subtitleLang = c.getString(6) ?: "",
                    audioBoostPct = c.getInt(7).coerceIn(100, 200),
                )
            }
        }
        return out
    }

    fun getChannelOverride(channelKey: String): ChannelOverride? {
        readableDatabase.rawQuery(
            """
            SELECT channel_key, custom_name, hidden, locked, aspect_id, audio_lang, subtitle_lang, audio_boost_pct
            FROM channel_overrides WHERE channel_key = ?
            """.trimIndent(),
            arrayOf(channelKey),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return ChannelOverride(
                channelKey = c.getString(0),
                customName = c.getString(1) ?: "",
                hidden = c.getInt(2) != 0,
                locked = c.getInt(3) != 0,
                aspectId = c.getString(4) ?: "",
                audioLang = c.getString(5) ?: "",
                subtitleLang = c.getString(6) ?: "",
                audioBoostPct = c.getInt(7).coerceIn(100, 200),
            )
        }
    }

    fun upsertChannelOverride(ov: ChannelOverride) {
        val isEmpty = ov.customName.isBlank() &&
            !ov.hidden &&
            !ov.locked &&
            ov.aspectId.isBlank() &&
            ov.audioLang.isBlank() &&
            ov.subtitleLang.isBlank() &&
            ov.audioBoostPct == 100
        if (isEmpty) {
            writableDatabase.delete("channel_overrides", "channel_key = ?", arrayOf(ov.channelKey))
            return
        }
        val cv = ContentValues().apply {
            put("channel_key", ov.channelKey)
            put("custom_name", ov.customName.trim().take(80))
            put("hidden", if (ov.hidden) 1 else 0)
            put("locked", if (ov.locked) 1 else 0)
            put("aspect_id", ov.aspectId.take(24))
            put("audio_lang", ov.audioLang.take(16))
            put("subtitle_lang", ov.subtitleLang.take(16))
            put("audio_boost_pct", ov.audioBoostPct.coerceIn(100, 200))
        }
        writableDatabase.insertWithOnConflict("channel_overrides", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun replaceChannelOverrides(list: List<ChannelOverride>) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("channel_overrides", null, null)
            for (ov in list) {
                val cv = ContentValues().apply {
                    put("channel_key", ov.channelKey)
                    put("custom_name", ov.customName.trim().take(80))
                    put("hidden", if (ov.hidden) 1 else 0)
                    put("locked", if (ov.locked) 1 else 0)
                    put("aspect_id", ov.aspectId.take(24))
                    put("audio_lang", ov.audioLang.take(16))
                    put("subtitle_lang", ov.subtitleLang.take(16))
                    put("audio_boost_pct", ov.audioBoostPct.coerceIn(100, 200))
                }
                db.insertWithOnConflict("channel_overrides", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // --- Live DVR Recordings & Scheduled EPG Recordings (schema v3) ---

    fun getRecordings(): List<RecordingEntry> {
        val out = ArrayList<RecordingEntry>()
        readableDatabase.rawQuery(
            """
            SELECT id, channel_key, channel_name, title, file_path, content_uri, started_at, duration_sec, size_bytes, status
            FROM recordings ORDER BY started_at DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    RecordingEntry(
                        id = c.getString(0),
                        channelKey = c.getString(1),
                        channelName = c.getString(2),
                        title = c.getString(3),
                        filePath = c.getString(4),
                        contentUri = c.getString(5) ?: "",
                        startedAtMs = c.getLong(6),
                        durationSec = c.getLong(7),
                        sizeBytes = c.getLong(8),
                        status = c.getString(9) ?: "COMPLETED",
                    )
                )
            }
        }
        return out
    }

    fun upsertRecording(rec: RecordingEntry) {
        val cv = ContentValues().apply {
            put("id", rec.id)
            put("channel_key", rec.channelKey)
            put("channel_name", rec.channelName)
            put("title", rec.title)
            put("file_path", rec.filePath)
            put("content_uri", rec.contentUri)
            put("started_at", rec.startedAtMs)
            put("duration_sec", rec.durationSec)
            put("size_bytes", rec.sizeBytes)
            put("status", rec.status)
        }
        writableDatabase.insertWithOnConflict("recordings", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteRecording(id: String) {
        writableDatabase.delete("recordings", "id = ?", arrayOf(id))
    }

    fun getScheduledRecordings(): List<ScheduledRecording> {
        val out = ArrayList<ScheduledRecording>()
        readableDatabase.rawQuery(
            """
            SELECT id, channel_key, channel_name, channel_logo, pack_id, title, start_ms, stop_ms
            FROM scheduled_recordings ORDER BY start_ms ASC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ScheduledRecording(
                        id = c.getString(0),
                        channelKey = c.getString(1),
                        channelName = c.getString(2),
                        channelLogo = c.getString(3) ?: "",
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

    fun upsertScheduledRecording(sr: ScheduledRecording) {
        val cv = ContentValues().apply {
            put("id", sr.id)
            put("channel_key", sr.channelKey)
            put("channel_name", sr.channelName)
            put("channel_logo", sr.channelLogo)
            put("pack_id", sr.packId)
            put("title", sr.title)
            put("start_ms", sr.startMs)
            put("stop_ms", sr.stopMs)
        }
        writableDatabase.insertWithOnConflict("scheduled_recordings", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteScheduledRecording(id: String) {
        writableDatabase.delete("scheduled_recordings", "id = ?", arrayOf(id))
    }

    // ---- Phase 4: Smart Keyword Alerts, Host QoS Telemetry & Multi-User Local Profiles ----

    fun getKeywordAlerts(): List<KeywordAlert> {
        val out = ArrayList<KeywordAlert>()
        readableDatabase.rawQuery(
            "SELECT id, keyword, auto_remind, enabled, created_at FROM keyword_alerts ORDER BY created_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    KeywordAlert(
                        id = c.getString(0),
                        keyword = c.getString(1),
                        autoRemind = c.getInt(2) != 0,
                        enabled = c.getInt(3) != 0,
                        createdAt = c.getLong(4),
                    )
                )
            }
        }
        return out
    }

    fun upsertKeywordAlert(alert: KeywordAlert) {
        val cv = ContentValues().apply {
            put("id", alert.id)
            put("keyword", alert.keyword.trim().take(64))
            put("auto_remind", if (alert.autoRemind) 1 else 0)
            put("enabled", if (alert.enabled) 1 else 0)
            put("created_at", alert.createdAt)
        }
        writableDatabase.insertWithOnConflict("keyword_alerts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteKeywordAlert(id: String) {
        writableDatabase.delete("keyword_alerts", "id = ?", arrayOf(id))
    }

    fun replaceKeywordAlerts(alerts: List<KeywordAlert>) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("keyword_alerts", null, null)
            for (a in alerts) {
                val cv = ContentValues().apply {
                    put("id", a.id)
                    put("keyword", a.keyword.trim().take(64))
                    put("auto_remind", if (a.autoRemind) 1 else 0)
                    put("enabled", if (a.enabled) 1 else 0)
                    put("created_at", a.createdAt)
                }
                db.insertWithOnConflict("keyword_alerts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getUpcomingProgrammesWindow(
        epgScope: String,
        fromMs: Long,
        toMs: Long,
        offsetMs: Long = 0L,
        limit: Int = 12_000,
    ): Map<String, List<EpgProgramme>> {
        val map = HashMap<String, MutableList<EpgProgramme>>(512)
        val rawFrom = fromMs - offsetMs
        val rawTo = toMs - offsetMs
        readableDatabase.rawQuery(
            """
            SELECT channel_id_key, start_ms, stop_ms, title, description, category
            FROM programmes
            WHERE epg_scope = ? AND stop_ms > ? AND start_ms <= ?
            ORDER BY start_ms ASC
            LIMIT ?
            """.trimIndent(),
            arrayOf(epgScope, rawFrom.toString(), rawTo.toString(), limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(0)
                val p = EpgProgramme(
                    channelIdKey = key,
                    startMs = c.getLong(1) + offsetMs,
                    stopMs = c.getLong(2) + offsetMs,
                    title = c.getString(3),
                    description = c.getString(4),
                    category = c.getString(5),
                )
                map.getOrPut(key) { ArrayList(4) }.add(p)
            }
        }
        return map
    }

    fun recordHostQos(host: String, ok: Boolean, ttffMs: Long = 0L, httpCode: Int? = null) {
        val clean = host.trim().lowercase().take(128)
        if (clean.isEmpty()) return
        val db = writableDatabase
        val now = System.currentTimeMillis()
        var curOk = 0
        var curErr = 0
        var curTotalTtff = 0L
        var lastCode: Int? = httpCode
        db.rawQuery(
            "SELECT ok_count, error_count, total_ttff_ms, last_http_code FROM host_qos WHERE host = ?",
            arrayOf(clean),
        ).use { c ->
            if (c.moveToFirst()) {
                curOk = c.getInt(0)
                curErr = c.getInt(1)
                curTotalTtff = c.getLong(2)
                if (lastCode == null && !c.isNull(3)) lastCode = c.getInt(3)
            }
        }
        val nextOk = curOk + if (ok) 1 else 0
        val nextErr = curErr + if (ok) 0 else 1
        val nextTtff = curTotalTtff + if (ok && ttffMs in 1..60_000L) ttffMs else 0L
        val cv = ContentValues().apply {
            put("host", clean)
            put("ok_count", nextOk)
            put("error_count", nextErr)
            put("total_ttff_ms", nextTtff)
            if (lastCode != null) put("last_http_code", lastCode) else putNull("last_http_code")
            put("updated_at", now)
        }
        db.insertWithOnConflict("host_qos", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getTopHostQos(limit: Int = 24): List<HostQosStats> {
        val out = ArrayList<HostQosStats>()
        readableDatabase.rawQuery(
            """
            SELECT host, ok_count, error_count, total_ttff_ms, last_http_code, updated_at
            FROM host_qos
            ORDER BY (ok_count + error_count) DESC, updated_at DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val ok = c.getInt(1)
                val err = c.getInt(2)
                val totalTtff = c.getLong(3)
                out.add(
                    HostQosStats(
                        host = c.getString(0),
                        okCount = ok,
                        errorCount = err,
                        avgTtffMs = if (ok > 0) totalTtff / ok else 0L,
                        lastHttpCode = if (c.isNull(4)) null else c.getInt(4),
                        updatedAt = c.getLong(5),
                    )
                )
            }
        }
        return out
    }

    fun clearHostQos() {
        writableDatabase.delete("host_qos", null, null)
    }

    fun getUserProfiles(): List<UserProfile> {
        val out = ArrayList<UserProfile>()
        readableDatabase.rawQuery(
            "SELECT id, name, color_hex, is_kids, default_pack_id, created_at FROM user_profiles ORDER BY created_at ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    UserProfile(
                        id = c.getString(0),
                        name = c.getString(1),
                        colorHex = c.getLong(2),
                        isKids = c.getInt(3) != 0,
                        defaultPackId = c.getString(4).ifBlank { "full" },
                        createdAt = c.getLong(5),
                    )
                )
            }
        }
        return out
    }

    fun upsertUserProfile(profile: UserProfile) {
        val db = writableDatabase
        var favsJson = "[]"
        var pinnedJson = "[]"
        db.rawQuery(
            "SELECT favs_json, pinned_json FROM user_profiles WHERE id = ?",
            arrayOf(profile.id),
        ).use { c ->
            if (c.moveToFirst()) {
                favsJson = c.getString(0) ?: "[]"
                pinnedJson = c.getString(1) ?: "[]"
            }
        }
        val cv = ContentValues().apply {
            put("id", profile.id)
            put("name", profile.name.trim().take(36))
            put("color_hex", profile.colorHex)
            put("is_kids", if (profile.isKids) 1 else 0)
            put("default_pack_id", profile.defaultPackId.ifBlank { "full" })
            put("favs_json", favsJson)
            put("pinned_json", pinnedJson)
            put("created_at", profile.createdAt)
        }
        db.insertWithOnConflict("user_profiles", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun saveProfileSnapshot(profileId: String, favs: Collection<String>, pinned: Collection<String>) {
        val cv = ContentValues().apply {
            put("favs_json", JSONArray(favs.toList()).toString())
            put("pinned_json", JSONArray(pinned.toList()).toString())
        }
        writableDatabase.update("user_profiles", cv, "id = ?", arrayOf(profileId))
    }

    fun loadProfileSnapshot(profileId: String): Pair<List<String>, List<String>>? {
        readableDatabase.rawQuery(
            "SELECT favs_json, pinned_json FROM user_profiles WHERE id = ?",
            arrayOf(profileId),
        ).use { c ->
            if (!c.moveToFirst()) return null
            fun parseArr(raw: String?): List<String> {
                val arr = runCatching { JSONArray(raw ?: "[]") }.getOrNull() ?: return emptyList()
                return List(arr.length()) { arr.optString(it, "").trim() }.filter { it.isNotEmpty() }
            }
            return parseArr(c.getString(0)) to parseArr(c.getString(1))
        }
    }

    fun deleteUserProfile(profileId: String) {
        if (profileId == UserProfile.DEFAULT_ID) return
        writableDatabase.delete("user_profiles", "id = ?", arrayOf(profileId))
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
        private const val DB_VERSION = 4
    }
}
