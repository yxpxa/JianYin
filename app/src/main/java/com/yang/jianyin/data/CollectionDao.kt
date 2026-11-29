package com.yang.jianyin.data

/** 我喜欢、播放历史、歌单的读写 */
class CollectionDao(private val database: MusicDatabase) {

    // ---------------- 我喜欢 ----------------

    /** 收藏的歌曲 id，最近收藏的在前 */
    fun favoriteIds(): List<Long> = queryIds("SELECT track_id FROM favorites ORDER BY added_at DESC")

    fun setFavorite(trackId: Long, favorite: Boolean) {
        val db = database.writableDatabase
        if (favorite) {
            db.execSQL(
                "INSERT OR REPLACE INTO favorites (track_id, added_at) VALUES (?, ?)",
                arrayOf<Any>(trackId, System.currentTimeMillis()),
            )
        } else {
            db.execSQL("DELETE FROM favorites WHERE track_id = ?", arrayOf<Any>(trackId))
        }
    }

    // ---------------- 播放历史 ----------------

    /** 记录一次播放：同一首歌只保留一条，更新时间并累计次数 */
    fun recordPlay(trackId: Long) {
        val db = database.writableDatabase
        val now = System.currentTimeMillis()
        val update = db.compileStatement(
            "UPDATE play_history SET played_at = ?, play_count = play_count + 1 WHERE track_id = ?",
        )
        update.bindLong(1, now)
        update.bindLong(2, trackId)
        if (update.executeUpdateDelete() == 0) {
            db.execSQL(
                "INSERT INTO play_history (track_id, played_at, play_count) VALUES (?, ?, 1)",
                arrayOf<Any>(trackId, now),
            )
        }
        // 只保留最近 MAX_HISTORY 条
        db.execSQL(
            "DELETE FROM play_history WHERE track_id NOT IN " +
                "(SELECT track_id FROM play_history ORDER BY played_at DESC LIMIT $MAX_HISTORY)",
        )
    }

    /** 最近播放的歌曲 id，最近的在前 */
    fun recentIds(): List<Long> =
        queryIds("SELECT track_id FROM play_history ORDER BY played_at DESC LIMIT $MAX_HISTORY")

    fun clearHistory() {
        database.writableDatabase.execSQL("DELETE FROM play_history")
    }

    // ---------------- 歌单 ----------------

