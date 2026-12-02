package com.yang.jianyin.ftp

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/** 缓存里的一首歌：[key] 是缓存键，[uri] 是它的 jyftp:// 地址 */
data class CachedSong(val key: String, val uri: String, val bytes: Long)

/**
 * FTP 歌曲的播放缓存：播放过的部分存在 cache/ftp_media/，最多 [MAX_BYTES]，满了删最久没听的。
 * 再听同一首、往回拖进度条都不用重新下载；网络不好时也更稳。
 *
 * 开启"在线播放"（[onlineOnly] 返回 true）时直接从服务器读，不写缓存（已有的缓存也不用）。
 * 是否在线播放在每次打开一首歌时判断，切换后下一首生效。
 *
 * 缓存键 = 地址 + 文件大小 + 修改时间（[versionOf]），服务器上的文件换了内容不会播到旧缓存。
 * 整个 App 只能有一个 SimpleCache 实例（同一目录不能打开两次），所以放在这里懒加载。
 */
@OptIn(UnstableApi::class)
class FtpMedia(
    private val context: Context,
    private val servers: (Long) -> FtpServer?,
    private val onlineOnly: () -> Boolean,
) {
    private val cacheDir = File(context.cacheDir, "ftp_media")

    /** 由 AppContainer 设置：地址 → "大小-修改时间"，不知道时返回空 */
    @Volatile
    var versionOf: (Uri) -> String = { "" }

    val cache: SimpleCache by lazy {
        SimpleCache(cacheDir, LeastRecentlyUsedCacheEvictor(MAX_BYTES), StandaloneDatabaseProvider(context))
    }

    private val cacheKeys = CacheKeyFactory { spec -> keyOf(spec.uri) }

    /** FTP 数据源：按当前设置决定走不走缓存 */
    fun remoteFactory(): DataSource.Factory = DataSource.Factory {
        if (onlineOnly()) {
            FtpDataSource(servers)
        } else {
            CacheDataSource.Factory()
                .setCache(cache)
                .setCacheKeyFactory(cacheKeys)
                .setUpstreamDataSourceFactory(FtpDataSource.Factory(servers))
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .createDataSource()
        }
    }

    /** 播放器用：本地文件走默认数据源，jyftp:// 走 FTP */
    fun playerFactory(): DataSource.Factory =
        RoutingDataSource.Factory(DefaultDataSource.Factory(context), remoteFactory())

    /** 缓存占用（字节） */
    fun cacheBytes(): Long = runCatching { cache.cacheSpace }.getOrDefault(0L)

    /** 缓存里的歌（按占用从大到小） */
    fun cachedSongs(): List<CachedSong> = runCatching {
        cache.keys.toList().mapNotNull { key ->
            val bytes = cache.getCachedSpans(key).sumOf { it.length }
            if (bytes <= 0) null else CachedSong(key, key.substringBefore(KEY_SEPARATOR), bytes)
        }.sortedByDescending { it.bytes }
    }.getOrDefault(emptyList())

    /** 删除一首歌的缓存 */
    fun remove(key: String) {
        runCatching { cache.removeResource(key) }
    }

    /** 某个地址的全部缓存（包括文件变化前的旧版本） */
    fun removeUri(uri: String) {
        runCatching {
            cache.keys.filter { it.substringBefore(KEY_SEPARATOR) == uri }.forEach { cache.removeResource(it) }
        }
    }

    /** 清空缓存（不能在播放 FTP 歌曲时调用，调用方保证） */
    fun clearCache() {
        runCatching { cache.keys.toList().forEach { cache.removeResource(it) } }
    }

    private fun keyOf(uri: Uri): String {
        val version = runCatching { versionOf(uri) }.getOrDefault("")
        return if (version.isEmpty()) uri.toString() else uri.toString() + KEY_SEPARATOR + version
    }

    companion object {
        const val MAX_BYTES = 1024L * 1024 * 1024 // 1 GB
        private const val KEY_SEPARATOR = "|"
    }
}
