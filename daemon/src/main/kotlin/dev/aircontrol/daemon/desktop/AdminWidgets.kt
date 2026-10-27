package dev.aircontrol.daemon.desktop

// ⚠️ **这个文件是从 `AdminWindow.kt` 的 `build()` 里抽出来的**（2026-10-05）。
//
// 起因（用户原话）：「这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计」
//
// ⚠️ 函数体是**原封不动的那一块**，只做了整体缩进平移（类成员 → 顶层）。
// ⚠️ 两处改动，都不涉及逻辑：
//   ① `AdminWindow` 里的 `LOG_TAIL_LINES` 从 `private` 放开成 `internal`（跨文件要可见）；
//   ② 代码里引用它要写全名 `AdminWindow.LOG_TAIL_LINES`（它在 `object AdminWindow` 里，不是顶层）。
//
// ★ 为什么搬到**另一个文件**而不是只抽成同类的私有方法：
//   同文件里抽方法，文件只会**变长**（新函数的 KDoc ＋ 外壳 ≳ 搬走的那几行）；
//   而这条目标判的是**文件行数**，所以只有跨文件才真的动那个数。

import dev.aircontrol.daemon.PairingGate
import javax.swing.JFrame
import javax.swing.JButton
import java.awt.BorderLayout
import java.awt.Color
import java.awt.GridLayout
import javax.swing.JLabel
import javax.swing.JPanel
import java.awt.Font
import javax.swing.JTextArea


/**
 * 建运行日志那个文本框。
 *
 * 从 `build()` 里搬出来的（2026-10-05）—— 它是一块**零外部引用**的构造：
 * 只用到 `LOG_TAIL_LINES` 和字体常量，所以搬它不需要动任何别的东西。
 *
 * ⚠️ 里面那几行是**原样**的（含注释）；这不是重写，是搬家。
 */
internal fun buildLogArea(): JTextArea {
    return JTextArea(AdminWindow.LOG_TAIL_LINES, 46).apply {
        isEditable = false
        // 11 → **12** ✓：原来那号字在 Retina 上小得费眼 ✓（用户说丑 ✓，小字是原因之一 ✓）
        font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        // ⚠️ **日志也要换行** ✓✓（2026-09-25 改，用户实测反馈 ✓）：
        // Server服务端那些日志行很长（`/screen attach … 采集=… 编码=… 画质=…` ✓）✗ →
        // 不换行就**只能横着滚** ✓，等于看不见后半句 ✓。日志本来就是给人扫的 ✓，换行更好读 ✓。
        lineWrap = true
        wrapStyleWord = true
        // ⚠️⚠️ **行数就是 `LOG_TAIL_LINES`** ✗✓（2026-10-01 改 ✓）：
        // `JTextArea` 的首选高**只看构造函数给的 `rows`** ✗（跟当前文字多少行无关 ✓）——
        // 所以原来写 8 行、而实际塞 14 行 ✗ ⇒ 多出来的 6 行**看不见** ✗
        //（以前靠外层 `logScroll` 兜着 ✓，现在外层没有了 ✓ ⇒ 必须自己撑够 ✓）。
        rows = AdminWindow.LOG_TAIL_LINES
    }
}

/**
 * 窗口底部那一行：关闭说明（`hint`）。
 *
 * 从 `build()` 里搬出来的（2026-10-05）。原来是这一整段：
 * 一条 `JLabel`（带 HTML 宽度约束，见里面那条注释）＋ 一个只装它的一格 `south` 面板。
 *
 * 外部引用只有 `root` 一个，而 `hint` / `south` 都死在这段里面 —— 所以它是纯搬家。
 */
