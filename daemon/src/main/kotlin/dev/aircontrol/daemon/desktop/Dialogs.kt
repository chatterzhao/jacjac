package dev.aircontrol.daemon.desktop

import java.awt.Component
import javax.swing.JOptionPane

/**
 * **统一个"要不要真弹框"的闸** ✗✓（2026-10-03 加 ✓✓ —— 用户点名四次 ✓）。
 *
 * ## 为什么要有它 ✗（用户原话的意思 ✓）
 *
 * > 测试弹窗，点同意，拒绝，或者**不点等超时**什么的。特别后者，
 * > 测试达到目的要进行正确处理，比如**结束进程，不能就一直挂着**。
 * > 其他测试弹窗的也是，达到目的要注意合理收尾。
 * > 比如**新建会话失败弹窗**的测试，达到目的就要合理结束，**不然就卡着了**。
 *
 * ## 实测到的现场（截图拍过 ✓）
 *
 * 跑测试时屏幕上真的开着一个框 ✓：
 * ```
 * ┌─ 新建会话 ─────────────────────────────┐
 * │  ⚠️ 没能建出新会话 ✗                     │
 * │  （tmux 不可用，或者 `new-session` 失败了 ✓）│
 * │                            [ 确定 ]      │
 * └────────────────────────────────────────┘
 * ```
 * 菜单栏写着 `GradleWorkerMain` ✓ ⇒ **是测试弹的** ✗✓。
 *
 * ## 而它的后果正是"卡着了" ✗✓
 *
 * `JOptionPane.showMessageDialog` 是**模态**的 ✓ ⇒ 它**阻塞 EDT** ✗ ⇒
 * 那个测试 JVM **永远不退出** ✗✓ —— 实测挂了 **30 分 36 秒** ✓，
 * 而且**一直占着屏幕上那个框** ✗（用户看得见 ✓）。
 *
 * ## 为什么不是"一处一处去堵" ✗✓
 *
 * 全仓当时有 **31 处**会弹真框 ✓（`SessionPanel` ×5 ／ `AdminWindow` ×3+ ／ `StatusFloater` …）。
 * 一处一处加 `if (testMode)` ✗ ⇒ 必然漏 ✓，而且下次新写的又会忘 ✓
 *（本仓那条：「**同一个问题只能有一份判据** ✗；两份实现必然漂 ✓」✓）。
 * ⇒ 所以就**这一个闸** ✓：**所有**弹框都走它 ✓。
 *
 * ## ⚠️ 还欠的一半（用户那条原则的后半句 ✓）
 *
 * 「**达到目的要合理收尾**」✓ —— 光"测试里不弹"还不够 ✗：
 * 测试若**故意**走弹窗那条路（点同意 ✓／点拒绝 ✓／**不点、等超时** ✓），
 * 那条路自己**必须**在收尾时把窗口/进程收掉 ✓，不能让模态挂着 ✓。
 * ⇒ 见 `docs/` 里那条纪律（下一笔补 ✓）。
 */
internal object Dialogs {

    /** 测试模式 ✓ —— `daemon/build.gradle.kts` 给所有测试 JVM 设的 ✓（一处设 ✓）。 */
    val testMode: Boolean
        get() = System.getProperty("aircontrol.testMode") == "true"

    /**
     * 弹一句提示 ✓；**测试模式下只打日志** ✗✓（不弹 ✓ ⇒ 不阻塞 EDT ✓ ⇒ worker 收得掉 ✓）。
     *
     * @param parent 真跑时的父窗口 ✓（测试模式下用不到 ✓）。
     * @param message 正文 ✓（可以多行 ✓）。
     * @param title 标题 ✓（日志里用它，好认是哪一处 ✓）。
     */
    fun message(
        parent: Component?,
        message: String,
        // ⚠️ **给个默认** ✗✓（2026-10-03 ✓）：`AdminWindow` 那 3 处走的是原来那个
        //   **两参数重载** ✓（只有 parent ＋ message ✓，没有标题 ✓）——
        //   而 `JOptionPane.showMessageDialog` 本来就有这个重载 ✓。
        //   ⇒ 不设默认的话，那 3 处会报 `No value passed for parameter 'title'` ✓（实测撞到 ✓）。
        title: String = "提示",
        kind: Int = JOptionPane.INFORMATION_MESSAGE,
    ) {
        if (testMode) {
            // ⚠️ **只打日志** ✓ —— 而且带上标题 ✓，这样"测试里弹过什么框"在日志里查得到 ✓。
            println("[test] （测试模式：不弹「$title」框 ✓）${message.lineSequence().firstOrNull().orEmpty()}")
            return
        }
        JOptionPane.showMessageDialog(parent, message, title, kind)
    }

    /** 弹一个"要不要" ✓；**测试模式下【默认拒绝】** ✗✓（安全方向 ✓：不假装用户点了同意 ✓）。 */
    fun confirm(parent: Component?, message: String, title: String = "确认"): Boolean {
        if (testMode) {
            println("[test] （测试模式：不弹「$title」确认框 ✓ ⇒ 当【拒绝】✓）${message.lineSequence().firstOrNull().orEmpty()}")
            return false
        }
        return JOptionPane.showConfirmDialog(
            parent, message, title, JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE,
        ) == JOptionPane.OK_OPTION
    }

    /**
     * **多选一** ✓（2026-10-26 加 ✓，给"关窗口 vs 停服务"用 ✓）。
     *
     * 为什么要走这里 ✗：全仓禁止裸 `JOptionPane.showOptionDialog` ✗✓
     * （`scripts/check-no-raw-dialogs.sh` 会拦 ✓），而且测试模式必须**有一个确定答案** ✓
     * （这里取 [defaultIndex] ✓ —— 调用方一律把**安全的那一项**放默认位 ✓：
     * "只关窗口" ✓，绝不默认"停服务" ✗）。
     *
     * @return 选中项下标 ✓；取消/关掉对话框 ⇒ `null` ✓（调用方什么都不做 ✓）
     */
    fun choose(
        parent: Component?,
        message: String? = null,
        title: String,
        options: Array<String>,
        defaultIndex: Int,
    ): Int? {
        if (testMode) {
            println("[test] （测试模式：不弹「$title」多选框 ✓ ⇒ 取默认项 #$defaultIndex ✓）")
            return defaultIndex
        }
        val i = JOptionPane.showOptionDialog(
            parent, message ?: title, title,
            JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
            options, options.getOrElse(defaultIndex) { options.first() },
        )
        return if (i in options.indices) i else null
    }
}
