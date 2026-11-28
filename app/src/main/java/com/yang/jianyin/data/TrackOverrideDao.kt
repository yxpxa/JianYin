package com.yang.jianyin.data

/** 用户手动修改的歌曲信息；字段为 null 表示沿用文件里的 */
data class TrackOverride(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
) {
    val isEmpty: Boolean get() = title == null && artist == null && album == null

    /** 把修改套用到扫描得到的歌曲上 */
    fun applyTo(track: Track): Track = track.copy(
        title = title ?: track.title,
        artist = artist ?: track.artist,
        album = album ?: track.album,
    )
}

/** track_overrides 表的读写（按文件路径记录，媒体库重建换了 id 也不受影响） */
class TrackOverrideDao(private val database: MusicDatabase) {

    fun all(): Map<String, TrackOverride> {
        val result = HashMap<String, TrackOverride>()
        database.readableDatabase.rawQuery("SELECT path, title, artist, album FROM track_overrides", null).use { c ->
            while (c.moveToNext()) {
                result[c.getString(0)] = TrackOverride(
                    title = if (c.isNull(1)) null else c.getString(1),
                    artist = if (c.isNull(2)) null else c.getString(2),
                    album = if (c.isNull(3)) null else c.getString(3),
                )
            }
        }
        return result
    }

    fun set(path: String, override: TrackOverride) {
        if (override.isEmpty) {
            remove(path)
            return
        }
        database.writableDatabase.execSQL(
            "INSERT OR REPLACE INTO track_overrides (path, title, artist, album, updated_at) VALUES (?, ?, ?, ?, ?)",
            arrayOf<Any?>(path, override.title, override.artist, override.album, System.currentTimeMillis()),
        )
    }

    fun remove(path: String) {
        database.writableDatabase.execSQL("DELETE FROM track_overrides WHERE path = ?", arrayOf<Any>(path))
    }
}
