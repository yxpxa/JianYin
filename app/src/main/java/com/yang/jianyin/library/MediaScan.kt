package com.yang.jianyin.library

import android.content.Context
import android.media.MediaScannerConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/** 让系统媒体库重新读取文件（MediaScannerConnection） */
object MediaScan {

    private val AUDIO_EXT = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav")

    /**
     * 扫描一个文件夹里的音频文件（不含子文件夹），最多等 20 秒。
     * 列不出文件时（个别系统限制）就把文件夹本身交给系统扫描。
     */
    /** 让系统媒体库立即读取这几个文件，最多等 20 秒 */
    suspend fun scanFiles(context: Context, paths: List<String>) {
        if (paths.isEmpty()) return
        withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine { cont ->
                val left = AtomicInteger(paths.size)
                MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { _, _ ->
                    if (left.decrementAndGet() == 0 && cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    suspend fun scanFolder(context: Context, folder: String) {
        val paths = withContext(Dispatchers.IO) {
            runCatching {
                File(folder).listFiles { f -> f.isFile && f.extension.lowercase() in AUDIO_EXT }
                    ?.map { it.absolutePath }
            }.getOrNull()
        }.orEmpty().ifEmpty { listOf(folder) }

        withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine { cont ->
                val left = AtomicInteger(paths.size)
                MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { _, _ ->
                    if (left.decrementAndGet() == 0 && cont.isActive) cont.resume(Unit)
                }
            }
        }
    }
}
