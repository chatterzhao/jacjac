package dev.aircontrol.app.files

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fwrite
import platform.posix.memcpy

/**
 * 半截文件落在 **App 私有目录** ✓（`Library/Caches/partial/` ✓）—— 与 Android 那份对齐 ✓。
 *
 * ⚠️ **顺序是判据的一部分** ✓（照抄 Android 那份的规矩 ✓）：先 `append` 字节 ✓、再 `saveMeta` ✓ ——
 * 中间被杀掉只会"少记一点" ✓（安全 ✓），反过来就会**虚报** ✓ → 下次续传接错位置 ✗✗。
 *
 * ⚠️ **为什么放 `Caches` 而不是 `Documents`** ✓：这是**中间状态** ✗，
 * 用户不该在「文件」App 里看到半个文件 ✓（那会让人以为"下载好了" ✗）——
 * 与 Android 那份"放私有目录、下完了才交给 `saveDownloadedFile`"是同一条理由 ✓。
 * 顺带：`Caches` 在系统吃紧时**可能被清掉** ✓ —— 那对半截文件正是**对的**行为 ✓
 *（清掉了下次从头下 ✓；而"接着一个已经不在的文件续传"才是 bug ✗）。
 */
@OptIn(ExperimentalForeignApi::class)
actual object PartialStore {

    private val fm: NSFileManager get() = NSFileManager.defaultManager

    private fun dir(): String? {
        val base = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String ?: return null
        val d = "$base/partial"
        fm.createDirectoryAtPath(d, withIntermediateDirectories = true, attributes = null, error = null)
        return d
    }

    private fun part(name: String): String? = dir()?.let { "$it/${partialKey(name)}.part" }
    private fun meta(name: String): String? = dir()?.let { "$it/${partialKey(name)}.meta" }

    actual fun append(name: String, bytes: ByteArray): Boolean = runCatching {
        val path = part(name) ?: return false
        // ⚠️ **用 `NSFileHandle` 那套会踩 SDK 漂移** ✗✓（2026-09-30 实测 ✓）：
        //   在本机这套 SDK 上 `seekToEndOfFile` / `closeFile` **解析不到** ✓，
        //   而 `writeData` 变成了要 `error:` 参数的新签名 ✗ —— 三个错一起来 ✓。
        //   ⇒ 改用 **POSIX 的 `fopen(path, "ab")`** ✓：`a` 就是 append ✓、`b` 就是二进制 ✓，
        //     一套签名几十年没变过 ✓，而且它**天然就是追写** ✓
        //    （不是"读出来 ＋ 拼上 ＋ 写回去" ✗ —— 那对大文件是 O(n²) 的拷贝 ✓）。
        val fp = fopen(path, "ab") ?: return false
        return try {
            val written = bytes.usePinned { pinned ->
                fwrite(pinned.addressOf(0), 1u, bytes.size.convert(), fp)
            }
            written.convert<Int>() == bytes.size
        } finally {
            fclose(fp)
        }
    }.getOrDefault(false)

    actual fun saveMeta(name: String, meta: PartialDownload.Meta): Boolean = runCatching {
        // 真·"先写临时文件再改名" ✓（和 Android 那份一模一样 ✓）——
        // 直接改会留下一个**半截的元信息** ✗，那正是"虚报"的来源之一 ✓。
        val target = meta(name) ?: return false
        val tmp = "$target.tmp"
        val text = "${meta.path}\n${meta.chunks}\n${meta.bytes}\n${meta.totalBytes}\n"
        val ok = NSString.create(string = text)
            .writeToFile(tmp, atomically = true, encoding = NSUTF8StringEncoding, error = null)
        if (!ok) return false
        // 目标已存在时 `moveItemAtPath` 会失败 ✗ ⇒ 先删 ✓
        //（Android 那边的 `File.renameTo` 在 Unix 上是**覆盖**的 ✓ —— 行为要对齐 ✓）
        if (fm.fileExistsAtPath(target)) fm.removeItemAtPath(target, error = null)
        fm.moveItemAtPath(tmp, toPath = target, error = null)
    }.getOrDefault(false)

    actual fun loadMeta(name: String): PartialDownload.Meta? = runCatching {
        val path = meta(name) ?: return null
        if (!fm.fileExistsAtPath(path)) return null
        val text = NSString.stringWithContentsOfFile(
            path,
            encoding = NSUTF8StringEncoding,
            error = null,
        ) ?: return null
        val lines = text.split("\n")
        if (lines.size < 4) return null
        val p = lines[0]
        val chunks = lines[1].toIntOrNull() ?: return null
        val bytes = lines[2].toLongOrNull() ?: return null
        val total = lines[3].toLongOrNull() ?: return null
        PartialDownload.Meta(p, chunks, bytes, total)
    }.getOrNull()

    actual fun read(name: String): ByteArray? = runCatching {
        val path = part(name) ?: return null
        if (!fm.fileExistsAtPath(path)) return null
        NSData.dataWithContentsOfFile(path)?.toByteArray()
    }.getOrNull()

    actual fun clear(name: String) {
        runCatching { part(name)?.let { if (fm.fileExistsAtPath(it)) fm.removeItemAtPath(it, error = null) } }
        runCatching { meta(name)?.let { if (fm.fileExistsAtPath(it)) fm.removeItemAtPath(it, error = null) } }
    }
}

/** `ByteArray → NSData` ✓（拷一份 ✓ —— NSData 要自己持有一块内存 ✓）。 */
@OptIn(ExperimentalForeignApi::class)
internal fun ByteArray.toNSData(): NSData = usePinned { pinned ->
    NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
}

/** `NSData → ByteArray` ✓。 */
@OptIn(ExperimentalForeignApi::class)
internal fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    if (size == 0) return ByteArray(0)
    val out = ByteArray(size)
    out.usePinned { pinned ->
        memcpy(pinned.addressOf(0), bytes, length)
    }
    return out
}
