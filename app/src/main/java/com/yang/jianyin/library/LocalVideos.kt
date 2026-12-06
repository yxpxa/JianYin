package com.yang.jianyin.library

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 手机里的视频（从视频提取音频时自己列出，不用翻系统文件选择器） */
data class LocalVideo(
    val uri: Uri,
    val id: Long,
    val name: String,
    /** 所在文件夹名，如 Camera、Download、抖音 */
    val folder: String,
    val sizeBytes: Long,
    val durationMs: Long,
    /** 添加时间（秒） */
    val dateAdded: Long,
)

object LocalVideos {

    /** 小于 1 MB 的不列出（太小，不会是要提取声音的视频） */
    const val MIN_BYTES = 1L shl 20

    /** 查询媒体库里的视频：只要视频类型、大小 ≥ 1 MB、时长 > 0，最新的在前 */
    suspend fun query(context: Context): List<LocalVideo> = withContext(Dispatchers.IO) {
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.MIME_TYPE,
        )
        val selection = "${MediaStore.Video.Media.SIZE} >= ? AND ${MediaStore.Video.Media.DURATION} > 0"
        val out = ArrayList<LocalVideo>()
        runCatching {
            context.contentResolver.query(
                collection, projection, selection, arrayOf(MIN_BYTES.toString()),
                "${MediaStore.Video.Media.DATE_ADDED} DESC",
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val iFolder = c.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val iSize = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val iDur = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val iDate = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val iMime = c.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
                while (c.moveToNext()) {
                    val mime = c.getString(iMime).orEmpty()
                    if (mime.isNotEmpty() && !mime.startsWith("video/")) continue
                    val size = c.getLong(iSize)
                    if (size < MIN_BYTES) continue
                    val id = c.getLong(iId)
                    out += LocalVideo(
                        uri = ContentUris.withAppendedId(collection, id),
                        id = id,
                        name = c.getString(iName).orEmpty().ifEmpty { "视频" },
                        folder = c.getString(iFolder).orEmpty().ifEmpty { "其他" },
                        sizeBytes = size,
                        durationMs = c.getLong(iDur),
                        dateAdded = c.getLong(iDate),
                    )
                }
            }
        }
        out
    }

    /** 缩略图（系统缓存的，很快） */
    suspend fun thumbnail(context: Context, video: LocalVideo, px: Int = 256): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(video.uri, Size(px, px), null)
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Video.Thumbnails.getThumbnail(
                    context.contentResolver, video.id, MediaStore.Video.Thumbnails.MINI_KIND, null,
                )
            }
        }.getOrNull()
    }

    /**
     * 系统选择器选来的文件再过滤一遍：不是视频、0 字节、小于 1 MB 的去掉。
     * 拿不到类型或大小时保留（交给后面读取时判断）。
     */
    suspend fun filterPicked(context: Context, uris: List<Uri>): List<Uri> = withContext(Dispatchers.IO) {
        uris.filter { uri ->
            val type = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            if (type != null && !type.startsWith("video/")) return@filter false
            val size = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
                }
            }.getOrNull()
            size == null || size >= MIN_BYTES
        }
    }
}
