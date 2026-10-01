package dev.aircontrol.app.terminal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [TerminalStyles] 的判据 ✓（2026-09-30 加 ✓）。
 *
 * ⚠️ 这些用例**对着真实终端的行为**写 ✗✓（不是对着我的实现写 ✓）——
 * 参数取自在真机上真跑过的那几条 `printf` ✓（见 `docs/architecture.md` 里那张控制台截图 ✓）。
 */
class TerminalStylesTest {

    private val plain = TerminalStyles.TerminalStyle.Plain

    @Test
    fun `空参数等于 reset`() {
        val s = TerminalStyles.apply(
            TerminalStyles.TerminalStyle(fg = 3, bold = true, underline = true),
            "",
        )
        assertEquals(plain, s, "ESC[m 与 ESC[0m 同义，都该回到默认")
    }

    @Test
    fun `基本前景色 30-37 与亮色 90-97`() {
        assertEquals(1, TerminalStyles.apply(plain, "31").fg, "31 = 红")
        assertEquals(7, TerminalStyles.apply(plain, "37").fg, "37 = 白")
        assertEquals(9, TerminalStyles.apply(plain, "91").fg, "91 = 亮红")
    }

    @Test
    fun `粗体与下划线可以单独关掉`() {
        val on = TerminalStyles.apply(plain, "1;4")
        assertTrue(on.bold && on.underline)
        val off = TerminalStyles.apply(on, "22;24")
        assertEquals(false, off.bold)
        assertEquals(false, off.underline)
    }

    @Test
    fun `fg 与 bg 互不干扰`() {
        val s = TerminalStyles.apply(plain, "32;44")
        assertEquals(2, s.fg)
        assertEquals(4, s.bg)
        val onlyFg = TerminalStyles.apply(s, "39")
        assertEquals(TerminalStyles.DEFAULT, onlyFg.fg)
        assertEquals(4, onlyFg.bg, "39 只该清前景，不该动背景")
    }

    @Test
    fun `256 色与真彩`() {
        assertEquals(196, TerminalStyles.apply(plain, "38;5;196").fg)
        val tc = TerminalStyles.apply(plain, "38;2;255;128;0").fg
        assertTrue(TerminalStyles.isTrueColor(tc), "38;2 应当是真彩")
        assertEquals(0xFF8000, tc and 0xFFFFFF, "真彩该是 0xFF8000")
    }

    /** ⚠️ **这条是"看得见的那张截图"的判据** ✗✓ —— 真机上跑的就是它 ✓。 */
    @Test
    fun `真机那条 printf 能切出三段（绿 红 普通）`() {
        // 真机上敲的是：printf "\033[1;32m绿\033[0m \033[1;31m红\033[0m 普通\n"
        val raw = "\u001B[1;32m绿\u001B[0m \u001B[1;31m红\u001B[0m 普通\n"
        val runs = TerminalStyles.split(raw)
        val texts = runs.map { it.text }
        assertEquals(listOf("绿", " ", "红", " 普通\n"), texts, "切成四段（绿 / 空格 / 红 / 普通）")
        assertEquals(2, runs[0].style.fg, "绿 = fg 2")
        assertTrue(runs[0].style.bold, "绿那段是粗体（1;32）")
        assertEquals(1, runs[2].style.fg, "红 = fg 1")
        assertEquals(TerminalStyles.DEFAULT, runs[3].style.fg, "reset 之后回到默认")
    }

    @Test
    fun `不认识的参数不把画面弄坏`() {
        // 1024 不是任何已知 SGR；40m 之前它不能被吞掉
        val runs = TerminalStyles.split("\u001B[1024m好\u001B[0m的")
        assertEquals(listOf("好", "的"), runs.map { it.text })
    }

    @Test
    fun `没读完的序列整个丢掉而不是漏出半截`() {
        val runs = TerminalStyles.split("前\u001B[1;3")
        assertEquals(listOf("前"), runs.map { it.text }, "残缺序列不该漏出 `[1;3`")
    }
}
