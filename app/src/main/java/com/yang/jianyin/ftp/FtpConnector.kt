package com.yang.jianyin.ftp

import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import org.apache.commons.net.util.TrustManagerUtils
import java.io.IOException
import java.time.Duration

/** 目录里的一项 */
data class FtpEntry(
    val name: String,
    /** 完整路径，以 / 开头 */
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    /** 修改时间（毫秒），未知为 0 */
    val modified: Long,
)

/**
 * 连接 FTP 服务器（Apache Commons Net）。
 *
 * 兼容性要点：
 * - 被动模式（PASV）：手机一般在路由器后面，只能用被动模式。宝塔要在防火墙/安全组放行被动端口（默认 39000–40000），
 *   群晖默认 55536–55899，在外网访问时也要在路由器上映射
 * - 中文文件名：先发 OPTS UTF8 ON；服务器不支持 UTF-8（老的 Windows IIS FTP）时自动改用 GBK，也可以手动指定
 * - FTPS：支持显式（AUTH TLS，群晖"启用 FTP SSL/TLS"、宝塔 Pure-FTPd 开 TLS）和隐式（990 端口）；
 *   默认接受自签名证书，因为 NAS 和宝塔默认证书都是自签名的
 * - 优先用 MLSD 列目录（时间、大小准确），不支持时退回 LIST
 */
object FtpConnector {

    /** 连接并登录，调用方用完要 [close] */
    fun connect(server: FtpServer): FTPClient {
        val auto = server.encoding.isBlank()
        val first = open(server, if (auto) "UTF-8" else server.encoding)
        if (auto && !first.utf8) {
            // 服务器不支持 UTF-8：换 GBK 重连（控制连接的编码只能在连接前设置）
            close(first.client)
            return open(server, "GBK").client
        }
        return first.client
    }

    fun close(client: FTPClient) {
        runCatching { if (client.isConnected) client.logout() }
        runCatching { client.disconnect() }
    }

    /** 列出目录：文件夹在前，再按名称排序；隐藏文件（.开头）不显示 */
    fun list(client: FTPClient, path: String): List<FtpEntry> {
        val dir = FtpServerStore.normalizePath(path)
        val files: Array<FTPFile> = if (client.hasFeature("MLST")) {
            client.mlistDir(dir) ?: emptyArray()
        } else {
            client.listFiles(dir) ?: emptyArray()
        }
        if (!FTPReply.isPositiveCompletion(client.replyCode) && files.isEmpty()) {
            throw IOException("打不开目录 $dir：${client.replyString?.trim()}")
        }
        return files
            .filter { it.name != null && it.name != "." && it.name != ".." && !it.name.startsWith(".") }
            // 群晖的缩略图、回收站、快照目录，宝塔的回收站
            .filter { it.name !in SYSTEM_FOLDERS }
            .filter { it.isDirectory || it.isFile || it.isSymbolicLink }
            .map { f ->
                FtpEntry(
                    name = f.name,
                    path = if (dir == "/") "/${f.name}" else "$dir/${f.name}",
                    isDirectory = f.isDirectory,
                    size = f.size.coerceAtLeast(0),
                    modified = f.timestamp?.timeInMillis ?: 0,
                )
            }
            .sortedWith(compareBy<FtpEntry>({ !it.isDirectory }, { it.name.lowercase() }))
    }

    /** 文件大小（SIZE 命令），不支持时返回 -1 */
    fun size(client: FTPClient, path: String): Long {
        val code = runCatching { client.sendCommand("SIZE", path) }.getOrDefault(-1)
        if (code != 213) return -1
        return client.replyString?.trim()?.substringAfter(' ')?.trim()?.toLongOrNull() ?: -1
    }

    private class Opened(val client: FTPClient, val utf8: Boolean)

    private fun open(server: FtpServer, encoding: String): Opened {
        val client: FTPClient = when (server.security) {
            FtpSecurity.NONE -> FTPClient()
            FtpSecurity.EXPLICIT -> FTPSClient("TLS", false)
            FtpSecurity.IMPLICIT -> FTPSClient("TLS", true)
        }
        if (client is FTPSClient && server.trustAll) {
            client.trustManager = TrustManagerUtils.getAcceptAllTrustManager()
            client.hostnameVerifier = null
        }
        client.controlEncoding = encoding
        client.connectTimeout = CONNECT_TIMEOUT_MS
        client.setDefaultTimeout(CONNECT_TIMEOUT_MS)
        client.setDataTimeout(Duration.ofMillis(DATA_TIMEOUT_MS.toLong()))
        try {
            client.connect(server.host.trim(), server.port)
            if (!FTPReply.isPositiveCompletion(client.replyCode)) {
                throw IOException("服务器拒绝连接：${client.replyString?.trim()}")
            }
            client.soTimeout = DATA_TIMEOUT_MS
            val user = server.username.ifBlank { "anonymous" }
            val pass = if (server.username.isBlank()) "jianyin@" else server.password
            if (!client.login(user, pass)) {
                throw IOException("登录失败，请检查用户名和密码（${client.replyString?.trim()}）")
            }
            if (client is FTPSClient) {
                // 数据连接也加密
                client.execPBSZ(0)
                client.execPROT("P")
            }
            val utf8 = if (encoding.equals("UTF-8", ignoreCase = true)) {
                // 大多数服务器（群晖、Pure-FTPd、vsftpd、FileZilla）都支持；发了不支持也没关系
                runCatching { client.sendCommand("OPTS UTF8 ON") }
                client.hasFeature("UTF8") || FTPReply.isPositiveCompletion(client.replyCode)
            } else {
                true
            }
            client.enterLocalPassiveMode()
            client.setFileType(FTP.BINARY_FILE_TYPE)
            return Opened(client, utf8)
        } catch (e: Exception) {
            close(client)
            throw if (e is IOException) e else IOException(e.message ?: "连接失败", e)
        }
    }

    private val SYSTEM_FOLDERS = setOf("@eaDir", "#recycle", "#snapshot", "@Recycle", "@Recently-Snapshot", ".Recycle.Bin")

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val DATA_TIMEOUT_MS = 20_000
}
