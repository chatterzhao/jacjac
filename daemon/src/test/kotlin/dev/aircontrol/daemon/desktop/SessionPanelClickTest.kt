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

    /**
     * ⚠️⚠️ **「结束」是这一区【唯一一个破坏性的动作** ✗✓**】** —— 而它以前【验不了** ✗**】。
     *
     * **为什么验不了** ✓：它先弹一个**模态**的 `JOptionPane` ✓ ⇒
     * **测试里一点就永远卡在那儿** ✗✓。
     * **⇒ 最该被验的那个按钮，恰恰是唯一没法验的** ✓ ——
     * 这和 `registry` 那次是同一个味道 ✓：「一个类要别人能验，它依赖的东西就得能换掉」✓。
     *
     * ⚠️ **而这条用例真正钉的是【"问了"和"杀了"之间的顺序** ✓**】**：
     * **不同意 ⇒ 一个会话都不许少** ✗✓。
     * **那正是"不能点了就杀"** ✓（`killSession` 的 KDoc 里写死的前提 ✓）。
     */
    @Test
    fun `点「结束」——用户【同意】才真的结束`() {
        val tmux = TmuxSession()
        if (!tmux.available) {
            println("[skip] 这台机器上没有 tmux —— 这条用例没跑（不是通过 ✗）")
            return
        }
        val home = java.nio.file.Files.createTempDirectory("ac-kill-yes")
        var victim: String? = null
        try {
            val panel = SessionPanel(
                home = home,
                onChanged = {},
                registry = SessionRegistry(home.resolve("sessions.tsv").toFile()),
                // ⚠️ **注入"永远说同意"** ✓ ⇒ 不会弹模态框 ✓，也不会卡住 ✓。
                confirmKill = { true },
            )
            // 先自己造一个受害者 ✓（不碰别人已有的会话 ✓）。
            // ⚠️ **用 `TmuxSession` 自己的建会话方法** ✗✓（而不是 `ProcessBuilder` ＋ 自己找二进制路径 ✓）——
            //   第一版想拿 `Tmux.executable()?.absolutePath` ✗，编译报 `Unresolved reference 'absolutePath'`
            //   （**它返回的不是 `File`** ✗）。**别绕远路** ✓：这个类本来就有现成的 ✓。
            victim = tmux.createSession(name = null)
            assertTrue(victim != null, "受害者没建出来 ✗")
            assertTrue(tmux.listSessions().any { it.name == victim }, "受害者不在列表里：$victim")

            panel.refresh()   // 让它把这一行画出来 ✓
            val button = findButton(panel.component, "结束")
            assertTrue(button != null, "找不到行内的「结束」按钮 —— 界面改了？")
            button.doClick()

            assertTrue(
                tmux.listSessions().none { it.name == victim },
                "点了「结束」而且用户同意了 ⇒ 「$victim」应该没了",
            )
            println("[ok] 同意之后真的结束了：$victim")
            victim = null
        } finally {
            victim?.let { runCatching { tmux.killSession(it) } }
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `点「结束」——用户【不同意】时，一个会话都不许少`() {
        val tmux = TmuxSession()
        if (!tmux.available) {
            println("[skip] 这台机器上没有 tmux —— 这条用例没跑（不是通过 ✗）")
            return
        }
        val home = java.nio.file.Files.createTempDirectory("ac-kill-no")
        var victim: String? = null
        try {
            val panel = SessionPanel(
                home = home,
                onChanged = {},
                registry = SessionRegistry(home.resolve("sessions.tsv").toFile()),
                // ⚠️ **注入"永远说不同意"** ✓ —— 模拟用户点了「取消」✓。
                confirmKill = { false },
            )
            victim = tmux.createSession(name = null)
            assertTrue(victim != null, "受害者没建出来 ✗")

            panel.refresh()
            val button = findButton(panel.component, "结束")
            assertTrue(button != null, "找不到行内的「结束」按钮")
            button.doClick()

            assertTrue(
                tmux.listSessions().any { it.name == victim },
                "用户【不同意】⇒ 「$victim」必须还在 —— 不能点了就杀 ✗",
            )
            println("[ok] 不同意时它还在：$victim")
        } finally {
            victim?.let { runCatching { tmux.killSession(it) } }
            home.toFile().deleteRecursively()
        }
    }


}
