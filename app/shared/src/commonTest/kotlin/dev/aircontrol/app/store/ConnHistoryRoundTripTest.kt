package dev.aircontrol.app.store

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **编解码必须成对** ✓✓（2026-09-30 加 ✓）。
 *
 * ## 为什么要单独钉一条
 *
 * [encodeConnHistory] 原来**两端各写一遍** ✗（`ConnHistory.android.kt` 与
 * `ConnHistory.ios.kt` 里逐字相同 ✓，连分隔符常量都各一份 ✗）——
 * 已搬进 `commonMain` ✓。而这类"**两个地方写同一种磁盘格式**"的风险**不是多几行** ✗，
 * 是**改字段时只改一边** ✗✓：格式一旦不一致 ✓，同一份历史**换端就读不出来** ✓ ——
 * 又因为 [parseConnHistory] 是"**坏行跳过**"✓，表现是**静默丢历史** ✗，最难查 ✓。
 *
 * ⇒ 这条测试就是那根钉子 ✓：**编码出来的东西，必须能被解码原样读回来** ✓。
 */
class ConnHistoryRoundTripTest {

    private fun entry(host: String, port: Int, pin: String, ms: Long, fp: String = "") =
        ConnEntry(host = host, port = port, pin = pin, lastUsedMs = ms, fp = fp, deviceToken = "")

    @Test
    fun `编出来的能被原样解回来`() {
        val list = listOf(
            entry("192.168.1.10", 8080, "4611", 1_700_000_000_000L),
            entry("100.64.0.2", 18080, "8823", 1_700_000_100_000L, fp = "AB:CD:EF"),
        )
        val raw = encodeConnHistory(list)
        // 解码时令牌由平台侧提供 ✓（纯函数拿它当参数 ✓）—— 这里给空串 ✓
        val back = parseConnHistory(raw) { _, _ -> "" }
        // ⚠️ 解码会按 lastUsedMs **降序**排 ✓（见 parseConnHistory ✓）⇒ 期望值也要排 ✓
        val expect = list.sortedByDescending { it.lastUsedMs }
        assertEquals(expect.size, back.size, "条数对不上 ⇒ 分隔符/换行写歪了")
        expect.zip(back).forEach { (e, b) ->
            assertEquals(e.host, b.host)
            assertEquals(e.port, b.port)
            assertEquals(e.pin, b.pin)
            assertEquals(e.lastUsedMs, b.lastUsedMs)
            assertEquals(e.fp, b.fp, "第 5 列（指纹）丢了 ⇒ 老文件兼容会跟着坏")
        }
    }

    @Test
    fun `第 5 列缺失的老格式仍能读`() {
        // ⚠️ 这是**向后兼容**的判据 ✗✓：老用户磁盘上就是 4 列 ✓，
        //   改成 5 列后如果读不出来，他们的历史会整条消失 ✗。
        val back = parseConnHistory("10.0.0.1\t8080\t1234\t1700000000000") { _, _ -> "" }
        assertEquals(1, back.size, "4 列的老格式必须还能读")
        assertEquals("", back[0].fp, "缺列应当读成空串（= 明文连接）")
    }

    @Test
    fun `坏行不会毁掉整份历史`() {
        // 一条脏数据只该被跳过 ✓，不该把后面的好数据一起带走 ✗
        val raw = "好主机\t8080\t1111\t1700000000001\n乱码没有制表符\n另一个\t9090\t2222\t1700000000002"
        val back = parseConnHistory(raw) { _, _ -> "" }
        assertEquals(2, back.size, "坏行应当被跳过，好行要留下")
        assertTrue(back.any { it.host == "好主机" } && back.any { it.host == "另一个" })
    }

    @Test
    fun `键名只有一份`() {
        // 两端键名不一致 = 换端后历史全丢 ✗ ⇒ 钉住它是共享的那一个 ✓
        assertEquals("history", CONN_HISTORY_KEY)
    }
}
