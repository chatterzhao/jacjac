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

    /**
     * ⭐ **配对成功那一刻：内存里那份历史要把令牌补上** ✓✓（2026-09-30 加 ✓）。
     *
     * ## 守的是什么 ✗✓
     *
     * 上面那条守的是"**从磁盘读**的时候令牌别丢" ✓ —— 而这条守的是**另一个时刻** ✓：
     * 历史**只在启动时读一次** ✓，而**首次配对发生在那之后** ✓
     * ⇒ 内存里那条 `deviceToken` 是空串 ⇒ [needsNewCode] 一直 true ✗
     * ⇒ 列表那行**永远**写「连接码已失效，请修改后连接」✓、按钮**永远**是「填新码」✓ ——
     * **而配对其实成功了** ✓。**下次启动才自愈** ✗✓。
     *
     * ⚠️ **这正是用户第 8 条那个画面的另一半** ✓：屏幕上同时写着「重连中…」和
     * 「连接码已失效，请修改后连接」✓ —— 而Server服务端那边连接好好的 ✓（0 次关闭、Ping 每 10 秒准点 ✓）。
     * ⇒ 用户看到的是**两句自相矛盾的假话** ✗✓。
     *
     * ## 为什么锚在 `needsNewCode` 上 ✗
     *
     * 只断言"令牌字段被填了"太浅 ✓ —— **用户看得见的是那行字** ✓
     * ⇒ 所以每条都顺手把 [needsNewCode] 一起断言 ✓。
     */
    class 配对之后补令牌 {
        private fun entry(host: String, pin: String, token: String = "") =
            ConnEntry(host = host, port = 8080, pin = pin, deviceToken = token)

        private fun fresh(host: String, token: String) =
            mapOf("$host:8080" to entry(host, pin = "123456", token = token))

        @Test
        fun `空令牌被补上_且那一行不再说码失效`() {
            val before = listOf(entry("10.0.0.1", pin = "7788"))          // 4 位临时码、无令牌
            assertTrue(needsNewCode(before[0]), "补之前：本该判成需要新码（这就是界面上那行字）")

            val after = mergeDeviceTokens(before, fresh("10.0.0.1", "TOKEN-abc"))

            assertEquals("TOKEN-abc", after[0].deviceToken)
            assertFalse(needsNewCode(after[0]), "补之后：不该再说「连接码已失效」✗")
        }

        @Test
        fun `已有的令牌不许被磁盘上的旧值盖掉`() {
            val before = listOf(entry("10.0.0.1", pin = "7788", token = "NEWER"))
            val after = mergeDeviceTokens(before, fresh("10.0.0.1", "OLDER"))
            assertEquals("NEWER", after[0].deviceToken, "内存里那个可能更新（刚配对完、还没落盘完）✗")
        }

        @Test
        fun `磁盘上也没有_就原样不动`() {
            val before = listOf(entry("10.0.0.1", pin = "7788"))
            val after = mergeDeviceTokens(before, emptyMap())
            assertEquals("", after[0].deviceToken)
            assertTrue(needsNewCode(after[0]), "真没令牌时，说'需要新码'是对的 ✓")
        }

        @Test
        fun `只补缺的那条_别的不动`() {
            val before = listOf(
                entry("a", pin = "7788"),
                entry("b", pin = "123456", token = "HAS"),
                entry("c", pin = "7788"),
            )
            val after = mergeDeviceTokens(before, fresh("a", "TOKEN-a") + fresh("c", "TOKEN-c"))
            assertEquals("TOKEN-a", after[0].deviceToken)
            assertEquals("HAS", after[1].deviceToken)
            assertEquals("TOKEN-c", after[2].deviceToken)
            // ⚠️ 6 位＝永久码 ⇒ 本来就不需要新码 ✓（这条钉的是"别把永久码那条也改了"✗）
            assertFalse(needsNewCode(after[1]))
        }

        @Test
        fun `条目数和顺序都不变`() {
            val before = listOf(entry("a", pin = "7788"), entry("b", pin = "7788"))
            val after = mergeDeviceTokens(before, fresh("b", "T"))
            assertEquals(2, after.size)
            assertEquals(listOf("a", "b"), after.map { it.host })
        }
    }
}
