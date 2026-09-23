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
     * 执行端本来就是用户自己的机器、用户自己的权限，我们不是沙箱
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
     * 像不像二进制：**含 NUL，或不是合法 UTF-8**。
     *
     * 两条都要：只看 NUL 会放过"GBK 编码的中文文本"（那种解码出来是乱码 ✗），
     * 而只看 UTF-8 合法性会放过"开头一段 ASCII、后面全是二进制"的混合文件 ✗。
     * 用 CharsetDecoder 的 `REPORT` 模式严格判：解不出来就是二进制。
     */
    internal fun looksBinary(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        if (bytes.any { it == 0.toByte() }) return true
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        return runCatching { decoder.decode(java.nio.ByteBuffer.wrap(bytes)) }.isFailure
    }

    /** 人话的大小（界面直接用，不自己再算一遍）。 */
    fun humanSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes 字节"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    }

    /** 读的结果。**成功与失败分开**：失败了要能把原因原样转达给手机。 */
    sealed interface Result {
        data class Ok(val text: String, val sizeBytes: Long, val truncatedNote: String?) : Result
        data class Failure(val reason: String) : Result
    }
}
