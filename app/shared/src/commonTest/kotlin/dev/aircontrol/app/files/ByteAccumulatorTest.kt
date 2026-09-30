package dev.aircontrol.app.files

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [ByteAccumulator] —— 钉住它**与 `java.io.ByteArrayOutputStream` 语义一致** ✓✓（2026-09-30 加 ✓）。
 *
 * ## 为什么这几条非写不可
 *
 * 它是拿来**顶掉 JVM 专有类**的 ✓（编 iOS 时那个类不存在 ✓），而这东西用在下**载攒块**上 ✓ ——
 * 攒错了的后果不是"报错" ✗，而是**存下去的文件是坏的、而且不报错** ✗✗
 *（本仓最忌讳的那类 ✓，`DeviceSession.onDownloadChunk` 顶上那条铁律说的就是它 ✓）。
 *
 * 所以这里钉的不是"我这个类能跑" ✓，而是**四条会被误当成等价的具体行为** ✓：
 * 顺序、拷贝语义、清空、空块 ✓。
 */
class ByteAccumulatorTest {

    @Test
    fun `追加多块之后逐字节与朴素拼接一致`() {
        val acc = ByteAccumulator()
        val a = byteArrayOf(1, 2, 3)
        val b = byteArrayOf(4, 5)
        val c = byteArrayOf(6)
        acc.write(a); acc.write(b); acc.write(c)
        // ⚠️ **断言消息里不许写 markdown 星号** ✗✓（2026-09-30 被 check-all 抓到 ✓）：
        // 原来写的是 `"size 应当是**总字节数**（不是块数）"` ✓ —— 而那是个**要给人看的字符串** ✓，
        // 界面上会把星号**原样显示**出来 ✗。本仓有守卫专门查这个（`check-artifact-safe` ＋ 发布闸 ✓），
        // 它报的原话是"Kotlin 字符串里有 markdown 星号（界面会原样显示出来）"✓。
        // ⇒ 这条规矩对**测试里的断言消息**一样有效 ✓（断言失败时它就是要给人读的 ✓）。
        assertEquals(6, acc.size, "size 应当是总字节数（不是块数）")
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5, 6), acc.toByteArray())
    }

    @Test
    fun `toByteArray 是拷一份 —— 之后再写不会改到已经取走的那份`() {
        val acc = ByteAccumulator()
        acc.write(byteArrayOf(1, 2))
        val first = acc.toByteArray()
        acc.write(byteArrayOf(3))
        // ⚠️ 这一条是**下载那条路的命门** ✗✓：调用方取走 bytes 之后还要接着攒下一块 ✓，
        //    如果共用同一个数组，存下去的文件就会**边写边变** ✗（而且没有任何报错 ✓）。
        assertContentEquals(byteArrayOf(1, 2), first, "先取走的那份不许被后面的 write 改到")
        assertContentEquals(byteArrayOf(1, 2, 3), acc.toByteArray())
    }

    @Test
    fun `reset 之后清零 —— 且再把新内容写进来是对的`() {
        val acc = ByteAccumulator()
        acc.write(byteArrayOf(9, 9, 9))
        acc.reset()
        assertEquals(0, acc.size)
        assertEquals(0, acc.toByteArray().size)
        acc.write(byteArrayOf(7))
        assertContentEquals(byteArrayOf(7), acc.toByteArray(), "清空之后不能还留着旧字节")
    }

    @Test
    fun `空块不影响结果`() {
        val acc = ByteAccumulator()
        acc.write(ByteArray(0))
        assertEquals(0, acc.size)
        acc.write(byteArrayOf(1))
        acc.write(ByteArray(0))
        acc.write(byteArrayOf(2))
        assertEquals(2, acc.size)
        assertContentEquals(byteArrayOf(1, 2), acc.toByteArray())
    }

    @Test
    fun `空的缓冲取出来是空数组而不是 null 或抛异常`() {
        val acc = ByteAccumulator()
        val out = acc.toByteArray()
        assertEquals(0, out.size)
        assertTrue(out.isEmpty())
    }
}
