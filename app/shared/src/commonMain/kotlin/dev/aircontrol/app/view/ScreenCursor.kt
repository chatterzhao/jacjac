package dev.aircontrol.app.view

/**
 * 「光标模式」的状态机：**手指的位移 → 远端光标的归一化位置**。
 *
 * ## 为什么它在共有层 ✗✓
 *
 * 判据是用户 2026-09-30 定下的那条 ✓：**一段代码若不含平台类型，它就不该待在原生视图里** ✓。
 * 这段里没有 `MotionEvent`、没有 `UIGestureRecognizer` ✓ ——
 * 只有"位移进、位置出"的算术 ✓ ⇒ **它就该在 `commonMain`** ✓。
 *
 * ⚠️ **而它原来不在** ✗：Android 把这套算法**内联在 `AirScreenRenderView.onTouchEvent` 里** ✓
 *（`curX/curY` 两个字段 ＋ 三行算式 ✓），**iOS 则完全没有** ✗。
 * ⇒ 这正是"同一件事两个真相"的前夜 ✓ —— **趁 iOS 还没写第二份，先收上来** ✓。
 *
 * ## 它管什么、不管什么 ✓
 *
 * **管** ✓：影子位置 ✓、增益 ✓、单步夹紧 ✓、边界 ✓、变化检测 ✓。
 * **不管** ✗：怎么把手指位移换算成归一化增量（那是视图尺寸的事 ✓，归原生 ✓）、
 * 怎么把位置变成报文（那是 `ScreenInputMessages` ✓）、什么时候发（那是调用方 ✓）。
 *
 * ## ⚠️ 影子位置是【会不准的】，所以我们留了校正口 ✗✓
 *
 * 这份位置是**Client客户端自己推出来的** ✓ —— 它从屏幕正中开始 ✓，此后只按"我发了多少位移"累加 ✓。
 * 而**远端真实光标不一定在那儿** ✗：那台电脑前的人可能刚动过鼠标 ✓、
 * 光标可能撞了屏幕边界 ✓、系统可能加了加速 ✓。
 * ⇒ **一旦两者不一致，"拖动"就会从错误的地方开始** ✗（表现是"一拖光标就飞过去"✗）。
 *
 * **⇒ 所以有两个口子** ✓：
 * - [syncTo]：**拿一个可信的真实位置，把影子拉回去** ✓
 *   （Server服务端回传光标位置时用它 ✓ —— 那是唯一能纠正影子的东西 ✓）；
 * - [reset]：**切换连接／切模式时**把它放回中间 ✓（**别把上一条连接的坐标带过来** ✗）。
 *
 * ## 参数取值的由来 ✓
 *
 * - **增益 1.6** ✓：手机屏比桌面小得多 ✓ —— 1:1 的话**拖半天挪不动** ✗。
 *   这是 Android 上真机试出来的手感值 ✓，**原样保留** ✗（收拢代码**不许顺手改手感** ✗）。
 * - **单步上限 0.25** ✓：正常一次 `ACTION_MOVE` 的位移远小于它 ✓，
 *   而**异常值**（丢帧后一次巨大的 delta ✗、坐标系错乱 ✗）会被它挡住 ✓ ——
 *   没有它，**一次离谱的位移就能把光标甩到屏幕角落** ✗。
 * - 两个数都做成参数 ✓，**测试里可以换掉** ✓。
 */
class ScreenCursor(
    /** 手指位移 → 光标位移的增益。 */
    private val gain: Double = DEFAULT_GAIN,
    /** 单次调用的位移上限（归一化）。挡的是异常值，不是正常手势。 */
    private val maxStep: Double = DEFAULT_MAX_STEP,
) {

    /** 当前的归一化位置（0..1）。 */
    var x: Double = 0.5
        private set

    /** 同上，y。 */
    var y: Double = 0.5
        private set

    /**
     * 按归一化位移推进一步。
     *
     * @param dxNorm / dyNorm **归一化**位移（手指在控件上走了控件宽/高的几分之几 ✓）——
     *        归一化由调用方算 ✓（那要控件尺寸 ✓，是它的事 ✓）。
     * @return **位置真的变了才返回 true** ✓ —— 调用方据此决定要不要发报文 ✓。
     *   ⚠️ 这个判断在**夹紧与边界之后**做 ✓：手指顶在屏幕边缘继续拖时，
     *   位置不变 ⇒ **不该往外发报文** ✓（否则就是一堆没用的流量 ✗）。
     */
    fun drag(dxNorm: Double, dyNorm: Double): Boolean {
        if (!dxNorm.isFinite() || !dyNorm.isFinite()) return false   // NaN/Inf ⇒ 什么都不做 ✓
        val stepX = clampStep(dxNorm * gain)
        val stepY = clampStep(dyNorm * gain)
        val nx = (x + stepX).coerceIn(0.0, 1.0)
        val ny = (y + stepY).coerceIn(0.0, 1.0)
        if (nx == x && ny == y) return false
        x = nx
        y = ny
        return true
    }

    /**
     * **拿一个可信的真实位置校正影子** ✓✓（Server服务端回传光标位置时调它 ✓）。
     *
     * ⚠️ 这里**不加增益、不夹紧** ✗ —— 因为它是**事实**，不是推算 ✓。
     * 只有边界要夹 ✓（防对端给了个越界值 ✓）。
     *
     * @return 位置真的变了才 true ✓（避免"每次回传都当成一次移动"✗）。
     */
    fun syncTo(nx: Double, ny: Double): Boolean {
        if (!nx.isFinite() || !ny.isFinite()) return false
        val cx = nx.coerceIn(0.0, 1.0)
        val cy = ny.coerceIn(0.0, 1.0)
        if (cx == x && cy == y) return false
        x = cx
        y = cy
        return true
    }

    /** 回到屏幕正中 ✓（**换连接、切模式时调** ✓ —— 别把上一条连接的坐标带过来 ✗）。 */
    fun reset() {
        x = 0.5
        y = 0.5
    }

    private fun clampStep(v: Double): Double =
        if (v > maxStep) maxStep else if (v < -maxStep) -maxStep else v

    companion object {
        /** 真机试出来的手感值 ✓（见 KDoc ✓）。 */
        const val DEFAULT_GAIN: Double = 1.6

        /** 单步上限 ✓（见 KDoc ✓）。 */
        const val DEFAULT_MAX_STEP: Double = 0.25
    }
}
