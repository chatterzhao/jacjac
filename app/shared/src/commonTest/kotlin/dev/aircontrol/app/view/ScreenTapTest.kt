package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 「点哪点哪」的几何：控件坐标 → 帧内归一化坐标。
 *
 * ## 为什么这些用例值钱
 *
 * 这类错误**在截图上完全看不出来**：比例差 3% 的点击偏位，肉眼看不出来，
 * 只有真在桌面上点才知道偏了。所以把几何抽成纯函数，在这里把边界钉死。
 *
 * ## 与 onDraw 是同一套数
 *
 * `AirScreenRenderView.onDraw` 里 `scale / left / top` 三个量的算法**必须与这里一致** ——
 * 不一致的表现就是"看到的和点到的不是一回事"。两边都用
 * `min(控件宽/图宽, 控件高/图高)` + 居中留黑边。
 */
class ScreenTapTest {

    // ── 无黑边（控件与图同比）────────────────────────────────────────────────

    @Test
    fun `同比时四角与正中都对得上`() {
        // 2000x1000 的图放进 1000x500 的控件：scale 正好 0.5，铺满、无黑边
        assertEquals(0.0 to 0.0, ScreenTap.toFrameNormalized(1000, 500, 2000, 1000, 0f, 0f))
        assertEquals(1.0 to 1.0, ScreenTap.toFrameNormalized(1000, 500, 2000, 1000, 1000f, 500f))
        assertEquals(0.5 to 0.5, ScreenTap.toFrameNormalized(1000, 500, 2000, 1000, 500f, 250f))
    }

    // ── 有黑边（真实情况：手机面板的宽高比 ≠ 桌面的）──────────────────────────

    /**
     * 竖长控件 + 方图：**左右**留黑边。
     *
     * 1000x1000 的图放进 1000x600 的控件 → scale = 0.6 → 画出 600x600，左右各留 200。
     */
    @Test
    fun `竖长控件里左右留黑边时按画出的那块算`() {
        // 画面左上角 = (200, 0)，右下角 = (800, 600)
        assertEquals(0.0 to 0.0, ScreenTap.toFrameNormalized(1000, 600, 1000, 1000, 200f, 0f))
        assertEquals(1.0 to 1.0, ScreenTap.toFrameNormalized(1000, 600, 1000, 1000, 800f, 600f))
        assertEquals(0.5 to 0.5, ScreenTap.toFrameNormalized(1000, 600, 1000, 1000, 500f, 300f))
    }

    /** 扁控件 + 方图：**上下**留黑边（把手机横过来就是这个形状）。 */
    @Test
    fun `扁控件里上下留黑边时按画出的那块算`() {
        // 1000x1000 的图放进 1000x400 的控件 → scale = 0.4 → 画出 400x400，上下各留 300
        assertEquals(0.5 to 0.5, ScreenTap.toFrameNormalized(1000, 400, 1000, 1000, 500f, 200f))
        assertEquals(0.0 to 0.0, ScreenTap.toFrameNormalized(1000, 400, 1000, 1000, 300f, 0f))
    }

    // ── 黑边：不发（而不是夹到边缘）──────────────────────────────────────────

    /**
     * 点在黑边上 → `null`。
     *
     * 这是**刻意的**：夹住会让用户点黑边时桌面跟着动一下，而他明明没点画面。
     * 没反应是诚实的，乱点不是。
     */
    @Test
    fun `点在黑边上不发`() {
        val left = 200f
        assertNull(ScreenTap.toFrameNormalized(1000, 600, 1000, 1000, left - 1f, 300f), "左侧黑边")
        assertNull(ScreenTap.toFrameNormalized(1000, 600, 1000, 1000, 801f, 300f), "右侧黑边")
        assertNull(ScreenTap.toFrameNormalized(1000, 400, 1000, 1000, 500f, -1f), "上方黑边")
        assertNull(ScreenTap.toFrameNormalized(1000, 400, 1000, 1000, 500f, 701f), "下方黑边")
        assertNull(ScreenTap.toFrameNormalized(1000, 600, 1000, 1000, 199f, 300f), "左黑边里侧一格")
    }

    /** 黑边与画面之间那条线上（正好等于边界）**算点在画面里**。 */
    @Test
    fun `边界那一像素算点在画面里`() {
        assertEquals(0.0 to 0.0, ScreenTap.toFrameNormalized(1000, 600, 1000, 1000, 200f, 0f))
        assertEquals(1.0 to 1.0, ScreenTap.toFrameNormalized(1000, 600, 1000, 1000, 800f, 600f))
    }

    // ── 尺寸异常：一律不发 ───────────────────────────────────────────────────

    /**
     * 控件还没量出来、或帧头是坏的时候**一律不发**。
     *
     * 算出来的坐标必然是垃圾，而在别人的桌面上乱点，代价比"这一下没生效"大得多。
     */
    @Test
    fun `尺寸异常时不发`() {
        assertNull(ScreenTap.toFrameNormalized(0, 600, 1000, 1000, 0f, 0f), "控件还没量出来")
        assertNull(ScreenTap.toFrameNormalized(1000, 0, 1000, 1000, 500f, 0f), "控件高为 0")
        assertNull(ScreenTap.toFrameNormalized(1000, 600, 0, 1000, 500f, 300f), "帧宽为 0")
        assertNull(ScreenTap.toFrameNormalized(1000, 600, 1000, 0, 500f, 300f), "帧高为 0")
        assertNull(ScreenTap.toFrameNormalized(-10, 600, 1000, 1000, 0f, 0f), "控件尺寸为负")
    }

    // ── 一个真实形状（本机实测的数字）────────────────────────────────────────

    /**
     * 用本机真实数字走一遍：图 1470x956（Mac 桌面）、面板 1001x650
     * （`AirScreenSize` 日志里那两个数，见 roadmap #45）。
     *
     * 判据是"按 onDraw 算出来的那块矩形"——不是随便挑的比例。
     */
    @Test
    fun `本机真实尺寸下点画面正中就是桌面正中`() {
        val (nx, ny) = ScreenTap.toFrameNormalized(1001, 650, 1470, 956, 500.5f, 325f)!!
        assertEquals(0.5, nx, 0.01)
        assertEquals(0.5, ny, 0.01)
    }
}
