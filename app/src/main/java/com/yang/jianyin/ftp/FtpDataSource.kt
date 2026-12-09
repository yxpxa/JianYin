package com.yang.jianyin.ftp

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import org.apache.commons.net.ftp.FTPClient
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/** FTP 歌曲的地址：jyftp://服务器id/完整路径 */
object FtpUris {
    const val SCHEME = "jyftp"

    fun build(serverId: Long, path: String): Uri =
        Uri.Builder().scheme(SCHEME).authority(serverId.toString()).path(path).build()

    fun serverId(uri: Uri): Long? = uri.authority?.toLongOrNull()

    /** 解码后的路径，以 / 开头 */
    fun path(uri: Uri): String = uri.path ?: "/"
}

/**
 * Media3 用的 FTP 数据源：边下边播，拖动进度条时用 REST 从对应位置续传。
 * 连接从 [FtpPool] 借（每个服务器最多 2 个同时连接）；读完整段的连接还回去复用，中途关闭的直接断开。
 * 外面再包一层缓存（见 [FtpMedia]），播放过的部分不会重复下载。
 */
@OptIn(UnstableApi::class)
class FtpDataSource(private val servers: (Long) -> FtpServer?) : BaseDataSource(true) {

    private var client: FTPClient? = null
    private var server: FtpServer? = null
    /** 读到了这段数据的结尾（连接可以复用） */
    private var reachedEnd = false
    private var stream: InputStream? = null
    private var uri: Uri? = null
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val serverId = FtpUris.serverId(dataSpec.uri)
            ?: throw DataSourceException(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        val server = servers(serverId)
            ?: throw IOException("FTP 服务器已删除")
        val path = FtpUris.path(dataSpec.uri)
        try {
            val c = FtpPool.borrow(server)
            client = c
            this.server = server
            reachedEnd = false
            val size = sizes[dataSpec.uri.toString()] ?: FtpConnector.size(c, path).also {
                if (it >= 0) sizes[dataSpec.uri.toString()] = it
            }
            if (size >= 0 && dataSpec.position > size) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            c.restartOffset = dataSpec.position
            stream = c.retrieveFileStream(path)
                ?: throw IOException("读取失败：${c.replyString?.trim()}")
            bytesRemaining = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
                size >= 0 -> size - dataSpec.position
                else -> C.LENGTH_UNSET.toLong()
            }
        } catch (e: IOException) {
            closeQuietly()
            throw if (e is DataSourceException) e else DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) {
            reachedEnd = true
            return C.RESULT_END_OF_INPUT
        }
        val toRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), bytesRemaining).toInt()
        val n = try {
            stream?.read(buffer, offset, toRead) ?: -1
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        if (n < 0) {
            if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                throw DataSourceException(EOFException(), PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            }
            reachedEnd = true
            return C.RESULT_END_OF_INPUT
        }
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= n
            if (bytesRemaining == 0L) reachedEnd = true
        }
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        closeQuietly()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun closeQuietly() {
        val c = client
        val s = server
        val hadStream = stream != null
        runCatching { stream?.close() }
        stream = null
        client = null
        server = null
        if (c == null || s == null) {
            c?.let { FtpConnector.close(it) }
            return
        }
        // 读完了这段：确认传输结束后连接还能用；没读完就关闭时服务器会回 426，不等它，直接断开
        val reusable = hadStream && reachedEnd && runCatching { c.completePendingCommand() }.getOrDefault(false)
        FtpPool.giveBack(s, c, reusable)
    }

    class Factory(private val servers: (Long) -> FtpServer?) : DataSource.Factory {
        override fun createDataSource(): DataSource = FtpDataSource(servers)
    }

    companion object {
        /** 文件大小缓存（同一首歌拖动时不用每次都问） */
        private val sizes = ConcurrentHashMap<String, Long>()

        /** 服务器上的文件变了：忘掉记住的大小 */
        fun forgetSize(uri: String) {
            sizes.remove(uri)
        }
    }
}

/**
 * 按地址分流：jyftp:// 交给 FTP（带缓存），其他（content://、file://）交给默认数据源。
 */
@OptIn(UnstableApi::class)
class RoutingDataSource(
    private val local: DataSource,
    private val remote: DataSource,
) : DataSource {
    private var current: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        local.addTransferListener(transferListener)
        remote.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = if (dataSpec.uri.scheme == FtpUris.SCHEME) remote else local
        current = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        current?.read(buffer, offset, length) ?: throw IOException("数据源未打开")

    override fun getUri(): Uri? = current?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            current?.close()
        } finally {
            current = null
        }
    }

    class Factory(private val local: DataSource.Factory, private val remote: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = RoutingDataSource(local.createDataSource(), remote.createDataSource())
    }
}
