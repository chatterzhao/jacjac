package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `SafeAreaPadding` 的判据 ✓（2026-10-01 建 ✓）。
 *
 * ## 这份测试守的是什么 ✗✓
 *
 * 守一件**真发生过的事** ✓：**全屏浮层原来从屏幕最顶上画** ✗ ——
 * 实测「设置」和系统时钟挤在同一行 ✓、右上角的「关闭」被切成「闭」✓
 * （**独立评审也单独报了同一条** ✓）。
 *
 * ⇒ 硬判据三条：
 * 1. **安全区必须【加】上去** ✓ —— 不能吞掉、不能只加一边 ✓；
 * 2. **基准值必须保留** ✓ —— 不是"有了安全区就丢掉原来的 12f" ✗；
 * 3. **有值就加、没值就等于基准** ✓ —— **Android 上 insets 可能是 0** ✓，
 *    那时**行为必须和加这个函数之前一模一样** ✓（**不许把 Android 改坏** ✗）。
 */
class SafeAreaPaddingTest {

    @Test
    fun `四面各加安全区，基准值一点不丢`() {
        val p = SafeAreaPadding.around(12f, 62f, 0f, 34f, 0f)
        assertEquals(74f, p[0], "上 = 12 + 62 ✓")
        assertEquals(12f, p[1], "左 = 12 + 0 ✓")
        assertEquals(46f, p[2], "下 = 12 + 34 ✓")
        assertEquals(12f, p[3], "右 = 12 + 0 ✓")
    }

    @Test
    fun `insets 全是 0 时，结果就等于基准（Android 不许被改坏）`() {
        val p = SafeAreaPadding.around(12f, 0f, 0f, 0f, 0f)
        for (i in 0..3) {
            assertEquals(12f, p[i], "insets=0 时必须回到加这个函数之前的样子 ✗（第 $i 个）")
        }
    }

    @Test
    fun `贴顶那个：上下左右都要让，而且右边距跟左边距对齐`() {
        val m = SafeAreaPadding.topmost(24f, 12f, 62f, 0f, 0f)
        assertEquals(86f, m[0], "上 = 24 + 62 ✓")
        assertEquals(12f, m[1], "左 = 12 ✓")
        assertEquals(12f, m[2], "右 = 左边那个基准 ✓（保持对称 ✓）")
    }

    @Test
    fun `横屏时侧边刘海也要让开（不能只加 top）`() {
        // ⚠️ 这条是有来历的 ✗✓：iPad 四方向都支持 ✓，
        //   **横屏时灵动岛/刘海在侧边** ✓ ⇒ 只加 top 在竖屏看着对、横屏就压住了 ✗。
        val m = SafeAreaPadding.topmost(24f, 12f, 0f, 62f, 62f)
        assertEquals(24f, m[0], "竖屏时 top 那 62 不存在 ✓")
        assertEquals(74f, m[1], "左 = 12 + 62 ✓（侧边刘海）")
        assertEquals(74f, m[2], "右 = 12 + 62 ✓")
    }

    @Test
    fun `贴底那个：只加底部`() {
        assertEquals(34f, SafeAreaPadding.bottomInset(0f, 34f), "0 + 34 ✓")
        assertEquals(12f, SafeAreaPadding.bottomInset(12f, 0f), "没有安全区时就是基准 ✓")
    }

    @Test
    fun `安全区不会让结果变小（加出来的只能更大或相等）`() {
        for (base in listOf(0f, 12f, 20f, 24f)) {
            val p = SafeAreaPadding.around(base, 62f, 20f, 34f, 20f)
            for (v in p) assertTrue(v >= base, "加了安全区还变小了 ⇒ 一定哪里反了 ✗（base=$base, v=$v）")
        }
    }
}
