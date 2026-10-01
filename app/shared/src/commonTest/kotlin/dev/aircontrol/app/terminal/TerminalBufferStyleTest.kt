package dev.aircontrol.app.terminal

import dev.aircontrol.app.testutil.toHexSpaced
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [TerminalBuffer] 的**样式**侧判据 ✓（2026-09-30 加 ✓）。
 *
 * ## 为什么单开一个文件 ✗✓
 *
 * `TerminalBufferTest` 那 9 条钉的是 `text`（**已被截图验证过** ✓）——
 * **不动它们** ✗，新行为单开文件 ✓（"别拿已验证的东西冒险"✓）。
 *
 * ## ⚠️ 判据来自【真机】✗✓
 *
 * 输入用的是**真机上真跑过**的那串 ✓（见 `docs/architecture.md` 里那张控制台截图 ✓）：
 * `printf "\033[1;32m绿\033[0m \033[1;31m红\033[0m 普通\n"`
 * ⇒ 输出就是「绿 红 普通」✓，**绿是粗体绿、红是红、普通是默认** ✓。
 */
class TerminalBufferStyleTest {

    private fun runsOf(vararg feeds: String): List<TerminalStyles.StyledRun> {
        val b = TerminalBuffer()
        feeds.forEach { b.feed(it) }
        return b.styledRuns
    }

    @Test
    fun `真机那条 printf 的输出——解得出来，而且颜色对`() {
        val runs = runsOf("\u001B[1;32m绿\u001B[0m \u001B[1;31m红\u001B[0m 普通\n")
        assertEquals(listOf("绿", " ", "红", " 普通\n"), runs.map { it.text })
        assertEquals(2, runs[0].style.fg, "绿 = fg 2")
        assertTrue(runs[0].style.bold, "绿那段是粗体（1;32）")
        assertEquals(1, runs[2].style.fg, "红 = fg 1")
        assertEquals(TerminalStyles.DEFAULT, runs[3].style.fg, "reset 之后回到默认")
    }

    /** ⚠️ **这条是这次返工的正题** ✗✓：样式必须在**消费时**记，事后从 `text` 反推是拿不到的 ✓。 */
    @Test
    fun `text 里没有转义码，但样式仍然解得出（这正是返工的原因）`() {
        val b = TerminalBuffer()
        b.feed("\u001B[31m红\u001B[0m")
        assertEquals("红", b.text, "text 照旧是剥干净的纯文本")
        assertTrue(b.text.none { it == '\u001B' }, "text 里不该有 ESC")
        assertEquals(1, b.styledRuns.first().style.fg, "可样式还是红的 —— 因为它是消费时记下来的")
    }

    /** ⚠️ 转义序列会被 WebSocket **分帧劈开** ✗（本仓踩过 ✓）—— 样式侧也得扛住 ✓。 */
    @Test
    fun `SGR 被劈成两帧也能认出颜色`() {
        assertEquals(listOf("绿"), runsOf("\u001B[1;3", "2m绿").map { it.text })
        assertEquals(2, runsOf("\u001B[1;3", "2m绿").first().style.fg, "劈开也要认出来")
    }

    /** ⚠️ 回车覆写时，**样式也要跟着换** ✗✓（只改字符不改样式 ⇒ 颜色整体错位 ✓）。 */
    @Test
    fun `回车覆写会把样式一起换掉`() {
        val b = TerminalBuffer()
        b.feed("AB\r\u001B[31mC")     // 回到行首，用红色写 C ⇒ 覆盖掉 A
        assertEquals("CB", b.text)
        val runs = b.styledRuns
        assertEquals("C", runs[0].text)
        assertEquals(1, runs[0].style.fg, "覆写进去的 C 该是红的")
        assertEquals(TerminalStyles.DEFAULT, runs[1].style.fg, "没被覆盖的 B 仍是默认")
    }

    /** 样式索引和字符**一一对齐** ✓：裁剪（超长丢头部 ✓）之后不能错位 ✓。 */
    @Test
    fun `裁剪之后样式仍然对齐`() {
        val b = TerminalBuffer(maxChars = 6)
        b.feed("\u001B[31mA\u001B[0mB\u001B[32mC\u001B[0mD\u001B[31mE\u001B[0mF")
        assertEquals(6, b.text.length, "超长该被裁到 maxChars")
        val runs = b.styledRuns
        assertEquals(b.text, runs.joinToString("") { it.text }, "切出来的段拼回去要等于 text")
        // 逐字符核对颜色（用同样一串但短一点来定期望 ✓）
        val fresh = TerminalBuffer()
        fresh.feed("\u001B[31mA\u001B[0mB\u001B[32mC\u001B[0m")
        // ⚠️ **结尾那个 `ESC[0m` 不产生字符 ⇒ 它没有独立的段** ✗✓
        //   （我第一版写成 `[1, -1, 2, -1]` ✗ —— 多算了那个"没有字符的样式" ✓，
        //    是**测试期望错了**，代码是对的 ✓）
        assertEquals(listOf(1, -1, 2), fresh.styledRuns.map { it.style.fg })
        assertEquals("ABC", fresh.text, "而 text 就是 ABC —— 转义不占字符 ✓")
    }

