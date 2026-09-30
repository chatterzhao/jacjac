package dev.aircontrol.app.terminal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * `AnsiPalette` 的判据 ✓（2026-09-30 加 ✓）。
 *
 * ⚠️ **这里的期望值是【算出来的标准值】** ✗✓，不是"跑一遍看它输出什么就写什么" ✗ ——
 * 后者只能证明"代码没变"，证明不了"代码对" ✓。
 *
 * xterm 那两条公式是老规矩 ✓（`16..231` 的 6×6×6 立方 ✓、`232..255` 的灰阶 ✓），
 * **不是我们发明的** ✗ —— 所以可以放心钉死 ✓：
 * · 立方体每一级是 `0` 或 `55 + 40n` ✓（**是 40，不是 42.5** ✗ —— 这是 xterm 的实测值 ✓）；
 * · 灰阶是 `8 + 10n` ✓。
 */
class AnsiPaletteTest {

    @Test
    fun `基本 16 色——逐字等于 iOS 原来那张表`() {
        // 搬家不能顺手改配色 ✗：这一组就是 AirTerminal.m 里 kRgb[16][3] 的原文 ✓
        assertEquals(0x3B4046, AnsiPalette.rgb(0), "黑（本仓用的是偏 One Dark 的调子 ✓）")
        assertEquals(0xE05A5A, AnsiPalette.rgb(1), "红")
        assertEquals(0x5AC96E, AnsiPalette.rgb(2), "绿")
        assertEquals(0xE0B05A, AnsiPalette.rgb(3), "黄")
        assertEquals(0x5A8FE0, AnsiPalette.rgb(4), "蓝")
        assertEquals(0xB07AE0, AnsiPalette.rgb(5), "品红")
        assertEquals(0x5AC9C9, AnsiPalette.rgb(6), "青")
        assertEquals(0xC8CCD0, AnsiPalette.rgb(7), "白")
        assertEquals(0x6B727A, AnsiPalette.rgb(8), "亮黑")
        assertEquals(0xFFFFFF, AnsiPalette.rgb(15), "亮白")
    }

    @Test
    fun `256 色立方体——两端锚点必须是纯黑与纯白`() {
        // 16 = (0,0,0) ✓、231 = (5,5,5) ✓ —— 这两条最能验证公式的边界 ✓
        assertEquals(0x000000, AnsiPalette.rgb(16), "立方体的第一个是纯黑")
        assertEquals(0xFFFFFF, AnsiPalette.rgb(231), "最后一个（5,5,5）是纯白")
        // 196 = (5,0,0) ⇒ 红满、绿蓝为 0 ✓ = 0xFF0000 ✓
        assertEquals(0xFF0000, AnsiPalette.rgb(196), "196 = 纯红")
        // 46 = (0,5,0) ⇒ 纯绿 ✓
        assertEquals(0x00FF00, AnsiPalette.rgb(46), "46 = 纯绿")
        // 21 = (0,0,5) ⇒ 纯蓝 ✓
        assertEquals(0x0000FF, AnsiPalette.rgb(21), "21 = 纯蓝")
        // 一级分量 = 55 + 40 = 95 = 0x5F ✓（不是 0x60 ✗ —— 差一个数就是"自己发明"了 ✓）
        assertEquals(0x5F0000, AnsiPalette.rgb(16 + 36), "次一级的红是 0x5F，不是 0x60")
    }

    @Test
    fun `256 色灰阶——从 8 开始，每级加 10`() {
        assertEquals(0x080808, AnsiPalette.rgb(232), "第一级灰")
        assertEquals(0xEEEEEE, AnsiPalette.rgb(255), "最后一级灰 = 238")
        assertEquals(0x808080, AnsiPalette.rgb(244), "232 + 12 级 ⇒ 8 + 120 = 128 = 0x80")
    }

    @Test
    fun `真彩——低 24 位原样返回`() {
        val flag = AnsiPalette.TRUECOLOR_FLAG
        assertEquals(0x123456, AnsiPalette.rgb(flag or 0x123456), "真彩就是把 RGB 编码进索引")
        assertEquals(0x000000, AnsiPalette.rgb(flag), "真彩黑也是合法的")
    }

    @Test
    fun `越界与默认——宁可退成默认色，也不要瞎画一个`() {
        assertNull(AnsiPalette.rgb(-1), "-1 = DEFAULT ⇒ 由调用方决定（两端默认色本来就不同）")
        assertNull(AnsiPalette.rgb(256), "256 越界")
        assertNull(AnsiPalette.rgb(99999), "离谱的值也一律 null")
    }

    @Test
    fun `分量拆分——拆出来的能拼回去`() {
        val rgb = AnsiPalette.rgbOf(0x12, 0x34, 0x56)
        assertEquals(0x123456, rgb)
        assertEquals(0x12, AnsiPalette.red(rgb))
        assertEquals(0x34, AnsiPalette.green(rgb))
        assertEquals(0x56, AnsiPalette.blue(rgb))
    }
}
