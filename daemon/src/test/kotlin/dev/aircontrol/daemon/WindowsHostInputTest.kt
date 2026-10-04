package dev.aircontrol.daemon

import dev.aircontrol.daemon.input.WindowsHostInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.aircontrol.daemon.input.MouseInput
import dev.aircontrol.daemon.input.InputKey
import dev.aircontrol.daemon.input.InputMouse
import dev.aircontrol.daemon.input.KeybdInput
import dev.aircontrol.daemon.input.INPUT_MOUSE
import dev.aircontrol.daemon.input.INPUT_KEYBOARD
import dev.aircontrol.daemon.input.KEYEVENTF_UNICODE
import dev.aircontrol.daemon.input.BLANK_STRUCT_NOTE
import dev.aircontrol.daemon.input.fillMouse
import dev.aircontrol.daemon.input.fillUnicodeKey
import dev.aircontrol.daemon.input.rawBytesOf
import dev.aircontrol.daemon.input.virtualKey
import dev.aircontrol.daemon.input.onWindows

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
 *
 * ## ⚠️ 但尺寸**不够**：2026-09-26 那个 bug 就是尺寸全对而**内容全空** ✗✓
 *
 * 事实经过（真机隔离实验 ✓）：`size()` 一直是 40 ✓、`SendInput` 返回值一直是满的 ✓，
 * 而**送进内核的那 40 字节全是 0** ✗ —— JNA 没有把嵌套的 `Union` 字段写进父结构的原生内存 ✓。
 * 所以下面多了两条**字节级**用例 ✓✓：它们才真的盯得住"我构造的事件到底是什么" ✓。
 *（那两条用例在旧实现上会红 ✓ —— 已实测过 ✓。）
 */
class WindowsHostInputTest {

    @Test
    fun `INPUT 结构的尺寸必须对（x64 是 40，x86 是 28）`() {
        val size = InputKey().size()
        val expected = if (System.getProperty("os.arch").contains("64")) 40 else 28
        assertEquals(
            expected,
            size,
            "INPUT 尺寸不对的话 SendInput 会**静默什么都不做** ✗（cbSize 错 → 不报错 → 用户看到\"点了没反应\"）",
        )
        assertEquals(expected, InputMouse().size(), "鼠标形态也必须是同一个尺寸 ✓")
    }

    /**
     * **鼠标事件的字节级判据** ✓✓ —— `dx` / `dy` / `dwFlags` 必须**真的在原生内存里**。
     *
     * 放在 x64 偏移上（`type`(0..3) + 填充(4..7) 之后是 `MOUSEINPUT`）：
     * ```
     *  8..11  dx（小端）    12..15 dy        16..19 mouseData     20..23 dwFlags
     * ```
     * 用的数字来自真机实测那次点击 ✓（1366×768 上归一化 (0.6339, 0.3906) ✓）。
     */
    @Test
    fun `鼠标事件的 INPUT 原生内存里必须真的有坐标与标志`() {
        @Suppress("UNCHECKED_CAST")
        val arr = InputMouse().toArray(1) as Array<InputMouse>
        // MOVE | ABSOLUTE | VIRTUALDESK = 0xC001 ✓（少 VIRTUALDESK 多屏就点错屏 ✓）
        fillMouse(arr[0], flags = 0xC001, dx = 41499, dy = 25514)
        val bytes = rawBytesOf(arr[0])

        assertEquals(80, bytes.length, "40 字节 = 80 个十六进制字符")
        // 逐段拼出来而不是抄一长串 ✗✓：手抄那串我第一版就少写了一个 '0'，
        // 测试当场红了 ✓ —— 但那是**测试自己的错** ✓，会浪费下一轮的时间 ✓。
        assertEquals(
            "00000000" + // type = INPUT_MOUSE(0)
                "00000000" + // 4 字节对齐填充
                "1ba20000" + // dx = 41499（小端）
                "aa630000" + // dy = 25514
                "00000000" + // mouseData
                "01c00000" + // dwFlags = MOVE|ABSOLUTE|VIRTUALDESK
                "0".repeat(32), // time + 填充 + dwExtraInfo
            bytes,
        )
        assertTrue(
            bytes != "0".repeat(80),
            "**全 0 = JNA 没把结构写进原生内存** ✗✓ —— 这正是 2026-09-26 查了一整晚的那个 bug：\n" +
                "SendInput 会照单全收（返回 1 ✓）而**什么都不发生** ✗，日志与返回值全在骗人 ✓。",
        )
    }

