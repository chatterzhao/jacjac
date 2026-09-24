package dev.aircontrol.app.files

import java.io.File

/**
 * 半截文件落在 **App 私有目录** ✓（`filesDir/partial/` ✓）。
 *
 * ⚠️ 顺序是**判据的一部分** ✓：先 `append` 字节 ✓、再 `saveMeta` ✓ ——
 * 中间被杀掉只会"少记一点" ✓（安全 ✓），反过来就会**虚报** ✓ → 下次续传接错位置 ✗✗。
 */
actual object PartialStore {

    private fun dir(): File? =
        dev.aircontrol.app.notify.AirAndroidContext.require()?.let { ctx ->
            File(ctx.filesDir, "partial").apply { mkdirs() }
        }

    private fun part(name: String): File? = dir()?.let { File(it, "${partialKey(name)}.part") }
    private fun meta(name: String): File? = dir()?.let { File(it, "${partialKey(name)}.meta") }

    actual fun append(name: String, bytes: ByteArray): Boolean = runCatching {
        val f = part(name) ?: return false
        f.appendBytes(bytes)
        true
    }.getOrDefault(false)

    actual fun saveMeta(name: String, meta: PartialDownload.Meta): Boolean = runCatching {
        // 真·"先写临时文件再改名" ✓ —— 直接改会留下一个**半截的元信息** ✗，
        // 那正是"虚报"的来源之一 ✓。
        val d = dir() ?: return false
        val tmp = File(d, "${partialKey(name)}.meta.tmp")
        tmp.writeText("${meta.path}\n${meta.chunks}\n${meta.bytes}\n${meta.totalBytes}\n")
        tmp.renameTo(meta(name))
    }.getOrDefault(false)

    actual fun loadMeta(name: String): PartialDownload.Meta? = runCatching {
        val f = meta(name) ?: return null
        if (!f.exists()) return null
        val lines = f.readLines()
        if (lines.size < 4) return null
        val path = lines[0]
        val chunks = lines[1].toIntOrNull() ?: return null
        val bytes = lines[2].toLongOrNull() ?: return null
        val total = lines[3].toLongOrNull() ?: return null
        PartialDownload.Meta(path, chunks, bytes, total)
    }.getOrNull()

    actual fun read(name: String): ByteArray? = runCatching {
        val f = part(name) ?: return null
        if (!f.exists()) null else f.readBytes()
    }.getOrNull()

    actual fun clear(name: String) {
        runCatching { part(name)?.delete() }
        runCatching { meta(name)?.delete() }
    }
}
