package com.yang.jianyin.ai

import android.content.Context
import androidx.core.content.edit
import java.io.File

/**
 * 整首识别的进度缓存，避免出错后重试时白白重新上传、重新收费：
 * - 识别结果（JSON）存文件，同一首歌（路径+大小+修改时间不变）以后直接用，不再上传也不再收费
 * - 已上传的临时地址 oss://（百炼保存 48 小时，这里按 46 小时算）：重试时不再上传
 * - 已提交的任务号（结果保存 24 小时，这里按 22 小时算）：重试时直接查结果，不再重新识别
 */
class AsrCache(context: Context) {
    private val prefs = context.getSharedPreferences("asr_cache", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "asr_results")

    private fun id(key: String) = Integer.toHexString(key.hashCode()) + "_" + key.length

    private fun file(key: String) = File(dir, id(key) + ".json")

    fun hasResult(key: String): Boolean = file(key).isFile

    fun result(key: String): String? = file(key).takeIf { it.isFile }?.readText()

    fun saveResult(key: String, json: String) {
        dir.mkdirs()
        val tmp = File(dir, id(key) + ".tmp")
        tmp.writeText(json)
        tmp.renameTo(file(key))
        prefs.edit {
            remove("oss_" + id(key))
            remove("task_" + id(key))
        }
    }

    fun deleteResult(key: String) {
        file(key).delete()
    }

    fun oss(key: String): String? = fresh("oss_" + id(key), 46L * 3600_000)

    fun saveOss(key: String, url: String) = prefs.edit { putString("oss_" + id(key), "${System.currentTimeMillis()}|$url") }

    fun task(key: String): String? = fresh("task_" + id(key), 22L * 3600_000)

    fun saveTask(key: String, taskId: String) = prefs.edit { putString("task_" + id(key), "${System.currentTimeMillis()}|$taskId") }

    fun clearTask(key: String) = prefs.edit { remove("task_" + id(key)) }

    private fun fresh(name: String, maxAgeMs: Long): String? {
        val v = prefs.getString(name, null) ?: return null
        val sep = v.indexOf('|')
        val t = v.substring(0, sep.coerceAtLeast(0)).toLongOrNull() ?: return null
        if (System.currentTimeMillis() - t > maxAgeMs) {
            prefs.edit { remove(name) }
            return null
        }
        return v.substring(sep + 1)
    }

    fun clearAll() {
        dir.listFiles()?.forEach { it.delete() }
        prefs.edit { clear() }
    }

    fun size(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L
}
