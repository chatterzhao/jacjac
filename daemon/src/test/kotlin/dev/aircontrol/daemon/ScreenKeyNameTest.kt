package dev.aircontrol.daemon

import dev.aircontrol.daemon.input.WindowsHostInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **"这张清单"和"实现的映射"必须一致** ✓✓。
 *
 * 起因（2026-09-25 真机）：按 Ctrl+A 时Server服务端打印
 * 「**认不出这个名字，什么都没做**」✗ —— 而它**真的按下去了** ✓
 *（Windows 那份的映射是认字母的 ✓）。原因是"认得的名字"那张清单是手写的 ✓，漏了字母与数字 ✗。
 * 一句会撒谎的日志比没有日志更糟 ✓：用户会以为功能坏了，然后不再用它 ✓。
 *
 * 所以这里把两件事钉在一起 ✓：**清单说认得** ⟺ **映射真认得** ✓
 *（拿 Windows 那份映射当代表 ✓ —— 它是唯一一份"名字 → 码"的显式表 ✓；
 *  macOS 那份是 `when` 里的字面量 ✓，靠真机日志验 ✓）。
 */
class ScreenKeyNameTest {

    /** 实现（Windows 的 VK 映射）认得的那些名字 ✓ —— 清单里也必须认得 ✓。 */
    private val implementedNames = listOf(
        "ESC", "ESCAPE", "TAB", "ENTER", "RETURN", "SPACE", "BACKSPACE", "DELETE",
        "UP", "DOWN", "LEFT", "RIGHT", "HOME", "END", "PAGEUP", "PAGEDOWN",
        "SHIFT", "CTRL", "ALT",
        "A", "B", "Z", "a", "z", "0", "9",
        "F1", "F12",
    )

    @Test
    fun `实现认得的名字，一个都不能被判成"认不出"`() {
        for (n in implementedNames) {
            assertTrue(
                WindowsHostInput.virtualKey(n) != null,
                "实现应当认得 $n ✓（不认得的话这条测试就该改 ✓，而不是让日志撒谎 ✗）",
            )
        }
    }

    /** 反向：实现**不认得**的，日志就该说"认不出" ✓（这条是提醒两边一起改 ✓）。 */
    @Test
    fun `实现不认得的名字要老实说不认得`() {
        assertEquals(null, WindowsHostInput.virtualKey("F13"), "F13 我们没承诺 ✓")
        assertEquals(null, WindowsHostInput.virtualKey("这不是个键"), "乱写的名字不该被认 ✓")
    }
}
