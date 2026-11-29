package com.yang.jianyin.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase

/** 歌词索引表的一行（只用来判断要不要重新读取） */
class LyricsIndexStamp(val path: String, val stamp: Long)

/** 搜索命中的一行 */
class LyricsIndexRow(val trackId: Long, val lines: String)

/** 歌词搜索索引（lyrics_index 表，见 MusicDatabase v8） */
class LyricsIndexDao(private val database: MusicDatabase) {

    fun stamps(): Map<Long, LyricsIndexStamp> {
        val result = HashMap<Long, LyricsIndexStamp>()
        database.readableDatabase.rawQuery("SELECT track_id, path, stamp FROM lyrics_index", null).use { c ->
            while (c.moveToNext()) result[c.getLong(0)] = LyricsIndexStamp(c.getString(1), c.getLong(2))
        }
        return result
    }

    /** [lines] 为空表示这首歌没有本地歌词（也记一行，避免每次都重新读文件） */
    fun upsert(trackId: Long, path: String, stamp: Long, textNorm: String, lines: String) {
        val values = ContentValues().apply {
            put("track_id", trackId)
            put("path", path)
            put("stamp", stamp)
            put("text_norm", textNorm)
            put("lines", lines)
        }
        database.writableDatabase.insertWithOnConflict("lyrics_index", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun delete(trackIds: Collection<Long>) {
        if (trackIds.isEmpty()) return
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            trackIds.forEach { db.delete("lyrics_index", "track_id = ?", arrayOf(it.toString())) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** 全部标记为需要重读（重读完之前旧内容仍可搜索） */
    fun markAllStale() {
        database.writableDatabase.execSQL("UPDATE lyrics_index SET stamp = -1")
    }

    fun markStale(trackId: Long) {
        database.writableDatabase.execSQL("UPDATE lyrics_index SET stamp = -1 WHERE track_id = ?", arrayOf<Any>(trackId))
    }

    /** 规范化后的歌词里包含 [normQuery] 的歌 */
    fun search(normQuery: String, limit: Int): List<LyricsIndexRow> {
        val result = ArrayList<LyricsIndexRow>()
        database.readableDatabase.rawQuery(
            "SELECT track_id, lines FROM lyrics_index WHERE instr(text_norm, ?) > 0 LIMIT $limit",
            arrayOf(normQuery),
        ).use { c ->
            while (c.moveToNext()) result += LyricsIndexRow(c.getLong(0), c.getString(1))
        }
        return result
    }

    fun indexedCount(): Int =
        database.readableDatabase.rawQuery("SELECT COUNT(*) FROM lyrics_index WHERE lines != ''", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
}
