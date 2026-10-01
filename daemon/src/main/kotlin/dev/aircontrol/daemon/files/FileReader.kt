package dev.aircontrol.daemon.files

import java.io.File

/**
 * 「看那台机器上的文件」—— **读文本**这一半。
 *
 * ## 为什么单独成类（而不是塞在 Main 里）
 *
 * 这里的每一条都是**边界**：多大算太大、什么算二进制、路径指到目录怎么办、
 * 相对路径按谁解析。而这些边界的错法都很讨厌 —— 最典型的是
 * **"看到的是截断后的内容，却以为看的是全文"** ✗（用户会照着半截日志下结论）。
 * 放在这里是为了**能单测**：不碰窗口、不碰网络，只碰文件系统。
 *
 * ## 安全边界（刻意保守）
 *
 * | 情况 | 行为 |
 * |---|---|
 * | 不是普通文件（目录 / 设备 / 符号链接指向的东西） | 拒绝，说清是什么 |
 * | 超过 [MAX_BYTES] | **读前 [MAX_BYTES] 字节**，并在 `truncatedNote` 里写清 |
 * | 内容是二进制（含 NUL，或不是合法 UTF-8） | 拒绝，并说明"这是二进制，手机上看不了" |
 *
 * 二进制那条**必须**有：把一个 20MB 的 .zip 当文本渲染出来，
 * 手机上是一屏乱码、而且白传一趟 ✗。
 */
object FileReader {

    /** 一次最多读多少字节（base64 之后约 87KB，一条 WS 帧装得下）。 */
    const val MAX_BYTES: Int = 64 * 1024

    /**
     * 读一个文本文件。
     *
     * [cwd] 用来解析**相对路径**（手机上传过来的多半是相对的，比如 AI 刚说的 `src/Main.kt`）。
     * 绝对路径原样用 —— 不额外做"只能读 cwd 下面"的沙箱限制：
     * Server服务端本来就是用户自己的机器、用户自己的权限，我们不是沙箱
     *（与终端那条路一致：能 `cat` 的东西，这里也能看）。
     */
    fun read(path: String, cwd: String): Result {
        if (path.isBlank()) return Result.Failure("路径是空的")
        val raw = File(path)
        val file = if (raw.isAbsolute) raw else File(cwd, path)
        if (!file.exists()) return Result.Failure("找不到：${file.path}")
        if (file.isDirectory) return Result.Failure("这是一个目录（不是文件）：${file.path}")
        if (!file.isFile) return Result.Failure("不是普通文件（设备 / 套接字之类）：${file.path}")

        val size = file.length()
        return runCatching {
            val limit = minOf(size, MAX_BYTES.toLong()).toInt()
            val bytes = ByteArray(limit)
            file.inputStream().use { input ->
                var read = 0
                while (read < limit) {
                    val n = input.read(bytes, read, limit - read)
                    if (n <= 0) break
                    read += n
                }
                if (read < limit) return@use
            }
            if (looksBinary(bytes)) {
                return Result.Failure(
                    "这是二进制文件（${humanSize(size)}），手机上看不了 —— " +
                        "要拿它请用别的办法（终端里 base64、或者 scp）。",
                )
            }
            Result.Ok(
                text = String(bytes, Charsets.UTF_8),
                sizeBytes = size,
                truncatedNote = if (size > MAX_BYTES) {
                    "只显示了前 ${humanSize(MAX_BYTES.toLong())}（全文 ${humanSize(size)}）"
                } else {
                    null
                },
            )
        }.getOrElse { Result.Failure("读不了：${it::class.simpleName}: ${it.message}") }
    }

    /**
     * 像不像二进制：**含 NUL，或开头一段不是合法 UTF-8**。
     *
     * 两条都要：只看 NUL 会放过"GBK 编码的中文文本"（那种解码出来是乱码 ✗），
     * 而只看 UTF-8 合法性会放过"开头一段 ASCII、后面全是二进制"的混合文件 ✗。
     *
     * ⚠️⚠️ **UTF-8 那条只能看前缀** ✗✓（2026-09-26 修 —— 真机踩到 ✓）：
     * 大文件是按 [MAX_BYTES] **截断读**的 ✓，截断点**很可能落在一个多字节汉字的中间** ✗ ——
     * 那样对整个缓冲区做严格解码**必然失败** ✓，于是**纯文本被误判成二进制** ✗✓
     * （真机：950 KB 的 `docs/roadmap.md` 被拒 ✓，而 6.4 KB 的 `docs/README.md` 正常 ✓ ——
     * 差别就在"有没有被截断" ✓）。
     *
     * 所以现在的规矩：**NUL 扫全量**（那是可靠的二进制信号 ✓，且在哪儿出现都算 ✓）；
     * **UTF-8 合法性只看前 [SNIFF_BYTES] 字节** ✓（足够判断"这是不是文本" ✓，
     * 也不会因为截断而冤枉它 ✓）。
     */
    internal fun looksBinary(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        if (bytes.any { it == 0.toByte() }) return true
        val head = if (bytes.size <= SNIFF_BYTES) bytes else bytes.copyOf(SNIFF_BYTES)
        // ⚠️ 允许**尾部最多 3 字节**是一个不完整的字符 ✗✓（UTF-8 一个字符最多 4 字节 ✓）：
        // 两种情况都会这样切 ✓ —— ① 大文件按 MAX_BYTES 截断 ✓；
        // ② **嗅探窗口本身**正好切在汉字中间 ✓（真的会 ✓：8 KB 不是"每行字节数"的整数倍时必然发生 ✓）。
        // 这两种都不是"这文件是二进制" ✓ —— 真正是二进制的（GBK 文本、混合二进制）在**前面**就解不过去了 ✓。
        for (trim in 0..3) {
            val n = head.size - trim
            if (n <= 0) break
            if (decodesAsUtf8(head, n)) return false
        }
        return true
    }

