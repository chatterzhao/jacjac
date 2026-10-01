package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「光标模式」状态机：位移进、位置出。
 *
 * ## 为什么这些用例值钱 ✗✓
 *
 * 这一类的错**在截图上完全看不出来** ✓ —— "拖动时光标飞过去了"✗ 与
 * "增益大了点"✗ 长得一模一样 ✓；而且**它要真在桌面上拖才知道** ✓。
 * 所以把算术抽成纯类，在这里把边界钉死 ✓（和 `ScreenTapTest` 同一个理由 ✓）。
 *
 * ⚠️ 反过来说 ✓：**这些用例证明不了"手感好"** ✗ —— 那只在真机上知道 ✓。
 * 它们钉的是**不该发生的事**：越界 ✓、NaN ✓、顶边还发报文 ✗、校正时又加了一次增益 ✗。
 */
class ScreenCursorTest {

    @Test
    fun 初始在正中() {
        val c = ScreenCursor()
        assertEquals(0.5, c.x)
        assertEquals(0.5, c.y)
    }

    @Test
    fun 增益生效_向右下拖会往右下走() {
        val c = ScreenCursor(gain = 2.0, maxStep = 1.0)
        assertTrue(c.drag(0.1, 0.05))
        assertEquals(0.7, c.x, 1e-9)     // 0.5 + 0.1*2
        assertEquals(0.6, c.y, 1e-9)     // 0.5 + 0.05*2
    }

    /**
     * ⚠️ **单步夹紧**：一次巨大位移不能把光标甩到角落 ✗。
     *
     * 这是"丢帧之后一次巨大的 delta"那条路的守门人 ✓ ——
     * 没有它，表现就是**手指一动、远端光标直接贴边** ✗。
     */
    @Test
    fun 单步夹紧_巨大位移只走一步上限() {
        val c = ScreenCursor(gain = 1.0, maxStep = 0.25)
        assertTrue(c.drag(99.0, -99.0))
        assertEquals(0.75, c.x, 1e-9)    // 0.5 + 0.25（不是 99）
        assertEquals(0.25, c.y, 1e-9)    // 0.5 - 0.25
    }

    @Test
    fun 边界_推不出_0到1_之外() {
        val c = ScreenCursor(gain = 1.0, maxStep = 1.0)
        repeat(10) { c.drag(1.0, 1.0) }
        assertEquals(1.0, c.x)
        assertEquals(1.0, c.y)
        repeat(30) { c.drag(-1.0, -1.0) }
        assertEquals(0.0, c.x)
        assertEquals(0.0, c.y)
    }

    /**
     * ⚠️ **顶在边上继续拖 ⇒ 位置不变 ⇒ 返回 false** ✓（调用方据此不发报文 ✓）。
     *
     * 这条挡的是**无谓流量** ✗ —— 手指贴着屏幕边缘不动，却一直往外发"移动到同一点" ✓。
     */
    @Test
    fun 顶边再拖_返回false不发报文() {
        val c = ScreenCursor(gain = 1.0, maxStep = 1.0)
        repeat(5) { c.drag(1.0, 1.0) }          // 先推到 (1,1)
        assertEquals(1.0, c.x)
        assertFalse(c.drag(0.5, 0.5), "已经在右上角了，再往右上拖不该算变化 ✗")
    }

    @Test
    fun 零位移_返回false() {
        val c = ScreenCursor()
        assertFalse(c.drag(0.0, 0.0))
    }

    /**
     * ⚠️ **NaN / Inf 一律不动** ✗✓ ——
     * 坐标系坏掉时最容易算出这种值 ✓，而**放它进去，影子就永久变 NaN** ✗
     *（之后 `coerceIn` 也救不回来 ✓ —— 那时位置永远回不到正常 ✓）。
     */
    @Test
    fun 非有限值_一律不动且不污染位置() {
        val c = ScreenCursor()
        assertFalse(c.drag(Double.NaN, 0.1))
        assertFalse(c.drag(0.1, Double.POSITIVE_INFINITY))
        assertEquals(0.5, c.x)
        assertEquals(0.5, c.y)
    }

    /**
     * ⭐ **校正口**：拿真实位置拉回影子 ✓ —— **它不加增益、也不夹紧** ✗（它是事实 ✓）。
     */
    @Test
    fun 校正_按字面接受且不加增益() {
        val c = ScreenCursor(gain = 10.0, maxStep = 0.01)
        assertTrue(c.syncTo(0.9, 0.2))
        assertEquals(0.9, c.x, 1e-9)     // 不是 0.5 + 0.4*10 ✗，也不是被 0.01 夹住 ✗
        assertEquals(0.2, c.y, 1e-9)
    }

    @Test
    fun 校正_越界的真实值仍被夹到0到1() {
        val c = ScreenCursor()
        assertTrue(c.syncTo(1.5, -2.0))
        assertEquals(1.0, c.x)
        assertEquals(0.0, c.y)
    }

    @Test
    fun 校正_同一位置返回false() {
        val c = ScreenCursor()
        assertFalse(c.syncTo(0.5, 0.5), "本来就在正中，回传同一个点不该算变化 ✗")
    }

    @Test
    fun reset_回到正中() {
        val c = ScreenCursor(gain = 1.0, maxStep = 1.0)
        c.drag(0.3, 0.3)
        c.reset()
        assertEquals(0.5, c.x)
        assertEquals(0.5, c.y)
    }

    /**
     * ⚠️ **没有幽灵位移** ✗✓：一路推过去、再原路推回来，应当**精确回到起点** ✓。
     *
     * 这条挡的是"每步都四舍五入/夹一次"造成的**累积漂移** ✗ ——
     * 那种错的表现是"拖几下之后光标和手指对不上了" ✓，而且**很难当场看出来** ✗。
     */
    @Test
    fun 来回推_应当精确回到起点() {
        val c = ScreenCursor(gain = 1.0, maxStep = 1.0)
        repeat(4) { c.drag(0.1, 0.1) }
        repeat(4) { c.drag(-0.1, -0.1) }
        assertEquals(0.5, c.x, 1e-9)
        assertEquals(0.5, c.y, 1e-9)
    }
}
