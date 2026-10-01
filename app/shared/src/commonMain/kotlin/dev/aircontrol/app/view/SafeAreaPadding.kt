package dev.aircontrol.app.view

/**
 * ⭐ **全屏浮层该怎么让开系统界面** ✓✓（2026-10-01 建 ✓）。
 *
 * ## 为什么要有这个文件 ✗✓
 *
 * Kuikly 的 `pagerData.safeAreaInsets` ＝ 「被系统界面（状态栏、灵动岛、底部 Home 指示条）
 * 遮挡的视图区域」✓（官方 `DevGuide/page-data.md:68` ✓）。**iOS 上实测 top=62、bottom=34** ✓。
 *
 * ⚠️⚠️ **本仓原来【只在一处】用了它** ✗✓ —— **根容器的 padding** ✓。
 * 而**浮层是另一层** ✗：`absolutePosition(0f, 0f)` ⇒ **它们从屏幕最顶上开始画** ✓
 * ⇒ **内容压在状态栏／灵动岛下面** ✗。
 *
 * **实测铁证** ✓（2026-10-01 ✓，走查测试第 3 站 ✓）：打开「设置」浮层，
 * **App 自己的「设置」和系统时钟「01:21」挤在同一行** ✓，
 * **右上角的「关闭」被切得只剩一个「闭」** ✓（⚠️ 这一点我在首屏上**看错过一次** ✗✓ ——
 * **但它在浮层上确实是真的** ✓，**而且这次是在代码里找到那一行的** ✓）。
 *
 * ## ⚠️ 哪些浮层【要】改，哪些【不用】✗✓
 *
 * 本仓有 8 个 `absolutePosition(0f, 0f)` 的浮层 ✓，**但不是每个都需要** ✓：
 *   · **居中弹窗**（`alignItemsCenter` ＋ `justifyContentCenter` ✓）⇒ **内容在屏幕中间 ✓，
 *     状态栏碰不到 ⇒ 【不用改】** ✗（**改了反而会让居中偏移** ✗）；
 *   · **内容贴顶的**（标题行、右上角按钮 ✓）⇒ **必须改** ✓。
 * ⇒ **判据是"内容会不会画到顶上"** ✓，**不是"是不是浮层"** ✗。
 *
 * ## 用法
 *
 * ```kotlin
 * val ins = pagerData.safeAreaInsets
 * attr {
 *     absolutePosition(0f, 0f)
 *     size(pageW, pageH)
 *     // 原来是 padding(12f) ⇒ 现在四面各加安全区 ✓
 *     padding(top = 12f + ins.top, left = 12f + ins.left,
 *             bottom = 12f + ins.bottom, right = 12f + ins.right)
 * }
 * ```
 *
 * 判据：`SafeAreaPaddingTest` ✓（纯函数 ✓，两端共用 ✓ —— **这段不含 UIKit/Android View ✓，
 * 所以它就该待在 commonMain ✓，这正是那条架构判据** ✓）。
 */
object SafeAreaPadding {

    /**
     * **四面各加安全区** ✓（最常见：一个带 `padding` 的全屏浮层 ✓）。
     */
    fun around(
        base: Float,
        top: Float,
        left: Float,
        bottom: Float,
        right: Float,
    ): FloatArray = floatArrayOf(
        base + top,
        base + left,
        base + bottom,
        base + right,
    )

    /**
     * **只有顶部要小心**的场合 ✓（比如右上角一个按钮，只关心"别压到状态栏" ✓）。
     *
     * ⚠️ **左右也要加** ✗✓ —— **横屏时灵动岛/刘海在侧边** ✓，
     * **只加 top 在竖屏看着对、横屏就压住了** ✗（**iPad 四方向都支持** ✓，这条真会撞上 ✓）。
     */
    fun topmost(
        marginTop: Float,
        marginLeft: Float,
        top: Float,
        left: Float,
        right: Float,
    ): FloatArray = floatArrayOf(
        marginTop + top,
        marginLeft + left,
        // 右边距 = 原来的左边距 ＋ 右侧安全区 ✓（用左边那个当基准，保持视觉对称 ✓）。
        marginLeft + right,
    )

    /**
     * **底部**同理 ✓（Home 指示条 ✓）—— 单独列出来是因为**只有贴底的元素才需要** ✓。
     */
    fun bottomInset(base: Float, bottom: Float): Float = base + bottom
}
