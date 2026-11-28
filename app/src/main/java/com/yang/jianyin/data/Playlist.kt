package com.yang.jianyin.data

/** 歌单概要（列表里显示用） */
data class PlaylistSummary(
    val id: Long,
    val name: String,
    /** 只统计手机上还存在的歌 */
    val trackCount: Int,
    /** 用第一首歌的封面当歌单封面 */
    val coverTrackId: Long?,
    /** 歌单里的歌不在歌曲库（歌曲列表、搜索）中显示 */
    val hiddenInLibrary: Boolean = false,
)
