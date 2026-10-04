package dev.aircontrol.daemon

import com.sun.jna.Memory
import dev.aircontrol.daemon.input.WindowsHostInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import dev.aircontrol.daemon.input.INPUT_MOUSE
import dev.aircontrol.daemon.input.INPUT_KEYBOARD
import dev.aircontrol.daemon.input.KEYEVENTF_UNICODE
import dev.aircontrol.daemon.input.rawKey
import dev.aircontrol.daemon.input.rawMouse

/**
 * **注入结构的字节布局** ✓✓ —— 把 2026-09-26 那个"返回值满、系统里毫无动静"的 bug **钉死** ✓。
 *
 * ## 它防的是什么 ✗✓
 *
 * 原来三条注入路径都用 JNA 的 `Structure` + `Union` 建模 ✓，而且**从来没调 `setType()`** ✗。
 * JNA 在这种情况写出去的是**整块零** ✗ → `dwFlags = 0` →
 * 事件**结构合法、系统收下、但什么也不做** ✓✓，而 `SendInput` **照样返回成功** ✓✓。
 *
 * 这个 bug 有两个"贵"的地方 ✓，也正是这两条断言的价值：
 * ① 它**长得像环境问题** ✗（UIPI / 桌面 / 窗口站 ✓）—— 害我们在 Windows 上查了两晚 ✓；
 * ② 它**能在 mac 上被抓到** ✓✓ —— 因为"哪个字节写了什么"是**纯布局**问题 ✓，不需要 Windows ✓。
 *
 * 所以：**偏移错一位，这里就红** ✓；而"注入没反应"再去查环境之前，先看这里是不是绿的 ✓。
 */
class WindowsInputLayoutTest {

    private fun mem() = Memory(40L)

    @Test
    fun `鼠标事件写在正确的偏移上`() {
        val m = mem()
        rawMouse(m, 0L, dx = 31415, dy = 27182, data = 0, flags = 0x8001)
        assertEquals(0, m.getInt(0L), "type 必须是 INPUT_MOUSE(0) ✓")
        assertEquals(31415, m.getInt(8L), "dx 在偏移 8 ✓")
        assertEquals(27182, m.getInt(12L), "dy 在偏移 12 ✓")
        assertEquals(0, m.getInt(16L), "mouseData 在偏移 16 ✓")
        // ⚠️ **就是这一条**：以前这里是 0 ✓ —— dwFlags 没写出去 = 事件什么也不做 ✓
        assertEquals(0x8001, m.getInt(20L), "dwFlags 必须在偏移 20 ✓（这个 bug 就是它变成 0 ✓）")
        assertEquals(0, m.getInt(24L), "time 在偏移 24 ✓")
        assertEquals(0L, m.getLong(32L), "dwExtraInfo 在偏移 32 ✓")
    }

    @Test
    fun `具名按键写在正确的偏移上`() {
        val m = mem()
        rawKey(m, 0L, vk = 0x1B /* ESC */, scan = 0, flags = 0)
        assertEquals(1, m.getInt(0L), "type 必须是 INPUT_KEYBOARD(1) ✓")
        assertEquals(0x1B, m.getShort(8L).toInt(), "wVk 在偏移 8 ✓")
        assertEquals(0, m.getShort(10L).toInt(), "wScan 在偏移 10 ✓")
        assertEquals(0, m.getInt(12L), "dwFlags 在偏移 12 ✓")
    }

    @Test
    fun `Unicode 打字：码元写在 wScan、标志位带上 KEYEVENTF_UNICODE`() {
        val m = mem()
        rawKey(m, 0L, vk = 0, scan = 'A'.code, flags = 0x0004 /* KEYEVENTF_UNICODE */)
        assertEquals(1, m.getInt(0L), "type ✓")
        assertEquals(0, m.getShort(8L).toInt(), "Unicode 路径 wVk 必须是 0 ✓")
        assertEquals('A'.code, m.getShort(10L).toInt(), "码元在 wScan ✓（不经过键盘布局 ✓）")
        // ⚠️ **这一条同样是那个 bug 的哨兵** ✓：标志位丢了 = 一个字都打不出来 ✓
        assertTrue(m.getInt(12L) and 0x0004 != 0, "dwFlags 必须带 KEYEVENTF_UNICODE ✓")
    }

    @Test
    fun `一批事件之间是 40 字节等距的`() {
        // 多条一起发时（打一串字 ✓），第 n 条必须落在 n*40 ✓ —— 落错就是"结构数组不连续"那类老毛病 ✓
        val n = 12
        val buf = Memory(40L * n)
        for (i in 0 until n) rawKey(buf, i * 40L, 0, 'a'.code + i, 0x0004)
        for (i in 0 until n) {
            assertEquals(1, buf.getInt(i * 40L), "第 $i 条 type ✓")
            assertEquals('a'.code + i, buf.getShort(i * 40L + 10L).toInt(), "第 $i 条码元 ✓")
        }
    }
}
