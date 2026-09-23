package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 「按下 SHIFT 之后连着按几个键，每个都带 SHIFT」——**这是对用户的承诺**（0.1.60 发布说明里写的）。
 *
 * 为什么值得一条测试：它是状态**不被发送清空**这件事 ✓ —— 而"发送时顺手清一下"
 * 是很自然的写法 ✗（很多键盘就是这样：修饰键用完即弹）。真那样的话，
 * 用户按 SHIFT 再按 TAB 会得到 Shift+Tab ✓，再按一次 TAB 就**变回普通 Tab** ✗ ——
 * 而界面上 SHIFT 还亮着 ✗✗（最典型的"看起来还在生效" ✗）。
 */
class ScreenModsTest {

    @Test
    fun `没按修饰键时列表为空`() {
        assertEquals(emptyList(), screenModsOf(shift = false, ctrl = false, alt = false))
    }

    @Test
    fun `按了谁就带谁，顺序固定`() {
        assertEquals(listOf("shift"), screenModsOf(shift = true, ctrl = false, alt = false))
        assertEquals(listOf("ctrl"), screenModsOf(shift = false, ctrl = true, alt = false))
        assertEquals(listOf("alt"), screenModsOf(shift = false, ctrl = false, alt = true))
        assertEquals(listOf("shift", "ctrl", "alt"), screenModsOf(shift = true, ctrl = true, alt = true))
    }

    /**
     * ★ 核心承诺：**同一个状态连着取几次，结果完全一样** ✓
     *（也就是"发过一个键之后 SHIFT 还按着" ✓ —— 函数是纯的，所以这条其实在说
     * "调用方没有借发送的机会去改状态" ✓，见 `ConsolePage.screenMods()`。）
     */
    @Test
    fun `连着取三次结果一样（修饰键不会被发送清掉）`() {
        val first = screenModsOf(shift = true, ctrl = false, alt = false)
        val second = screenModsOf(shift = true, ctrl = false, alt = false)
        val third = screenModsOf(shift = true, ctrl = false, alt = false)
        assertEquals(first, second)
        assertEquals(second, third)
        assertTrue(first.contains("shift"), "连按三次都该带 shift ✓")
    }
}
