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
            "<b>一起退出服务进程</b>，还是<b>只关这个窗口</b> ✓（可记住 ✓）</body></html>",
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
    button.text = if (ok) "已复制 ✓" else "复制失败 ✗"
    javax.swing.Timer(1200) { button.text = was }.apply { isRepeats = false }.start()
}

// ⚠️ 从 `AdminWindow.build()` 里搬出来的（2026-10-05）。
// 它是【零捕获】的局部函数（只用自己的参数 + 全限定名）⇒ 搬出来调用点一个字不用改。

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
        Dialogs.message(frame, "Server服务端没给这一页的地址（这个平台可能没有这一页 ✓）")
        return
    }
    runCatching { ProcessBuilder("/usr/bin/open", url).start() }
        .onFailure { Dialogs.message(frame, "打不开设置页：${it.message}") }
}
