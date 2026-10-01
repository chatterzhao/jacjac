package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * **平移的边界** ✓✓（2026-09-30 加 ✓ —— 滚动那条路"该共用的"一半 ✓）。
 *
 * ## 守的是什么 ✗✓
 *
 * **不钳的话，用户一拖就能把画面整个甩出视野** ✓
 *（**然后屏幕上只剩一片黑，还没有任何东西能拖回来** ✗）。
 * 而这个边界是**纯数学** ✓（判据：不含 UIKit / Android View ✓）⇒ **它该待在共有层** ✓ ——
 * 这个文件把三个档各自的边界钉死 ✓。
 */
class ScreenClampOffsetTest {

    /** 控件 300×300 ✓。 */
    private val vw = 300
    private val vh = 300

    /** 远端 600×600 ⇒ **原始尺寸下画面是控件的 2 倍** ✓ ⇒ 两个方向都该能滚 ✓。 */
    private val fw = 600
    private val fh = 600

    @Test
    fun `原始尺寸_画面比控件大_可滚范围是0到超出量`() {
        val (x, y) = clampScreenOffset(vw, vh, fw, fh, ScreenFit.ORIGINAL, 100f, 250f)
        assertEquals(100f, x)
        assertEquals(250f, y)
    }

    @Test
    fun `原始尺寸_拖过头_钳在上限`() {
        // 画面 600、控件 300 ⇒ 最多滚 300 ✓
        val (x, y) = clampScreenOffset(vw, vh, fw, fh, ScreenFit.ORIGINAL, 9999f, 9999f)
        assertEquals(300f, x, "滚过头必须钳在 dw - viewW ✗")
        assertEquals(300f, y)
    }

    @Test
    fun `原始尺寸_往回拖过头_钳在0`() {
        val (x, y) = clampScreenOffset(vw, vh, fw, fh, ScreenFit.ORIGINAL, -9999f, -9999f)
        assertEquals(0f, x, "负偏移必须钳回 0 ✗（否则画面会反着露白）")
        assertEquals(0f, y)
    }

    /**
     * ⭐ **画面比控件小的那个方向【锁死 0】** ✓✓ ——
     * **没得滚，也不许它飘** ✗（飘起来就是"居中的画面莫名偏向一角"✓，看着像坏了 ✓）。
     */
    @Test
    fun `画面比控件小_锁死在0`() {
        // 原始尺寸下，600×600 的画面放进 900×300 的控件 ⇒ 横向装得下、纵向装不下 ✓
        // ⚠️ 传 **越界的** 值才是在测"钳" ✗✓（我第一版传了 200 —— 那已经在范围内 ✓，
        //   钳完当然还是 200 ✓，而我却写了 300 ✗：把自己的入参当成了上限 ✓）。
        val (x, y) = clampScreenOffset(900, 300, 600, 600, ScreenFit.ORIGINAL, 500f, 9999f)
        assertEquals(0f, x, "横向 600 < 900 ⇒ 没得滚，必须锁 0 ✗")
        assertEquals(300f, y, "纵向 600 > 300 ⇒ 可滚 300 ✓（越界的 9999 必须钳到这儿）")
        // 顺带把"范围之内不动它"也钉住 ✓（钳是钳，不是归一化 ✗）
        val (x2, y2) = clampScreenOffset(900, 300, 600, 600, ScreenFit.ORIGINAL, 500f, 200f)
        assertEquals(0f, x2)
        assertEquals(200f, y2, "200 本来就在 [0,300] 里 ⇒ 不许动它 ✗")
    }

    /** **[ScreenFit.FIT] 永远装得下** ✓ ⇒ **两个方向都锁 0** ✓（它就是"看得全"那一档 ✓）。 */
    @Test
    fun `FIT档永远锁在0`() {
        for (p in listOf(0f to 0f, 123f to 456f, -78f to 999f)) {
            val (x, y) = clampScreenOffset(300, 300, 600, 600, ScreenFit.FIT, p.first, p.second)
            assertEquals(0f, x, "FIT 装得下 ⇒ 不该有偏移 ✗")
            assertEquals(0f, y)
        }
    }

    /**
     * ⚠️ **尺寸坏掉时回 0，而不是抛异常** ✗✓ ——
     * 帧头没来 / 控件还没测量时会被调到 ✓，**那时候回 0 是安全的** ✓
     *（**和 `ScreenTap` 那道"尺寸坏掉 ⇒ 不发"是同一个保守方向** ✓）。
     */
    @Test
    fun `尺寸坏掉返回0`() {
        for (bad in listOf(
            intArrayOf(0, 300, 600, 600),
            intArrayOf(300, 0, 600, 600),
            intArrayOf(300, 300, 0, 600),
            intArrayOf(300, 300, 600, 0),
            intArrayOf(-1, 300, 600, 600),
        )) {
            val (x, y) = clampScreenOffset(bad[0], bad[1], bad[2], bad[3], ScreenFit.ORIGINAL, 50f, 50f)
            assertEquals(0f, x, "尺寸坏掉（${bad.toList()}）时必须回 0 ✗")
            assertEquals(0f, y)
        }
    }

    /**
     * ⭐⭐ **钳过之后的偏移，坐标换算必须算得出东西** ✓✓ ——
     * 这是把两个函数绑在一起的那条判据 ✓：**只要钳住了，画面上就总有一部分可点** ✓
     *（**否则"滚到底之后反而点不着了"** ✗ —— 那是最荒唐的一种坏法 ✓）。
     */
    @Test
    fun `钳过之后控件内总有点得着的地方`() {
        for (fit in ScreenFit.entries) {
            val (cx, cy) = clampScreenOffset(vw, vh, fw, fh, fit, 500f, 500f)
            // 钳完之后，控件正中必须仍落在画面上 ✓
            val n = ScreenTap.toFrameNormalized(vw, vh, fw, fh, 150f, 150f, fit, cx, cy)
            kotlin.test.assertNotNull(
                n,
                "$fit 钳到 ($cx,$cy) 之后控件正中反而点不着了 ✗ —— 用户会以为彻底坏了",
            )
        }
    }
}
