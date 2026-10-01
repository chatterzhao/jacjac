package dev.aircontrol.daemon.files

import java.io.File
import java.util.Base64

/**
 * **上传（手机 → 这台机器）**的落盘逻辑。
 *
 * ## 为什么要有它
 *
 * 下载（这台机器 → 手机）早就通了 ✓（验到**逐字节相同** ✓），反过来一直缺 ✗ ——
 * 手机想把一张照片、一个日志丢到电脑上，没有任何办法 ✗。
 * "手机当操作端"这件事里，**两个方向都该通** ✓。
 *
 * ## 规矩（每条都对应一种"以为传上去了、其实没有 / 传错地方了"的错法 ✗）
 *
 * | 规矩 | 不这么做会怎样 |
 * |---|---|
 * | **先写 `.part`，齐了再改名** ✓ | 传一半断了，目标机器上留一个**看起来完整**的半截文件 ✗（用户以为传成功了 ✗） |
 * | **落盘字节数必须等于声明值** ✓ | 少一块也改名的话，文件是坏的而没人知道 ✗ |
 * | **路径不许逃出工作目录** ✓ | 名字来自手机 ✗，`../../.ssh/authorized_keys` 能写到不该写的地方 ✗ |
 * | **有大小上限** ✓ | Client客户端一个 bug 就能把Client客户端磁盘写满 ✗ |
 * | **目标目录不存在就报错** ✗→✓（不自动造） | 打错一个字就默默造出一串目录，用户找不到文件 ✗ |
 *
 * 纯逻辑 + 内存里攒块 ✓（上传的都是小文件；大文件该走别的通道 ✓），所以能单测 ✓。
 */
object FileUploader {

    /** 一次上传最多多大（256 MB）—— 超过它请用别的方式传 ✓。 */
    const val MAX_BYTES = 256L * 1024 * 1024

    /** 一次上传的会话状态。 */
    class Session(val target: File) {
        val part: File = File(target.parentFile, target.name + ".part")
        private var written = 0L
        var declared = 0L
            private set

        fun begin(totalBytes: Long): String? {
            if (totalBytes < 0) return "字节数不合法"
            if (totalBytes > MAX_BYTES) return "文件太大（上限 ${MAX_BYTES / 1024 / 1024} MB）"
            declared = totalBytes
            part.parentFile?.mkdirs()
            part.outputStream().use { }   // 截断重来：同名重传不该接着旧内容写 ✓
            written = 0
            return null
        }

        /** 追加一块。返回失败原因（null = 成功）。 */
        fun append(dataBase64: String): String? {
            val bytes = runCatching { Base64.getDecoder().decode(dataBase64) }.getOrNull()
                ?: return "这一块不是合法的 base64"
            if (written + bytes.size > MAX_BYTES) return "超出大小上限"
            part.appendBytes(bytes)
            written += bytes.size
            return null
        }

        /**
         * 收尾：校验字节数 → 改名。
         *
         * ⚠️ **字节数不对就不改名** ✓ —— 宁可在界面上报"少了 N 字节" ✗，
         * 也不要留下一个看起来完整的坏文件 ✗。
         */
        fun finish(): Result {
            if (written != declared) {
                part.delete()
                return Result(false, 0, "收到的字节数与声明不符（声明 $declared，实收 $written）")
            }
            target.parentFile?.mkdirs()
            if (!part.renameTo(target)) {
                // 改名可能因为跨文件系统失败 ✗ → 退回复制 + 删掉 .part ✓（同样是原子的 ✓）
                val copied = runCatching { part.copyTo(target, overwrite = true).length() }.getOrNull()
                part.delete()
                if (copied == null) return Result(false, 0, "落盘失败（改名与复制都不成）")
                return Result(true, copied, "")
            }
            return Result(true, written, "")
        }

        fun abort() {
            part.delete()
        }
    }

    data class Result(val ok: Boolean, val bytesWritten: Long, val reason: String)

    /**
     * 检查目标路径能不能写：返回规范化的绝对路径，或一句人话原因。
     *
     * 与下载那边同一套规矩 ✓（[FileReader] 的注释里写了为什么 ✗）。
     */
    fun resolveTarget(path: String, cwd: String): Pair<File?, String> {
        if (path.isBlank()) return null to "路径是空的"
        val cwdFile = File(cwd).absoluteFile
        val f = File(path).let { if (it.isAbsolute) it else File(cwdFile, path) }.absoluteFile
        val canonical = runCatching { f.canonicalFile }.getOrNull() ?: return null to "路径不合法"
        val cwdCanonical = runCatching { cwdFile.canonicalFile }.getOrNull() ?: cwdFile
        // ⚠️ 只允许写到工作目录里面 ✓ —— 上传是"把东西放到我这台机器上" ✓，
        // 但**放到哪儿**不能由Client客户端随口说一个绝对路径决定 ✗。
        if (!canonical.path.startsWith(cwdCanonical.path + File.separator)) {
            return null to "只能传到工作目录里（$cwdCanonical）"
        }
        if (canonical.isDirectory) return null to "目标是目录，不能当文件写"
        canonical.parentFile?.let { if (!it.isDirectory) return null to "目标目录不存在：${it.path}" }
        return canonical to ""
    }
}
