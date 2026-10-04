package dev.aircontrol.daemon.desktop

import dev.aircontrol.daemon.protocol.SessionInfo
import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.TmuxSession
import dev.aircontrol.daemon.terminal.mergeSessionList
import dev.aircontrol.daemon.terminal.worthRemembering
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel

/**
 * ⚠️⚠️ **「终端会话」那一区 ✗✓**（2026-10-01 新建 ✓）。
 *
 * ## 它补的是哪条要求 ✓
 *
 * `docs/roadmap.md` 第 280 条（用户提的架构要求 ✓，原话 ✓）：
 * > 有桌面的应该是**终端集成在Server服务端安装** ✓；**进程共用** ✓，
 * > **Server服务端只是管理** ✓；有安装包就不该再有Server服务端的终端版本 ✗
 *
 * **⇒ "集成"和"进程共用"早就做到了 ✓**（`--main-class dev.aircontrol.daemon.MainKt` ✓、
 * 装出来的 app 里就是 `daemon.jar` ✓）—— **而"管理"这半【一直是空的 ✗✓】**：
 * 桌面窗口对终端会话的**全部表述**，就是日志里那行 `话: 'aircontrol', 钩子端点 …` ✓。
 *
 * ## 而且数据层【早就有 ✗✓】—— 只是没接给这扇窗 ✓
 *
 * ```
 * terminal/SessionRegistry.kt:195
 *   把「活着的 tmux 会话」与「档案」合并成给【Client客户端】的会话清单 ✓
 * ```
 * **算好了 ✓、发给 Client客户端 了 ✓ —— 就是【Server服务端自己那扇窗没接 ✗】**
 * ⇒ 又一个「搬了没接上」的同族 ✓（**这次是"接了一半"** ✓）。
 *
 * ## 为什么不做成"内嵌一个终端" ✗
 *
 * 用户那条要求写得很清楚 ✓：**Server服务端只是管理** ✓ ——
 * 所以这一区只做**四件事** ✓：**看见 ✓ / 新建 ✓ / 进去 ✓ / 结束 ✓**，
 * **不在这里画终端** ✗（要看画面是 Client客户端 的事 ✓，那也是本项目的分工 ✓）。
 *
 * ## ⚠️ "结束"是有破坏性的 ✗
 *
 * 那个会话里**可能正跑着活儿** ✓ ⇒ **必须问一句** ✓（[confirmKill] ✓），
 * **不能点了就杀** ✗。这条不是客气 ✓，是 `killSession` 的 KDoc 里写死的前提 ✓。
 */