    /**
     * **键盘事件的字节级判据** ✓✓ —— 尤其是 `wScan` 里的那个码元（中文靠它 ✓）。
     *
     * x64 偏移：`type`(0..3) 填充(4..7) `wVk`(8..9) `wScan`(10..11) `dwFlags`(12..15) ✓。
     */
    @Test
    fun `Unicode 文字事件的 INPUT 原生内存里必须有类型与码元`() {
        @Suppress("UNCHECKED_CAST")
        val arr = InputKey().toArray(1) as Array<InputKey>
        fillUnicodeKey(arr[0], code = 0x4E2D, up = false) // 「中」
        val bytes = rawBytesOf(arr[0])

        assertEquals(80, bytes.length, "`KEYBDINPUT` 后面那 8 字节 pad 不能省 ✓ —— 省了 cbSize 就是 32，SendInput 直接拒绝 ✓")
        assertTrue(bytes.startsWith("01000000"), "type=INPUT_KEYBOARD 必须在内存里 ✓：$bytes")
        assertEquals("2d4e", bytes.substring(20, 24), "wScan 必须是这个码元（小端）✓：$bytes")
        assertEquals("04000000", bytes.substring(24, 32), "dwFlags 必须带 KEYEVENTF_UNICODE ✓：$bytes")
    }

    /** 全 0 的 `INPUT` 会带一句**说人话**的诊断 ✓（不然又是"没反应但没报错" ✓）。 */
    @Test
    fun `全零结构的诊断文案说清是我们的问题`() {
        assertTrue(BLANK_STRUCT_NOTE.contains("全是 0 字节"), "得让人一眼看懂是什么坏了")
        assertTrue(BLANK_STRUCT_NOTE.contains("我们的 bug"), "别把它推给环境 —— 这是结构没写进去")
    }

    /**
     * union 里最宽的是 [MouseInput] ✓，各成员在 x64 上的真实尺寸：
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
        assertEquals(if (is64) 32 else 24, MouseInput().size(), "MOUSEINPUT（x64 上是 32，含 4 字节填充）")
        assertEquals(if (is64) 24 else 16, KeybdInput().size(), "KEYBDINPUT")
    }

    /** 键名映射：和 macOS 那份**认同一套名字** ✓（Client客户端不需要知道对面是什么系统 ✓）。 */
    @Test
    fun `键名映射按 Windows 虚拟键码`() {
        assertEquals(0x1B, virtualKey("ESC"))
        assertEquals(0x1B, virtualKey("escape"), "大小写不该有影响 ✓")
        assertEquals(0x09, virtualKey("TAB"))
        assertEquals(0x0D, virtualKey("ENTER"))
        assertEquals(0x0D, virtualKey("return"))
        assertEquals(0x20, virtualKey("SPACE"))
        assertEquals(0x25, virtualKey("left"))
        assertEquals(0x28, virtualKey("DOWN"))
        assertEquals(0x10, virtualKey("shift"))
        assertEquals(0x41, virtualKey("A"), "字母：VK 就是大写 ASCII ✓")
        assertEquals(0x31, virtualKey("1"))
        assertEquals(0x70, virtualKey("F1"))
        assertEquals(0x7B, virtualKey("F12"))
    }

    /** 认不出就返回 null ✓ —— 多按一个不认识的键不该让整次操作失败 ✗。 */
    @Test
    fun `认不出的键名返回 null，不抛异常`() {
        assertNull(virtualKey("这不是个键"))
        assertNull(virtualKey("F13"), "F13 不在我们承诺的范围里 ✓")
        assertNull(virtualKey(""))
    }

    /** 非 Windows 上不该崩 ✓：能力位要说清"为什么不可用" ✓，而不是抛 ✗。 */
    @Test
    fun `不在 Windows 上时能力位说清原因而不是崩`() {
        val input = WindowsHostInput()
        if (!onWindows) {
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