internal fun buildSouthHint(root: java.awt.Container) {
    // ⚠️ **HTML 标签必须给宽度约束才会换行** ✓✓（2026-09-25 改，用户实测反馈 ✓：
    // "怎么不会自动换行，也没有格式化" ✓）—— 不给宽度时 Swing 按"整句一行"算**首选宽度** ✗，
    // 于是它要么把窗口撑宽 ✓、要么横着被切掉 ✓，永远不会自己折行 ✓。
    // 这个 520 是**正文的阅读宽度** ✓（窗口再宽也不跟着变长 ✓，这正是我们要的 ✓）。
    val hint = JLabel(
        "<html><body style='width:520px'>关闭这个窗口时会问一句：" +
            "<b>一起退出服务进程</b>，还是<b>只关这个窗口</b>（可记住）</body></html>",
    )
    hint.foreground = Color.GRAY
    hint.font = hint.font.deriveFont(12f)

    // ⚠️ **`south` 从 3 行减到 2 行** ✓（2026-09-30 ✓）：操作按钮搬去上面了 ✓，
    // 这里只剩**权限区 ＋ 关闭说明** ✓ —— 它们本来就该在一起 ✓（都是"关于这台机器"的事 ✓）。
    // ⚠️⚠️ **权限区从底部挪到顶上** ✗✓（2026-10-01 改，**用户点名** ✓）。
    //
    // 用户原话 ✓：
    // > **「底部的权限应该自动到顶部与运行状态放一块，因为权限直接影响运行状态」**
    //
    // **他对** ✓ —— 这两件事**本来就是一件事的两面** ✓：
    // 「服务运行中」和「录屏／辅助功能有没有给」✓ ——
    // **权限没给 ⇒ 服务虽然跑着、屏幕和输入却是废的** ✗。
    // ⇒ **把它放在"底部最后一行"** ✗（**用户得滚到底才看得见** ✓）
    //   **等于把"为什么不能控制"和"服务在不在跑"隔了整整一屏** ✗✓。
    //
    // ⚠️ **现在 `top` 是四行** ✓（状态/按钮 ✓、细节 ✓、连接码 ✓、**权限** ✓）——
    // 而 `top` 原本用 `GridLayout(3, 1, 0, 6)` ✗ ⇒ **得改成 4 行** ✓（见上面那行 ✓）。
    // ⚠️ **`hint`（关闭说明）留在底部** ✓ —— 它**不是"影响运行状态"的东西** ✗，
    //   而是"关窗口时会发生什么" ✓ ⇒ **留在最后一行才对** ✓（**离那个动作最近** ✓）。
    val south = JPanel(GridLayout(1, 1, 0, 6))
    south.add(hint)
    root.add(south, BorderLayout.SOUTH)
}

// ⚠️ 从 `AdminWindow.build()` 里搬出来的（2026-10-05）。
// 它是【零捕获】的局部函数（只用自己的参数 + 全限定名）⇒ 搬出来调用点一个字不用改。

/** 复制到剪贴板 ✓（失败不吭声也别崩 ✗ —— 复制不了总比窗口崩了强 ✓）。 */
internal fun copyToClipboard(text: String, button: JButton) {
    val ok = runCatching {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(
            java.awt.datatransfer.StringSelection(text), null,
        )
    }.isSuccess
    // 回显一下 ✓（不然用户不知道按没按上 ✓）；一秒后还原 ✓
    val was = button.text
    button.text = if (ok) "已复制" else "复制失败"
    javax.swing.Timer(1200) { button.text = was }.apply { isRepeats = false }.start()
}

// ⚠️ 从 `AdminWindow.build()` 里搬出来的（2026-10-05）。
// 它是【零捕获】的局部函数（只用自己的参数 + 全限定名）⇒ 搬出来调用点一个字不用改。

/** 普通次按钮：和 `dangerButton` 同尺寸，但**不抢眼**（用于「重新检测」这种安全动作）。 */
internal fun neutralButton(text: String, onClick: () -> Unit): JButton = JButton(text).apply {
    font = font.deriveFont(11f)
    margin = java.awt.Insets(3, 10, 3, 10)
    addActionListener { onClick() }
}

