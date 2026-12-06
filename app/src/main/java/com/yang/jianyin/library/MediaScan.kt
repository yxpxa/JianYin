package com.yang.jianyin.library

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * 让系统媒体库重新读取文件（MediaScannerConnection）。
 *
 * 简音的曲库来自系统媒体库（MediaStore）。新建文件夹、用电脑或某些 App 拷进来的歌，系统有时不会马上收录，
 * 只查媒体库就看不到。所以"重新扫描"会先自己把手机存储走一遍，把媒体库里还没有的音频文件交给系统收录。
 */
object MediaScan {

    private val AUDIO_EXT = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav")

    /** 太小的不会是歌（提示音等），不交给系统 */
    private const val MIN_BYTES = 100L * 1024

    /** 遍历时最多看这么多个文件/文件夹，防止存储里文件特别多时太久 */
    private const val MAX_ENTRIES = 300_000

    /** 查找结果 */
    class FindResult(
        /** 媒体库里还没有、已经交给系统收录的音频文件 */
        val indexed: List<String>,
        /** 在含 .nomedia 的文件夹里（系统不会收录）的音频文件数 */
        val noMedia: Int,
        /** 有 .nomedia 的文件夹（最多记 5 个，用于提示） */
        val noMediaFolders: List<String>,
    )

    /** 让系统媒体库立即读取这几个文件，按文件数多等一会儿（20 秒起，最多 3 分钟） */
    suspend fun scanFiles(context: Context, paths: List<String>) {
        if (paths.isEmpty()) return
        val timeout = (20_000L + paths.size * 100L).coerceAtMost(180_000L)
        withTimeoutOrNull(timeout) {
            suspendCancellableCoroutine { cont ->
                val left = AtomicInteger(paths.size)
                MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { _, _ ->
                    if (left.decrementAndGet() == 0 && cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    /**
     * 扫描一个文件夹（含子文件夹）里的全部音频文件：交给系统重新读取（新放进去的、改过标签的都会更新）。
     * 返回找到的音频文件数；列不出文件时（个别系统限制）就把文件夹本身交给系统扫描，返回 -1。
     */
    suspend fun scanFolder(context: Context, folder: String, recursive: Boolean = false): Int {
        val paths = withContext(Dispatchers.IO) {
            val out = ArrayList<String>()
            runCatching {
                if (recursive) {
                    walk(File(folder), out, null, depth = 0, counter = intArrayOf(0))
                } else {
                    File(folder).listFiles { f -> f.isFile && f.extension.lowercase() in AUDIO_EXT }
                        ?.mapTo(out) { it.absolutePath }
                }
            }
            out
        }
        scanFiles(context, paths.ifEmpty { listOf(folder) })
        return if (paths.isEmpty()) -1 else paths.size
    }

    /**
     * 把手机存储（内部存储 + SD 卡）走一遍，找出媒体库里还没有的音频文件，交给系统收录。
     * 跳过 Android/、以 . 开头的隐藏文件夹；含 .nomedia 的文件夹系统不会收录，只计数用于提示。
     */
    suspend fun findAndIndex(context: Context, known: Set<String>): FindResult {
        val noMediaFolders = ArrayList<String>()
        val found = withContext(Dispatchers.IO) {
            val out = ArrayList<String>()
            val counter = intArrayOf(0)
            val noMedia = ArrayList<String>()
            for (root in storageRoots(context)) {
                ensureActive()
                runCatching { walk(root, out, noMedia, depth = 0, counter = counter) }
            }
            noMediaFolders += noMedia.map { it }.distinct()
            out
        }
        // 有 .nomedia 的文件夹里的文件先单独记下，不交给系统（交了也不收录）
        val noMediaSet = noMediaFolders.map { it.trimEnd('/') + "/" }
        val (blocked, candidates) = found.partition { p -> noMediaSet.any { p.startsWith(it) } }
        val missing = candidates.filter { it !in known }
        scanFiles(context, missing)
        return FindResult(missing, blocked.size, noMediaFolders.filter { f -> blocked.any { it.startsWith(f.trimEnd('/') + "/") } }.take(5))
    }

    /** 内部存储和 SD 卡的根目录 */
    private fun storageRoots(context: Context): List<File> {
        val roots = LinkedHashSet<File>()
        @Suppress("DEPRECATION")
        roots += Environment.getExternalStorageDirectory()
        // getExternalFilesDirs 返回每个存储卷上的 …/Android/data/包名/files，往上 4 级就是卷的根目录
        context.getExternalFilesDirs(null).filterNotNull().forEach { dir ->
            val p = dir.absolutePath
            val i = p.indexOf("/Android/data/")
            if (i > 0) roots += File(p.substring(0, i))
        }
        return roots.filter { it.isDirectory }
    }

    /**
     * 递归收集音频文件。[noMedia] 不为 null 时：遇到含 .nomedia 的文件夹记下来（里面的文件照样收集，交给调用方区分）。
     */
    private fun walk(dir: File, out: MutableList<String>, noMedia: MutableList<String>?, depth: Int, counter: IntArray) {
        if (depth > 12 || counter[0] > MAX_ENTRIES) return
        val children = dir.listFiles() ?: return
        if (noMedia != null && children.any { it.isFile && it.name.equals(".nomedia", ignoreCase = true) }) {
            noMedia += dir.absolutePath
        }
        for (f in children) {
            counter[0]++
            val name = f.name
            if (f.isDirectory) {
                if (name.startsWith('.')) continue
                if (depth == 0 && name.equals("Android", ignoreCase = true)) continue
                walk(f, out, noMedia, depth + 1, counter)
            } else if (f.extension.lowercase() in AUDIO_EXT && f.length() >= MIN_BYTES) {
                out += f.absolutePath
            }
        }
    }
}
