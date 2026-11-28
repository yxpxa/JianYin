package com.yang.jianyin.data

import android.database.Cursor
import android.database.sqlite.SQLiteStatement
import android.icu.text.Collator
import android.icu.util.ULocale

/** 同步结果：新增和移除了多少首 */
data class SyncResult(val added: Int, val removed: Int)

/** tracks 表的读写 */
class TrackDao(private val database: MusicDatabase) {

    /** 读取全部歌曲，按歌名的拼音顺序排列 */
    fun getAll(): List<Track> {
        val result = ArrayList<Track>()
        database.readableDatabase.rawQuery(
            "SELECT id, title, artist, album, album_id, duration_ms, path, mime_type, size, date_modified FROM tracks",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                result += Track(
                    id = c.getLong(0),
                    title = c.getString(1),
                    artist = c.stringOrNull(2),
                    album = c.stringOrNull(3),
                    albumId = c.getLong(4),
                    durationMs = c.getLong(5),
                    path = c.getString(6),
                    mimeType = c.stringOrNull(7),
                    size = c.getLong(8),
                    dateModified = c.getLong(9),
                )
            }
        }
        return result.sortedWith(BY_TITLE)
    }

    /**
     * 用扫描结果同步数据库：删除手机上已不存在的歌曲，更新已有的，插入新增的。
     * 全部在一个事务里完成，中途出错不会留下半截数据。
     * （不用 UPSERT 语法，因为 Android 8–10 自带的 SQLite 版本不支持。）
     */
    fun sync(scanned: List<Track>): SyncResult {
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            // 现有歌曲：id → 路径
            val existingPaths = HashMap<Long, String>()
            db.rawQuery("SELECT id, path FROM tracks", null).use { c ->
                while (c.moveToNext()) existingPaths[c.getLong(0)] = c.getString(1)
            }
            val existing = existingPaths.keys
            val incoming = scanned.mapTo(HashSet()) { it.id }
            val toRemove = existing - incoming

            // 系统媒体库重建后，同一个文件可能换了新 id。
            // 按文件路径找出"旧 id → 新 id"，把收藏、歌单、播放记录迁移过去。
            val removedByPath = toRemove.associateBy { existingPaths.getValue(it) }
            val remap = scanned
                .filter { it.id !in existing }
                .mapNotNull { t -> removedByPath[t.path]?.let { oldId -> oldId to t.id } }

            val delete = db.compileStatement("DELETE FROM tracks WHERE id = ?")
            for (id in toRemove) {
                delete.clearBindings()
                delete.bindLong(1, id)
                delete.executeUpdateDelete()
            }

            val update = db.compileStatement(
                "UPDATE tracks SET title = ?, artist = ?, album = ?, album_id = ?, duration_ms = ?, " +
                    "path = ?, mime_type = ?, size = ?, date_modified = ? WHERE id = ?",
            )
            val insert = db.compileStatement(
                "INSERT INTO tracks (title, artist, album, album_id, duration_ms, path, mime_type, " +
                    "size, date_modified, id, added_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            )
            val now = System.currentTimeMillis()
            var added = 0
            for (t in scanned) {
                if (t.id in existing) {
                    update.clearBindings()
                    update.bindTrackFields(t)
                    update.bindLong(10, t.id)
                    update.executeUpdateDelete()
                } else {
                    insert.clearBindings()
                    insert.bindTrackFields(t)
                    insert.bindLong(10, t.id)
                    insert.bindLong(11, now)
                    insert.executeInsert()
                    added++
                }
            }
            for ((oldId, newId) in remap) {
                for (table in REFERENCE_TABLES) {
                    db.execSQL(
                        "UPDATE OR IGNORE $table SET track_id = ? WHERE track_id = ?",
                        arrayOf<Any>(newId, oldId),
                    )
                }
            }

            db.setTransactionSuccessful()
            return SyncResult(added = added, removed = toRemove.size)
        } finally {
            db.endTransaction()
        }
    }

    /** 绑定第 1–9 个参数（UPDATE 和 INSERT 的字段顺序一致） */
    private fun SQLiteStatement.bindTrackFields(t: Track) {
        bindString(1, t.title)
        bindStringOrNull(2, t.artist)
        bindStringOrNull(3, t.album)
        bindLong(4, t.albumId)
        bindLong(5, t.durationMs)
        bindString(6, t.path)
        bindStringOrNull(7, t.mimeType)
        bindLong(8, t.size)
        bindLong(9, t.dateModified)
    }

    private fun SQLiteStatement.bindStringOrNull(index: Int, value: String?) {
        if (value == null) bindNull(index) else bindString(index, value)
    }

    private fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

    companion object {
        /** 中文按拼音排序（系统 ICU 的中文排序规则就是拼音序），英文按字母序 */
        private val collator: Collator =
            Collator.getInstance(ULocale.SIMPLIFIED_CHINESE).freeze()

        val BY_TITLE: Comparator<Track> = Comparator { a, b -> collator.compare(a.title, b.title) }

        /** 先按歌手，同一歌手内按歌名 */
        val BY_ARTIST: Comparator<Track> = Comparator { a, b ->
            val c = collator.compare(a.displayArtist, b.displayArtist)
            if (c != 0) c else collator.compare(a.title, b.title)
        }

        /** 引用了歌曲 id 的表（路径迁移时一起更新） */
        private val REFERENCE_TABLES = listOf("favorites", "playlist_tracks", "play_history", "track_tags", "ai_intros")
    }
}
