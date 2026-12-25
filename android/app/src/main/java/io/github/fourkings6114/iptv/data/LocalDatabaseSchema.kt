package io.github.fourkings6114.iptv.data

import android.database.sqlite.SQLiteDatabase

/** Extracted SQLite DDL definitions keeping [LocalDatabase] compact and focused on queries. */
internal object LocalDatabaseSchema {
    fun createAll(db: SQLiteDatabase) {
        createV1Tables(db)
        createV2Tables(db)
        createV3Tables(db)
        createV4Tables(db)
        createV5Tables(db)
        createV6Tables(db)
        createV7Tables(db)
    }

    internal fun createV1Tables(db: SQLiteDatabase) {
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

    }

    fun createV2Tables(db: SQLiteDatabase) {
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

    fun createV3Tables(db: SQLiteDatabase) {
        ensureColumn(db, "favorite_folders", "is_locked", "INTEGER NOT NULL DEFAULT 0")
        ensureColumn(db, "folder_channels", "sort_order", "INTEGER NOT NULL DEFAULT 0")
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
                audio_boost_pct INTEGER NOT NULL DEFAULT 100,
                prefer_lib_vlc INTEGER NOT NULL DEFAULT 0,
                buffer_preset TEXT NOT NULL DEFAULT ''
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

    fun createV4Tables(db: SQLiteDatabase) {
        ensureColumn(db, "channels", "catchup_mode", "TEXT NOT NULL DEFAULT ''")
        ensureColumn(db, "channels", "catchup_source", "TEXT NOT NULL DEFAULT ''")
        ensureColumn(db, "channels", "catchup_days", "INTEGER NOT NULL DEFAULT 0")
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

    fun createV5Tables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS catchup_queue (
                id TEXT PRIMARY KEY,
                channel_key TEXT NOT NULL,
                channel_name TEXT NOT NULL,
                channel_logo TEXT NOT NULL DEFAULT '',
                pack_id TEXT NOT NULL,
                title TEXT NOT NULL,
                start_ms INTEGER NOT NULL,
                stop_ms INTEGER NOT NULL,
                catchup_days INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'WAITING',
                notify_when_ready INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_catchup_queue_start ON catchup_queue (start_ms ASC)")
    }

    fun createV6Tables(db: SQLiteDatabase) {
        ensureColumn(db, "channel_overrides", "prefer_lib_vlc", "INTEGER NOT NULL DEFAULT 0")
    }

    fun createV7Tables(db: SQLiteDatabase) {
        ensureColumn(db, "channel_overrides", "buffer_preset", "TEXT NOT NULL DEFAULT ''")
    }

    private fun ensureColumn(
        db: SQLiteDatabase,
        tableName: String,
        columnName: String,
        columnDefinition: String,
    ) {
        val nameColumn = db.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
            val columnIndex = cursor.getColumnIndexOrThrow("name")
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(columnIndex))
            }
        }
        if (columnName !in nameColumn) {
            db.execSQL("ALTER TABLE $tableName ADD COLUMN $columnName $columnDefinition")
        }
    }
}
