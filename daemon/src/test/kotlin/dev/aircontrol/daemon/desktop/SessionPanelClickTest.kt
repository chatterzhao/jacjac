package dev.aircontrol.daemon.desktop

import dev.aircontrol.daemon.TestTools
import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.TmuxSession
import java.awt.Container
import javax.swing.JButton
import kotlin.test.Test
import kotlin.test.assertTrue
import javax.swing.JLabel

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
     * **在【某一行的子树】里找按钮** ✓✓（2026-10-03 加 ✓ —— 修一个真会伤到人的 bug ✓）。
     *
     * ## 为什么必须有它 ✗✓
     *
     * 原来这两条用例都写 `findButton(panel.component, "结束")` ✓ ——
     * 而它拿的是**整块面板里的第一个**「结束」✗✓。
     * ★ 后果不是"断言失败"这么轻 ✗：
     * ```
     *   它先自己造了一个"受害者" ✓（不碰别人的会话 ✓）
     *   然后点掉的却是【列表里第一个】那条 ✗
     *   ⇒ 断言说"受害者应该没了" ⇒ 挂 ✓
     *   ⇒ ★ 而【真正被点掉的是别人的会话】✗✓
     * ```
     * 实测见过它杀掉 `aircontrol-list-e2e-21583`（别的用例的 ✓）——
     * **那要是用户正在干活的会话呢** ✗（本仓为此专门做了 tmux 私有 socket ✓，
     * 但"点错行"这件事本身还是该修 ✓）。
     *
     * ## 判据怎么认行 ✗
     *
     * `SessionPanel` 的每行是一个 `JPanel` ✓，里面有个 `JLabel(info.name)` ✓（粗体那个 ✓）。
     * ⇒ 先找**哪一行的子树里含这个会话名** ✓，再**只在那一行里**找按钮 ✓。
     */
    private fun findButtonInRow(root: Container, rowLabel: String, text: String): JButton? {
        fun subtreeHasLabel(c: Container): Boolean {
            for (x in c.components) {
                if (x is JLabel && x.text == rowLabel) return true
                if (x is Container && subtreeHasLabel(x)) return true
            }
            return false
        }
        fun findIn(c: Container): JButton? {
            for (x in c.components) {
                if (x is JButton && x.text == text) return x
                if (x is Container) findIn(x)?.let { return it }
            }
            return null
        }
        for (c in root.components) {
            if (c is Container && subtreeHasLabel(c)) findIn(c)?.let { return it }
        }
        return null
    }

    /**
     * **有界地等一个条件成立** ✓✓（2026-10-04 加 ✓，修一条"全量跑偶发红" ✗）。
     *
     * ## 为什么必须有它 ✗✓
     *
     * `button.doClick()` **是把点击【投给 EDT】就立刻返回** ✗ ——
     * 它**不在当前线程上同步执行** ✓。而"同意"那条用例点完**紧跟着就断言**
     * ⇒ **断言可能跑在"杀会话"落地之前** ✗✓。
     *
     * 实测症状正是"**单跑绿、全量红**" ✓：
     * ```
     *   单跑 SessionPanelClickTest  => tests="4" failures="0" ✓
     *   全量 753 条一起跑            => 它就红 ✗（别处的负载改了这段时序 ✓）
     * ```
     * ⇒ 一个**跟机器忙不忙有关**的判据，等于**随机红** ✗ ⇒ 会教人忽略红灯 ✓。
     *
     * ## ⚠️ 上界是必须的 ✗✓
     *
     * **不能写成"一直等到它没"** ✗ —— 那在真失败时会**挂死** ✓
     *（本仓为"挂着不结束"专门吃过一次亏：模态框把测试 JVM 卡了 30 分 36 秒 ✓）。
     * ⇒ 等到 **timeoutMs** 就**认输并断言失败** ✓，让红灯**说话** ✓。
     */
    private fun waitUntil(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return true
            Thread.sleep(50)
        }
        return cond()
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
            // ⚠️⚠️ **必须给一个【唯一】名字** ✗✓（2026-10-04 修 ✓，由"全量跑偶发红"逼出来 ✓）
            //
            // ## 原来用 `name = null` 会怎样 ✗
            //
            // `createSession` 在没给名字时走 `nextFreeName()` ✓ ⇒ 在**空 socket** 上
            // **必然**给出 `session-1` ✗✓（确定性，不是随机的 ✓）。
            // 而这条 socket 是**全量测试共用的** ✓ ⇒ 别的用例／`ensureSession()` 那条路
            // 会把它**再建回来** ✗ ⇒ 断言「它应该没了」**永远不成立** ✓✓。
            //
            // 实测原文（这是真因 ✓，我先前猜"竞态"是错的 ✗）：
            // ```
            //   「session-1」应该在 10 秒内没了（实际还在 ✗）
            // ```
            //
            // ⇒ 用一个**只属于这条用例**的名字 ✓：谁也建不出同名会话 ⇒ 判据才落在
            //    「我点的那一下有没有生效」上 ✓（而不是"有没有别人在捣乱"✓）。
            victim = tmux.createSession(name = "ac-clicktest-" + System.nanoTime())
            assertTrue(victim != null, "受害者没建出来 ✗")
            assertTrue(tmux.listSessions().any { it.name == victim }, "受害者不在列表里：$victim")

            panel.refresh()   // 让它把这一行画出来 ✓
            // ★ 按【受害者那一行】找按钮 ✓ —— 别再拿整块面板里的第一个 ✗（那会点到别人的会话 ✓）
            val button = findButtonInRow(panel.component, victim!!, "结束")
            assertTrue(button != null, "找不到行内的「结束」按钮 —— 界面改了？")
            button.doClick()

            // ⚠️ **doClick() 是投给 EDT 就返回** ✗ ⇒ 必须【等】它落地 ✓（见 waitUntil 的 KDoc ✓）
            val gone = waitUntil(10_000) { tmux.listSessions().none { it.name == victim } }
            assertTrue(
                gone,
                "点了「结束」而且用户同意了 ⇒ 「$victim」应该在 10 秒内没了（实际还在 ✗）",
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
            // ⚠️⚠️ **必须给一个【唯一】名字** ✗✓（2026-10-04 修 ✓，由"全量跑偶发红"逼出来 ✓）
            //
            // ## 原来用 `name = null` 会怎样 ✗
            //
            // `createSession` 在没给名字时走 `nextFreeName()` ✓ ⇒ 在**空 socket** 上
            // **必然**给出 `session-1` ✗✓（确定性，不是随机的 ✓）。
            // 而这条 socket 是**全量测试共用的** ✓ ⇒ 别的用例／`ensureSession()` 那条路
            // 会把它**再建回来** ✗ ⇒ 断言「它应该没了」**永远不成立** ✓✓。
            //
            // 实测原文（这是真因 ✓，我先前猜"竞态"是错的 ✗）：
            // ```
            //   「session-1」应该在 10 秒内没了（实际还在 ✗）
            // ```
            //
            // ⇒ 用一个**只属于这条用例**的名字 ✓：谁也建不出同名会话 ⇒ 判据才落在
            //    「我点的那一下有没有生效」上 ✓（而不是"有没有别人在捣乱"✓）。
            victim = tmux.createSession(name = "ac-clicktest-" + System.nanoTime())
            assertTrue(victim != null, "受害者没建出来 ✗")

            panel.refresh()
            // ★ 按【受害者那一行】找按钮 ✓ —— 别再拿整块面板里的第一个 ✗（那会点到别人的会话 ✓）
            val button = findButtonInRow(panel.component, victim!!, "结束")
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

    /**
     * ⚠️⚠️ **「进去」那条命令拼得对不对** ✗✓ —— **纯函数，不拉 Terminal** ✓。
     *
     * ## 为什么只验"拼命令"、不点那个按钮 ✗
     *
     * **点它 = 真的 `osascript` 拉起 Terminal.app** ✗ ——
     * 那是**会打扰人的副作用** ✓，**不该出现在测试里** ✗
     *（你正干着活，屏幕上突然跳出一个终端 ✓）。
     *
     * ⇒ 而它**唯一容易错的地方**就是那条命令 ✓ ⇒ **把命令提出来测** ✓
     *（见 `SessionPanel.attachCommand` ✓）—— **"真的去执行"那一步留在原地** ✓，
     * **该在平台侧做的一件没少** ✓。
     */
    @Test
    fun `进去——命令里的路径和会话名都被单引号好好包着`() {
        TestTools.assumePosixShell("这条验 POSIX 单引号转义")
        val panel = SessionPanel(
            home = java.nio.file.Files.createTempDirectory("ac-attach"),
            onChanged = {},
            registry = SessionRegistry(java.nio.file.Files.createTempFile("ac-attach", ".tsv").toFile()),
        )
        // ⚠️ **故意挑最坏的名字** ✗✓：**带空格**（家目录真的会带 ✓）＋ **带单引号**（用户真能起出来 ✓）。
        val line = panel.attachCommand(
            homeDir = java.nio.file.Paths.get("/Users/张 三/我的 项目"),
            sessionName = "it's",
            tmuxBin = "/opt/home brew/bin/tmux",
        )
        println("[ok] 命令：$line")

        assertTrue(line.startsWith("cd '/Users/张 三/我的 项目' && "), "家目录没被包好：$line")
        assertTrue(line.contains("'/opt/home brew/bin/tmux'"), "tmux 路径没被包好：$line")
        // ⚠️ **`it's` ⇒ `'it'\''s'`** ✓（**先闭合、放一个转义的、再打开** ✓）——
        //   写错了就是**命令注入** ✓（会话名是用户起的 ✓）。
        assertTrue(line.endsWith(" -u attach -t 'it'\\''s'"), "会话名的单引号没转义对：$line")
        assertTrue(line.contains("attach -t"), "少了 attach：$line")
        assertTrue(line.contains(" -u "), "少了 `-u`（tmux 认 UTF-8 靠它）：$line")
    }
}
