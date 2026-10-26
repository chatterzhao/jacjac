package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 画面布局的纯函数 ✓（2026-10-26 加 ✓）。
 *
 * 判据来自"画和点必须同一套算式"：这里算出来的 [ScreenLayout] 就是绘制矩形，
 * 而 `ScreenTap.toFrameNormalized` 用的是同一个 left/top/dw/dh ✓。
 */
class ScreenLayoutTest {

    @Test
    fun `适应档：等比缩到装得下，上下留白`() {
        val l = screenLayout(viewW = 100f, viewH = 100f, frameW = 200f, frameH = 100f, fit = ScreenFit.FIT)
        assertEquals(0f, l.left)
        assertEquals(25f, l.top)
        assertEquals(100f, l.width)
        assertEquals(50f, l.height)
    }

    @Test
    fun `铺满档：放大到盖满，超出为负`() {
        val l = screenLayout(viewW = 100f, viewH = 100f, frameW = 200f, frameH = 100f, fit = ScreenFit.FILL)
        assertEquals(-50f, l.left)
        assertEquals(0f, l.top)
        assertEquals(200f, l.width)
        assertEquals(100f, l.height)
    }

    @Test
    fun `原始尺寸：不缩放，居中后被裁`() {
        val l = screenLayout(viewW = 100f, viewH = 100f, frameW = 400f, frameH = 200f, fit = ScreenFit.ORIGINAL)
        assertEquals(-150f, l.left)
        assertEquals(-50f, l.top)
        assertEquals(400f, l.width)
        assertEquals(200f, l.height)
    }

    @Test
    fun `拖动偏移会把画布挪走`() {
        val l = screenLayout(
            viewW = 100f, viewH = 100f, frameW = 400f, frameH = 200f,
            fit = ScreenFit.ORIGINAL, offX = 30f, offY = -10f,
        )
        assertEquals(-180f, l.left)
        assertEquals(-40f, l.top)
    }

    @Test
    fun `尺寸非法时返回全零`() {
        val l = screenLayout(viewW = 0f, viewH = 100f, frameW = 200f, frameH = 100f, fit = ScreenFit.FIT)
        assertEquals(0f, l.width)
        assertEquals(0f, l.height)
    }
}
