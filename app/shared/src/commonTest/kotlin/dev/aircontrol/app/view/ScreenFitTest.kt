package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * **画面怎么放进控件**：两档的边界 ✓✓（2026-09-30 加 ✓）。
 *
 * ## 守的是什么 ✗✓
 *
 * 用户真机原话：「**点不动**」✓ —— 查下来是几何问题 ✓（**不是发送逻辑** ✓）：
 * ```
 * 控件 183×361（竖窄条 ✓）    远端 1280×832（横屏 ✓）
 * FIT ⇒ scale = min(0.143, 0.434) = 0.143 ⇒ 画面只有 119 高
 *     ⇒ 占控件 33% ⇒ 剩下 67% 是留白 ⇒ 那里面点一下算不出坐标 ⇒ 一律不发 ✗
 * ```
 * ⇒ **而"留白里不发"那条规矩本身是对的** ✓（"宁可不发，也不要在人家桌面上乱点" ✓）——
 * 缺的是**让用户能换一种放法** ✗✓。成熟客户端正是三档（`original`/`shrink`/`stretch` ✓）。
 *
 * ## 两档的判据 ✓
 *
 * · **[ScreenFit.FIT]** ＝ 缩到装得下 ✓ —— **留白里返回 null** ✓（**这条一直是这样，别改坏** ✗）；
 * · **[ScreenFit.FILL]** ＝ 放大到铺满 ✓ —— ⭐ **任意一点都有坐标** ✓✓（**这就是"点不动"的解药** ✓）。
 *
 * ⚠️ 这个文件里**最值钱的是最后那条** ✓：**竖面板 + 横远端 ⇒ FILL 下逐点扫一遍，
 * 一个 null 都不许有** ✓ —— 它正是用户那句话的可执行形式 ✓。
 */
class ScreenFitTest {

    /** 真机那组数 ✓（183×361 的面板看 1280×832 的远端 ✓）。 */
    private val paneW = 183
    private val paneH = 361
    private val frameW = 1280
    private val frameH = 832

    @Test
    fun `FIT_留白里点一下返回null`() {
        // y=307 正是真机上那个点 ✓（画面只占 y ∈ [121, 240] ✓）
        assertNull(
            ScreenTap.toFrameNormalized(paneW, paneH, frameW, frameH, 88f, 307f, ScreenFit.FIT),
            "FIT 的留白里本来就不该发 —— 这条规矩是对的，别改坏 ✗",
        )
    }

    @Test
    fun `FILL_同一个点算得出坐标`() {
        // ⭐ 同一个点，换成 FILL 就必须有坐标 ✓（画面铺满 ⇒ 没有留白 ✓）
        val n = ScreenTap.toFrameNormalized(paneW, paneH, frameW, frameH, 88f, 307f, ScreenFit.FILL)
        assertNotNull(n, "FILL 下画面铺满整个控件 ⇒ 这个点必须算得出坐标 ✗")
        val (nx, ny) = n
        assertEquals(true, nx in 0.0..1.0, "nx=$nx 越界 ✗")
        assertEquals(true, ny in 0.0..1.0, "ny=$ny 越界 ✗")
    }

    /** ⭐⭐ **这条就是用户那句话的可执行形式** ✓✓。 */
    @Test
    fun `FILL_竖面板看横远端_逐点扫一遍一个null都不许有`() {
        var checked = 0
        for (x in 0..paneW step 7) {
            for (y in 0..paneH step 7) {
                val n = ScreenTap.toFrameNormalized(
                    paneW, paneH, frameW, frameH, x.toFloat(), y.toFloat(), ScreenFit.FILL,
                )
                assertNotNull(n, "FILL 下 ($x,$y) 算不出坐标 —— 用户会以为'点不动' ✗")
                val (nx, ny) = n
                assertEquals(true, nx in 0.0..1.0, "($x,$y) ⇒ nx=$nx 越界 ✗")
                assertEquals(true, ny in 0.0..1.0, "($x,$y) ⇒ ny=$ny 越界 ✗")
                checked++
            }
        }
        assertEquals(true, checked > 1000, "扫的点太少（$checked）—— 这条判据就没意义了 ✗")
    }

    /** 形状一致（正方形）时**两档应当完全一样** ✓ —— 没有留白，也就没有分歧 ✓。 */
    @Test
    fun `正方形下两档结果相同`() {
        for (p in listOf(0f to 0f, 50f to 50f, 99f to 99f, 100f to 100f)) {
            val (x, y) = p
            assertEquals(
                ScreenTap.toFrameNormalized(100, 100, 500, 500, x, y, ScreenFit.FIT),
                ScreenTap.toFrameNormalized(100, 100, 500, 500, x, y, ScreenFit.FILL),
                "正方形下留白为 0，(x=$x,y=$y) 两档必须一致 ✗",
            )
        }
    }

    /** ⚠️ **默认参数必须是 FIT** ✗✓ —— 老调用方（有 5 处 ✓）靠它保持原行为 ✓。 */
    @Test
    fun `不传模式时与FIT逐位相同`() {
        val pts = listOf(0f to 0f, 88f to 307f, 183f to 361f, 91f to 180f)
        for ((x, y) in pts) {
            assertEquals(
                ScreenTap.toFrameNormalized(paneW, paneH, frameW, frameH, x, y, ScreenFit.FIT),
                ScreenTap.toFrameNormalized(paneW, paneH, frameW, frameH, x, y),
                "($x,$y) 不传模式时行为变了 ✗ —— 老调用方会跟着变 ✗",
            )
        }
    }

    /** 尺寸坏掉时**两档都要挡住** ✓（别因为换了档就把这道门丢了 ✗）。 */
    @Test
    fun `尺寸坏掉时两档都返回null`() {
        for (fit in ScreenFit.entries) {
            assertNull(ScreenTap.toFrameNormalized(0, 361, frameW, frameH, 10f, 10f, fit))
            assertNull(ScreenTap.toFrameNormalized(paneW, 0, frameW, frameH, 10f, 10f, fit))
            assertNull(ScreenTap.toFrameNormalized(paneW, paneH, 0, frameH, 10f, 10f, fit))
            assertNull(ScreenTap.toFrameNormalized(paneW, paneH, frameW, 0, 10f, 10f, fit))
        }
    }
}
