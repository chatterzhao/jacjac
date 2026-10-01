package dev.aircontrol.daemon.desktop

import java.awt.Component
import java.awt.Dimension
import java.awt.Rectangle
import javax.swing.JPanel
import javax.swing.Scrollable
import javax.swing.SwingConstants

/**
 * ⚠️⚠️ **一个"宽度跟着视口走、高度按内容走"的面板 ✗✓**（2026-10-01 加 ✓）。
 *
 * ## 为什么非有它不可 ✗
 *
 * 用户报的是三句话 ✓：
 * ```
 * ① 滚动无效，只能鼠标去拖滚动条
 * ② 滚不到底
 * ③ 宽度：要么有横向滚动，要么自适应换行
 * ```
 * **⇒ 量出来的数（`LayoutDump` ✓）是这些** ✗✓：
 * ```
 * 外层 JScrollPane  视口 783x788   view 783x788   view 的 pref=783x874
 *                                     ↑ 差 86 点 ⇒ 底部【永远滚不到】✗
 * 内层 cardScroll   视口 751 宽
 *   ↳ cardPanel 的 min = 789 宽        ↑ 比视口还大 38 ⇒ 右边【被切】✗
 *       JTabbedPane  min=640x305，摆在 x=136 ⇒ 136+640=776 > 751 ✗✓【就是它】
 * ```
 * **⇒ 两个病根，一个药 ✓**：**`JViewport` 对"不是 `Scrollable` 的 view"只会
 * 把尺寸取成 `max(首选, 视口)` ✗** ——
 * 于是 ① 内容**装了但没人重新量** ⇒ 停在旧尺寸 ✗；
 * ② 首选**宽**一旦大于视口 ⇒ 直接切掉 ✗（横向条又设成了 `NEVER` ✗ ⇒ 连滚都滚不到 ✗）。
 *
 * **⇒ 官方给的正解就是这个接口 ✓**：view 实现 [Scrollable] ✓，
 * 让**宽度跟随视口** ✓（[trackWidth] ✓）、**高度仍按内容** ✓（⇒ 竖向滚动才有意义 ✓）。
 *
 * ## 为什么选"自适应"而不是"给一条横向滚动条" ✗✓
 *
 * 用户给了两个选项 ✓（"要么有横向滚动，要么自适应换行" ✓）——
 * **选自适应 ✓**，和本文件顶上那段老注释（`AdminWindow` :1074 ✓）同一个理由 ✓：
 * **横着滚的窗口极难用 ✓，而且它会【掩盖】布局本身的 bug ✗**
 *（宽了就有条，谁也不会去查"为什么宽了" ✓）。
 */
internal class ScrollablePanel(
    private val trackWidth: Boolean,
    private val trackHeight: Boolean = false,
) : JPanel(), Scrollable {

    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize

    /** 一格滚多少 ✓ —— 用 16 点（和 `AdminWindow` 给滚动条设的 `unitIncrement` 对齐 ✓）。 */
    override fun getScrollableUnitIncrement(r: Rectangle, orientation: Int, direction: Int): Int = 16

    /** 一屏滚多少 ✓ —— 直接翻一屏 ✓（比"一格一格"好按 ✓）。 */
    override fun getScrollableBlockIncrement(r: Rectangle, orientation: Int, direction: Int): Int =
        if (orientation == SwingConstants.VERTICAL) r.height else r.width

    /**
     * ⚠️ **就是这一句在治"宽度"** ✓✓ —— 返回 true ⇒
     * **`JViewport` 把 view 的宽度【钉死成视口宽 ✓】** ⇒ **横向永远不溢出 ✓**，
     * 内容自己换行 ✓（用户要的那条 ✓）。
     */
    override fun getScrollableTracksViewportWidth(): Boolean = trackWidth

    /**
     * ⚠️ **这里必须是 false** ✓✓ —— 返回 true 就成了"高度也钉死" ✓ ⇒
     * **内容比视口高时会被压扁 ✗、滚动条永远不出现 ✗**（那正是我们【要修】的那个病 ✓）。
     */
    override fun getScrollableTracksViewportHeight(): Boolean = trackHeight
}