    fun playlists(): List<PlaylistSummary> {
        val result = ArrayList<PlaylistSummary>()
        database.readableDatabase.rawQuery(
            """
            SELECT p.id, p.name,
                (SELECT COUNT(*) FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id
                 WHERE pt.playlist_id = p.id) AS cnt,
                (SELECT pt.track_id FROM playlist_tracks pt JOIN tracks t ON t.id = pt.track_id
                 WHERE pt.playlist_id = p.id ORDER BY pt.position LIMIT 1) AS cover,
                p.hide_in_library
            FROM playlists p
            ORDER BY p.sort_order, p.created_at
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                result += PlaylistSummary(
                    id = c.getLong(0),
                    name = c.getString(1),
                    trackCount = c.getInt(2),
                    coverTrackId = if (c.isNull(3)) null else c.getLong(3),
                    hiddenInLibrary = c.getInt(4) != 0,
                )
            }
        }
        return result
    }

    fun createPlaylist(name: String): Long {
        val now = System.currentTimeMillis()
        val stmt = database.writableDatabase.compileStatement(
            // 新歌单排在最后
            "INSERT INTO playlists (name, created_at, updated_at, sort_order) " +
                "VALUES (?, ?, ?, (SELECT COALESCE(MAX(sort_order), 0) + 1 FROM playlists))",
        )
        stmt.bindString(1, name)
        stmt.bindLong(2, now)
        stmt.bindLong(3, now)
        return stmt.executeInsert()
    }

    /** 按新顺序保存歌单列表 */
    fun reorderPlaylists(orderedIds: List<Long>) {
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            val update = db.compileStatement("UPDATE playlists SET sort_order = ? WHERE id = ?")
            orderedIds.forEachIndexed { index, id ->
                update.clearBindings()
                update.bindLong(1, index + 1L)
                update.bindLong(2, id)
                update.executeUpdateDelete()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun renamePlaylist(playlistId: Long, name: String) {
        database.writableDatabase.execSQL(
            "UPDATE playlists SET name = ?, updated_at = ? WHERE id = ?",
            arrayOf<Any>(name, System.currentTimeMillis(), playlistId),
        )
    }

    /** 设置歌单里的歌是否在歌曲库中隐藏 */
    fun setPlaylistHidden(playlistId: Long, hidden: Boolean) {
        database.writableDatabase.execSQL(
            "UPDATE playlists SET hide_in_library = ?, updated_at = ? WHERE id = ?",
            arrayOf<Any>(if (hidden) 1 else 0, System.currentTimeMillis(), playlistId),
        )
    }

    /** 所有"在歌曲库中隐藏"的歌单里的歌 */
    fun hiddenPlaylistTrackIds(): Set<Long> = queryIds(
        "SELECT DISTINCT pt.track_id FROM playlist_tracks pt JOIN playlists p ON p.id = pt.playlist_id " +
            "WHERE p.hide_in_library = 1",
    ).toSet()

    /** 删除歌单（歌单里的歌曲记录会被外键级联删除，歌曲文件本身不受影响） */
    fun deletePlaylist(playlistId: Long) {
        database.writableDatabase.execSQL("DELETE FROM playlists WHERE id = ?", arrayOf<Any>(playlistId))
    }

    /** 歌单里的歌曲 id，按添加顺序 */
    fun playlistTrackIds(playlistId: Long): List<Long> = queryIds(
        "SELECT track_id FROM playlist_tracks WHERE playlist_id = ? ORDER BY position",
        playlistId.toString(),
    )

    /** 把歌加到歌单末尾，已经在歌单里的跳过。返回实际新增的数量。 */
    fun addToPlaylist(playlistId: Long, trackIds: List<Long>): Int {
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            var position = db.rawQuery(
                "SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlist_id = ?",
                arrayOf(playlistId.toString()),
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else -1 }

            val insert = db.compileStatement(
                "INSERT OR IGNORE INTO playlist_tracks (playlist_id, track_id, position, added_at) VALUES (?, ?, ?, ?)",
            )
            val now = System.currentTimeMillis()
            var added = 0
            for (id in trackIds) {
                insert.clearBindings()
                insert.bindLong(1, playlistId)
                insert.bindLong(2, id)
                insert.bindLong(3, (position + 1).toLong())
                insert.bindLong(4, now)
                if (insert.executeInsert() != -1L) {
                    position++
                    added++
                }
            }
            db.execSQL(
                "UPDATE playlists SET updated_at = ? WHERE id = ?",
                arrayOf<Any>(now, playlistId),
            )
            db.setTransactionSuccessful()
            return added
        } finally {
            db.endTransaction()
        }
    }

    /**
     * 按新顺序保存歌单。[orderedIds] 是界面上显示的歌（手机上存在的）；
     * 暂时找不到文件的歌不在界面上，保持原有相对顺序排在最后。
     */
    fun reorderPlaylist(playlistId: Long, orderedIds: List<Long>) {
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            val all = playlistTrackIds(playlistId)
            val allSet = all.toHashSet()
            val visibleSet = orderedIds.toHashSet()
            val finalOrder = orderedIds.filter { it in allSet } + all.filter { it !in visibleSet }
            val update = db.compileStatement(
                "UPDATE playlist_tracks SET position = ? WHERE playlist_id = ? AND track_id = ?",
            )
            finalOrder.forEachIndexed { index, trackId ->
                update.clearBindings()
                update.bindLong(1, index.toLong())
                update.bindLong(2, playlistId)
                update.bindLong(3, trackId)
                update.executeUpdateDelete()
            }
            db.execSQL(
                "UPDATE playlists SET updated_at = ? WHERE id = ?",
                arrayOf<Any>(System.currentTimeMillis(), playlistId),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun removeFromPlaylist(playlistId: Long, trackId: Long) {
        database.writableDatabase.execSQL(
            "DELETE FROM playlist_tracks WHERE playlist_id = ? AND track_id = ?",
            arrayOf<Any>(playlistId, trackId),
        )
    }

    // ---------------- 工具 ----------------

    private fun queryIds(sql: String, vararg args: String): List<Long> {
        val result = ArrayList<Long>()
        database.readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) result += c.getLong(0)
        }
        return result
    }

    companion object {
        const val MAX_HISTORY = 200
    }
}
