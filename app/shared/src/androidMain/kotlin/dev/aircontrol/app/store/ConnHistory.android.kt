package dev.aircontrol.app.store

import android.content.Context
import dev.aircontrol.app.notify.AirAndroidContext

/**
 * 连接历史的 Android 落盘。
 *
 * **用 `MODE_PRIVATE`**：文件落在 `/data/data/<包名>/shared_prefs/`，
 * 其他应用读不到（应用沙箱）。配合 manifest 里的 `allowBackup="false"`，
 * 也不会被云备份带出去——这两条是「缓存 PIN 可接受」的前提（见 [ConnEntry] 的注释）。
 *
 * 格式用最朴素的 TSV，不引序列化：内容就四个字段，且 PIN 是纯数字（见 pairing 解析），
 * 分隔符不会出现在值里。
 */
private const val PREF_NAME = "aircontrol_connections"
private const val KEY_HISTORY = "history"
private const val FIELD_SEP = '\t'
private const val LINE_SEP = '\n'

actual fun loadConnHistory(): List<ConnEntry> {
    val context = AirAndroidContext.require() ?: return emptyList()
    val raw = runCatching {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getString(KEY_HISTORY, null)
    }.getOrNull() ?: return emptyList()

    return raw.lineSequence()
        .mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val parts = line.split(FIELD_SEP)
            if (parts.size < 3) return@mapNotNull null // 坏行跳过，绝不让一条脏数据毁掉整份历史
            val port = parts[1].toIntOrNull() ?: return@mapNotNull null
            ConnEntry(
                host = parts[0],
                port = port,
                pin = parts[2],
                lastUsedMs = parts.getOrNull(3)?.toLongOrNull() ?: 0L,
            )
        }
        .sortedByDescending { it.lastUsedMs }
        .take(MAX_CONN_HISTORY)
        .toList()
}

actual fun saveConnHistory(entries: List<ConnEntry>) {
    val context = AirAndroidContext.require() ?: return
    val raw = entries.take(MAX_CONN_HISTORY)
        .joinToString(LINE_SEP.toString()) {
            listOf(it.host, it.port.toString(), it.pin, it.lastUsedMs.toString()).joinToString(FIELD_SEP.toString())
        }
    // 写失败就失败：缓存是便利，不该拖垮连接流程
    runCatching {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HISTORY, raw)
            .apply()
    }
}

actual fun nowMs(): Long = System.currentTimeMillis()
