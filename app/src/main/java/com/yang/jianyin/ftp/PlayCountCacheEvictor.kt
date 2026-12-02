package com.yang.jianyin.ftp

import android.os.StatFs
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import java.io.File

/**
 * FTP 播放缓存的清理规则：超过上限时，整首删除播放次数最少的歌；次数一样，先删最久没听的。
 *
 * 上限 = 设置的大小（1–50 GB）和"缓存已占用 + 手机剩余空间 − 保留空间"中较小的一个。
 * 保留空间 = 手机总容量的 10%（至少 2 GB），留给系统和其他 App，所以缓存永远不会把手机塞满；
 * 剩余空间随时在变，每次写缓存前（最多 5 秒查一次）重新计算。正在写入的那首不会被删。
 */
@OptIn(UnstableApi::class)
class PlayCountCacheEvictor(
    private val dir: File,
    /** 设置的上限（字节） */
    private val limitBytes: () -> Long,
    /** 缓存键 → 播放次数 */
    private val playCount: (key: String) -> Int,
) : CacheEvictor {

    private val spans = HashMap<String, MutableSet<CacheSpan>>()
    private var currentSize = 0L
    private var writingKey: String? = null
    private var freeBytes = Long.MAX_VALUE
    private var totalBytes = 0L
    private var freeCheckedAt = 0L

    override fun requiresCacheSpanTouches(): Boolean = true

    override fun onCacheInitialized() = Unit

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        writingKey = key
        evict(cache, if (length != C.LENGTH_UNSET.toLong()) length else 0)
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        spans.getOrPut(span.key) { HashSet() }.add(span)
        currentSize += span.length
        evict(cache, 0)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        val set = spans[span.key] ?: return
        if (set.remove(span)) currentSize -= span.length
        if (set.isEmpty()) spans.remove(span.key)
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        onSpanRemoved(cache, oldSpan)
        spans.getOrPut(newSpan.key) { HashSet() }.add(newSpan)
        currentSize += newSpan.length
    }

    /** 上限调小后立即清理（调用方持有 cache 的锁） */
    fun trim(cache: Cache) {
        freeCheckedAt = 0
        evict(cache, 0)
    }

    /** 当前生效的上限（字节） */
    fun effectiveLimit(): Long {
        val now = System.currentTimeMillis()
        if (now - freeCheckedAt > 5_000) {
            freeCheckedAt = now
            runCatching {
                val stat = StatFs(dir.apply { mkdirs() }.path)
                freeBytes = stat.availableBytes
                totalBytes = stat.totalBytes
            }
        }
        if (freeBytes == Long.MAX_VALUE) return limitBytes()
        val byStorage = currentSize + (freeBytes - reserveBytes(totalBytes)).coerceAtLeast(0)
        return minOf(limitBytes(), byStorage).coerceAtLeast(MIN_BYTES)
    }

    /** 已占用（字节） */
    fun usedBytes(): Long = currentSize

    private fun evict(cache: Cache, required: Long) {
        val limit = effectiveLimit()
        while (currentSize + required > limit && spans.isNotEmpty()) {
            // 播放次数最少的；一样时最久没听的（这首歌所有片段里最近一次访问的时间）
            val victim = spans.keys
                .filter { it != writingKey }
                .minWithOrNull(
                    compareBy<String> { playCount(it) }
                        .thenBy { key -> spans[key]?.maxOfOrNull { it.lastTouchTimestamp } ?: 0L },
                )
            if (victim == null) {
                // 只剩正在写的那首：删它最旧的片段（和系统默认规则一样）
                val oldest = spans.values.flatten().minByOrNull { it.lastTouchTimestamp } ?: break
                cache.removeSpan(oldest)
                onSpanRemoved(cache, oldest) // 保证有进展（回调已处理过时这里什么也不做）
                continue
            }
            spans[victim]?.toList()?.forEach { cache.removeSpan(it) }
            spans.remove(victim)?.let { rest -> rest.forEach { currentSize -= it.length } }
        }
    }

    companion object {
        /** 再小也留 50 MB，至少能缓存当前这首的一部分 */
        private const val MIN_BYTES = 50L * 1024 * 1024
        private const val GB = 1024L * 1024 * 1024

        /** 留给系统和其他 App 的空间：总容量的 10%，至少 2 GB */
        fun reserveBytes(total: Long): Long = maxOf(2 * GB, total / 10)
    }
}
