package com.yang.jianyin.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yang.jianyin.R
import com.yang.jianyin.data.Track
import com.yang.jianyin.library.OnlineArtwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections

/**
 * 歌曲封面：先读歌曲文件内嵌的封面，没有再用网上下载的（只有播放页的大图会触发下载）。
 * 都没有时显示音符图标。
 * @param large 播放页用大图（清晰），列表用小图（省内存）
 */
@Composable
fun AlbumArt(
    trackId: Long?,
    size: Dp,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    cornerRadius: Dp = 8.dp,
    /** 指定解码尺寸（宫格用中等尺寸）；null 时按 [large] 选 */
    pixels: Int? = null,
) {
    val context = LocalContext.current
    val sizePx = pixels ?: if (large) ArtworkLoader.LARGE_PX else ArtworkLoader.SMALL_PX
    // 有新封面下载完成时 +1，让各处（迷你播放条、列表）重新读取
    val version by ArtworkLoader.version.collectAsState()
    // 记下图片属于哪首歌：切歌时 produceState 会沿用上一个值，
    // 不核对的话，新歌没有封面时会一直显示上一首的封面（0.6.3 修复）
    val loaded by produceState<Pair<Long?, ImageBitmap?>>(
        initialValue = trackId to trackId?.let { ArtworkLoader.cached(it, sizePx) },
        trackId,
        sizePx,
        version,
    ) {
        if (trackId == null) {
            value = null to null
            return@produceState
        }
        // 换了歌：先用内存里的（可能没有），避免短暂显示上一首的封面
        if (value.first != trackId) value = trackId to ArtworkLoader.cached(trackId, sizePx)
        // 读完再替换：同一首歌刷新时旧图一直显示到新图读好，不会闪
        value = trackId to ArtworkLoader.load(context, trackId, sizePx, allowDownload = large)
    }
    val bitmap = loaded.second.takeIf { loaded.first == trackId }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_music_note),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.5f),
            )
        }
    }
}

/** 封面加载与内存缓存（不引入图片加载库，几百首歌足够用） */
object ArtworkLoader {
    const val SMALL_PX = 192
    const val LARGE_PX = 800
    const val MEDIUM_PX = 400

    private val smallCache = LruCache<Long, ImageBitmap>(200)
    private val largeCache = LruCache<Long, ImageBitmap>(4)

    /** 确认过文件里没有内嵌封面的歌（不再重复读文件） */
    private val noEmbedded: MutableSet<Long> = Collections.synchronizedSet(HashSet())

    /** 正在下载封面的歌（避免重复请求） */
    private val downloading: MutableSet<Long> = Collections.synchronizedSet(HashSet())

    /** 在线封面（在 AppContainer 里设置） */
    @Volatile
    var online: OnlineArtwork? = null

    /** 全部歌曲（在线封面、自定义封面要用歌名、歌手） */
    @Volatile
    var tracksProvider: () -> List<Track> = { emptyList() }

    @Volatile
    private var lookupSource: List<Track>? = null

    @Volatile
    private var lookupMap: Map<Long, Track> = emptyMap()

    /** FTP 歌曲（负数 id）按 id 查（由 AppContainer 设置） */
    @Volatile
    var remoteLookup: (Long) -> Track? = { null }

    /** 按 id 找歌曲（歌曲列表变了才重建索引） */
    private fun trackLookup(id: Long): Track? {
        if (id < 0) return remoteLookup(id)
        val list = tracksProvider()
        if (list !== lookupSource) {
            lookupMap = list.associateBy { it.id }
            lookupSource = list
        }
        return lookupMap[id]
    }

    /** 某首歌的封面变了（下载完成、手动更换、恢复默认），通知播放器更新通知栏和锁屏的封面 */
    @Volatile
    var onCoverChanged: (Long) -> Unit = {}

    /** 设置里是否允许在线下载封面 */
    @Volatile
    var downloadEnabled: () -> Boolean = { false }

    private val _version = MutableStateFlow(0)

    /** 有新封面下载完成、或封面被清除时 +1 */
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun cacheFor(sizePx: Int) = if (sizePx >= LARGE_PX) largeCache else smallCache

    fun cached(trackId: Long, sizePx: Int = SMALL_PX): ImageBitmap? = cacheFor(sizePx).get(trackId)

