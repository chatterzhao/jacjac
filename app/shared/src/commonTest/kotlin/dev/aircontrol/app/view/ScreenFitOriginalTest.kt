package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * **第三档：原始尺寸（1:1）＋ 滚动** ✓✓（2026-09-30 加 ✓）。
 *
 * ## 守的是什么 ✗✓
 *
 * [ScreenFit.FIT] **看得全、但边角点不着** ✓；[ScreenFit.FILL] **点得着、但看不全** ✓ ——
 * **两档各缺一半** ✓。第三档**一个像素都不缩** ✓（画面清楚、字是原始大小 ✓），
 * 代价是**只看得见一部分** ✓ ⇒ **靠滚动找** ✓。
 *
 * ⚠️ **而"滚动"必须进坐标换算** ✗✓ —— 不缩放时画面通常**比控件大** ✓，
 * 一滚，画面锚点就移了 ✓ ⇒ **不减掉偏移，点哪儿都偏** ✓。
 * 这个文件把那条规矩钉死 ✓。
 */
class ScreenFitOriginalTest {

    /** 控件 300×300 看一个 600×600 的远端 ✓（**原始尺寸下画面是控件的 4 倍大** ✓）。 */
    private val vw = 300
    private val vh = 300
    private val fw = 600
    private val fh = 600

    @Test
    fun `原始尺寸_一个像素都不缩`() {
        // 不滚时画面居中 ⇒ 左上角在 (-150,-150) ✓ ⇒ 控件左上角对应画面里的 (150,150) ⇒ 归一化 0.25
        val n = ScreenTap.toFrameNormalized(vw, vh, fw, fh, 0f, 0f, ScreenFit.ORIGINAL)
        assertNotNull(n, "原始尺寸下控件左上角一定落在画面上 ✗")
        assertEquals(0.25, n.first, 1e-9)
        assertEquals(0.25, n.second, 1e-9)
    }

    @Test
    fun `原始尺寸_控件正中对应画面正中`() {
        val n = ScreenTap.toFrameNormalized(vw, vh, fw, fh, 150f, 150f, ScreenFit.ORIGINAL)
        assertNotNull(n)
        assertEquals(0.5, n.first, 1e-9)
        assertEquals(0.5, n.second, 1e-9)
    }

    /** ⭐ **滚了就要跟着移** ✓✓ —— 这条就是这个类存在的理由 ✓。 */
    @Test
    fun `原始尺寸_滚一段_同一个触点对应到画面的另一处`() {
        // 往右滚 100 ⇒ 画面整体左移 100 ⇒ 同一个触点落在画面里【更靠右】的地方 ✓
        val before = ScreenTap.toFrameNormalized(vw, vh, fw, fh, 150f, 150f, ScreenFit.ORIGINAL, offX = 0f)
        val after = ScreenTap.toFrameNormalized(vw, vh, fw, fh, 150f, 150f, ScreenFit.ORIGINAL, offX = 100f)
        assertNotNull(before); assertNotNull(after)
        assertEquals(0.5, before.first, 1e-9)
        // ⚠️ 容差 1e-5 而不是 1e-9 ✗✓：算法里走的是 Float（原生那边就是 float ✓），
        //   实测差约 2e-8 ✓ —— 用 1e-9 会把"精度正常"报成失败 ✗。
        assertEquals(0.5 + 100.0 / 600.0, after.first, 1e-5)
        assertEquals(0.5, after.second, 1e-9, "只滚了横向，纵向不该变 ✗")
    }

    /**
     * ⚠️ **原始尺寸【不是】FILL** ✗✓ —— 画面比控件大时，
     * **滚到边角之后控件上仍有一块落在画面外** ✓ ⇒ 那里必须返回 null ✓
     *（**"点不着"在这档里是诚实的** ✓ —— 那一块确实没有画面 ✓）。
     */
    @Test
    fun `原始尺寸_画面外仍然返回null`() {
        // ⚠️ **先把几何算清楚** ✗✓（我第一次就写错了 ✓）：
        //   控件 300、画面 600 ⇒ `left = (300-600)/2 - offX = -150 - offX` ✓
        //   ⇒ 画面占 x ∈ [left, left+600] ✓
        // 要让它**不含**触点 299 ✓ ⇒ 需要 `left + 600 < 299` ⇒ `offX > 451` ✓ ⇒ 取 500 ✓：
        //   `left = -650` ⇒ 画面占 x ∈ [-650, -50] ⇒ **299 在外面** ✓
        assertNull(
            ScreenTap.toFrameNormalized(vw, vh, fw, fh, 299f, 299f, ScreenFit.ORIGINAL, offX = 500f),
            "画面 [left, left+600] 已经整个跑到触点左边了，这里必须是 null ✗",
        )
        // 反过来：**只滚一点点时它在里面** ✓（证明上一条不是因为"这档永远返回 null" ✗）
        assertNotNull(
            ScreenTap.toFrameNormalized(vw, vh, fw, fh, 299f, 299f, ScreenFit.ORIGINAL, offX = 100f),
            "offX=100 ⇒ 画面占 x ∈ [-250, 350]，299 在里面 ✓ —— 它不该是 null ✗",
        )
    }

    /** ⚠️ **偏移默认 0 ⇒ 与加它之前逐位相同** ✓（老调用方靠这条 ✓）。 */
    @Test
    fun `不传偏移时与之前逐位相同`() {
        for (fit in ScreenFit.entries) {
            for (p in listOf(0f to 0f, 150f to 150f, 299f to 299f)) {
                assertEquals(
                    ScreenTap.toFrameNormalized(vw, vh, fw, fh, p.first, p.second, fit),
                    ScreenTap.toFrameNormalized(vw, vh, fw, fh, p.first, p.second, fit, 0f, 0f),
                    "$fit 在 (${p.first},${p.second}) 不传偏移时行为变了 ✗",
                )
            }
        }
    }

    /** 线格式往返：加了新档却忘了给字符串 ⇒ 它传不到两端 ✗。 */
    @Test
    fun `三档都能往返`() {
        for (fit in ScreenFit.entries) {
            assertEquals(fit, ScreenFit.fromWire(fit.wire()), "$fit 往返之后变了 ✗")
        }
        assertEquals("original", ScreenFit.ORIGINAL.wire())
        assertEquals(ScreenFit.ORIGINAL, ScreenFit.fromWire("original"))
    }
}
