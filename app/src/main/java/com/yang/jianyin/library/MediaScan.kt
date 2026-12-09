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
        /** 媒体库里还记着、但文件已经不在了的（被文件管理器移走或删掉），已让系统更新 */
        val stale: Int = 0,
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
    /**
     * [fullStorage] = false（默认，快）：只走常放音乐的文件夹——Music、Download、Audiobooks、Podcasts，
     * 以及曲库里已有歌曲所在的顶层文件夹（如 qqmusic、netease）、上次"扫描指定文件夹"的文件夹。
     * true：整个手机存储都走一遍（慢，文件多时要几十秒）。
     */
    suspend fun findAndIndex(
        context: Context,
        known: Set<String>,
        blank: List<String> = emptyList(),
        fullStorage: Boolean = false,
        extraFolders: List<String> = emptyList(),
    ): FindResult {
        val noMediaFolders = ArrayList<String>()
        val found = withContext(Dispatchers.IO) {
            val out = ArrayList<String>()
            val counter = intArrayOf(0)
            val noMedia = ArrayList<String>()
            val roots = if (fullStorage) storageRoots(context) else quickRoots(context, known, extraFolders)
            for (root in roots) {
                ensureActive()
                runCatching { walk(root, out, noMedia, depth = 0, counter = counter, full = fullStorage) }
            }
            noMediaFolders += noMedia.map { it }.distinct()
            out
        }
        // 有 .nomedia 的文件夹里的文件先单独记下，不交给系统（交了也不收录）
        val noMediaSet = noMediaFolders.map { it.trimEnd('/') + "/" }
        val (blocked, candidates) = found.partition { p -> noMediaSet.any { p.startsWith(it) } }
        val missing = candidates.filter { it !in known }
        // 有的文件管理器移动文件时不通知系统：媒体库里还是旧路径（文件已不在），新位置又没收录。
        // 旧路径也交给系统扫描，系统发现文件不在了会删掉这条记录
        val stale = withContext(Dispatchers.IO) {
            known.filter { !File(it).exists() }
                // 一大半都"不存在"说明这台手机不让直接读文件，不当成旧记录
                .takeIf { it.size * 2 <= known.size }
                .orEmpty()
        }
        // blank：系统登记了但没读信息的（时长 0），再让系统读一次
        scanFiles(context, missing + stale + blank)
        return FindResult(
            missing,
            blocked.size,
            noMediaFolders.filter { f -> blocked.any { it.startsWith(f.trimEnd('/') + "/") } }.take(5),
            stale.size,
        )
    }

    /** 快速扫描走的文件夹（去掉互相包含的） */
    private fun quickRoots(context: Context, known: Set<String>, extra: List<String>): List<File> {
        val out = LinkedHashSet<String>()
        for (root in storageRoots(context)) {
            val r = root.absolutePath
            QUICK_FOLDERS.forEach { out += "$r/$it" }
            // 曲库里已有歌曲所在的顶层文件夹（如 /storage/emulated/0/qqmusic）
            known.asSequence()
                .filter { it.startsWith("$r/") }
                .map { it.removePrefix("$r/").substringBefore('/', "") }
                .filter { it.isNotEmpty() && !it.startsWith('.') && !it.equals("Android", true) && it !in SKIP_TOP }
                .distinct()
                .forEach { out += "$r/$it" }
        }
        out += extra
        val dirs = out.map(::File).filter { it.isDirectory }
        // 去掉被别的文件夹包含的
        return dirs.filter { d -> dirs.none { o -> o != d && d.absolutePath.startsWith(o.absolutePath + "/") } }
    }

    /** 快速扫描固定会看的文件夹 */
    private val QUICK_FOLDERS = listOf("Music", "Download", "Audiobooks", "Podcasts")

    /** 快速扫描跳过的顶层文件夹（照片、视频、截图，基本不放歌） */
    private val SKIP_TOP = setOf("DCIM", "Pictures", "Movies", "Screenshots")

    /** 一看扩展名就知道不是音频、也不会是文件夹的，不用再问系统（每问一次都要经过存储层，慢） */
    private val SKIP_EXT = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "heic", "bmp", "mp4", "mkv", "mov", "avi", "3gp", "ts",
        "txt", "lrc", "log", "json", "xml", "db", "apk", "zip", "rar", "7z", "pdf", "doc", "docx",
        "xls", "xlsx", "ppt", "pptx", "html", "js", "css", "tmp", "dat", "thumbnail", "nomedia",
    )

    /** 内部存储和 SD 卡的根目录（第一个是内部存储） */
    fun storageRoots(context: Context): List<File> {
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

    fun isAudio(f: File): Boolean = f.isFile && f.extension.lowercase() in AUDIO_EXT

    /**
     * 这个文件夹或它的上级文件夹里有没有 .nomedia（有的话系统不收录里面的音频）。返回有 .nomedia 的那个文件夹。
     */
    fun noMediaFolder(context: Context, dir: File): File? {
        val roots = storageRoots(context).map { it.absolutePath }
        var d: File? = dir
        while (d != null) {
            if (File(d, ".nomedia").exists()) return d
            if (d.absolutePath in roots) break
            d = d.parentFile
        }
        return null
    }

    /** 子文件夹里有 .nomedia 的（最多 [limit] 个） */
    fun noMediaBelow(dir: File, limit: Int = 5): List<File> {
        val out = ArrayList<File>()
        fun go(d: File, depth: Int) {
            if (depth > 8 || out.size >= limit) return
            val children = d.listFiles() ?: return
            for (c in children) {
                if (!c.isDirectory || c.name.startsWith('.')) continue
                if (File(c, ".nomedia").exists()) out += c
                go(c, depth + 1)
            }
        }
        go(dir, 0)
        return out
    }

    /** 递归找音频文件（不交给系统） */
    fun audioFilesIn(dir: File): List<String> {
        val out = ArrayList<String>()
        runCatching { walk(dir, out, null, depth = 0, counter = intArrayOf(0)) }
        return out
    }

    /**
     * 递归收集音频文件。[noMedia] 不为 null 时：遇到含 .nomedia 的文件夹记下来（里面的文件照样收集，交给调用方区分）。
     */
    private fun walk(
        dir: File,
        out: MutableList<String>,
        noMedia: MutableList<String>?,
        depth: Int,
        counter: IntArray,
        full: Boolean = true,
    ) {
        if (depth > 12 || counter[0] > MAX_ENTRIES) return
        val names = dir.list() ?: return
        // 先只看名字（不问系统文件属性），这一步最省时间
        if (noMedia != null && names.any { it.equals(".nomedia", ignoreCase = true) }) noMedia += dir.absolutePath
        for (name in names) {
            counter[0]++
            if (name.startsWith('.')) continue
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext in AUDIO_EXT) {
                val f = File(dir, name)
                if (f.length() >= MIN_BYTES) out += f.absolutePath
                continue
            }
            if (ext in SKIP_EXT) continue
            if (depth == 0 && (name.equals("Android", ignoreCase = true) || (!full && name in SKIP_TOP))) continue
            val f = File(dir, name)
            if (f.isDirectory) walk(f, out, noMedia, depth + 1, counter, full)
        }
    }
}
