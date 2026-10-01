package dev.aircontrol.daemon.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ⚠️ **`LogCleanup` 的用例** ✗✓（2026-10-01 加 ✓）。
 *
 * 判据不是"看起来干净了" ✗，而是三条 ✓：
 * 1. **纯框线行一条不留** ✓
 * 2. **真日志（`[daemon] …`）一行不丢、一字不改** ✓ ← **这条最重要** ✗（清错了就是把证据删了 ✗）
 * 3. **卡片上那些带内容的话留着** ✓（宁可孤零零 ✓，也不替用户决定"这条没用了" ✗）
 */
class LogCleanupTest {

    @Test
    fun `纯框线行整行丢掉`() {
        val out = LogCleanup.clean(
            listOf(
                "┌──────────────────────┐",
                "└──────────────────────┘",
                "├──────────┤",
            ),
        )
        assertEquals(emptyList(), out)
    }

    @Test
    fun `真日志一行不丢也一字不改`() {
        // ⚠️ **这条是这套规矩的底线** ✗✓：清理**绝不能**碰到真日志 ✓。
        val log = listOf(
            "[daemon] 工作目录：/Users/zhaoyu（agent / 文件面板的根）",
            "[daemon] 接入层：pty（探测不到 pane，当前命令 'zsh'，无已知结构化接入，用 L4）",
            "[daemon] 会话管理：✓ tmux 已装",
            "[daemon] 按凭据关连接：在册 0 条 / 匹配 0 条",
        )
        assertEquals(log, LogCleanup.clean(log))
    }

    @Test
    fun `卡片里带内容的话留着只是去掉框线`() {
        val out = LogCleanup.clean(
            listOf("│ 临时 6010    3 分钟过期、连一次就换          │"),
        )
        // 框线没了 ✓、字一个不少 ✓。
        // ⚠️ **前导那个空格【留着】是对的** ✗✓：`│ 临时…` 去掉竖线之后，
        // 那个空格就是**原文里的缩进** ✓ —— 去尾不去头 ✓（头部的缩进常常是有意的 ✓）。
        assertEquals(listOf(" 临时 6010    3 分钟过期、连一次就换"), out)
    }

    @Test
    fun `混合输入里真日志完好无损`() {
        val out = LogCleanup.clean(
            listOf(
                "[daemon] 会话管理：✓ tmux 已装",
                "┌──────────────────────┐",
                "│ 地址（从上往下试）     │",
                "└──────────────────────┘",
                "[daemon] 想要桌面窗口：按 a",
            ),
        )
        assertEquals(
            listOf(
                "[daemon] 会话管理：✓ tmux 已装",
                " 地址（从上往下试）",
                "[daemon] 想要桌面窗口：按 a",
            ),
            out,
        )
    }

    @Test
    fun `空输入给空输出`() {
        assertEquals(emptyList(), LogCleanup.clean(emptyList()))
    }

    @Test
    fun `空行留着（它在日志里是段落分隔）`() {
        // ⚠️ 空行**不是**框线行 ✓ ⇒ 不该被当成"没内容"丢掉 ✗。
        // （丢掉会让"怎么用"那一段和上面的日志粘在一起 ✓，更难读 ✗。）
        //
        // ⚠️ **这里钉的是"行数不丢"，不是"空格一个不少"** ✗✓：
        // 第一版我钉死了 `"  "` ✗，于是它被 `trimEnd()` 收成 `" "` 就红了 ✓ ——
        // 而**那其实无关紧要** ✓（一整行只有空格，剩几个空格都是空行 ✓）。
        // ⇒ **判据要钉真正在乎的那条性质 ✓**，别钉实现细节 ✗（这条本仓吃过亏 ✓）。
        val out = LogCleanup.clean(listOf("", "  "))
        assertEquals(2, out.size, "空行必须留住 —— 它是段落分隔 ✓")
        assertTrue(out.all { it.isBlank() }, "它们都该还是空行 ✓")
    }

    @Test
    fun `行尾的框线去掉之后不留多余空白`() {
        // `│ … │` 去掉框线会留下两头空格 ✓ —— 尾巴那些**要去掉** ✓（不然宽度白占 ✓）。
        val out = LogCleanup.clean(listOf("│  hello  │"))
        assertEquals(listOf("  hello"), out)
    }

    @Test
    fun `方框绘制字符之外的横线不误伤`() {
        // `---` 是 ASCII 减号 ✓，**不在**那一族里 ✓ ⇒ **不能碰** ✗。
        // （`[daemon] ─── 怎么用 ───` 那种行里混着两种 ✓，只该去框线那种 ✓。）
        val out = LogCleanup.clean(listOf("[daemon] --- 怎么用 ---"))
        assertEquals(listOf("[daemon] --- 怎么用 ---"), out)
        assertTrue(out[0].contains("---"), "ASCII 减号必须原样留着 ✓")
    }
}
