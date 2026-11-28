package com.yang.jianyin.data

/** 同名歌曲的选择：规范化歌名 → 保留的文件路径（"*" = 全部保留） */
class DuplicateDao(private val database: MusicDatabase) {

    fun choices(): Map<String, String> {
        val result = HashMap<String, String>()
        database.readableDatabase.rawQuery("SELECT group_key, kept_path FROM duplicate_choices", null).use { c ->
            while (c.moveToNext()) result[c.getString(0)] = c.getString(1)
        }
        return result
    }

    fun setChoice(groupKey: String, keptPath: String) {
        database.writableDatabase.execSQL(
            "INSERT OR REPLACE INTO duplicate_choices (group_key, kept_path, chosen_at) VALUES (?, ?, ?)",
            arrayOf<Any>(groupKey, keptPath, System.currentTimeMillis()),
        )
    }

    fun clearChoice(groupKey: String) {
        database.writableDatabase.execSQL("DELETE FROM duplicate_choices WHERE group_key = ?", arrayOf<Any>(groupKey))
    }
}