// ⚠️⚠️ **这里的弹框全走 [Dialogs]** ✗✓（2026-10-03 改 ✓✓）——
//   实测（截图拍到 ✓）：跑测试时 `new-session` 失败 ⇒ 这里弹【真 JOptionPane】✗
//   ⇒ **模态阻塞 EDT** ⇒ 那个测试 JVM【永远不退出】✗（实测挂了 30 分 36 秒 ✓），
//   而且**一直占着屏幕上那个框** ✗（用户原话："达到目的要合理收尾，不然就卡着了"✓）。
//   ⇒ 交给 [Dialogs]：测试模式下只打日志 ✓，不弹 ✓ ⇒ 收得掉 ✓。
internal class SessionPanel(
    private val home: java.nio.file.Path,
    /** 动作做完之后叫一声 ✓ —— 外面拿它去刷整页 ✓（默认什么都不做 ✓，单测里用得上 ✓）。 */
    private val onChanged: () -> Unit = {},
    /**
     * ⚠️⚠️ **会话档案 —— 可注入** ✗✓（2026-10-01 加 ✓）。
     *
     * ## 为什么加这个参数 ✗
     *
     * 原来这一区是**写死** `SessionRegistry()` 的 ✓（走 `InstanceHome` ✓ = 用户真实的
     * `~/.aircontrol/sessions.tsv` ✓）。而那样一来 ✓：
     * **想验"点「＋ 新建会话」那个按钮真的会建会话" ✗，
     * 就得先【往用户的真档案里写东西 ✗】** ⇒ **我因此放弃了那条验证** ✓
     *（记在 `docs/architecture.md` ✓：**"按钮级"没验过 ✗，只验了它拼的命令 ✓**）。
     *
     * **⇒ 那就是个"测不了"的味道** ✗✓：**一个类要别人能验，它依赖的东西就得能换掉** ✓。
     * 这一条和 `home` 是一样的道理 ✓（`home` 早就是参数了 ✓）。
     *
     * ⚠️ **默认值仍然是 `SessionRegistry()`** ✓ ⇒ **生产行为一个字没变** ✓
     *（和 `Main.kt:376` 读的是同一份 ✓ —— 那条规矩见 `docs/architecture.md` ✓）。
     */
    private val registry: SessionRegistry = SessionRegistry(),
    /**
     * ⚠️⚠️ **"结束会话"之前问的那一句 —— 可注入** ✗✓（2026-10-01 加 ✓）。
     *
     * ## 为什么 ✗
     *
     * 默认实现是 `JOptionPane.showOptionDialog` ✓ —— 那是**模态的 ✗** ⇒
     * **测试里一点「结束」就【永远卡住** ✗**】** ⇒ **那个按钮【根本没法验** ✗**】。
     * 而它偏偏是这一区**唯一一个破坏性的动作** ✓（**"这一步不能撤销"** ✓，弹窗自己也这么说 ✓）
     * ⇒ **最该被验的恰恰是它** ✓。
     *
     * ⇒ 和 [registry] 同一个道理 ✓：**一个类要别人能验，它依赖的东西就得能换掉** ✓。
     *
     * ⚠️ **默认值就是原来那个弹窗** ✓ ⇒ **生产行为一个字没变** ✓
     *（问题、按钮、默认选中「取消」✓ 全都照旧 ✓）。
     *
     * @return **用户同不同意结束** ✓ —— 测试里注入一个"永远说同意"或"永远说不同意"的 ✓。
     */
    // ⚠️ **默认给 null** ✗✓ —— 第一版把 `JOptionPane` 那段【直接写成默认 lambda】**✗，
    //   结果编译报 `Unresolved reference 'component'` ✓：
    //   **`component` 是【类体后面才初始化的** ✗**】** ⇒ **构造参数的默认值比它早** ✗。
    //   ⇒ 用 null 表示"用真的弹窗" ✓，真正那个实现在下面的 [askKill] 里 ✓
    //   （那时 `component` 已经好了 ✓）。
    private val confirmKill: ((name: String) -> Boolean)? = null,
) {

    /** 整个区（放进整页滚动里 ✓）。 */
    val component: JPanel = JPanel(BorderLayout()).apply {
        border = BorderFactory.createTitledBorder("终端会话")
    }

    /** 会话行都塞这儿 ✓ —— 每次刷新**整块重建** ✓（行数少 ✓，省得做 diff ✗）。 */
    private val list = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
    }

    private val tmux = TmuxSession()

    /**
     * ⚠️⚠️ **用它的【默认构造】，别自己拼路径** ✗✓（2026-10-01 自己抓到的 ✓）。
     *
     * 我第一版写的是 `SessionRegistry(home.resolve("sessions.tsv").toFile())` ✗ ——
     * **文件名蒙对了 ✓**（它确实叫 `sessions.tsv` ✓），**但【拿法错了** ✗**】**：
     * 它自己那份是 `defaultFile() = InstanceHome.file("sessions.tsv")` ✓。
     * ⇒ 只要 `InstanceHome.path()` 和这里的 `home` 参数**不是同一个** ✗，
     *   **就变成了两份档案** ✗✓ —— 而"同一件事两个真相"正是本仓最忌讳的那件事 ✓
     *（`docs/architecture.md` 里记着好几笔 ✓），**而这次是我自己干的** ✗。
     *
     * ⇒ **走默认构造** ✓ —— 那才是**唯一**那份（和 Client客户端 读到的是同一份 ✓）。
     */

    init {
        component.add(list, BorderLayout.CENTER)
        // 动作都贴着它作用的对象 ✓（这条规矩在本仓用过四次了 ✓）——
        // 「新建」是**整区**的动作 ✓，所以它单独一行、放在会话列表下面 ✓。
        val actions = JPanel(FlowLayout(FlowLayout.LEFT, 6, 2)).apply {
            isOpaque = false
            add(
                JButton("＋ 新建会话").apply {
                    toolTipText = "开一个新的 tmux 会话（Server服务端只负责建，不占它的画面 ✓）"
                    addActionListener { createSession() }
                },
            )
        }
        component.add(actions, BorderLayout.SOUTH)
    }

    /**
     * 重画一遍 ✓ —— 由外面的 `refresh()` 每 2 秒叫一次 ✓。
     *
     * ⚠️ **`tmux 不可用`要说出来** ✗✓：这一区最怕的就是"**什么都不显示**" ✗ ——
     * 用户分不清"没有会话"和"这个功能没做" ✓（本项目的老毛病 ✓）。
     * 所以三种情况**各有各的话** ✓：tmux 没有 ✓ / 一个会话都没有 ✓ / 有会话 ✓。
     */
    /**
     * 重画 ✓。
     *
     * @param onlyOwnedBy **只看这台设备建的会话** ✓（2026-10-03 加 ✓✓）。
     *   传 `null` ⇒ 列全部 ✓（老行为 ✓）。
     *   ⚠️ 归属来自 [SessionOwners] ✓（**服务写、窗口读** ✓ —— 见那个类的 KDoc：
     *   为什么非走文件不可 ✗ —— 桌面窗口是**另一个 JVM** ✓）。
     *   ⚠️ 文件里读不出来 ⇒ **这一台就是空** ✓（**不假装** ✗），
     *   并给出它自己的提示 ✓，而不是"列表全空但不说为什么" ✗。
     */
    fun refresh(onlyOwnedBy: String? = null) {
        list.removeAll()
        if (!tmux.available) {
            list.add(hint("（这台机器上没有 tmux —— 装一个才能管会话 ✓；终端本身仍可用 ✓）"))
        } else {
            val live = runCatching { tmux.listSessions() }.getOrDefault(emptyList())
            val archive = runCatching { registry.all() }.getOrDefault(emptyList())
            var merged = mergeSessionList(live, archive)
            // ⚠️ **按设备过滤** ✗✓（2026-10-03 加 ✓✓）——
            //   用户原话：「每个设备【下面】管理它的终端列表」✓。
            //   归属记在 `SessionOwners` 里 ✓（建会话那一刻记的 ✓）。
            if (onlyOwnedBy != null) {
                val owners = SessionOwners.read(home)
                merged = merged.filter { owners[it.name] == onlyOwnedBy }
            }
            if (merged.isEmpty()) {
                // ⚠️ 按设备过滤时，空提示要**说清是这一台没有** ✗✓ ——
                //   不然和"整台机器都没有"长得一样 ✓（本仓那条：别让两种结局长得一样 ✗）
                list.add(
                    hint(
                        if (onlyOwnedBy != null) {
                            "（这台设备名下还没有会话 —— 它在手机上点「新建会话」就会出现在这里 ✓）"
                        } else {
                            "（还没有会话 —— 点下面「＋ 新建会话」开一个 ✓）"
                        },
                    ),
                )
            } else {
                merged.forEach { list.add(row(it)) }
            }
            // ⚠️⚠️ **记档要按它自己那条判据来** ✗✓（2026-10-01 自己抓到的 ✓）。
            //
            // 我第一版是**每次刷新都给每个会话调一次 `describe`** ✗ ——
            // 这一区**每 2 秒刷一次** ✓ ⇒ **2 个会话就是每 2 秒起 2 个 tmux 进程** ✗✓（纯浪费 ✓）。
            //
            // 而本仓**早就把这条规矩定好了** ✓：`worthRemembering(createdSec, nowSec)` ✓ ——
            // **只有"刚建出来的"才值得记档** ✓（老会话的档案早就有了 ✓，再问一遍是白问 ✓）。
            // ⇒ **绕开它 = 把定好的规矩作废** ✗，所以照它来 ✓（顺带把进程 churn 治了 ✓）。
            runCatching {
                val now = System.currentTimeMillis() / 1000
                live.filter { worthRemembering(it.createdSec, now) }.forEach { s ->
                    val (cmd, cwd) = runCatching { tmux.describe(s.name) }.getOrDefault(null to null)
                    registry.remember(s.name, cmd, cwd, now)
                }
            }
        }
        list.revalidate()
        list.repaint()
    }

    /** 一行会话 ✓：名字 ＋ 状态 ＋ 干什么的 ＋ 两个动作 ✓。 */
    private fun row(info: SessionInfo): JPanel = JPanel(BorderLayout(8, 0)).apply {
        isOpaque = false
        maximumSize = java.awt.Dimension(Int.MAX_VALUE, 30)

        val left = JPanel(FlowLayout(FlowLayout.LEFT, 6, 2)).apply {
            isOpaque = false
            add(JLabel(if (info.running) "●" else "○").apply {
                foreground = if (info.running) Color(0x2E, 0x7D, 0x32) else Color.GRAY
                toolTipText = if (info.running) "会话还活着 ✓" else "会话已经不在了 —— 可以按档案重开 ✓"
            })
            add(JLabel(info.name).apply { font = font.deriveFont(Font.BOLD) })
            add(JLabel(if (info.running) "${info.windows} 个窗口" else "已结束").apply {
                font = font.deriveFont(11f)
                foreground = Color.GRAY
            })
            // 干什么的 ✓ —— `describe` 问来的命令 / 目录 ✓。
            // ⚠️ 可能问不到 ✓ ⇒ **问不到就不写** ✗（别编一个 ✗）。
            info.command.takeIf { it.isNotBlank() }?.let {
                add(JLabel(it).apply {
                    font = Font(Font.MONOSPACED, Font.PLAIN, 11)
                    foreground = Color(0x55, 0x55, 0x55)
                })
            }
        }
        add(left, BorderLayout.CENTER)

        val acts = JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
            isOpaque = false
            if (info.running) {
                add(JButton("进去").apply {
                    toolTipText = "在系统终端里 attach 到这个会话 ✓（Server服务端本身不画终端 ✓）"
                    addActionListener { enter(info.name) }
                })
                add(JButton("结束").apply {
                    toolTipText = "结束这个会话 —— 会先问一句 ✓"
                    addActionListener { killSession(info.name) }
                })
            } else if (info.reopenable) {
                add(JButton("重开").apply {
                    toolTipText = "按档案把它重新开起来 ✓（回到原来的目录 ✓）"
                    addActionListener { reopen(info) }
                })
            }
        }
        add(acts, BorderLayout.EAST)
    }

    private fun hint(text: String): JLabel = JLabel(text).apply {
        font = font.deriveFont(11f)
        foreground = Color.GRAY
        alignmentX = Component.LEFT_ALIGNMENT
    }

    // ── 三个动作 ✓ ──────────────────────────────────────────────────────────

    private fun createSession() {
        val name = runCatching { tmux.createSession(name = null) }.getOrNull()
        if (name == null) {
            Dialogs.message(
                component, "没能建出新会话 ✗\n\n（tmux 不可用，或者 `new-session` 失败了 ✓）",
                "新建会话", JOptionPane.WARNING_MESSAGE,
            )
        } else {
            println("[admin] 新建了终端会话「$name」✓")
        }
        refresh(); onChanged()
    }

    private fun reopen(info: SessionInfo) {
        val name = runCatching { tmux.createSession(info.name) }.getOrNull()
        if (name == null) {
            Dialogs.message(
                component, "没能重开会话「${info.name}」✗", "重开会话", JOptionPane.WARNING_MESSAGE,
            )
        }
        refresh(); onChanged()
    }

    /**
     * ⚠️ **先问再杀** ✗✓ —— 会话里可能正跑着活儿 ✓。
     *
     * 默认按钮是**「取消」** ✓（`initialValue = 取消` ✓）：这种破坏性动作**不该让回车直接确认** ✗。
     */
    /** **真的弹窗问一句** ✓（生产路径 ✓）—— `component` 这时已经初始化好了 ✓。 */
    private fun askKill(name: String): Boolean {
        val options = arrayOf("结束它", "取消")
        val choice = JOptionPane.showOptionDialog(
            component,
            "结束会话「$name」？\n\n里面正在跑的活儿会一起停掉 ✓（这一步不能撤销 ✓）",
            "结束终端会话",
            JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1],
        )
        return choice == 0
    }

    private fun killSession(name: String) {
        // ⚠️ **"问一句"这一步挪到构造参数里了** ✗✓（见 [confirmKill]）——
        // 这里只管"问了之后做什么" ✓，**不再自己弹模态框** ✗。
        if (!(confirmKill ?: ::askKill)(name)) return
        val ok = runCatching { tmux.killSession(name) }.getOrDefault(false)
        if (ok) {
            runCatching { registry.forget(name) }
            println("[admin] 结束了终端会话「$name」✓")
        } else {
            Dialogs.message(
                component, "没能结束「$name」✗（它可能本来就不在了 ✓）", "结束会话", JOptionPane.WARNING_MESSAGE,
            )
        }
        refresh(); onChanged()
    }

    /**
     * 「进去」= **在系统终端里 attach 上去** ✓ —— 这正是"Server服务端只是管理"的意思 ✓。
     *
     * ⚠️ **只在 macOS 上有这条路** ✗✓（`osascript` 叫 Terminal.app ✓）。
     * 别的平台**如实说不支持** ✓，**不要假装点了一下** ✗（本项目的规矩 ✓）。
     */
    private fun enter(name: String) {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        if (!os.contains("mac")) {
            Dialogs.message(
                component,
                "这个平台还没有「在系统终端里打开」的实现 ✗\n\n" +
                    "你可以自己跑一句 ✓：\n    tmux attach -t $name",
                "进去", JOptionPane.INFORMATION_MESSAGE,
            )
            return
        }
        val tmuxBin = runCatching { dev.aircontrol.daemon.terminal.Tmux.executable() }.getOrNull() ?: "tmux"
        // ⚠️ **拼命令这一步【提成纯函数了** ✗✓（2026-10-01 ✓）】** —— 见 [attachCommand] ✓。
        //   理由：**这是这一段里唯一容易错的地方** ✓（家目录可能带空格 ✓、会话名可能带单引号 ✓），
        //   而它以前**只能靠眼睛看** ✗ —— 想验就得**真的拉起 Terminal.app** ✗（那是个会打扰人的副作用 ✓）。
        val line = attachCommand(home, name, tmuxBin)
        val ok = runCatching {
            ProcessBuilder(
                "osascript", "-e",
                "tell application \"Terminal\" to do script \"${line.replace("\\", "\\\\").replace("\"", "\\\"")}\"",
                "-e", "tell application \"Terminal\" to activate",
            ).start().waitFor() == 0
        }.getOrDefault(false)
        if (!ok) {
            Dialogs.message(
                component, "没能打开系统终端 ✗\n\n你可以自己跑一句 ✓：\n    tmux attach -t $name",
                "进去", JOptionPane.WARNING_MESSAGE,
            )
        }
    }

    /**
     * ⚠️⚠️ **拼出"进去"要执行的那条命令 —— 纯函数** ✗✓（2026-10-01 提出来 ✓）。
     *
     * ## 为什么值得单独一个函数 ✗
     *
     * 它是 [`enter`] 里**唯一容易错的地方** ✓：
     * * **家目录可能带空格** ✓（`/Users/张三/我的 项目` ✓）；
     * * **会话名可能带单引号** ✓（`tmux new -s "it's"` **真的能建出来** ✓）；
     * * **`tmux` 的路径也可能是托管的** ✓（`~/.aircontrol/bin/…` ✓）。
     *
     * **⇒ 而它以前【只能靠眼睛看** ✗**】**：想验就得**真的把 Terminal.app 拉起来** ✗ ——
     * 那是个**会打扰人的副作用** ✓，**不该出现在测试里** ✗。
     *
     * ⇒ 提出来之后 ✓：**命令对不对，一条单测就能钉** ✓（见 `SessionPanelClickTest` ✓），
     * **而"真的去执行"那一步仍留在 [`enter`] 里** ✓ —— **该在平台侧做的，一件没少** ✓。
     */
    internal fun attachCommand(homeDir: java.nio.file.Path, sessionName: String, tmuxBin: String): String =
        "cd ${shellQuote(homeDir.toString())} && " +
            "${shellQuote(tmuxBin)} -u attach -t ${shellQuote(sessionName)}"

    /** 单引号包起来 ✓，里面的单引号按 shell 的规矩转义 ✓。 */
    private fun shellQuote(s: String): String = shellQuoteForTest(s)
}

/**
 * ⚠️ **把一段文本安全地放进单引号里** ✗✓（2026-10-01 提出来 ✓，见 `SessionPanelTest` ✓）。
 *
 * 为什么它值得单独一个函数 ＋ 一条测试 ✗：
 * **它拼出来的东西会被丢给 `osascript` 去执行** ✓ —— 而**会话名是用户起的** ✗✓
 *（`tmux new -s "$(rm -rf ~)"` 这种名字**真的能建出来** ✓）。
 * 拼错一个字符就是**命令注入** ✗，而这条路径上**没有任何别的东西拦着** ✓。
 *
 * 规矩就一条 ✓：**单引号里除了单引号，什么都不特殊** ✓ ——
 * 而单引号本身要写成 `'\''`（**先闭合 ✓、放一个转义过的 ✓、再打开 ✓**）。
 */
internal fun shellQuoteForTest(s: String): String = "'" + s.replace("'", "'\\''") + "'"
