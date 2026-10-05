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
