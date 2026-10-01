package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **线格式**：`ScreenFit` 怎么从 Kuikly 传到两端原生视图 ✓✓（2026-09-30 加 ✓）。
 *
 * ## 守的是什么 ✗✓
 *
 * 这条链是 **Kuikly → iOS 的 `hrv_setPropWithKey` → Android 的 `setProp` → `ScreenTap`** ✓ ——
 * **中间隔着两个平台、各有一份"认键"的代码** ✗✓。
 * 而**写歪一个字母的表现是"某一档静默失效"** ✗ —— **没有报错、没有日志** ✓
 *（和本仓吃过好几次的"两套词漂移"是同一类 ✓）。
 *
 * ⇒ 所以规矩是 ✓：**取值只许由 [ScreenFit.wire] 产出，还原只许走 [ScreenFit.fromWire]** ✓，
 * **两端不许自己写字面量** ✗ —— 而这个文件把那条规矩钉成可执行的 ✓。
 */
class ScreenFitWireTest {

    @Test
    fun `往返一致`() {
        for (fit in ScreenFit.entries) {
            assertEquals(fit, ScreenFit.fromWire(fit.wire()), "${fit} 往返之后变了 ✗")
        }
    }

    /** ⚠️ **线格式必须是这几个字** ✗✓ —— 改了它，两端的"认键"就全对不上了 ✓。 */
    @Test
    fun `线格式就是fit和fill`() {
        assertEquals("fit", ScreenFit.FIT.wire())
        assertEquals("fill", ScreenFit.FILL.wire())
    }

    /**
     * ⚠️ **认不出就当 `FIT`** ✓ —— 保守方向 ✓：
     * 老版本页面（不发这个属性）、或者两端哪边写歪了 ✓，**行为都退回"缩到装得下"** ✓
     *（**= 一直以来的行为** ✓），而**不是**莫名其妙变成"铺满" ✗。
     */
    @Test
    fun `认不出就当FIT`() {
        assertEquals(ScreenFit.FIT, ScreenFit.fromWire(""))
        assertEquals(ScreenFit.FIT, ScreenFit.fromWire("FIT"))
        assertEquals(ScreenFit.FIT, ScreenFit.fromWire("nonsense"))
    }

    /** 大小写与空白不该让用户白按一下 ✓。 */
    @Test
    fun `大小写与空白都认`() {
        assertEquals(ScreenFit.FILL, ScreenFit.fromWire("fill"))
        assertEquals(ScreenFit.FILL, ScreenFit.fromWire("FILL"))
        assertEquals(ScreenFit.FILL, ScreenFit.fromWire("  Fill  "))
    }

    /** 每一档都要有线格式 ✓（加了新档却忘了给字符串 ⇒ 它传不过去 ✗）。 */
    @Test
    fun `每一档都有非空线格式`() {
        for (fit in ScreenFit.entries) {
            assertTrue(fit.wire().isNotBlank(), "$fit 没有线格式 —— 它传不到原生视图 ✗")
        }
    }
}