/**
 * **红底白字的按钮** ✓✓（用户要求 ✓）—— 用在**缺权限时**那两颗上 ✓：
 * 它们是"要你现在去做点什么"，所以在整片灰底里必须**一眼能找到** ✓。
 *
 * ⚠️ 在 macOS 上直接 `background = 红` **不生效** ✗✓ —— Aqua 外观的 ButtonUI
 * 会**忽略** background ✓（画的是系统样式 ✓）。要让它生效，得把 UI 换成
 * `BasicButtonUI` ✓ —— 这是 Swing 里的老办法 ✓，换完 background/foreground 才作数 ✓。
 * ⚠️ 所以**别把它用在普通按钮上** ✗：绕开系统样式是有代价的（hover/按下态本来由系统画 ✓），
 * 只在这两处"缺权限"的号召性按钮上用 ✓。
 */
internal fun dangerButton(text: String, onClick: () -> Unit): JButton = JButton(text).apply {
    ui = javax.swing.plaf.basic.BasicButtonUI()
    background = java.awt.Color(0xD9, 0x36, 0x36)
    foreground = java.awt.Color.WHITE
    isOpaque = true
    isContentAreaFilled = true
    isBorderPainted = false
    isFocusPainted = false
    font = font.deriveFont(Font.BOLD, 11f)
    margin = java.awt.Insets(3, 10, 3, 10)
    addActionListener { onClick() }
}

// ⚠️ 从 `AdminWindow.build()` 里搬出来的（2026-10-05）。
// 它是【叶子】局部函数（不调别的局部函数），只捕获 1 个局部（frame）⇒ 当参数传即可，
// 不需要把它提升成字段。

/** 打开某个设置页 ✓ —— **必须走 `/usr/bin/open`** ✓✓（`Desktop.browse` 在 macOS 上会弹
 *  AppleScript 授权框并静默失效 ✗，这个坑项目踩过 ✓）。 */
internal fun openSettings(frame: JFrame, url: String?) {
    if (url.isNullOrBlank()) {
        Dialogs.message(frame, "Server服务端没给这一页的地址（这个平台可能没有这一页）")
        return
    }
    runCatching { ProcessBuilder("/usr/bin/open", url).start() }
        .onFailure { Dialogs.message(frame, "打不开设置页：${it.message}") }
}

// ⚠️ 从 `AdminWindow.build()` 里搬出来的（2026-10-05）。
// 它是【叶子】局部函数。捕获两个【只读】的（frame、home ⇒ 当参数传），
// 而它写的那个 AdminWindow.approvalDialogUp 已经提升成 AdminWindow 的字段。

