package dev.aircontrol.daemon

import dev.aircontrol.daemon.input.WindowsHostInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Windows 注入里**能在别的系统上确定性地验**的那部分 ✓✓。
 *
 * ## 为什么最要紧的是"结构尺寸"
 *
 * `SendInput` 收的 `INPUT` 结构在 **x64 上是 40 字节**、x86 上 28 ✓
 *（`DWORD type` + 8 字节对齐的 union ✓）。填错 `cbSize` 时它**不报错、只是什么都不发生** ✗ ——
 * 用户看到"点了没反应" ✓，和 macOS 缺辅助功能权限一样难查 ✓。
 * 而 JNA 的 `Structure.size()` 是**按字段类型算出来的** ✓ → 在 macOS 上跑这个测试，
 * 得到的就是**Windows 上会用的那个尺寸** ✓✓（跟宿主系统无关 ✓）—— 所以这条判据在这台机器上成立 ✓。
 */
class WindowsHostInputTest {

    @Test
    fun `INPUT 结构的尺寸必须对（x64 是 40，x86 是 28）`() {
        val size = WindowsHostInput.Input().size()
        val expected = if (System.getProperty("os.arch").contains("64")) 40 else 28
        assertEquals(
            expected,
            size,
            "INPUT 尺寸不对的话 SendInput 会**静默什么都不做** ✗（cbSize 错 → 不报错 → 用户看到\"点了没反应\"）",
        )
    }

    /**
     * union 里最宽的是 [WindowsHostInput.MouseInput] ✓，各成员在 x64 上的真实尺寸：
     *
     * ```
     * MOUSEINPUT ：dx/dy/mouseData/dwFlags/time = 20 字节 → **4 字节填充** → dwExtraInfo(8) = **32** ✓
     *              （⚠️ 这里一开始我按 24 写 ✗ —— 忘了 `ULONG_PTR` 要 8 字节对齐 ✓，
     *                是这条测试当场把我纠过来的 ✓✓，这正是它存在的意义 ✓）
     * KEYBDINPUT ：wVk/wScan = 4 → dwFlags/time = 8（对齐后 12）→ 填充 4 → dwExtraInfo(8) = **24** ✓
     * INPUT      ：type(4) + 填充(4) + union(32) = **40** ✓
     * ```
     */
    @Test
    fun `MOUSEINPUT 与 KEYBDINPUT 的尺寸也钉住`() {
        val is64 = System.getProperty("os.arch").contains("64")
        assertEquals(if (is64) 32 else 24, WindowsHostInput.MouseInput().size(), "MOUSEINPUT（x64 上是 32，含 4 字节填充）")
        assertEquals(if (is64) 24 else 16, WindowsHostInput.KeybdInput().size(), "KEYBDINPUT")
    }

    /** 键名映射：和 macOS 那份**认同一套名字** ✓（客户端不需要知道对面是什么系统 ✓）。 */
    @Test
    fun `键名映射按 Windows 虚拟键码`() {
        assertEquals(0x1B, WindowsHostInput.virtualKey("ESC"))
        assertEquals(0x1B, WindowsHostInput.virtualKey("escape"), "大小写不该有影响 ✓")
        assertEquals(0x09, WindowsHostInput.virtualKey("TAB"))
        assertEquals(0x0D, WindowsHostInput.virtualKey("ENTER"))
        assertEquals(0x0D, WindowsHostInput.virtualKey("return"))
        assertEquals(0x20, WindowsHostInput.virtualKey("SPACE"))
        assertEquals(0x25, WindowsHostInput.virtualKey("left"))
        assertEquals(0x28, WindowsHostInput.virtualKey("DOWN"))
        assertEquals(0x10, WindowsHostInput.virtualKey("shift"))
        assertEquals(0x41, WindowsHostInput.virtualKey("A"), "字母：VK 就是大写 ASCII ✓")
        assertEquals(0x31, WindowsHostInput.virtualKey("1"))
        assertEquals(0x70, WindowsHostInput.virtualKey("F1"))
        assertEquals(0x7B, WindowsHostInput.virtualKey("F12"))
    }

    /** 认不出就返回 null ✓ —— 多按一个不认识的键不该让整次操作失败 ✗。 */
    @Test
    fun `认不出的键名返回 null，不抛异常`() {
        assertNull(WindowsHostInput.virtualKey("这不是个键"))
        assertNull(WindowsHostInput.virtualKey("F13"), "F13 不在我们承诺的范围里 ✓")
        assertNull(WindowsHostInput.virtualKey(""))
    }

    /** 非 Windows 上不该崩 ✓：能力位要说清"为什么不可用" ✓，而不是抛 ✗。 */
    @Test
    fun `不在 Windows 上时能力位说清原因而不是崩`() {
        val input = WindowsHostInput()
        if (!WindowsHostInput.onWindows) {
            assertTrue(input.click.available.not(), "非 Windows 上 click 应当报不可用 ✓")
            assertTrue(input.click.reason.isNotBlank(), "而且要说清为什么 ✓：${input.click.reason}")
            // 不崩、能查、能关 ✓
            input.tap(0.5, 0.5)
            input.scroll(0.5, 0.5, 0.5)
            input.typeText("不该发生任何事")
            input.close()
        }
    }
}
