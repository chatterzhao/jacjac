package dev.aircontrol.app.terminal

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * **[resolve] 的判据** ✓✓ —— 把 2026-10-05 那次「收 colorOf」的行为钉死 ✓。
 *
 * ★ 重点是【两条边界】✗：**256 ／ 257 与越界值，必须【交回调用方** ✓。
 */
class AnsiPaletteResolveTest {

    /** ★ 字面量超过 `Int.MAX_VALUE` 时 Kotlin 会推成 `Long` ✗ ⇒ 显式 `toInt()` ✓。 */
    private val fallback: (Int) -> Int = { i -> 0xAB000000.toInt() or i }

    @Test
    fun known_indexes_match_rgb() {
        for (i in listOf(0, 1, 7, 15, 16, 231, 232, 255)) {
            assertEquals(AnsiPalette.rgb(i), AnsiPalette.resolve(i, fallback), "索引 $i ✓")
        }
    }

    @Test
    fun special_indexes_go_to_caller() {
        // ★ 256/257 是 Termux 的「默认前景 ／ 背景」✗ —— 不是 ANSI 颜色 ✓
        assertEquals(fallback(256), AnsiPalette.resolve(256, fallback))
        assertEquals(fallback(257), AnsiPalette.resolve(257, fallback))
    }

    @Test
    fun out_of_range_goes_to_caller() {
        assertEquals(fallback(9999), AnsiPalette.resolve(9999, fallback))
        assertEquals(fallback(-1), AnsiPalette.resolve(-1, fallback))
    }

    @Test
    fun truecolor_is_returned_as_is() {
        // ★ 这个库里的"真彩"【不是 ARGB ✗】—— 判据是 `index >= TRUECOLOR_FLAG (0x1000000)` ✓，
        //   取【低 24 位】当 RGB ✓。★ 我第一版写成 `0xFF000000.toInt()`（负数）⇒
        //   落到 `index < 0 -> null` ⇒ 走了 fallback ✗ —— 是【测试错了】✗，不是代码 ✓。
        val rgb = 0x1F2E3D
        val truecolor = AnsiPalette.TRUECOLOR_FLAG or rgb
        assertEquals(rgb, AnsiPalette.resolve(truecolor, fallback), "真彩不走调色板 ✓")
        assertEquals(truecolor, AnsiPalette.resolve(truecolor, fallback) or AnsiPalette.TRUECOLOR_FLAG)
    }
}
