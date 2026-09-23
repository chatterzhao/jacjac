package dev.aircontrol.app.files

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dev.aircontrol.app.notify.AirAndroidContext
import java.io.File

/**
 * Android 这一侧：优先写进系统的**「下载」集合**（API 29+，无需权限、用户看得见），
 * 老系统退回 App 的外部文件目录（并如实报出路径）。
 */
actual fun saveDownloadedFile(name: String, bytes: ByteArray): SaveResult {
    val context = AirAndroidContext.require()
        ?: return SaveResult.Failure("拿不到 Android 上下文（App 还没起来？）")
    val fileName = safeFileName(name)
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                // ⚠️ **写完再让它可见**（IS_PENDING）：不置 pending 的话，
                // 写到一半就被相册/文件管理器扫到 —— 用户可能打开一个**半截文件** ✗。
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return SaveResult.Failure("系统没给「下载」目录的写入权")
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: return SaveResult.Failure("打不开写入流")
            } catch (e: Exception) {
                // 写失败要把那条记录删掉，不然「下载」里留一条 0 字节的空壳 ✗
                runCatching { resolver.delete(uri, null, null) }
                return SaveResult.Failure("写文件失败：${e::class.simpleName}: ${e.message}")
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            SaveResult.Ok(location = "下载/$fileName", bytes = bytes.size)
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            val f = File(dir, fileName)
            f.writeBytes(bytes)
            SaveResult.Ok(location = f.absolutePath, bytes = bytes.size)
        }
    }.getOrElse { SaveResult.Failure("存不下：${it::class.simpleName}: ${it.message}") }
}
