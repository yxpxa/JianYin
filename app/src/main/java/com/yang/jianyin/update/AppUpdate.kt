package com.yang.jianyin.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.yang.jianyin.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** 一个可用的新版本 */
data class UpdateInfo(
    val versionName: String,
    /** GitHub 上查到的没有 versionCode，为 0 */
    val versionCode: Int,
    val notes: String,
    /** 字节数，未知为 0 */
    val size: Long,
    /** 小写十六进制；未知为空（这时下载后不校验） */
    val sha256: String,
    /** 下载地址，按优先顺序排列：官网 → GitHub → GitHub 加速镜像 */
    val sources: List<DownloadSource>,
    /** 版本信息来自哪里："官网" / "GitHub" */
    val checkedFrom: String,
)

/** 一个下载地址；[label] 显示在进度里（如"官网""GitHub"） */
data class DownloadSource(val label: String, val url: String)

/** 检查结果 */
sealed interface CheckResult {
    data class Available(val info: UpdateInfo) : CheckResult
    data class UpToDate(val latestName: String, val checkedFrom: String) : CheckResult
    data class Failed(val message: String) : CheckResult
}

/**
 * 检查更新、下载新版、交给系统安装。
 *
 * 国内网络访问 GitHub 常遇到 DNS 污染、连接被重置或速度很慢，所以：
 * 1. 先问官网：国内服务器，又快又稳。官网地址写在 GitHub 仓库的 update.json 里（[fetchServer]），
 *    改域名时只需改那个文件，用户不用设置；读不到时用上次读到的，再不行用默认的 music.tryt.com.cn
 * 2. 官网连不上才去问 GitHub 的 Release 接口
 * 3. 下载时同样官网优先；官网失败或太慢再试 GitHub 直连，最后试 GitHub 加速镜像
 *
 * 安装包都要核对 SHA-256（官网和 GitHub 都提供），对不上的一律删除，所以走第三方镜像也不会装到被篡改的包。
 *
 * 只有用户点"检查更新"、点"下载"时才联网。检查时会把机型、系统版本、当前版本发给官网，
 * 用于统计更新情况（见隐私政策）；GitHub 只收到普通的网页请求。
 */
class AppUpdate(private val context: Context) {

    /**
     * 检查是否有新版本。[server] 是上次记住的官网地址；用它查失败时，
     * 调用 [latestServer] 拿 GitHub 上 update.json 里的最新地址（调用方已经提前在后台开始读），不同就再试一次。
     */
    suspend fun check(server: String, latestServer: suspend () -> String?): CheckResult = withContext(Dispatchers.IO) {
        var site = runCatching { checkSite(server) }
        if (site.isFailure) {
            val fresh = runCatching { latestServer() }.getOrNull()
            if (fresh != null && fresh != server) site = runCatching { checkSite(fresh) }
        }
        site.getOrNull()?.let { return@withContext it }
        val github = runCatching { checkGitHub() }
        github.getOrNull()?.let { return@withContext it }
        val reason = site.exceptionOrNull()?.message ?: github.exceptionOrNull()?.message ?: "未知错误"
        CheckResult.Failed("官网和 GitHub 都连不上（$reason）。请检查网络，或稍后再试。")
    }

