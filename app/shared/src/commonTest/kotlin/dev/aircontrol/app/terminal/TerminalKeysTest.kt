package dev.aircontrol.app.terminal

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 终端按键：粘滞修饰键状态机 ✓、特殊键字节 ✓、修饰键落到字节上 ✓。
 *
 * ## 为什么值得写
 *
 * 这三样原来 **Android 一份 Kotlin、iOS 一份 ObjC** ✗，而它们要**同时**对上
 * tmux 那套语义 ✓ ⇒ **一个规矩、两份实现** ✓。收进 `commonMain` 之后，
 * 这个文件就是**唯一的那份判据** ✓。
 *
 * ⚠️ 钉住的都是**容易想当然**的地方 ✗✓：
 * · **Shift+Tab 不是"TAB 加个标志"** ✓，而是**换一个序列**（`ESC [ Z` ✓）；
 * · **Ctrl 只能对 ASCII 字母转** ✓ —— 对多字节 UTF-8 的首字节动手会把它彻底弄坏 ✓；
 * · **锁定与轻点是两回事** ✓（锁定过的不能被一次按键吃掉 ✓）。
 */
class TerminalKeysTest {

    private fun mods(init: StickyModifiers.() -> Unit) = StickyModifiers().apply(init)

    // ── 状态机（从 ScreenProtocolTest 挪过来 —— 它本来就属于终端 ✓）──

    @Test
    fun 轻点是一次性_用过即清() {
        val m = StickyModifiers()
        m.toggle("ctrl", "tap")
        assertTrue(m.ctrl, "点一下应当亮")
        m.consumeSticky()
        assertTrue(!m.ctrl, "一次性修饰键用过即清")
    }

    @Test
    fun 长按锁定后不会被一次按键吃掉() {
        val m = StickyModifiers()
        m.toggle("ctrl", "lock")
        assertTrue(m.ctrl)
        m.consumeSticky()
        assertTrue(m.ctrl, "锁定过的要保持 —— 这正是它和轻点的区别")
        m.toggle("ctrl", "lock")
        assertTrue(!m.ctrl, "再长按一次 = 解锁")
    }

    @Test
    fun 三个键互不干扰且大小写不敏感() {
        val m = StickyModifiers()
        m.toggle("CTRL", "tap")
        m.toggle("alt", "lock")
        assertTrue(m.ctrl && m.alt && !m.shift)
        m.consumeSticky()
        assertTrue(!m.ctrl, "ctrl 是一次性的 ⇒ 清")
        assertTrue(m.alt, "alt 是锁定的 ⇒ 留")
    }

    // ── 特殊键 ──

    @Test
    fun 方向键是CSI序列() {
        assertContentEquals(byteArrayOf(0x1B, '['.code.toByte(), 'A'.code.toByte()), TerminalKeys.bytes("up"))
        assertContentEquals(byteArrayOf(0x1B, '['.code.toByte(), 'D'.code.toByte()), TerminalKeys.bytes("left"))
        assertContentEquals(byteArrayOf(0x09), TerminalKeys.bytes("TAB"), "键名大小写不敏感")
        assertNull(TerminalKeys.bytes("这个键不存在"), "不认识的键返回 null ⇒ 调用方去报一句人话 ✓")
    }

    /** ⚠️ **Shift+Tab 换的是序列**，不是"TAB 加个标志" ✓（终端界的反向制表 ✓）。 */
    @Test
    fun Shift加Tab是反向制表这个另一个序列() {
        val plain = TerminalKeys.bytes("tab", mods { })
        val shifted = TerminalKeys.bytes("tab", mods { toggle("shift", "lock") })
        assertContentEquals(byteArrayOf(0x09), plain)
        assertContentEquals(byteArrayOf(0x1B, '['.code.toByte(), 'Z'.code.toByte()), shifted)
    }

    // ── 修饰键落到字节上 ──

    @Test
    fun Ctrl加字母变成控制字符() {
        val a = TerminalKeys.applyModifiers("a".encodeToByteArray(), mods { toggle("ctrl", "lock") })
        assertContentEquals(byteArrayOf(0x01), a, "Ctrl+A = 0x01 ✓")
        val c = TerminalKeys.applyModifiers("c".encodeToByteArray(), mods { toggle("ctrl", "lock") })
        assertContentEquals(byteArrayOf(0x03), c, "Ctrl+C = 0x03 ✓ —— 中断就是它 ✓")
    }

    @Test
    fun Alt是前缀一个ESC() {
        val out = TerminalKeys.applyModifiers("x".encodeToByteArray(), mods { toggle("alt", "lock") })
        assertContentEquals(byteArrayOf(0x1B, 'x'.code.toByte()), out)
    }

    /** ⚠️ **Shift 不硬改字节** ✓（软键盘本来就会给大写；硬改会把中文弄坏 ✗）。 */
    @Test
    fun Shift不动字节() {
        val text = "中文a".encodeToByteArray()
        assertContentEquals(text, TerminalKeys.applyModifiers(text, mods { toggle("shift", "lock") }))
    }

    /** ⚠️⚠️ **多字节序列不能被 Ctrl 弄坏** ✗✓ —— 对首字节 `& 0x1F` 会毁掉整个字 ✓。 */
    @Test
    fun Ctrl不能弄坏多字节字符() {
        val text = "中文".encodeToByteArray()
        val out = TerminalKeys.applyModifiers(text, mods { toggle("ctrl", "lock") })
        assertEquals(text.decodeToString(), out.decodeToString(), "非 ASCII 的字节必须原样通过 ✓")
    }

    @Test
    fun 没有修饰键时原样返回() {
        val data = "abc".encodeToByteArray()
        assertContentEquals(data, TerminalKeys.applyModifiers(data, mods { }))
        assertContentEquals(data, TerminalKeys.applyModifiers(data, null))
    }
}
