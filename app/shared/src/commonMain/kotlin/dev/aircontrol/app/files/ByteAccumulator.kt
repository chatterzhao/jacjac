package dev.aircontrol.app.files

/**
 * 一个最小的"可追加字节缓冲" ✓ —— 顶掉 **JVM 专有**的 `java.io.ByteArrayOutputStream` ✓。
 *
 * ## 为什么要自己写这一小段（而不是找个库）
 *
 * `java.io.ByteArrayOutputStream` 编 iOS 时当场报 `Unresolved reference 'java'` ✗✓（2026-09-30 ✓）。
 * 而这里要的东西**少得可怜** ✓：追加、看长度、取整块、清空 ✓ ——
 * 为四个操作引一个依赖 ✗（还得挑它在 iOS 上有没有 ✓、以后谁维护 ✓），不值 ✓。
 *
 * ## 语义刻意对齐 `ByteArrayOutputStream` ✓
 *
 * * [size] 是**已写入的总字节数** ✓（不是块数 ✓）；
 * * [toByteArray] **拷一份** ✓ —— 之后继续 `write` **不会**改到已经取走的那份 ✓
 *   （`ByteArrayOutputStream` 就是这行为 ✓；这条很重要 ✗：调用方拿到 bytes 之后
 *   还要接着攒下一块 ✓，共用一个数组就会**边写边变** ✓ = 存下去的文件是坏的且不报错 ✗✗）；
 * * [reset] **不释放已占的内存** ✓（和 `ByteArrayOutputStream` 一样 ✓ —— 下载会反复复用 ✓，
 *   每次真去缩容反而更慢 ✓）；
 * * 空块（`size == 0`）**不占一个槽位** ✓ —— 结果一样 ✓，但省掉一堆空数组 ✓。
 *
 * ⚠️ **不是线程安全的** ✓（`ByteArrayOutputStream` 也不是 ✓）—— 调用方是单个会话的
 * 消息回调那条线 ✓，和它原来的用法一模一样 ✓。
 */
internal class ByteAccumulator {

    private val chunks = mutableListOf<ByteArray>()
    private var total = 0

    /** 已经写进来的**总字节数** ✓。 */
    val size: Int get() = total

    fun write(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        chunks += bytes
        total += bytes.size
    }

    fun reset() {
        chunks.clear()
        total = 0
    }

    /** 取整块 ✓（**拷一份** ✓ —— 见类注释里那条理由 ✓）。 */
    fun toByteArray(): ByteArray {
        val out = ByteArray(total)
        var pos = 0
        for (c in chunks) {
            c.copyInto(out, pos)
            pos += c.size
        }
        return out
    }
}
