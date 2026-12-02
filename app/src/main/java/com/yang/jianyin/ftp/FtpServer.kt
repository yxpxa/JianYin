package com.yang.jianyin.ftp

import android.content.ContentValues
import com.yang.jianyin.ai.SecretStore
import com.yang.jianyin.data.MusicDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** FTP 加密方式 */
enum class FtpSecurity(val id: Int, val label: String) {
    NONE(0, "不加密（FTP）"),
    EXPLICIT(1, "显式加密（FTPS / FTPES）"),
    IMPLICIT(2, "隐式加密（FTPS，端口 990）"),
    ;

    companion object {
        fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: NONE
    }
}

/** 一台 FTP 服务器（群晖 NAS、宝塔面板、路由器 U 盘共享、电脑上的 FTP 服务……） */
data class FtpServer(
    val id: Long = 0,
    val name: String,
    val host: String,
    val port: Int = 21,
    /** 空 = 匿名登录 */
    val username: String = "",
    val password: String = "",
    val security: FtpSecurity = FtpSecurity.NONE,
    /** FTPS 时接受自签名证书（NAS、宝塔默认证书都是自签名的） */
    val trustAll: Boolean = true,
    /** 空 = 自动：先用 UTF-8，服务器不支持 UTF-8 时改用 GBK（老的 Windows FTP） */
    val encoding: String = "",
    /** 浏览时从哪个目录开始 */
    val rootPath: String = "/",
) {
    val label: String get() = name.ifBlank { host }
}

/**
 * FTP 服务器列表：地址等存数据库（ftp_servers 表），密码用系统密钥库加密存在 [SecretStore]。
 */
class FtpServerStore(private val database: MusicDatabase, private val secrets: SecretStore) {

    private val _servers = MutableStateFlow<List<FtpServer>>(emptyList())
    val servers: StateFlow<List<FtpServer>> = _servers.asStateFlow()

    /** 后台线程调用一次 */
    fun load() {
        _servers.value = readAll()
    }

    fun get(id: Long): FtpServer? = _servers.value.firstOrNull { it.id == id } ?: readAll().firstOrNull { it.id == id }

    /** 新建（id = 0）或修改，返回 id */
    fun save(server: FtpServer): Long {
        val values = ContentValues().apply {
            put("name", server.name.trim())
            put("host", server.host.trim())
            put("port", server.port)
            put("username", server.username.trim())
            put("security", server.security.id)
            put("trust_all", if (server.trustAll) 1 else 0)
            put("encoding", server.encoding)
            put("root_path", normalizePath(server.rootPath))
        }
        val db = database.writableDatabase
        val id = if (server.id == 0L) {
            values.put("created_at", System.currentTimeMillis())
            db.insertOrThrow("ftp_servers", null, values)
        } else {
            db.update("ftp_servers", values, "id = ?", arrayOf(server.id.toString()))
            server.id
        }
        secrets.put(passwordKey(id), server.password)
        _servers.value = readAll()
        return id
    }

    /** 删除服务器（它下面的歌曲记录一起删除；歌单里的这些歌会消失） */
    fun delete(id: Long) {
        database.writableDatabase.delete("ftp_servers", "id = ?", arrayOf(id.toString()))
        secrets.put(passwordKey(id), null)
        _servers.value = readAll()
    }

    private fun readAll(): List<FtpServer> {
        val list = ArrayList<FtpServer>()
        database.readableDatabase.rawQuery(
            "SELECT id, name, host, port, username, security, trust_all, encoding, root_path FROM ftp_servers ORDER BY id",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                list += FtpServer(
                    id = id,
                    name = c.getString(1),
                    host = c.getString(2),
                    port = c.getInt(3),
                    username = c.getString(4),
                    password = secrets.get(passwordKey(id)).orEmpty(),
                    security = FtpSecurity.fromId(c.getInt(5)),
                    trustAll = c.getInt(6) != 0,
                    encoding = c.getString(7),
                    rootPath = c.getString(8),
                )
            }
        }
        return list
    }

    private fun passwordKey(id: Long) = "ftp_password_$id"

    companion object {
        /** 统一成以 / 开头、不以 / 结尾（根目录是 /） */
        fun normalizePath(path: String): String {
            val p = "/" + path.trim().trim('/')
            return if (p == "/") "/" else p
        }
    }
}
