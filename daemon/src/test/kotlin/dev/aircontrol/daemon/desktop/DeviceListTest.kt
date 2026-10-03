package dev.aircontrol.daemon.desktop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [DeviceList] 的判据 ✓（2026-10-03 加 ✓）。
 *
 * ⚠️ 这里钉的是用户 2026-10-03 亲口定的**两条规则** ✗✓：
 * ```
 *   ④ 只有【一个】设备 ⇒ 【默认展开】✓
 *   ⑤ 【多个】设备     ⇒ 全部【折叠】✓
 * ```
 * 这两条**画在界面上是看不出来的** ✗（要造出 1 台 / 2 台两种数据才看得出 ✓）
 * ⇒ 所以它们**必须**由单测钉住 ✓。
 */
class DeviceListTest {

    private fun e(id: String, cred: String = "PERMANENT", at: Long) =
        ConnectedDevices.Entry(id, cred, at)

    // ── ★ 用户 ④⑤ 那两条规则 ────────────────────────────────

    @Test
    fun `★ 只有一台设备 ⇒ 默认展开它`() {
        val rows = DeviceList.build(live = listOf(e("唯一的", at = 100)), history = emptyList())
        assertEquals(1, rows.size)
        assertTrue(rows[0].expanded, "全场只有一台 ⇒ 它该默认展开（就一台还让人点一下纯属添乱）")
    }

    @Test
    fun `★ 两台设备 ⇒ 全都折叠`() {
        val rows = DeviceList.build(
            live = listOf(e("甲", at = 100), e("乙", at = 200)),
            history = emptyList(),
        )
        assertEquals(2, rows.size)
        assertTrue(rows.none { it.expanded }, "多台设备时该全折叠（否则一屏全是终端，管理不过来）")
    }

    @Test
    fun `★ 已断开的那些永远折叠 —— 哪怕只有它一台`() {
        val rows = DeviceList.build(live = emptyList(), history = listOf(e("来过的", at = 100)))
        assertEquals(1, rows.size)
        assertFalse(rows[0].expanded, "历史设备不该展开 —— 它的终端早没意义了")
    }

    @Test
    fun `★ 一台连着 ＋ 一堆历史 ⇒ 那台连着的是展开的`() {
        val rows = DeviceList.build(
            live = listOf(e("在的", at = 100)),
            history = listOf(e("走过1", at = 90), e("走过2", at = 80)),
        )
        assertTrue(rows.first { it.deviceId == "在的" }.expanded, "只有一台还连着 ⇒ 展开它")
        assertTrue(rows.filter { !it.connected }.none { it.expanded }, "历史那些都折叠")
    }

    // ── 排序（用户 ②：已连接在上、已断开在下）────────────────

    @Test
    fun `已连接的排在已断开的【上面】`() {
        val rows = DeviceList.build(
            live = listOf(e("连着", at = 100)),
            history = listOf(e("走过", at = 200)),   // 虽然时间更晚，但它是历史
        )
        assertEquals(listOf("连着", "走过"), rows.map { it.deviceId })
    }

    @Test
    fun `连着的按连上时刻从早到晚 —— 先连的在上`() {
        val rows = DeviceList.build(
            live = listOf(e("晚", at = 300), e("早", at = 100), e("中", at = 200)),
            history = emptyList(),
        )
        assertEquals(listOf("早", "中", "晚"), rows.map { it.deviceId })
    }

    // ── 不重复、不丢 ────────────────────────────────────────

    @Test
    fun `刚断开又连上的 —— 只出现一次，且在"连着"那一半`() {
        val rows = DeviceList.build(
            live = listOf(e("反复横跳", at = 200)),
            history = listOf(e("反复横跳", at = 100)),
        )
        assertEquals(1, rows.size, "同一台设备不该显示两遍")
        assertTrue(rows[0].connected, "它现在连着 ⇒ 该算在连着那一半")
    }

    @Test
    fun `历史里同一台来过多次 ⇒ 只留最近一次`() {
        val rows = DeviceList.build(
            live = emptyList(),
            history = listOf(e("老客", at = 300), e("老客", at = 200), e("老客", at = 100)),
        )
        assertEquals(1, rows.size)
        assertEquals(300, rows[0].atEpochSec, "留下的该是最近那次")
    }

    @Test
    fun `历史有显示上限`() {
        val many = (1..50).map { e("dev-$it", at = it.toLong()) }
        val rows = DeviceList.build(live = emptyList(), history = many, historyLimit = 5)
        assertEquals(5, rows.size, "列表是给人看的，不该无限长")
    }

    @Test
    fun `什么都没有 ⇒ 空表（不编一行假的出来）`() {
        assertEquals(emptyList<DeviceList.Row>(), DeviceList.build(emptyList(), emptyList()))
    }

    // ── 给人看的字 ──────────────────────────────────────────

    @Test
    fun `凭据说成人话；不认识的【原样显示】，不编`() {
        assertEquals("永久码", DeviceList.credLabel("PERMANENT"))
        assertEquals("临时码", DeviceList.credLabel("ONE_TIME"))
        assertEquals("令牌", DeviceList.credLabel("TOKEN"))
        assertEquals("WHATEVER", DeviceList.credLabel("WHATEVER"))
    }

    @Test
    fun `连着的显示"已连多久"`() {
        val r = DeviceList.Row("d", "TOKEN", 1_000, connected = true, expanded = false)
        assertEquals("刚连上", DeviceList.describe(r, nowEpochSec = 1_010))
        assertEquals("已连 5 分钟", DeviceList.describe(r, nowEpochSec = 1_000 + 5 * 60))
        assertEquals("已连 2 小时 3 分", DeviceList.describe(r, nowEpochSec = 1_000 + 2 * 3600 + 3 * 60))
    }

    @Test
    fun `断开的显示绝对时刻 —— 相对时间对历史没意义`() {
        val r = DeviceList.Row("d", "TOKEN", 1_700_000_000, connected = false, expanded = false)
        val text = DeviceList.describe(r, nowEpochSec = 1_800_000_000)
        assertTrue(text.startsWith("断开于 "), "实际：$text")
    }

    @Test
    fun `计数说得清`() {
        val rows = DeviceList.build(
            live = listOf(e("a", at = 1), e("b", at = 2)),
            history = listOf(e("c", at = 3)),
        )
        assertEquals("已连接 2 · 历史 1", DeviceList.summary(rows))
    }
}
