package dev.aircontrol.app.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 上传队列（一次多选 → 一个一个传）。
 *
 * 判据盯的是**对用户的承诺** ✓：顺序不乱 ✓、序号对得上 ✓、"还有没有下一个"说准 ✓
 *（少传一个却显示"都传好了" ✗，比传失败还糟 ✓）。
 */
class UploadQueueTest {

    private fun files(vararg names: String) = names.map { it to ByteArray(3) { i -> i.toByte() } }

    @Test
    fun `一个一个按顺序取，取完就没有了`() {
        val q = UploadQueue(files("a.bin", "b.bin", "c.bin"))
        assertEquals(3, q.total)
        assertTrue(q.showsProgress, "多个时要显示第几个 ✓")
        assertEquals("a.bin", q.next()?.name)
        assertEquals("b.bin", q.next()?.name)
        assertEquals("c.bin", q.next()?.name)
        assertNull(q.next(), "取完就该是 null ✓")
        assertFalse(q.hasNext)
        assertEquals(3, q.done)
    }

    @Test
    fun `序号从 1 开始，标签是第 n 共 m 个`() {
        val q = UploadQueue(files("a", "b"))
        val one = q.next()!!
        assertEquals(1, one.seq)
        assertEquals(2, one.total)
        assertEquals("（第 1/2 个）", one.progressLabel)
        assertEquals("（第 2/2 个）", q.next()!!.progressLabel)
    }

    @Test
    fun `只选一个时不啰嗦第几个`() {
        val q = UploadQueue(files("only.bin"))
        assertFalse(q.showsProgress)
        assertEquals("", q.next()!!.progressLabel)
    }

    @Test
    fun `空队列：用户取消了，取不出东西也不炸`() {
        val q = UploadQueue(emptyList())
        assertEquals(0, q.total)
        assertFalse(q.hasNext)
        assertNull(q.next())
    }

    /** ★ 中间一个失败（比如读不到）**不该影响后面几个** ✓ —— 调用方跳过它继续 next() 即可 ✓。 */
    @Test
    fun `跳过中间一个，后面的照样能取到`() {
        val q = UploadQueue(files("a", "bad", "c"))
        assertEquals("a", q.next()?.name)
        q.next()   // "bad" 这一步失败了 —— 调用方照样往下走 ✓
        assertEquals("c", q.next()?.name)
        assertNull(q.next())
    }

    @Test
    fun `内容原样带出来（逐字节）`() {
        val payload = ByteArray(64) { (it * 7).toByte() }
        val item = UploadQueue(listOf("x.bin" to payload)).next()!!
        assertTrue(payload.contentEquals(item.bytes), "内容要原样 ✓")
    }
}
