package dev.aircontrol.app.screen

/**
 * 「松手这一下算什么」—— **纯判定，两个Client客户端共用** ✓✓（2026-10-25 加 ✓）。
 *
 * ## 为什么要有它 ✗✓
 *
 * 右键一直没做 ✗：Server服务端**早就支持** `button:"right"` 了 ✓
 *（`ScreenControlHandler` 里解析 ✓、macOS/Windows 的 `HostInput` 都注入 ✓），
 * 而两个Client客户端**只有左键** ✗ —— 用户打开桌面应用后**叫不出右键菜单** ✓，
 * 而这正是"从手机用电脑"绕不过去的一下 ✓（见应用意图：用户可能用它操作 PC 桌面应用 ✓）。
 *
 * 手势取的是**长按后松手、且没拖动** ✓：
 * - **长按后拖** 已经被"拖拽"占着（`down`/`move`/`up` ✓），不能抢 ✗；
 * - **点一下** 是左键 ✓；
 * - 剩下"按住了但没动"就是右键 ✓ —— 这条在 Windows 触控板/远程桌面里也是通行做法 ✓。
 *
 * ## 为什么判定在共有层 ✗✓
 *
 * 两个平台的**事件来源完全不同** ✓（Android：`Runnable` 计时 ＋ `MotionEvent` ✓；
 * iOS：`UILongPressGestureRecognizer` ✓），但**"松手该发什么"是同一句话** ✓。
 * 两边各写一遍的话，改一处忘一处 ⇒ "同一个手势、两端不同结果" ✗ —— 本仓吃过太多次 ✓。
 *
 * ⚠️ 这里**不含毫秒计时器、不含触摸类型** ✓ —— 只收"按了多久、动了多少" ✓，
 * 计时与取点仍归原生 ✓（见 [ScreenCursor] 的同一条判据 ✓）。
 */
object ScreenClickRule {

    /**
     * 长按多久算"按住"（毫秒）✓。
     *
     * **500ms 不是随手取的** ✗：它是 Android `ViewConfiguration.getLongPressTimeout()` 的默认值 ✓，
     * 也是 iOS `UILongPressGestureRecognizer.minimumPressDuration` 的默认值 ✓ ——
     * 用户对"按住"的手感来自系统本身 ✓，我们跟着它 ✓（改这里前先看两端是不是还一致 ✓）。
     */
    const val LONG_PRESS_MS: Long = 500L

    /** 松手这一下的含义 ✓。 */
    enum class Release {
        /** 什么都不发 ✓（拖动过 —— 那是在移光标/滚动/拖拽，不是点击 ✗）。 */
        NONE,

        /** 左键 ✓。 */
        LEFT,

        /** 右键（长按没动）✓。 */
        RIGHT,
    }

    /**
     * **光标模式**的一次"按下-松手"算什么 ✓。
     *
     * 光标模式下没有"拖拽"（单指拖 = 移光标 ✓、双指拖 = 滚动 ✓）⇒ 按下-松手只有三种结果：
     * 没动且够久 ⇒ 右键 ✓；没动且短 ⇒ 左键 ✓；动过 ⇒ 什么都不发 ✓✓。
     *
     * ⚠️ **"动过就什么都不发"是这次顺手修的** ✗✓（2026-10-25 ✓）：
     * 原来光标模式 `ACTION_UP` **无条件**发左键 ✓ —— 于是"拖光标 → 松手"会在光标落点
     * **多出一次左键** ✗（用户以为只是挪了光标，桌面上却点了一下 ✓）。
     *
     * @param pressMs 按下到松手的毫秒数（负数按 0 处理 ✓）。
     * @param movedPx 手指离按下点的距离（**不是**光标走的距离 ✓ —— 我们要的是"手指有没有动" ✓）。
     * @param slopPx 允许的抖动（Android：`touchSlop*2` ✓；iOS：10pt ✓）。
     */
    fun release(pressMs: Long, movedPx: Double, slopPx: Double): Release {
        if (!movedPx.isFinite() || !slopPx.isFinite() || slopPx < 0) return Release.NONE
        if (movedPx > slopPx) return Release.NONE
        return if (pressMs >= LONG_PRESS_MS) Release.RIGHT else Release.LEFT
    }

    /**
     * **长按已经生效之后**，松手这一下是不是右键 ✓（触摸模式 ✓，也供 ObjC 直接调 ✓）。
     *
     * ⚠️ 别把它写成"按了多久" ✗：到这一步**计时已经做完了** ✓
     *（Android 的 `startDrag` 已触发 / iOS 的长按识别器已 `.began` ✓）——
     * 剩下的唯一判据是**有没有拖动过** ✓。拖过 ⇒ 那是拖拽（`down`/`move`/`up`）✓，不是右键 ✗。
     *
     * @param dragged 这一次长按**有没有真的拖出过位移**（不是"手指抖了一下"✓）。
     */
    fun longPressReleaseIsRightClick(dragged: Boolean): Boolean = !dragged
}
