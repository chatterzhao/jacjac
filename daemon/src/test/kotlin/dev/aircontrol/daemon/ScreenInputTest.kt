package dev.aircontrol.daemon

import dev.aircontrol.daemon.input.HostInput
import dev.aircontrol.daemon.input.MacHostInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 屏幕输入注入的**可测部分**：坐标映射 + 能力上报。
 *
 * ## 为什么重点测边界
 *
 * 客户端在最右边点一下，归一化值是 `1.0`，乘上宽度得到 `w` ——
 * 那是屏幕**外面**一像素，点不到任何东西。这类边界错的表现是
 * "贴着边的那一条点不动"，报告上来只会是"有时候不灵"。
 *
 * ## ⚠️ 这组测试**测不到**什么
 *
 * 真正把事件投给系统（`CGEventPost`）那一步**没法在单测里验** ——
 * 它要「辅助功能」权限，而且会**真的动用户的光标/往焦点里打字**，
 * 在测试里做等于干扰用户。那一步靠**真机 + 模拟器端到端**验。
 */
class ScreenInputTest {

    // ── 坐标映射（纯函数） ───────────────────────────────────────────────────

    @Test
    fun `中间位置按比例映射`() {
        val (x, y) = MacHostInput.mapNormalized(0.5, 0.5, 1000, 800)
        assertEquals(500.0, x)
        assertEquals(400.0, y)
    }

    @Test
    fun `左上角是原点`() {
        val (x, y) = MacHostInput.mapNormalized(0.0, 0.0, 1000, 800)
        assertEquals(0.0, x)
        assertEquals(0.0, y)
    }

    /**
     * **右下角不能落到屏幕外面。**
     *
     * 这是最容易错的一条：`1.0 * width == width`，而合法坐标最大是 `width - 1`。
     */
    @Test
    fun `右下角夹在屏幕内`() {
        val (x, y) = MacHostInput.mapNormalized(1.0, 1.0, 1000, 800)
        assertEquals(999.0, x, "右下角应当是 width-1，否则点到屏幕外面")
        assertEquals(799.0, y)
    }

    /** 越界值夹住而不是抛 —— 客户端有点小偏差不该让整条连接出错。 */
    @Test
    fun `越界的归一化值被夹住而不抛`() {
        assertEquals(0.0, MacHostInput.mapNormalized(-5.0, 0.0, 100, 100).first)
        assertEquals(99.0, MacHostInput.mapNormalized(9.9, 0.0, 100, 100).first)
        assertEquals(0.0, MacHostInput.mapNormalized(0.0, -0.1, 100, 100).second)
    }

    /** 尺寸为 1 时不能算出负数。 */
    @Test
    fun `尺寸为一时不产生负坐标`() {
        val (x, y) = MacHostInput.mapNormalized(1.0, 1.0, 1, 1)
        assertEquals(0.0, x)
        assertEquals(0.0, y)
    }

    // ── 能力上报 ─────────────────────────────────────────────────────────────

    /**
     * 每项能力**都必须带原因**，可用的也要有说明。
     *
     * 这条守的是 `integration-strategy.md` §4「能力必须在界面上可见」：
     * 不可用时如果只是静默失败，用户只会觉得"这功能是坏的"。
     */
    @Test
    fun `每项能力都带可读的原因`() {
        val input = HostInput.create()
        for ((name, cap) in listOf("click" to input.click, "text" to input.text)) {
            assertTrue(cap.reason.isNotBlank(), "$name 的能力必须带原因（可用的也要说明）")
        }
        // 同一实现里两项能力对权限的要求是一样的，不该一个行一个不行
        assertEquals(
            input.click.available,
            input.text.available,
            "click 与 text 都依赖辅助功能权限，可用性应当一致",
        )
    }

    /**
     * 本机（macOS）跑一遍，把真实状态打出来。
     *
     * **不断言"必须可用"** —— 那取决于这台机器有没有给辅助功能权限，
     * 是环境属性而不是代码对错。没有就应当**说清楚为什么**。
     */
    @Test
    fun `本机真实能力状态可解释`() {
        val input = HostInput.create()
        println("[带外] 输入注入：click=${input.click.available} → ${input.click.reason}")
        println("[带外] 输入注入：text=${input.text.available} → ${input.text.reason}")
        println("[带外] 输入注入：屏幕=${input.displaySize}")

        if (!input.click.available) {
            assertTrue(
                input.click.reason.length > 10,
                "不可用时必须给出**能照着做**的原因，而不是一句'不可用'：${input.click.reason}",
            )
        }
    }

    /**
     * 「去开权限」按钮的判据：**已经能用了就不该再摆这个按钮**。
     *
     * 一个按了没用的按钮比不给按钮更糟 —— 用户会以为点了就修好了，然后发现还是点不动。
     * 反方向（不可用时必须给页面）是**环境相关**的：Linux/Windows 上本来就没有那一页，
     * 所以只把它打出来，不断言。
     */
    @Test
    fun `能用的能力不提供权限设置页`() {
        val input = HostInput.create()
        if (input.click.available) {
            assertNull(input.permissionSettings, "已经能点了就不该再摆一个「去开权限」")
        } else {
            println("[带外] 点击不可用 → 权限设置页=${input.permissionSettings ?: "（无）"}")
        }
    }
}