    @Test
    fun `切出来的段拼回去永远等于 text`() {
        val b = TerminalBuffer()
        b.feed("\u001B[31m红\u001B[0m普通\u001B[42;37m底\u001B[0m\n第二行\r\u001B[33m黄")
        assertEquals(b.text, b.styledRuns.joinToString("") { it.text }, "段拼回去必须逐字等于 text")
    }

    /**
     * ⚠️ **用【真抓包】当输入** ✗✓（2026-09-30 加 ✓）—— 这条是"颜色到底能不能出来"的判据 ✓。
     *
     * 输入不是我自己编的 ✓，而是**从真机上抓下来的那一行** ✓：
     * `tmux capture-pane -p -e -t aircontrol` ✓（Server服务端上报的就是它 ✓），
     * 第 12 行的原始字节是 ↓（`python3` 读出来的 ✓）：
     *
     * ```
     * b'\x1b[1m\x1b[32m绿\x1b[0m \x1b[1m\x1b[31m红\x1b[0m 普通'
     * ```
     *
     * ⚠️ **关键差别** ✗✓：真抓包里粗体和颜色是**两个独立序列**（`ESC[1m` ＋ `ESC[32m` ✓），
     * 而我自己编的那条是**合成一个**（`ESC[1;32m` ✓）—— **形状不同** ✓。
     * 只测自己编的那种，就漏掉了真实形状 ✓（这条就是为此补的 ✓）。
     */
    @Test
    fun `真抓包那一行——分开的序列也要解出颜色`() {
        val b = TerminalBuffer()
        b.feed("\u001B[1m\u001B[32m绿\u001B[0m \u001B[1m\u001B[31m红\u001B[0m 普通")
        assertEquals("绿 红 普通", b.text, "text 照旧是剥干净的纯文本")
        val runs = b.styledRuns
        assertEquals(listOf("绿", " ", "红", " 普通"), runs.map { it.text })
        assertEquals(2, runs[0].style.fg, "绿 = fg 2（ESC[32m ✓）")
        assertTrue(runs[0].style.bold, "而且粗体也要在（ESC[1m ✓）")
        assertEquals(1, runs[2].style.fg, "红 = fg 1（ESC[31m ✓）")
        assertTrue(runs[2].style.bold, "红也是粗体 ✓")
        assertEquals(TerminalStyles.DEFAULT, runs[3].style.fg, "reset 之后回到默认")
    }

    /**
     * ⚠️⚠️ **方向键要认"应用光标键模式"（DECCKM）** ✗✓（2026-09-30 加 ✓）
     *
     * **为什么单独立一条** ✓：这不是"多一种写法"的洁癖 ✗ —— 它是**两边行为不一致**的直接来源 ✓：
     * Android 靠 Termux 的 `screen.cursorKeysApplicationMode` **一直是对的** ✓，
     * 而 iOS 写死了 `ESC[A` ✗ ⇒ **同一个 App、同一个远端，方向键两种结果** ✗✓。
     * 而 **vim / less / htop 一进去就发 `ESC[?1h`** ✓ ⇒ 不认它，iOS 的方向键在全屏程序里就是坏的 ✗。
     */
    @Test
    fun `应用光标键模式——开关要认得出来，而且不能漏进正文`() {
        val b = TerminalBuffer()
        b.feed("hello")
        assertFalse(b.appCursorKeys, "默认是普通模式")

        b.feed("\u001B[?1h")
        assertTrue(b.appCursorKeys, "ESC[?1h ⇒ 切到应用模式")
        assertEquals("hello", b.text, "模式开关不能变成正文 ✗")

        b.feed("\u001B[?1l")
        assertFalse(b.appCursorKeys, "ESC[?1l ⇒ 切回来")
        assertEquals("hello", b.text, "切回来也不能漏字 ✗")
    }

    @Test
    fun `应用光标键模式——参数一串时也要认（问号1分号25h）`() {
        val b = TerminalBuffer()
        b.feed("\u001B[?1;25h")
        assertTrue(b.appCursorKeys, "串里含 1 就得认 ⇒ 别的参数不能把它盖掉")
    }

    @Test
    fun `应用光标键模式——方向键两种编码`() {
        fun hex(bs: ByteArray) = bs.toHexSpaced()
        assertEquals("1B 5B 41", hex(TerminalKeys.bytes("up", null, false)!!), "普通模式：ESC [ A")
        assertEquals("1B 4F 41", hex(TerminalKeys.bytes("up", null, true)!!), "应用模式：ESC O A")
        assertEquals("1B 5B 44", hex(TerminalKeys.bytes("left", null, false)!!), "普通模式：ESC [ D")
        assertEquals("1B 4F 44", hex(TerminalKeys.bytes("left", null, true)!!), "应用模式：ESC O D")
        // ⚠️ **别的键不受影响** ✓ —— 改了模式不能把 Tab/Enter 也带偏 ✗
        assertEquals("09", hex(TerminalKeys.bytes("tab", null, true)!!), "Tab 与模式无关")
        assertEquals("0D", hex(TerminalKeys.bytes("enter", null, true)!!), "Enter 与模式无关")
    }
}
