package com.yang.jianyin.ui.player

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/**
 * 把歌词发给微信好友：用系统分享直接打开微信（不用接入微信 SDK）。
 * 没装微信或微信打不开时，改用系统分享面板。
 */
internal object LyricsShare {
    private const val WECHAT = "com.tencent.mm"

    /** 发送歌词文字（不带时间，聊天里直接能看） */
    fun shareText(context: Context, text: String) {
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
        launch(context, intent)
    }

    /** 发送 .lrc 文件（带时间，对方可以导入播放器） */
    fun shareFile(context: Context, fileName: String, content: String) {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, fileName)
        file.writeText(content, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(fileName, uri)
        launch(context, intent)
    }

    /** 文件名里不能有的字符换成下划线 */
    fun safeFileName(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|\r\n\t]"""), "_").trim().take(80).ifEmpty { "歌词" }

    private fun launch(context: Context, intent: Intent) {
        val wechat = Intent(intent).setPackage(WECHAT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (wechat.resolveActivity(context.packageManager) != null) {
            try {
                context.startActivity(wechat)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        Toast.makeText(context, "没有找到微信，改用系统分享", Toast.LENGTH_SHORT).show()
        runCatching {
            context.startActivity(Intent.createChooser(intent, "分享歌词").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