    /**
     * 读取封面：自定义封面 → 内嵌封面 → 已下载的封面 → （allowDownload 时）在线下载。
     */
    suspend fun load(context: Context, trackId: Long, sizePx: Int = SMALL_PX, allowDownload: Boolean = false): ImageBitmap? {
        val cache = cacheFor(sizePx)
        cache.get(trackId)?.let { return it }
        return withContext(Dispatchers.IO) {
            val track = trackLookup(trackId)
            val onlineArt = online

            // 0. 用户在"更换封面"里选的
            var bitmap: Bitmap? = if (track != null && onlineArt != null) {
                onlineArt.customFile(track)?.let { decodeFile(it, sizePx) }
            } else {
                null
            }

            // 1. 歌曲文件内嵌的封面
            if (bitmap == null && trackId !in noEmbedded) {
                bitmap = runCatching { decodeEmbedded(context, trackId, sizePx) }.getOrNull()
                if (bitmap == null && trackId >= 0) noEmbedded += trackId // FTP 歌曲的封面可能稍后才读到
            }

            // 2. 以前下载过的
            if (bitmap == null && track != null && onlineArt != null) {
                bitmap = onlineArt.cachedFile(track)?.let { decodeFile(it, sizePx) }

                // 3. 在线下载（只在播放页触发，列表滚动时不会大量联网）
                if (bitmap == null && allowDownload && downloadEnabled() && downloading.add(trackId)) {
                    try {
                        val file = onlineArt.fetch(track)
                        if (file != null) {
                            bitmap = decodeFile(file, sizePx)
                            if (bitmap != null) {
                                _version.value += 1
                                onCoverChanged(trackId)
                            }
                        }
                    } finally {
                        downloading -= trackId
                    }
                }
            }
            bitmap?.asImageBitmap()?.also { cache.put(trackId, it) }
        }
    }

    private val accentCache = LruCache<Long, Int>(50)

    /**
     * 封面的主色调（ARGB），用来给播放页做渐变背景；没有封面返回 null。
     * 取法：把封面缩成 8×8，挑饱和度和亮度适中的像素取平均，避免整体发灰。
     */
    suspend fun accentColor(context: Context, trackId: Long): Int? {
        accentCache.get(trackId)?.let { return it }
        val image = load(context, trackId, LARGE_PX, allowDownload = false) ?: return null
        return withContext(Dispatchers.Default) {
            runCatching {
                val small = Bitmap.createScaledBitmap(image.asAndroidBitmap(), 8, 8, true)
                var r = 0L
                var g = 0L
                var b = 0L
                var weightSum = 0L
                val hsv = FloatArray(3)
                for (x in 0 until 8) for (y in 0 until 8) {
                    val c = small.getPixel(x, y)
                    android.graphics.Color.colorToHSV(c, hsv)
                    // 饱和度高、亮度适中的像素权重大
                    val w = (1 + hsv[1] * 10 + (if (hsv[2] in 0.25f..0.9f) 5 else 0)).toLong()
                    r += android.graphics.Color.red(c) * w
                    g += android.graphics.Color.green(c) * w
                    b += android.graphics.Color.blue(c) * w
                    weightSum += w
                }
                android.graphics.Color.rgb((r / weightSum).toInt(), (g / weightSum).toInt(), (b / weightSum).toInt())
            }.getOrNull()
        }?.also { accentCache.put(trackId, it) }
    }

    /** 某首歌的封面换了：清掉它的缓存，让界面重新读取 */
    fun invalidateTrack(trackId: Long) {
        smallCache.remove(trackId)
        largeCache.remove(trackId)
        accentCache.remove(trackId)
        _version.value += 1
        onCoverChanged(trackId)
    }

    /** 清除下载的封面后调用：清空内存缓存，让界面重新读取 */
    fun invalidate() {
        smallCache.evictAll()
        largeCache.evictAll()
        accentCache.evictAll()
        _version.value += 1
    }

    /** FTP 歌曲读到的内嵌封面文件（由 AppContainer 设置） */
    @Volatile
    var remoteArtwork: (Long) -> File? = { null }

    private fun decodeEmbedded(context: Context, trackId: Long, sizePx: Int): Bitmap? {
        if (trackId < 0) return remoteArtwork(trackId)?.let { decodeFile(it, sizePx) }
        val uri = Track.contentUriOf(trackId)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Android 10+：系统直接提供缩略图（取自内嵌封面）
            return context.contentResolver.loadThumbnail(uri, Size(sizePx, sizePx), null)
        }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val bytes = retriever.embeddedPicture ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, sizePx) }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } finally {
            retriever.release()
        }
    }

    private fun decodeFile(file: File, sizePx: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, sizePx) }
        BitmapFactory.decodeFile(file.path, options)
    }.getOrNull()

    private fun sampleSize(width: Int, sizePx: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= sizePx) sample *= 2
        return sample
    }
}
