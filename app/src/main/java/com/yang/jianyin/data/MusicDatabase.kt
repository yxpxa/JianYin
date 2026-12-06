package com.yang.jianyin.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * 本地数据库（系统自带 SQLite，不依赖第三方库）。
 *
 * 升级规则：以后加表时，把 VERSION 加 1，并在 migrateTo() 里新增对应分支。
 * 已安装的旧版本会按顺序自动升级，数据不会丢。
 */
class MusicDatabase(context: Context) :
    SQLiteOpenHelper(context, NAME, null, VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true) // 删除歌单时自动删除其中的歌曲记录
    }

    override fun onCreate(db: SQLiteDatabase) {
        for (v in 1..VERSION) migrateTo(db, v)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        for (v in (oldVersion + 1)..newVersion) migrateTo(db, v)
    }

    private fun migrateTo(db: SQLiteDatabase, version: Int) {
        when (version) {
            // v1 —— 0.0.1：歌曲索引
            1 -> {
                db.execSQL(
                    """
                    CREATE TABLE tracks (
                        id            INTEGER PRIMARY KEY NOT NULL,
                        title         TEXT    NOT NULL,
                        artist        TEXT,
                        album         TEXT,
                        album_id      INTEGER NOT NULL DEFAULT 0,
                        duration_ms   INTEGER NOT NULL,
                        path          TEXT    NOT NULL,
                        mime_type     TEXT,
                        size          INTEGER NOT NULL DEFAULT 0,
                        date_modified INTEGER NOT NULL DEFAULT 0,
                        added_at      INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX idx_tracks_path ON tracks(path)")
            }

            // v2 —— 0.1.0：歌单、我喜欢、播放历史
            // 注意：这些表只存歌曲 id，不加指向 tracks 的外键。
            // 这样即使某首歌暂时从手机上消失，再出现时收藏和歌单记录还在。
            2 -> {
                db.execSQL(
                    """
                    CREATE TABLE playlists (
                        id         INTEGER PRIMARY KEY AUTOINCREMENT,
                        name       TEXT    NOT NULL,
                        created_at INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE playlist_tracks (
                        playlist_id INTEGER NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
                        track_id    INTEGER NOT NULL,
                        position    INTEGER NOT NULL,
                        added_at    INTEGER NOT NULL,
                        PRIMARY KEY (playlist_id, track_id)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE favorites (
                        track_id INTEGER PRIMARY KEY NOT NULL,
                        added_at INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE play_history (
                        track_id   INTEGER PRIMARY KEY NOT NULL,
                        played_at  INTEGER NOT NULL,
                        play_count INTEGER NOT NULL DEFAULT 1
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX idx_history_played_at ON play_history(played_at)")
            }

            // v3 —— 0.5.0：AI 标签、AI 介绍缓存
            3 -> {
                db.execSQL(
                    """
                    CREATE TABLE track_tags (
                        track_id  INTEGER PRIMARY KEY NOT NULL,
                        tags      TEXT    NOT NULL,   -- 逗号分隔，如：华语,流行,伤感,慢歌,00年代
                        tagged_at INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE ai_intros (
                        track_id   INTEGER PRIMARY KEY NOT NULL,
                        song       TEXT    NOT NULL,
                        artist     TEXT    NOT NULL,
                        album      TEXT    NOT NULL,
                        created_at INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
            }

            // v4 —— 0.5.6：同名歌曲的选择（按文件路径记录，歌曲 id 变了也不影响）
            4 -> {
                db.execSQL(
                    """
                    CREATE TABLE duplicate_choices (
                        group_key  TEXT PRIMARY KEY NOT NULL, -- 规范化后的歌名
                        kept_path  TEXT NOT NULL,             -- 保留的那首的路径；"*" 表示全部保留
                        chosen_at  INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
            }

            // v6 —— 0.6.4：歌单可设置"在歌曲库中隐藏"（歌单里的歌不出现在歌曲列表和搜索里）
            6 -> {
                db.execSQL("ALTER TABLE playlists ADD COLUMN hide_in_library INTEGER NOT NULL DEFAULT 0")
            }

            // v7 —— 1.0.0：歌单列表可以长按拖动排序；原来按创建先后排，id 就是创建顺序
            7 -> {
                db.execSQL("ALTER TABLE playlists ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE playlists SET sort_order = id")
            }

            // v10 —— 1.4.0：FTP 歌曲的播放次数（缓存满时先删听得最少的），以及目录列表（下次打开先显示上次的内容）
            10 -> {
                db.execSQL("ALTER TABLE remote_tracks ADD COLUMN play_count INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE remote_dirs (
                        server_id  INTEGER NOT NULL REFERENCES ftp_servers(id) ON DELETE CASCADE,
                        path       TEXT    NOT NULL,
                        folders    TEXT    NOT NULL,  -- 子文件夹名，换行分隔
                        updated_at INTEGER NOT NULL,
                        PRIMARY KEY (server_id, path)
                    )
                    """.trimIndent(),
                )
            }

            // v9 —— 1.3.0：FTP 服务器和 FTP 上的歌曲（歌曲 id 用负数：-remote_tracks.id，和系统媒体库的正数 id 不冲突）
            9 -> {
                db.execSQL(
                    """
                    CREATE TABLE ftp_servers (
                        id         INTEGER PRIMARY KEY AUTOINCREMENT,
                        name       TEXT    NOT NULL,
                        host       TEXT    NOT NULL,
                        port       INTEGER NOT NULL DEFAULT 21,
                        username   TEXT    NOT NULL DEFAULT '',
                        security   INTEGER NOT NULL DEFAULT 0,  -- 0 不加密 / 1 显式 FTPS / 2 隐式 FTPS
                        trust_all  INTEGER NOT NULL DEFAULT 1,  -- FTPS 时信任自签名证书（NAS 常用）
                        encoding   TEXT    NOT NULL DEFAULT '', -- 空 = 自动（UTF-8，服务器不支持时用 GBK）
                        root_path  TEXT    NOT NULL DEFAULT '/',
                        created_at INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE remote_tracks (
                        id          INTEGER PRIMARY KEY AUTOINCREMENT,
                        server_id   INTEGER NOT NULL REFERENCES ftp_servers(id) ON DELETE CASCADE,
                        path        TEXT    NOT NULL,
                        title       TEXT    NOT NULL,
                        artist      TEXT,
                        album       TEXT,
                        duration_ms INTEGER NOT NULL DEFAULT 0,
                        size        INTEGER NOT NULL DEFAULT 0,
                        modified    INTEGER NOT NULL DEFAULT 0,
                        tagged      INTEGER NOT NULL DEFAULT 0,  -- 1 = 已读过文件里的标签
                        UNIQUE(server_id, path)
                    )
                    """.trimIndent(),
                )
            }

            // v8 —— 1.1.0：歌词搜索索引（只收录本地能读到的歌词：.lrc、歌词文件夹、已下载、内嵌）
            8 -> {
                db.execSQL(
                    """
                    CREATE TABLE lyrics_index (
                        track_id  INTEGER PRIMARY KEY NOT NULL,
                        path      TEXT    NOT NULL,
                        stamp     INTEGER NOT NULL,  -- 收录时歌曲文件的修改时间，变了就重新读
                        text_norm TEXT    NOT NULL,  -- 规范化后的全文（简体、小写、无标点空格）
                        lines     TEXT    NOT NULL   -- 原始歌词行，换行分隔；空 = 没有歌词
                    )
                    """.trimIndent(),
                )
            }

            // v11 —— 1.5.4：歌曲类型（NULL = 歌曲，spoken = 有声内容：讲解、朗读等，从视频提取的音频默认是）
            11 -> {
                db.execSQL("ALTER TABLE track_overrides ADD COLUMN kind TEXT")
            }

            12 -> {
                db.execSQL("ALTER TABLE track_overrides ADD COLUMN copyright TEXT")
            }

            // v5 —— 0.6.1：用户手动修改的歌曲信息（按文件路径记录；不改动音乐文件本身）
            5 -> {
                db.execSQL(
                    """
                    CREATE TABLE track_overrides (
                        path       TEXT PRIMARY KEY NOT NULL,
                        title      TEXT,              -- NULL = 用文件里的
                        artist     TEXT,
                        album      TEXT,
                        updated_at INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
            }
        }
    }

    companion object {
        private const val NAME = "jianyin.db"
        const val VERSION = 12
    }
}
