package dev.aircontrol.app.store

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 连接历史：**令牌必须被读回来**。
 *
 * 这条守的是一个真机上抓到的 bug（2026-09-23，升级 0.1.57 → 0.1.58 时发现）：
 * 令牌**不在历史那一行里**（它单独存在 `token:<host>:<port>`），而解析只读那一行
 * → 从磁盘读回来的条目 `deviceToken` **永远是空串** ✗ →
 * 【已配对的设备】被判成"连接码已失效，请修改后连接" ✗ ——
 * **Server服务端那边明明不需要重新配对**（拿令牌直连能 Ready，见 `PairingSurvivesRestartTest`）。
 */
class ConnHistoryTest {

    private val token = "lUuc6TRY_2iqfl-N8mDQ9Xm1xO4HfGMNOU8pZkmDcMA"

    @Test
    fun `解析时把设备令牌带回来`() {
        val raw = "10.0.2.2\t8080\t2485\t1790169124497\t"
        val list = parseConnHistory(raw) { host, port ->
            if (host == "10.0.2.2" && port == 8080) token else ""
        }
        assertEquals(1, list.size)
        assertEquals(token, list[0].deviceToken, "令牌必须被读回来（否则会误判成要重新配对）")
    }

    @Test
    fun `没有令牌的条目仍然说需要新码`() {
        val raw = "10.0.2.2\t8080\t2485\t1790169124497\t"
        val e = parseConnHistory(raw) { _, _ -> "" }.single()
        assertEquals("", e.deviceToken)
        assertTrue(needsNewCode(e), "既没令牌、pin 又是 4 位一次性码 → 确实要新码")
    }

    /** ★ 那个 bug 的正面判据：**有令牌 = 不需要新码**（哪怕 pin 是一次性的）。 */
    @Test
    fun `有令牌就不需要新码`() {
        val raw = "10.0.2.2\t8080\t2485\t1790169124497\t"
        val e = parseConnHistory(raw) { _, _ -> token }.single()
        assertFalse(
            needsNewCode(e),
            "已配对的设备（有令牌）不该被要求重新输连接码 —— 这就是那个真机 bug 的判据",
        )
    }

    @Test
    fun `永久码不需要新码`() {
        val e = ConnEntry(host = "h", port = 1, pin = "a1B2c3")
        assertFalse(needsNewCode(e))
    }

    @Test
    fun `老格式四列也能读`() {
        val raw = "h\t9\t1234\t100"
        val e = parseConnHistory(raw) { _, _ -> "" }.single()
        assertEquals("1234", e.pin)
        assertEquals(100L, e.lastUsedMs)
        assertEquals("", e.fp, "第 5 列是后加的，老行读成空串")
    }

    @Test
    fun `坏行被跳过而不是毁掉整份历史`() {
        val raw = "10.0.0.1\t8080\t9999\t1\t\n这不是一行合法的历史\nh\tnotaport\t1234\t2\t\n10.0.0.2\t9090\t8888\t3\t"
        val list = parseConnHistory(raw) { _, _ -> "" }
        assertEquals(2, list.size, "两条好行都要在，坏行跳过：$list")
        assertTrue(list.all { it.port == 8080 || it.port == 9090 })
    }

    @Test
    fun `按最近使用排序`() {
        val raw = "a\t1\t1234\t100\t\nb\t2\t1234\t200\t"
        val list = parseConnHistory(raw) { _, _ -> "" }
        assertEquals(listOf("b", "a"), list.map { it.host }, "最近用的排前面")
    }
}