    /** 开始下载时告诉官网（统计更新前后版本），失败不影响下载 */
    suspend fun reportDownload(server: String, info: UpdateInfo, source: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                postJson(
                    apiUrl(server, "update.php"),
                    deviceJson().apply {
                        put("event", "download")
                        put("target_version", info.versionName)
                        put("source", source)
                    },
                )
            }
        }
    }

    /**
     * 依次尝试各个下载地址，下载到 cache/updates/。
     * 某个地址连不上、中途断开、10 秒内平均速度低于 [MIN_SPEED]，就换下一个。
     * [onProgress]：(当前地址的名字, 已下载字节, 总字节或 0)
     */
    suspend fun download(
        info: UpdateInfo,
        onProgress: (label: String, done: Long, total: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        // 清掉以前下载的旧安装包
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "JianYin-${info.versionName}.apk")
        val errors = mutableListOf<String>()
        for (source in info.sources) {
            coroutineContext.ensureActive()
            try {
                downloadFrom(source, target, info.size) { done, total -> onProgress(source.label, done, total) }
                if (info.sha256.isNotEmpty()) {
                    val actual = sha256(target)
                    if (!actual.equals(info.sha256, ignoreCase = true)) {
                        target.delete()
                        throw IOException("文件校验不通过")
                    }
                }
                return@withContext target
            } catch (e: IOException) {
                target.delete()
                errors += "${source.label}：${e.message ?: "下载失败"}"
            }
        }
        throw IOException(errors.joinToString("；").ifEmpty { "没有可用的下载地址" })
    }

    /** 系统是否允许简音安装应用（Android 8+ 要用户在设置里允许"安装未知应用"） */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** 打开"安装未知应用"设置页 */
    fun openInstallPermissionSettings() {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** 交给系统安装器 */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /**
     * 从 GitHub 仓库的 update.json 读取官网地址：{"server": "https://music.tryt.com.cn"}。
     * 先试 raw.githubusercontent.com，国内常被 DNS 污染，再试 jsDelivr 的 CDN 镜像。读不到返回 null。
     */
    suspend fun fetchServer(): String? = withContext(Dispatchers.IO) {
        for (url in CONFIG_URLS) {
            val server = runCatching {
                JSONObject(get(url, accept = "application/json", timeout = CONFIG_TIMEOUT)).optString("server").trim().trimEnd('/')
            }.getOrNull()
            if (!server.isNullOrEmpty() && server.startsWith("http")) return@withContext server
        }
        null
    }

    // ---------------- 官网 ----------------

    private fun checkSite(server: String): CheckResult {
        val body = postJson(apiUrl(server, "update.php"), deviceJson().apply { put("event", "check") })
        val json = JSONObject(body)
        val latest = json.optJSONObject("latest")
            ?: return CheckResult.UpToDate(BuildConfig.VERSION_NAME, "官网")
        val name = latest.optString("version_name")
        val code = latest.optInt("version_code")
        if (code <= BuildConfig.VERSION_CODE) return CheckResult.UpToDate(name, "官网")
        val sources = buildList {
            latest.optString("download_url").takeIf { it.startsWith("http") }?.let { add(DownloadSource("官网", it)) }
            latest.optString("mirror_url").takeIf { it.startsWith("http") }?.let { addAll(githubSources(it)) }
            if (none { it.label.startsWith("GitHub") }) addAll(githubSources(githubAssetUrl(name)))
        }
        return CheckResult.Available(
            UpdateInfo(
                versionName = name,
                versionCode = code,
                notes = latest.optString("notes"),
                size = latest.optLong("size"),
                sha256 = latest.optString("sha256"),
                sources = sources,
                checkedFrom = "官网",
            ),
        )
    }

    // ---------------- GitHub ----------------

    private fun checkGitHub(): CheckResult {
        val body = get("https://api.github.com/repos/$GITHUB_REPO/releases/latest", accept = "application/vnd.github+json")
        val json = JSONObject(body)
        val name = json.optString("tag_name").removePrefix("v").trim()
        if (name.isEmpty()) throw IOException("GitHub 上还没有发布版本")
        if (compareVersions(name, BuildConfig.VERSION_NAME) <= 0) return CheckResult.UpToDate(name, "GitHub")
        val assets = json.optJSONArray("assets")
        var apkUrl: String? = null
        var size = 0L
        var sha = ""
        for (i in 0 until (assets?.length() ?: 0)) {
            val a = assets!!.getJSONObject(i)
            if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                apkUrl = a.optString("browser_download_url")
                size = a.optLong("size")
                // GitHub 2025 年起给每个附件提供 "digest": "sha256:…"
                sha = a.optString("digest").removePrefix("sha256:")
                break
            }
        }
        val url = apkUrl ?: throw IOException("GitHub 的 v$name 里没有安装包")
        return CheckResult.Available(
            UpdateInfo(
                versionName = name,
                versionCode = 0,
                notes = json.optString("body"),
                size = size,
                sha256 = sha,
                sources = githubSources(url),
                checkedFrom = "GitHub",
            ),
        )
    }

    /** GitHub 直连 + 加速镜像（镜像只在能校验 SHA-256 时才安全，[download] 会校验） */
    private fun githubSources(url: String): List<DownloadSource> = buildList {
        add(DownloadSource("GitHub", url))
        GITHUB_MIRRORS.forEach { add(DownloadSource("GitHub 加速", it + url)) }
    }

    private fun githubAssetUrl(versionName: String): String =
        "https://github.com/$GITHUB_REPO/releases/download/v$versionName/JianYin-$versionName.apk"

    // ---------------- 网络 ----------------

    private fun apiUrl(server: String, file: String): String {
        val base = server.trim().trimEnd('/').let { if (it.startsWith("http")) it else "https://$it" }
        return "$base/api/$file"
    }

    private fun deviceJson(): JSONObject = JSONObject().apply {
        put("version_name", BuildConfig.VERSION_NAME)
        put("version_code", BuildConfig.VERSION_CODE)
        put("brand", Build.MANUFACTURER.orEmpty())
        put("model", Build.MODEL.orEmpty())
        put("android", Build.VERSION.RELEASE.orEmpty())
        put("sdk", Build.VERSION.SDK_INT)
        harmonyVersion()?.let { put("harmony", it) }
    }

    /** 非纯血鸿蒙（HarmonyOS 2–4）的系统版本，其他系统返回 null */
    private fun harmonyVersion(): String? = runCatching {
        val cls = Class.forName("android.os.SystemProperties")
        val get = cls.getMethod("get", String::class.java)
        (get.invoke(null, "hw_sc.build.platform.version") as? String)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun postJson(url: String, body: JSONObject): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_TIMEOUT
            conn.readTimeout = READ_TIMEOUT
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (code !in 200..299) throw IOException("官网返回 $code")
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun get(url: String, accept: String, timeout: Int = CONNECT_TIMEOUT): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = timeout
            conn.readTimeout = maxOf(timeout, READ_TIMEOUT / 2)
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", accept)
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("GitHub 返回 $code")
            return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun downloadFrom(
        source: DownloadSource,
        target: File,
        expectedSize: Long,
        onProgress: (Long, Long) -> Unit,
    ) {
        val conn = URL(source.url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = CONNECT_TIMEOUT
            conn.readTimeout = READ_TIMEOUT
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", USER_AGENT)
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("服务器返回 $code")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: expectedSize
            val started = System.nanoTime()
            var done = 0L
            var lastReport = 0L
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        val now = System.nanoTime()
                        if (now - lastReport > 200_000_000L) {
                            lastReport = now
                            onProgress(done, total)
                            // 太慢就换下一个地址（GitHub 在国内常常只有几 KB/s）
                            val seconds = (now - started) / 1e9
                            if (seconds > SLOW_CHECK_SECONDS && done / seconds < MIN_SPEED) {
                                throw IOException("速度太慢")
                            }
                        }
                    }
                }
            }
            onProgress(done, total)
            if (total > 0 && done < total) throw IOException("下载不完整")
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                md.update(buffer, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val DEFAULT_SERVER = "https://music.tryt.com.cn"
        const val GITHUB_REPO = "yxpxa/JianYin"
        const val GITHUB_PAGE = "https://github.com/$GITHUB_REPO/releases/latest"

        /**
         * GitHub 加速镜像（第三方公益服务，地址前缀 + GitHub 原始链接）。
         * 可能失效；下载后一定核对 SHA-256，所以不会装到被篡改的包。
         */
        private val GITHUB_MIRRORS = listOf("https://ghfast.top/", "https://gh-proxy.com/")

        /** 官网地址配置（GitHub 仓库根目录的 update.json），后面是国内能访问的 CDN 镜像 */
        private val CONFIG_URLS = listOf(
            "https://raw.githubusercontent.com/$GITHUB_REPO/main/update.json",
            "https://cdn.jsdelivr.net/gh/$GITHUB_REPO@main/update.json",
            "https://fastly.jsdelivr.net/gh/$GITHUB_REPO@main/update.json",
        )
        private const val CONFIG_TIMEOUT = 5_000

        private const val CONNECT_TIMEOUT = 8_000
        private const val READ_TIMEOUT = 15_000
        private const val SLOW_CHECK_SECONDS = 10.0
        private const val MIN_SPEED = 30 * 1024 // 30 KB/s
        private val USER_AGENT = "JianYin/${BuildConfig.VERSION_NAME} (Android ${Build.VERSION.RELEASE})"

        /** 比较 1.2.10 和 1.2.9 这样的版本号 */
        fun compareVersions(a: String, b: String): Int {
            val pa = a.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
            val pb = b.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(pa.size, pb.size)) {
                val d = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
                if (d != 0) return d
            }
            return 0
        }
    }
}

/** 检查更新弹窗的状态 */
sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val latestName: String, val checkedFrom: String) : UpdateUiState
    data class Available(val info: UpdateInfo) : UpdateUiState
    data class Downloading(val info: UpdateInfo, val label: String, val done: Long, val total: Long) : UpdateUiState
    data class Downloaded(val info: UpdateInfo, val file: File) : UpdateUiState
    /** [info] 不为 null 时可以"重试下载" */
    data class Failed(val message: String, val info: UpdateInfo?) : UpdateUiState
}