    /** [len] 个字节能不能严格按 UTF-8 解出来（多一个坏字节就 false ✓）。 */
    private fun decodesAsUtf8(bytes: ByteArray, len: Int): Boolean = runCatching {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes, 0, len))
    }.isSuccess

    /** 判"是不是文本"时看多少字节就够 ✓（多了没意义 ✓，还容易被截断点坑 ✓）。 */
    const val SNIFF_BYTES: Int = 8 * 1024

    /** 人话的大小（界面直接用，不自己再算一遍）。 */
    fun humanSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes 字节"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    }

    // ── 下载（任意文件，分块发） ──────────────────────────────────────────

    /** 一条 WS 帧带多少字节。256KB → base64 之后约 350KB，帧不大也不至于碎成一堆。 */
    const val CHUNK_BYTES: Int = 256 * 1024

    /** 下载上限。再大就不该走"手机存一份"这条路了（那是同步盘的活）。 */
    const val MAX_DOWNLOAD_BYTES: Long = 32L * 1024 * 1024

    /**
     * 下载前的检查。[read] 的检查它都要，另外多一条**下载上限**。
     *
     * 单独一步的意义：**在开始发之前**就告诉手机"这个不行、为什么" ——
     * 发到一半才失败的话，手机上会留下一个**半截文件** ✗（用户以为拿到了）。
     */
    fun prepareDownload(path: String, cwd: String): Download {
        if (path.isBlank()) return Download.Failure("路径是空的")
        val raw = File(path)
        val file = if (raw.isAbsolute) raw else File(cwd, path)
        if (!file.exists()) return Download.Failure("找不到：${file.path}")
        if (file.isDirectory) return Download.Failure("这是一个目录（不是文件）：${file.path}")
        if (!file.isFile) return Download.Failure("不是普通文件（设备 / 套接字之类）：${file.path}")
        val size = file.length()
        if (size > MAX_DOWNLOAD_BYTES) {
            return Download.Failure(
                "文件太大（${humanSize(size)}，上限 ${humanSize(MAX_DOWNLOAD_BYTES)}）—— " +
                    "这么大的东西不适合走手机存一份。",
            )
        }
        return Download.Ok(file = file, name = file.name, sizeBytes = size)
    }

    /**
     * 读第 [index] 块（从 0 开始）。
     *
     * **按固定偏移读**（不做流式状态）：这样"重发某一块"将来是可能的，
     * 而且调用方在任何时刻都能算出剩下多少 ✓。
     */
    fun readChunk(file: File, index: Int, chunkBytes: Int = CHUNK_BYTES): ByteArray {
        val offset = index.toLong() * chunkBytes
        if (offset >= file.length()) return ByteArray(0)
        val want = minOf(chunkBytes.toLong(), file.length() - offset).toInt()
        val buf = ByteArray(want)
        java.io.RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            raf.readFully(buf)
        }
        return buf
    }

    /** 下载的分块数（界面/日志用得上，也方便测试算期望值）。 */
    fun chunkCount(sizeBytes: Long, chunkBytes: Int = CHUNK_BYTES): Int =
        if (sizeBytes <= 0) 0 else ((sizeBytes + chunkBytes - 1) / chunkBytes).toInt()

    /** 下载准备的结果。 */
    sealed interface Download {
        data class Ok(val file: File, val name: String, val sizeBytes: Long) : Download
        data class Failure(val reason: String) : Download
    }

    /** 读的结果。**成功与失败分开**：失败了要能把原因原样转达给手机。 */
    sealed interface Result {
        data class Ok(val text: String, val sizeBytes: Long, val truncatedNote: String?) : Result
        data class Failure(val reason: String) : Result
    }
}
