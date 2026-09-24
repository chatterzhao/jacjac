package dev.aircontrol.app.files

import java.io.File

/**
 * 半截文件落在 **App 私有目录** ✓（`filesDir/partial/` ✓）。
 *
 * ⚠️ 顺序是**判据的一部分** ✓：先 `append` 字节 ✓、再 `saveMeta` ✓ ——
 * 中间被杀掉只会"少记一点" ✓（安全 ✓），反过来就会**虚报** ✓ → 下次续传接错位置 ✗✗。
 */
actual object PartialStore {

    private fun dir(): File? {
        // ⚠️ 拿不到 context 就**什么都写不了** ✗ —— 而失败是**静默**的 ✓，
        // 于是"落盘"看起来像根本没实现 ✓（2026-09-24 实测就是这样 ✓）。
        // 按项目里的老规矩：**让它自己说** ✓。
        val ctx = dev.aircontrol.app.notify.AirAndroidContext.require()
        if (ctx == null) {
            android.util.Log.w("AirControl", "PartialStore：拿不到 context，半截数据落不了盘 ✗")
            return null
        }
        return File(ctx.filesDir, "partial").apply { mkdirs() }
    }

    private fun part(name: String): File? = dir()?.let { File(it, "${partialKey(name)}.part") }
    private fun meta(name: String): File? = dir()?.let { File(it, "${partialKey(name)}.meta") }

    actual fun append(name: String, bytes: ByteArray): Boolean = runCatching {
        val f = part(name) ?: return false
        f.appendBytes(bytes)
        android.util.Log.i("AirControl", "PartialStore：落盘 ${bytes.size} 字节 → ${f.name}（共 ${f.length()}）✓")
        true
    }.onFailure { android.util.Log.w("AirControl", "PartialStore：落盘失败 ✗", it) }.getOrDefault(false)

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
