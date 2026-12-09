package com.yang.jianyin.ftp

import org.apache.commons.net.ftp.FTPClient
import java.io.IOException
import java.util.Timer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.schedule

/**
 * FTP 连接池：减轻服务器压力。
 * - 每个服务器同时最多 [MAX_CONNECTIONS] 个连接（播放、读标签、浏览、读歌词合计），超出的排队等
 * - 用完的连接留一个空闲 [IDLE_MS] 毫秒，下次直接用（省去重新连接、登录）；拿出来前先 NOOP 确认还活着
 * 以前每读一块数据、每列一次目录都新建连接并登录，读一首歌的标签就要连好几次。
 */
object FtpPool {

    /** 每个服务器同时最多几个连接 */
    private const val MAX_CONNECTIONS = 2

    /** 空闲连接保留多久 */
    private const val IDLE_MS = 30_000L

    /** 排队最多等多久 */
    private const val WAIT_SECONDS = 30L

    private class Idle(val client: FTPClient, val since: Long, val serverKey: String)

    private val limits = ConcurrentHashMap<Long, Semaphore>()
    private val idle = HashMap<Long, Idle>()
    private val timer by lazy { Timer("ftp-pool", true) }

    /** 服务器设置改了（地址、账号、编码）就不能复用旧连接 */
    private fun keyOf(s: FtpServer) = s.hashCode().toString() + "|" + s.host

    /** 借一个已登录的连接；用完必须 [giveBack] */
    fun borrow(server: FtpServer): FTPClient {
        val sem = limits.getOrPut(server.id) { Semaphore(MAX_CONNECTIONS, true) }
        if (!sem.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS)) throw IOException("FTP 服务器忙，请稍后再试")
        try {
            val cached = synchronized(idle) { idle.remove(server.id) }
            if (cached != null) {
                val fresh = System.currentTimeMillis() - cached.since < IDLE_MS && cached.serverKey == keyOf(server)
                if (fresh && cached.client.isConnected && runCatching { cached.client.sendNoOp() }.getOrDefault(false)) {
                    return cached.client
                }
                FtpConnector.close(cached.client)
            }
            return FtpConnector.connect(server)
        } catch (e: Exception) {
            sem.release()
            throw if (e is IOException) e else IOException(e.message ?: "连接失败", e)
        }
    }

    /**
     * 还回连接。[reusable] = 这个连接处于空闲状态（没有正在传的数据），可以留给下次用；
     * 否则（传输中途关闭等）直接断开。
     */
    fun giveBack(server: FtpServer, client: FTPClient, reusable: Boolean) {
        try {
            if (reusable && client.isConnected) {
                val old = synchronized(idle) { idle.put(server.id, Idle(client, System.currentTimeMillis(), keyOf(server))) }
                old?.let { FtpConnector.close(it.client) }
                scheduleCleanup(server.id)
            } else {
                FtpConnector.close(client)
            }
        } finally {
            limits[server.id]?.release()
        }
    }

    /** 借一个连接做完 [block] 再还回（列目录、读小文件等不留传输状态的操作） */
    inline fun <T> use(server: FtpServer, block: (FTPClient) -> T): T {
        val client = borrow(server)
        var ok = false
        try {
            return block(client).also { ok = true }
        } finally {
            giveBack(server, client, reusable = ok)
        }
    }

    /** 删除服务器、改设置后调用：断开它的空闲连接 */
    fun forget(serverId: Long) {
        synchronized(idle) { idle.remove(serverId) }?.let { FtpConnector.close(it.client) }
    }

    private fun scheduleCleanup(serverId: Long) {
        timer.schedule(IDLE_MS + 1_000) {
            val expired = synchronized(idle) {
                val e = idle[serverId]
                if (e != null && System.currentTimeMillis() - e.since >= IDLE_MS) idle.remove(serverId) else null
            }
            expired?.let { FtpConnector.close(it.client) }
        }
    }
}
