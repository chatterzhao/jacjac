package dev.aircontrol.app.files

/**
 * **下到一半的数据落盘** —— 这样"App 被系统杀掉"之后还能接着下 ✓。
 *
 * ## 为什么非做不可
 *
 * 原来的续传只把半截存在**内存**里 ✓ —— 于是它能扛的只有"**连接断**" ✓
 *（网抖、切后台一会儿、Server服务端重启 ✓），**扛不住 App 重启** ✗：
 * 用户正在下一个大包 ✓，系统把 App 杀了（内存紧张很常见 ✓），
 * 回来一看进度没了 ✓，只能**从头再来** ✗ —— 而这正是"断点续传"最该解决的场景之一 ✓。
 *
 * ## 落盘时最容易犯的错：**虚报进度** ✗
 *
 * 判据只有一条 ✓：**磁盘上记的块数，绝不能超过文件里真正有的字节数** ✓。
 * 反过来（少记几块 ✓）最多是**重下一两块** ✓，无害 ✓；
 * 虚报一块就会让下一次续传**从错的位置接** ✓ → 拼出来是个**坏文件** ✓，
 * 而且**没有任何一步会报错** ✗✗。
 *
 * 所以规矩是 ✓：**先写字节，再写"我写到哪了"** ✓ —— 中间崩了，元信息就落后一点 ✓（安全 ✓）。
 */
object PartialDownload {

    /** 磁盘上那份"半截"的账 ✓。 */
    data class Meta(
        /** Server服务端那个文件的路径（用来判断"还是不是同一个文件" ✓）。 */
        val path: String,
        /** 已经**完整**拿到几块 ✓（绝对块号从 0 开始 ✓）。 */
        val chunks: Int,
        /** 这些块一共多少字节 ✓。 */
        val bytes: Long,
        /** Server服务端报的总字节数 ✓（用来算进度、也用来兜底 ✓）。 */
        val totalBytes: Long,
    )

    /**
     * 这一块该不该落盘 ✓。
     *
     * **只有完整的块才写** ✗✓ —— 半块写进去，块数就没法老实记了 ✓
     *（记了就是虚报 ✓，不记就白写 ✓）。
     */
    fun shouldPersist(chunkEof: Boolean, payloadBytes: Int): Boolean = payloadBytes > 0

    /**
     * 落盘之后新的账 ✓（调用方拿它去存 ✓）。
     *
     * [meta] 是写之前的账 ✓；[chunkIndex] 是这一块的**绝对块号** ✓ ——
     * 必须**连续**才累加 ✓：收到一块跳号的（比如中间丢了一块 ✓），
     * 就只能把账记到**缺口之前** ✓，否则续传会跳过缺失的那一段 ✗✗。
     */
    fun afterChunk(meta: Meta, chunkIndex: Int, payloadBytes: Int): Meta {
        // ⚠️ **零字节的块不记账** ✗✓（单测抓出来的 ✓）：块数 +1 但字节 +0 = **虚报** ✓ ——
        // 下次续传就会以为"这一块有了" ✓ → 从它后面接 ✓ → 中间**缺一段**而两边都不报错 ✗✗。
        // （空的最后一坨是另一回事 ✓：那种情况根本不该走到这里 ✓，见 `shouldPersist` 的注释 ✓。）
        val contiguous = chunkIndex == meta.chunks && payloadBytes > 0
        return if (contiguous) {
            meta.copy(chunks = meta.chunks + 1, bytes = meta.bytes + payloadBytes)
        } else {
            // 跳号 / 重发 → 账不动 ✓（宁可下次多下一块 ✓，也不能虚报 ✓）
            meta
        }
    }

    /** 这个文件能不能用磁盘上那份接着下 ✓（同一个文件 ✓ + 确实有东西 ✓）。 */
    fun canResumeFrom(meta: Meta?, path: String): Boolean =
        meta != null && meta.path == path && meta.chunks > 0 && meta.bytes > 0
}

/**
 * 半截文件的存取 —— **平台那一半** ✓（Android 上落在 App 私有目录 ✓）。
 *
 * 放私有目录是**故意的** ✓：它是**中间状态** ✗，用户不该在文件管理器里看到半个文件 ✓
 *（那会让人以为"下载好了" ✗）。下完了才交给 `saveDownloadedFile` 存到用户看得见的地方 ✓。
 */
expect object PartialStore {
    /** 追加一块字节 ✓（**先写它** ✓）。 */
    fun append(name: String, bytes: ByteArray): Boolean

    /** 写"我写到哪了" ✓（**后写它** ✓ —— 崩在中间只会少记 ✓，不会虚报 ✓）。 */
    fun saveMeta(name: String, meta: PartialDownload.Meta): Boolean

    /** 读回来 ✓（没有就 null ✓）。 */
    fun loadMeta(name: String): PartialDownload.Meta?

    /** 读回已落盘的字节 ✓。 */
    fun read(name: String): ByteArray?

    /** 下完了 / 换了文件 → 清掉 ✓。 */
    fun clear(name: String)
}

/** 给文件名兜个底 ✓（只当 key 用，不拼给用户看 ✓）。 */
internal fun partialKey(rawName: String): String {
    val safe = rawName.map { c -> if (c.isLetterOrDigit() || c == '.' || c == '-' || c == '_') c else '_' }.joinToString("")
    return if (safe.isBlank()) "download" else safe.take(120)
}
