package com.yang.jianyin.data

import com.yang.jianyin.ai.AiIntro

/** AI 标签与 AI 介绍缓存的读写 */
class AiDao(private val database: MusicDatabase) {

    /** 全部歌曲的标签：歌曲 id → 标签列表 */
    fun allTags(): Map<Long, List<String>> {
        val result = HashMap<Long, List<String>>()
        database.readableDatabase.rawQuery("SELECT track_id, tags FROM track_tags", null).use { c ->
            while (c.moveToNext()) {
                result[c.getLong(0)] = c.getString(1).split(',').map { it.trim() }.filter { it.isNotEmpty() }
            }
        }
        return result
    }

    fun saveTags(tags: Map<Long, List<String>>) {
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            val stmt = db.compileStatement(
                "INSERT OR REPLACE INTO track_tags (track_id, tags, tagged_at) VALUES (?, ?, ?)",
            )
            val now = System.currentTimeMillis()
            for ((trackId, list) in tags) {
                stmt.clearBindings()
                stmt.bindLong(1, trackId)
                stmt.bindString(2, list.joinToString(","))
                stmt.bindLong(3, now)
                stmt.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteTags(trackId: Long) {
        database.writableDatabase.execSQL("DELETE FROM track_tags WHERE track_id = ?", arrayOf<Any>(trackId))
    }

    fun deleteIntro(trackId: Long) {
        database.writableDatabase.execSQL("DELETE FROM ai_intros WHERE track_id = ?", arrayOf<Any>(trackId))
    }

    fun getIntro(trackId: Long): AiIntro? =
        database.readableDatabase.rawQuery(
            "SELECT song, artist, album FROM ai_intros WHERE track_id = ?",
            arrayOf(trackId.toString()),
        ).use { c ->
            if (c.moveToFirst()) AiIntro(c.getString(0), c.getString(1), c.getString(2)) else null
        }

    fun saveIntro(trackId: Long, intro: AiIntro) {
        database.writableDatabase.execSQL(
            "INSERT OR REPLACE INTO ai_intros (track_id, song, artist, album, created_at) VALUES (?, ?, ?, ?, ?)",
            arrayOf<Any>(trackId, intro.song, intro.artist, intro.album, System.currentTimeMillis()),
        )
    }
}
