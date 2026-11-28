package com.yang.jianyin.data

/** 歌曲列表的排序方式 */
enum class SortOrder(val label: String) {
    TITLE("按歌名"),
    ARTIST("按歌手"),
    RECENTLY_ADDED("按最近添加");

    fun comparator(): Comparator<Track> = when (this) {
        TITLE -> TrackDao.BY_TITLE
        ARTIST -> TrackDao.BY_ARTIST
        // 用文件修改时间近似"添加时间"：新下载/拷进来的歌排在前面
        RECENTLY_ADDED -> compareByDescending<Track> { it.dateModified }.then(TrackDao.BY_TITLE)
    }

    companion object {
        fun fromOrdinal(value: Int): SortOrder = entries.getOrElse(value) { TITLE }
    }
}
