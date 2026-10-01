package dev.aircontrol.daemon.desktop

import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.TmuxSession
import java.awt.Container
import javax.swing.JButton
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * ⚠️⚠️ **真的把「＋ 新建会话」那个按钮【点下去** ✗✓**】**（2026-10-01 加 ✓）。
 *
 * ## 为什么非写不可 ✗
 *
 * 「终端应用管理」这个阶段 ✓，我验过的东西是**分开的两半** ✓：
 * * **看见** ✓ —— 整页截图里 `work-1` / `work-2` 都列出来了 ✓；
 * * **命令** ✓ —— 把 `killSession` 拼的那两条 `tmux` 原样敲了一遍 ✓，真建得出来、真杀得掉 ✓。
 *
 * **⚠️ 而【两头之间的那根线** ✗**】** —— **"点那个按钮，会不会真的走到那条命令"** ✓ ——
 * **一次都没验过** ✗✓。**那正是本仓那句"守卫说绿 ≠ 问题没了"** ✓：
 * **两半各自绿着，中间断着** ✓，**光看报告是看不出来的** ✗。
 *
 * ## 怎么做到"点" ✗
 *
 * **Swing 的按钮可以在【不显示窗口】的情况下点** ✓ —— `doClick()` ✓
 *（`LayoutDump` 早就证明了 Swing 在这台机器上跑得起来 ✓，**哪怕屏幕锁着** ✓）。
 * ⇒ **不用人去点 ✓，也不用 cua 驱动** ✓。
 *
 * ## ⚠️ 两条自我保护 ✗
 *
 * 1. **用【注入的临时档案】** ✓ ⇒ **绝不碰用户真实的 `~/.aircontrol/sessions.tsv`** ✗
 *    —— 这一条是本轮顺手把 `registry` 改成可注入的**唯一原因** ✓
 *    （改之前：想验它就得往真档案里写 ✓ ⇒ 我因此**放弃了这条验证** ✓）。
 * 2. **自己建的会话自己收掉** ✓（`finally` 里 `killSession` ✓）——
 *    **别在你机器上留一个叫 `ac-test-*` 的 tmux 会话** ✗。
 *
 * ## ⚠️ tmux 不在就 skip ✗✓（**本仓规矩** ✓）
 *
 * 这一条**依赖真的 tmux** ✓ ⇒ **没有就【直接返回】** ✓（**算过，不算失败** ✓）——
 * **但会在报告里留一行** ✓，**别把"没跑"读成"跑过了"** ✗。
 */
class SessionPanelClickTest {

    @Test
    fun `点「＋ 新建会话」——真的会建出一个 tmux 会话`() {
        val tmux = TmuxSession()
        if (!tmux.available) {
            println("[skip] 这台机器上没有 tmux —— 这条用例没跑（不是通过 ✗）")
            return
        }

        val home = java.nio.file.Files.createTempDirectory("ac-sessionpanel")
        val archive = home.resolve("sessions.tsv").toFile()
        var created: String? = null
        try {
            val panel = SessionPanel(
                home = home,
                onChanged = {},
                // ⚠️ **临时档案** ✓ —— 这一句就是"不碰用户真档案"的全部保证 ✓。
                registry = SessionRegistry(archive),
            )

            // 点之前：一个会话都不该有 ✓
            val before = tmux.listSessions().map { it.name }.toSet()

            val button = findButton(panel.component, "＋ 新建会话")
            assertTrue(button != null, "找不到「＋ 新建会话」那个按钮 —— 界面改了？")
            button.doClick()

            val after = tmux.listSessions().map { it.name }.toSet()
            val fresh = after - before
            created = fresh.firstOrNull()
            assertTrue(
                fresh.isNotEmpty(),
                "点了按钮之后应该多出一个 tmux 会话 —— 多出来的是 $fresh（点之前：$before）",
            )
            println("[ok] 按钮真的建出了会话：${fresh.joinToString()}（档案写在临时目录 $archive）")
        } finally {
            created?.let { runCatching { tmux.killSession(it) } }
            home.toFile().deleteRecursively()
        }
    }

    /** 在组件树里按文字找按钮 ✓（Swing 没有 `findViewById` 那种东西 ✓）。 */
    private fun findButton(root: Container, text: String): JButton? {
        for (c in root.components) {
            if (c is JButton && c.text == text) return c
            if (c is Container) findButton(c, text)?.let { return it }
        }
        return null
    }
}
