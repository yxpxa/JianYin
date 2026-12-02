package com.yang.jianyin.ftp

import android.content.Context
import android.net.Uri
import android.os.StatFs
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/** 缓存里的一首歌：[key] 是缓存键，[uri] 是它的 jyftp:// 地址 */
data class CachedSong(val key: String, val uri: String, val bytes: Long)

/**
 * FTP 歌曲的播放缓存：播放过的部分存在 cache/ftp_media/。
 * 上限可设 1–50 GB，且始终给手机留出保留空间；满了整首删除播放次数最少的，次数一样删最久没听的（[PlayCountCacheEvictor]）。
 * 再听同一首、往回拖进度条都不用重新下载；网络不好时也更稳。
 *
 * 开启"在线播放"（[onlineOnly] 返回 true）时直接从服务器读，不写缓存（已有的缓存也不用）。
 * 是否在线播放在每次打开一首歌时判断，切换后下一首生效。
 *
 * 缓存键就是 jyftp:// 地址（一首歌只有一份缓存）。服务器上的文件换了内容时，
 * RemoteTrackRepository 浏览到大小变化会调用 [removeUri] 删掉旧缓存。
 * （1.3.2–1.4.0 的缓存键带了"大小-修改时间"，歌曲信息还没读完时生成的键不带，导致同一首歌缓存两份；
 * 启动时 [cleanLegacyKeys] 会把这些旧键删掉。）
 * 整个 App 只能有一个 SimpleCache 实例（同一目录不能打开两次），所以放在这里懒加载。
 */
@OptIn(UnstableApi::class)
class FtpMedia(
    private val context: Context,
    private val servers: (Long) -> FtpServer?,
    private val onlineOnly: () -> Boolean,
    /** 设置的缓存上限（GB，1–50） */
    private val limitGb: () -> Int,
) {
    private val cacheDir = File(context.cacheDir, "ftp_media")

    /** 由 AppContainer 设置：地址 → 播放次数（缓存满时先删听得最少的） */
    @Volatile
    var playCountOf: (String) -> Int = { 0 }

    private val evictor by lazy {
        PlayCountCacheEvictor(
            dir = cacheDir,
            limitBytes = { limitGb().coerceIn(MIN_GB, MAX_GB) * GB },
            playCount = { key -> playCountOf(key.substringBefore(KEY_SEPARATOR)) },
        )
    }

    val cache: SimpleCache by lazy {
        SimpleCache(cacheDir, evictor, StandaloneDatabaseProvider(context))
    }

    /** 改了上限后调用：超出的部分立即按规则删除（在后台线程调用） */
    fun applyLimit() {
        runCatching { synchronized(cache) { evictor.trim(cache) } }
    }

    /** 手机存储情况：剩余、保留、缓存已用（字节），用于设置界面 */
    fun storage(): Triple<Long, Long, Long> {
        val stat = runCatching { StatFs(cacheDir.apply { mkdirs() }.path) }.getOrNull()
        val free = stat?.availableBytes ?: 0L
        val reserve = PlayCountCacheEvictor.reserveBytes(stat?.totalBytes ?: 0L)
        return Triple(free, reserve, cacheBytes())
    }

    /** 当前实际生效的上限（受手机剩余空间限制） */
    fun effectiveLimitBytes(): Long = runCatching {
        cache // 确保已初始化
        synchronized(cache) { evictor.effectiveLimit() }
    }.getOrDefault(limitGb() * GB)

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

    private fun keyOf(uri: Uri): String = uri.toString()

    /** 删除旧版本留下的带"|大小-修改时间"的缓存键（启动时在后台调用一次） */
    fun cleanLegacyKeys() {
        runCatching {
            cache.keys.filter { KEY_SEPARATOR in it }.forEach { cache.removeResource(it) }
        }
    }

    companion object {
        const val GB = 1024L * 1024 * 1024
        const val MIN_GB = 1
        const val MAX_GB = 50
        private const val KEY_SEPARATOR = "|"
    }
}