/// 有待批的连接请求就弹一个**显眼的模态框** ✓（本窗口能到前台 ✓）。
///
/// ⚠️ **四个细节** ✗✓（第 4 条是 2026-10-03 加的 ✓）：
/// · **看得见** ✓ —— 它一出现就摆在最前 ✓，用户不会以为"没什么事" ✓；
/// · **"关掉框" = 拒绝** ✗✓ —— "没看见"绝不能被当成"同意" ✓（与 `PairingGate` 那边同一条规矩 ✓）；
///   ⚠️ 2026-10-03 ✓：这个框**改成非模态**了 ✓（为了能被外面收掉 ✓，见第 4 条 ✓）⇒
///   "关掉框"现在落在 **`PairingGate` 那 60 秒超时**上 ✓：不点 ⇒ 超时 ⇒ 拒绝 ✓ ——
///   **语义没变**（没看见 ≠ 同意 ✓），只是不再当场写 `n` ✓；
/// · **答完把标记删掉** ✓ —— 否则 `refresh` 每 1.2 秒会再弹一次 ✓，用户会被框淹掉 ✓；
/// · **决定从别的路来了 ⇒ 框自己收掉** ✓✓（用户点名 ✓）：
///   `<home>/approve` 出现（而**不是**这个框写的 ✓）或 pending 标记消失 ⇒ 一个独立线程
///   `dispose()` 它 ✓；⚠️ 那个线程**只**在"用户真点了"时才写 `approve` ✓
///   （被别人答过 ⇒ **什么都不写** ✓，免得用一个"没点"的结果盖掉那个真决定 ✓）。
///   ⚠️⚠️ **绝不能在 EDT 上等** ✗✓ —— 第一版用 `clicked.await()` 等用户点 ✓，
///   而这个函数是**同步** `refresh()` 调的 ✓ ⇒ 界面线程停止呼吸 ⇒ **框弹出来一片空白** ✓
///   （真机截图两次都是空白 ✓）。现在"**弹完立刻返回**" ✓，等与收尾全在那个线程里 ✓。
internal fun checkPendingApproval(frame: JFrame, home: java.nio.file.Path) {
    if (AdminWindow.approvalDialogUp) return
    val homeDir = home
    val f = homeDir.resolve("pending-approval")
    if (!java.nio.file.Files.exists(f)) return
    val parts = runCatching {
        java.nio.file.Files.readString(f).trim().split("\t")
    }.getOrNull() ?: return
        AdminWindow.approvalDialogUp = true
    val who = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: "一台设备"
        val source = parts.getOrNull(1).orEmpty()
        // ⚠️⚠️ **第三段是【截止时刻】** ✗✓（2026-10-05 用上它 ✓，**用户点名要倒计时** ✓✓）
        //
        // 用户原话 ✓：
        // > 「超时后同意弹窗**应该自动关闭** ✓，另外它**应该显示一个倒计时** ✓，
        // >   自动关闭弹窗 ✓，重新连接，连接码有效，**重新弹出** ✓。」
        //
        // ⚠️ 那个时刻**本来就在文件里** ✓（`PairingGate` 写 `pending-approval` 时带的 ✓，
        //   就是它给连接留的那 60 秒 ✓）—— 只是**一直没人读** ✗。
        // 读不到就退回"从现在起 60 秒"✓（宁可按最宽的处理，也别显示一个错的倒计时 ✗）。
        val deadlineMs = parts.getOrNull(2)?.trim()?.toLongOrNull()
            ?: (System.currentTimeMillis() + PairingGate.DEFAULT_TIMEOUT_MS)
        // 先说清楚"这是谁、从哪来" ✓ —— 盲批等于把电脑交出去 ✓
        val msg = "设备「" + who + "」想接进来" + (if (source.isNotBlank()) "（来自 " + source + "）" else "") + "。\n\n" +
            "就是你现在正在连的那台吗？是的话点「同意连接」。\n" +
            "不认识它就点「拒绝连接」 —— 不理它，约 1 分钟后自动拒绝。"
        // ⚠️⚠️ **按钮文字要说人话** ✗✓（2026-10-03 用户点名改 ✓）：
        //   原来用的是 `YES_NO_OPTION` ✗ ⇒ 系统给的是「**是(Y)**」「**否(N)**」✓ ——
        //   而正文里写的是"点「同意连接」"✗ ⇒ **框上的字和正文对不上** ✓。
        //   ⚠️ 这不只是难看 ✗：这一下问的是「**要不要把这台电脑交出去**」✓，
        //   按钮必须**自解释** ✓ —— "是/否"得回读正文才知道同意的是什么 ✓。
        // ⚠️ 而且**默认焦点放在「拒绝连接」** ✗✓：这是安全的那一边 ✓ ——
        //   回车 / 误触**不会**把电脑放出去 ✓（原来默认落在 YES ✗，那正好相反 ✓）。
        val options = arrayOf<Any>("同意连接", "拒绝连接")
        // ⚠️⚠️ **非模态——但【绝不在 EDT 上等】** ✗✓（2026-10-03 第三次做 ✓）
        //
        // 第一版我写了 `clicked.await()` 等用户点 ✗ —— 这段代码跑在 **EDT（界面线程）** 上
        // （`checkPendingApproval()` 被**同步的** `refresh()` 调 ✓，见本文件 :1515 ✓）
        // ⇒ 把界面线程堵死 ⇒ **弹出来一片空白** ✓（真机截图两次都是空白 ✓）。
        // ⇒ 这一次：**弹完立刻返回** ✓；等答复、收尾全交给下面那个线程 ✓。
        // ⚠️ **消息要能【变】** ✗✓（倒计时每秒刷一次 ✓）——
        //   而 `JOptionPane` 那个 `message` 参数是**一次性的** ✗ ⇒ 传一个 `JLabel` 进去，
        //   之后改它的 `text` 就等于"框里的字会动" ✓（Swing 的标准做法 ✓）。
        val body = javax.swing.JLabel()
        fun repaintBody() {
            val left = ((deadlineMs - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
            body.text = "<html><body style='width:260px'>" +
                msg.replace("\n", "<br>") +
                "<br><br><b>还有 " + left + " 秒自动拒绝</b>" +
                "</body></html>"
        }
        repaintBody()
        val pane = javax.swing.JOptionPane(
            body,
            javax.swing.JOptionPane.WARNING_MESSAGE,
            javax.swing.JOptionPane.YES_NO_OPTION,     // 仍是二选一 ✓，只是按钮文字自己给 ✓
            null,                                      // 图标用系统默认 ✓
            options,
            options[1],                                // ★ 默认 = 「拒绝连接」✓
        )
        val dialog = pane.createDialog(frame, "有设备想接进来")
        dialog.isModal = false                         // ★ 非模态 ⇒ 外面收得掉 ✓
        dialog.isAlwaysOnTop = true
        dialog.isVisible = true                        // ← **立刻返回** ✓（EDT 不堵 ✓）

        // ★★ **倒计时 + 到点自动关** ✓✓（2026-10-05 加 ✓，**用户点名** ✓✓）
        //
        // 用户原话 ✓：「超时后同意弹窗**应该自动关闭** ✓，另外它**应该显示一个倒计时** ✓」
        //
        // ⚠️ 为什么必须自动关 ✗：这个框是**非模态**的 ✓ ⇒ 没人点它就一直挂在屏幕上 ✓
        //   —— 而它问的那件事**早就作废了** ✓（那台设备 60 秒前就被拒了 ✓）。
        //   用户会对着一个"还在问"的框发呆 ✓，而正确的事是"这一轮结束了" ✓。
        //
        // ⚠️⚠️ **`pending-approval` 也必须删** ✗✓ —— 删了才满足用户最后那句
        //   「重新连接，连接码有效，**重新弹出**」✓：
        //   标记留着的话，那个收尾线程会以为"还有人在等" ✓，
        //   而下一轮 `refresh()` 看到**过期的**标记又会立刻弹一个 ✗（一个死循环的假框 ✓）。
        //   ⚠️ **删标记【不等于】同意** ✗：`PairingGate` 那边是**超时 ⇒ 拒绝** ✓
        //   （见它的 `DEFAULT_TIMEOUT_MS` ✓）—— 这里只是把"这一轮的现场"收拾干净 ✓。
        val ticker = javax.swing.Timer(1000) { repaintBody() }
        ticker.start()
        javax.swing.Timer(500) {
            if (System.currentTimeMillis() >= deadlineMs) {
                ticker.stop()
                runCatching { javax.swing.SwingUtilities.invokeLater { dialog.dispose() } }
                runCatching { java.nio.file.Files.deleteIfExists(f) }
            }
        }.apply { isRepeats = true }.start()

        // ★ 用户 2026-10-03 点名："决定从别的路来了 ⇒ 框要自己收掉" ✓
        Thread {
            val unset = javax.swing.JOptionPane.UNINITIALIZED_VALUE
            while (dialog.isDisplayable && pane.value == unset) {
                // ⚠️⚠️ **服务停了 ⇒ 这一轮问的事已经不存在了，框必须自己收掉** ✗✓
                //   （2026-10-26 加 ✓，**用户实测点名** ✓✓）
                //
                // 用户原话：**「提示配对同意时，如果用户在服务端界面点结束服务，弹窗好像不会关闭」** ✓
                //
                // 为什么原来不收 ✓：这里的判据只有两条 —— "有人从别的路答了"（写了 `approve` ✓）
                // 或"标记没了"（`pending-approval` 被删 ✓）。**而停服务这两条都不成立** ✗：
                //   · `approve` 不会出现 ✓；
                //   · `pending-approval` 是 `PairingGate` 写的 ✓，服务进程停了**没人去删它** ✗
                //     ⇒ 标记永远在 ✓ ⇒ 这个线程永远在等 ✓ ⇒ 框一直挂在屏幕上 ✓，
                //     而它问的那台设备**早就连不上了** ✓。
                // ⇒ 加第三条：**服务进程不在了 ⇒ 关框** ✓（顺带把标记删掉 ✓，别让它毒下一轮 ✓）。
                val answeredElsewhere =
                    java.nio.file.Files.exists(homeDir.resolve("approve")) ||
                        !java.nio.file.Files.exists(f) ||
                        !serviceStillRunning(homeDir)
                if (answeredElsewhere) {
                    javax.swing.SwingUtilities.invokeLater { dialog.dispose() }
                    break
                }
                runCatching { Thread.sleep(200) }
            }
            // ⚠️ **只有"用户真点了"才写 `approve`** ✗✓（被别人答过就什么都不写 ✓）
            val v = pane.value
            if (v == options[0] || v == options[1]) {
                runCatching { dialog.dispose() }
                runCatching {
                    java.nio.file.Files.write(
                        homeDir.resolve("approve"),
                        (if (v == options[0]) "y" else "n").toByteArray(),
                    )
                }
            }
            // 答完把标记删掉 ✓（否则 `refresh` 每 1.2 秒会再弹一次 ✓），并放开门闩 ✓
            runCatching { java.nio.file.Files.deleteIfExists(f) }
            AdminWindow.approvalDialogUp = false
        }.apply { isDaemon = true; name = "pair-answer" }.start()

}

// ⚠️ 从 `AdminWindow.build()` 里搬出来的（2026-10-05）。
// 它【零捕获】—— 只用到 AdminWindow 的 outerTabs 字段（当 this 用）和它自己的 font
// ⇒ 当扩展函数搬，不需要任何参数。里面那个匿名 BasicTabbedPaneUI（等宽页签）也一起走。
internal fun AdminWindow.buildTabs(): javax.swing.JTabbedPane = javax.swing.JTabbedPane().apply {
    outerTabs = this
    font = font.deriveFont(12f)
    // ⚠️ **不要 `SCROLL_TAB_LAYOUT`** ✗ —— 三个页签在窄窗口下也放得下 ✓，
    // 而滚动式页签会**多出一对左右箭头** ✗（那又是一种"看不出怎么用"的控件 ✓）。
    tabLayoutPolicy = javax.swing.JTabbedPane.WRAP_TAB_LAYOUT
    // ⚠️⚠️ **页签【等宽铺满一行** ✓**】** ✗✓（2026-10-01 改，**用户点名** ✓）。
    //
    // ## 用户原话 ✓
    // > **「服务端布局不好看，特别是页面切换标题。你看应该放中间还是左侧，还是右侧，以及样式」**
    //
    // ## 改之前是什么样 ✗（**图上看的** ✓）
    //
    // `JTabbedPane` 默认**按文字宽排** ✓ ⇒ 三个页签**缩在中间一小段** ✓ ——
    // **而下面那块内容【是铺满的** ✓**】** ⇒ **两条边线对不上** ✗✓
    //（**居中的控件浮在靠左的内容上，没有锚点** ✗）。
    //
    // ## 为什么选"铺满"而不是"靠左"或"靠右" ✗✓
    //
    // · **靠左** ✓：和内容左边线对齐了 ✓，**而右边空一截** ✗ —— **看着像没做完** ✗；
    // · **靠右** ✗：**没有理由** ✓（**内容全在左边** ✓）；
    // · **居中** ✗：**就是改之前那个** ✓；
    // · **铺满** ✓✓：**页签和内容共用同一条边线** ✓，**点起来也大** ✓
    //   （**Swing 默认那三个小标签** ✗ 是**很难点中** ✓的）。
    // ⇒ **macOS 上那种带分割的设置面板也是这么做的** ✓。
    //
    // ⚠️ **`JTabbedPane` 【没有"等宽"这个开关** ✗**】** ✓ ——
    // 只能**覆写它算页签宽度的那个方法** ✓（`calculateTabWidth` ✓）。
    // ⚠️ **必须 `+ insets.width` 再除** ✗✓ —— 不减内边距的话**右边会差几个点** ✗
    //（**第一版就是那么写的** ✓，**图上能看出来** ✓）。
    ui = object : javax.swing.plaf.basic.BasicTabbedPaneUI() {
        override fun calculateTabWidth(tabPlacement: Int, tabIndex: Int, metrics: java.awt.FontMetrics): Int {
            val tp = tabPane ?: return super.calculateTabWidth(tabPlacement, tabIndex, metrics)
            val inset = tp.insets ?: java.awt.Insets(0, 0, 0, 0)
            val n = tp.tabCount
            if (n <= 0) return super.calculateTabWidth(tabPlacement, tabIndex, metrics)
            val usable = tp.width - inset.left - inset.right
            if (usable <= 0) return super.calculateTabWidth(tabPlacement, tabIndex, metrics)
            // ⚠️⚠️ **必须【每个再减几个点** ✓**】** ✗✓（2026-10-01 改，**看图看出来的** ✓）。
            //
            // ## 第一版是怎么错的 ✗
            //
            // 第一版直接 `usable / n` ✓ —— **图上就成了** ✗：
            // ```
            // [   终端会话   |   运行日志   ]
            //          连接信息              ← 第三个【换行掉下去了】✗
            // ```
            // **因为三个加起来【正好等于可用宽** ✗**】** ——
            // 而 `JTabbedPane` 排的时候【还要算自己的页边距和分割线** ✗**】** ✓
            // ⇒ **差几个点就放不下 ⇒ 最后一个被挤到第二行** ✗✓。
            //
            // ## 所以 ✗
            //
            // · **每片减 2 点** ✓（三个一共留 6 点余量 ✓）；
            // · **并且和"默认算法给的最小宽"取大的那个** ✓ ——
            //   否则窗口特别窄时**文字会被切掉** ✗（那时宁可换行 ✓）。
            val even = (usable / n) - 2
            val need = super.calculateTabWidth(tabPlacement, tabIndex, metrics)
            return if (even >= need) even else need
        }
    }
}

/**
 * **Server服务端进程还活着吗** ✓（给「同意」弹窗用的第三条判据 ✓）。
 *
 * 用 `service.pid` 这份自述 ✓：它带 `startedAtMs` ✓，
 * 所以 [ServiceStatus.pidAlive] 能顺带挡住 **pid 复用** 那个坑 ✓（实测踩过 ✓）。
 * 读不到（文件没了 / 没权限）⇒ 当作"不在" ✓ —— 这个框问的事只在服务活着时成立 ✓。
 */
private fun serviceStillRunning(home: java.nio.file.Path): Boolean = runCatching {
    val rec = dev.aircontrol.daemon.desktop.ServiceStatus
        .read(home.resolve(dev.aircontrol.daemon.desktop.ServiceStatus.FILE_NAME).toFile())
    dev.aircontrol.daemon.desktop.ServiceStatus.pidAlive(rec)
}.getOrDefault(false)
