package dev.aircontrol.daemon.desktop

import java.awt.BorderLayout
import java.awt.Color
import java.awt.Desktop
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridLayout
import java.nio.file.Path
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JRadioButton
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.WindowConstants

/**
 * **管理窗口** —— 桌面管理端唯一的那张脸 ✓。
 *
 * 它和 [StatusWindow] 的分工：
 * - [StatusWindow]：**服务进程自己**弹的（.app 直接就是服务那种形态 ✓），窗口里就有连接码 ✓；
 * - 这里：**管理端**（可能是独立进程 ✓）—— 启动时按 [DesktopAdmin.plan] 决定"只开窗"还是"先起服务" ✓，
 *   连接码从 [ConnectCardFile] 读 ✓（服务写的 ✓），关闭时**问一句** ✓。
 *
 * ## 关闭那一下（用户要的就是这个 ✓）
 *
 * > 退出提示是否退出服务进程还是只关闭管理页面 ✓
 *
 * 三选一 ✓ + "记住我的选择" ✓；记住之后不再问 ✓，但每次都能改 ✓（勾选框随时能取消 ✓）。
 * ⚠️ 默认**不替用户决定** ✗：没记住过就一定问 ✓ —— "关闭"这个动作在这里有两种完全不同的后果 ✓，
 * 猜错的那个（把服务关了 / 该关没关）都会让用户意外 ✓。
 */
object AdminWindow {

    private const val REFRESH_MS = 2_000
    private const val LOG_TAIL_LINES = 14

    /** 管理窗口的"谁开着"记录 ✓（和服务的 `service.pid` 一个路子 ✓）。 */
    const val WINDOW_LOCK: String = "admin-window.pid"

    /**
     * **已经开着一个管理窗口吗？开着就把那个抬到前面** ✓✓（2026-09-25 加，用户实测反馈 ✓）。
     *
     * 用户的语义 ✓："服务端启动的时候应该会检查是否有应用已经启动 ✓，**已经启动直接打开之前的** ✓ ——
     * 这是所有应用的逻辑吧 ✓，现在我看会打开**多个服务端，并行运行着**，这很迷惑" ✓。
     *
     * ⚠️ **抬窗口用 `/usr/bin/open -a`** ✓✓ —— **不用 AppleScript** ✗：
     * 那会弹「某个程序想使用 AppleScript」的框 ✓（名字还常显示成别的程序 ✓），点不允许就**静默失效** ✗
     * —— 这个坑项目在「打开实例目录」上踩过 ✓。`open -a` 对**已在运行**的 app 就是"激活它" ✓
     *（不会再起进程 ✓），正是这里要的 ✓✓。
     *
     * @return true = **已经有一个在跑**（调用方就别再开新窗口了 ✓）；false = 没有，且已经把自己记下 ✓
     */
    fun raiseExistingIfAny(home: Path): Boolean {
        val lock = home.resolve(WINDOW_LOCK)
        val alive = runCatching {
            val pid = lock.takeIf { it.toFile().isFile }?.toFile()?.readText()?.trim()?.toLongOrNull()
            pid != null && ProcessHandle.of(pid).map { it.isAlive }.orElse(false)
        }.getOrDefault(false)
        if (alive) {
            runCatching {
                bundlePath()?.let { ProcessBuilder("/usr/bin/open", "-a", it).start() }
            }
            return true
        }
        // 没人在 → **把自己记下** ✓，并挂一个钩子在退出时清掉 ✓（不然下次会把一个死 pid 当成"在跑" ✓）
        runCatching {
            lock.toFile().writeText(ProcessHandle.current().pid().toString())
            Runtime.getRuntime().addShutdownHook(
                Thread { runCatching { lock.toFile().delete() } },
            )
        }
        return false
    }

    /**
     * 这个进程所在的 `.app` 路径 ✓（`java.launcher.path` 给的是
     * `….app/Contents/MacOS/AirControl` ✓ → 往上三级就是 `….app` ✓）。
     *
     * 拿不到就返回 null ✓ —— 调用方会**宁可什么都不做** ✓（抬不起来也别再开一个 ✓）。
     */
    private fun bundlePath(): String? {
        val launcher = System.getProperty("java.launcher.path") ?: return null
        val macos = java.io.File(launcher).parentFile ?: return null      // …/Contents/MacOS
        val contents = macos.parentFile ?: return null                    // …/Contents
        return contents.parentFile?.absolutePath                          // ….app
    }

    fun show(home: Path, port: Int?) {
        SwingUtilities.invokeLater {
            useSystemLookAndFeel()
            runCatching { build(home, port) }
                .onFailure { println("[admin] 管理窗口没起来：${it.message}") }
        }
    }

    /**
     * **换成系统外观** ✓✓（2026-09-25 加，用户说"UI 太丑" ✓ —— 这条是头号原因 ✓）。
     *
     * 以前整个项目**没设过外观** ✗ → Swing 用的是 Java 默认的 **Metal** ✓ ——
     * 那种灰扑扑的九十年代样子 ✓，和 macOS 上任何一个正常应用摆在一起都很扎眼 ✓。
     * 设成系统外观之后 macOS 上就是 **Aqua** ✓：原生按钮 ✓、原生滚动条 ✓、系统字体 ✓。
     *
     * ⚠️ **必须在创建任何组件之前调** ✓（Swing 的外观是全局的、且只在组件创建时读取 ✓）——
     * 所以放在 `invokeLater` 的第一行 ✓。
     * ⚠️ 失败**不能影响窗口** ✓（`runCatching` 包住 ✓）：拿不到系统外观就退回默认的 ✓，
     * 丑一点总比开不出来强 ✓。
     */
    private fun useSystemLookAndFeel() {
        runCatching {
            javax.swing.UIManager.setLookAndFeel(
                javax.swing.UIManager.getSystemLookAndFeelClassName(),
            )
        }
    }

    private fun build(home: Path, requestedPort: Int?) {
        val frame = JFrame("AirControl 管理端")
        frame.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE

        val root = JPanel(BorderLayout(0, 10))
        root.border = BorderFactory.createEmptyBorder(14, 16, 14, 16)

        val stateLabel = JLabel(" ")
        stateLabel.font = stateLabel.font.deriveFont(Font.BOLD, 14f)

        // ── **连接码：二选一** ✓✓（2026-09-25 加，用户要求② ✓）────────────────────
        //
        // 用户原话 ✓："连接码应该是一个**圆圈那种二选一** ✓，**默认选中临时码** ✓，显示码 ✓，
        // 后面还有给**刷新按钮** ✓，提示**刷新后之前连接将失效** ✓。勾选永久码 → 临时码也灰色 ✓
        // 提示失效 ✓；从永久码勾选临时码 → 永久码也灰色 ✓ 提示失效 ✓；**下次再选中就重新生成** ✓。"
        //
        // ⚠️ 真正的"生成/作废"在**执行端**里做 ✓（`/local/code` ✓ —— 窗口是另一个进程 ✓，
        // 碰不到执行端内存 ✓）。这里只负责**显示**和**发指令** ✓。
        val codePanel = JPanel(BorderLayout(0, 4))
        val codeTop = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0))
        codeTop.add(JLabel("连接码："))
        val tempRadio = JRadioButton("临时码", true)
        val permRadio = JRadioButton("永久码")
        javax.swing.ButtonGroup().apply {
            add(tempRadio)
            add(permRadio)
        }
        val refreshCodeBtn = JButton("刷新")
        codeTop.add(tempRadio)
        codeTop.add(permRadio)
        codeTop.add(refreshCodeBtn)
        val codeValue = JLabel("（还没读到 —— 执行端起来后这里会显示）")
        // 码要**看得清** ✓（这是用户开这个窗口的主要目的 ✓）—— 大号等宽 ✓
        codeValue.font = Font(Font.MONOSPACED, Font.BOLD, 22)
        val codeHint = JLabel(" ")
        codeHint.font = codeHint.font.deriveFont(11f)
        codePanel.add(codeTop, BorderLayout.NORTH)
        codePanel.add(codeValue, BorderLayout.CENTER)
        codePanel.add(codeHint, BorderLayout.SOUTH)

        val top = JPanel(GridLayout(2, 1, 0, 10))
        top.add(stateLabel)
        top.add(codePanel)
        root.add(top, BorderLayout.NORTH)

        // ⚠️ **卡片和日志不再对半分** ✓✓（2026-09-25 改，用户说"UI 太丑" ✓）：
        // 原来 `GridLayout(2,1)` 是**各占一半** ✗ → 卡片（就五六行 ✓）被拉得空荡荡 ✓、
        // 日志（真正要看的 ✓）反而只有半屏 ✓ —— 比例完全反了 ✓。
        // 现在：卡片按**内容高度**给 ✓、日志吃掉剩下的全部 ✓✓。
        val mid = JPanel(BorderLayout(0, 8))
        // ⚠️⚠️ **卡片不再是"像输入框"的文本区了** ✓✓（2026-09-25 改，用户要求③ ✓）。
        //
        // 用户原话 ✓："我觉得现在上面显示 ip 等**放到一个类似编辑框** ✓，这样的 UI 不合适 ✓。"
        // 他对 ✓：`JTextArea` 看起来**像能编辑** ✓（其实不能 ✓），而且地址挤成一坨 ✓。
        // 现在改成**一行一行** ✓：标签 + 主机 + 说明 + **复制按钮** ✓✓ —— 一眼看清、一下抄走 ✓。
        val cardPanel = JPanel().apply {
            layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
            background = Color(0xF7, 0xF7, 0xF7)
        }
        val logArea = JTextArea(8, 46).apply {
            isEditable = false
            // 11 → **12** ✓：原来那号字在 Retina 上小得费眼 ✓（用户说丑 ✓，小字是原因之一 ✓）
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
            // ⚠️ **日志也要换行** ✓✓（2026-09-25 改，用户实测反馈 ✓）：
            // 执行端那些日志行很长（`/screen attach … 采集=… 编码=… 画质=…` ✓）✗ →
            // 不换行就**只能横着滚** ✓，等于看不见后半句 ✓。日志本来就是给人扫的 ✓，换行更好读 ✓。
            lineWrap = true
            wrapStyleWord = true
        }
        val cardScroll = JScrollPane(cardPanel)
        cardScroll.preferredSize = java.awt.Dimension(560, 132)
        mid.add(cardScroll, BorderLayout.NORTH)
        mid.add(JScrollPane(logArea), BorderLayout.CENTER)
        root.add(mid, BorderLayout.CENTER)

        // 能力位（屏幕控制 / 文字输入 ✓）—— 由**服务**写进 input.txt ✓，窗口只读 ✓。
        // 为什么不在窗口里现算：窗口可能是个独立进程 ✗，它根本没有 HostInput ✓；
        // 而"缺哪个权限"恰恰是用户最需要看到的东西 ✓（项目规矩：能力必须可见 ✓）。
        val capsLabel = JLabel(" ")
        capsLabel.font = capsLabel.font.deriveFont(12f)

        val buttons = JPanel()
        val startBtn = JButton("启动服务")
        val stopBtn = JButton("停止服务")
        val restartBtn = JButton("重启执行端")
        val settingsBtn = JButton("去开权限")
        val dirBtn = JButton("打开实例目录")
        val refreshBtn = JButton("刷新")
        buttons.add(startBtn)
        buttons.add(stopBtn)
        buttons.add(restartBtn)
        buttons.add(settingsBtn)
        buttons.add(dirBtn)
        buttons.add(refreshBtn)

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

        val south = JPanel(GridLayout(3, 1, 0, 6))
        south.add(capsLabel)
        south.add(buttons)
        south.add(hint)
        root.add(south, BorderLayout.SOUTH)

        /** 当前这一眼看到的状态 —— 按钮和关闭逻辑都用它 ✓（避免各自再探一次、得出不同结论 ✗）。 */
        var record: ServiceStatus.PidRecord? = null
        var alive = false
        var answers = false

        /** 防止定时器把后台线程堆起来 ✓（同一时刻只允许一个在飞 ✓）。 */
        val codeBusy = java.util.concurrent.atomic.AtomicBoolean(false)

        /** 复制到剪贴板 ✓（失败不吭声也别崩 ✗ —— 复制不了总比窗口崩了强 ✓）。 */
        fun copyToClipboard(text: String, button: JButton) {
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

        /**
         * **把连接卡画成一行一行** ✓✓（2026-09-25 加，用户要求③ ✓）。
         *
         * 数据靠 [ConnectCardFile.parse] ✓（纯函数、单独测过 ✓）—— 这里只管画 ✓。
         * 每行：标签 / 主机 / 说明 / **复制地址** ✓；端口三行都一样 ✓，
         * 所以**只在顶上放一次** + 一个复制按钮 ✓（每行都放一遍是噪音 ✗）。
         */
        fun renderCard(port: Int?) {
            cardPanel.removeAll()
            val text = ConnectCardFile.read(home.resolve(ConnectCardFile.FILE_NAME).toFile())
            if (text == null) {
                cardPanel.add(JLabel("（还没有连接卡 —— 服务启动后会写一份到 ${ConnectCardFile.FILE_NAME} ✓）"))
                cardPanel.revalidate(); cardPanel.repaint(); return
            }
            val (cardPin, rows) = ConnectCardFile.parse(text)
            // 第一行：连接码 + 端口（都带复制 ✓）
            val head = JPanel(FlowLayout(FlowLayout.LEFT, 8, 2))
            if (cardPin != null) {
                head.add(JLabel("连接码："))
                val pinLabel = JLabel(cardPin).apply { font = Font(Font.MONOSPACED, Font.BOLD, 15) }
                head.add(pinLabel)
                head.add(JButton("复制连接码").apply { addActionListener { copyToClipboard(cardPin, this) } })
            }
            if (port != null) {
                head.add(JLabel("　端口："))
                head.add(JLabel("$port").apply { font = Font(Font.MONOSPACED, Font.BOLD, 15) })
                head.add(JButton("复制端口").apply { addActionListener { copyToClipboard("$port", this) } })
            }
            cardPanel.add(head)
            rows.forEach { r ->
                val row = JPanel(FlowLayout(FlowLayout.LEFT, 8, 2))
                row.add(JLabel(r.label).apply { preferredSize = java.awt.Dimension(66, 18) })
                // 主机用等宽 ✓（数字容易看错位 ✓）
                row.add(JLabel(r.host).apply {
                    font = Font(Font.MONOSPACED, Font.PLAIN, 12)
                    preferredSize = java.awt.Dimension(150, 18)
                })
                row.add(JLabel(r.note))
                row.add(JButton("复制地址").apply { addActionListener { copyToClipboard(r.host, this) } })
                cardPanel.add(row)
            }
            cardPanel.add(JPanel().apply {
                layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
                isOpaque = false
            })
            cardPanel.revalidate()
            cardPanel.repaint()
        }

        /** 把一次结果贴到界面上 ✓（**必须在界面线程上调** ✓）。 */
        fun applyCodeState(st: LocalCode.State?) {
            if (st == null) return
            // ⚠️ **置灰但不禁用** ✓✓：用户说的是"另一个灰色 + 提示失效" ✓，
            // 但它**必须还能点** ✗ —— 不然切不回去 ✓（"下次再选中就重新生成"就没法发生了 ✗）。
            tempRadio.isSelected = !st.isPerm
            permRadio.isSelected = st.isPerm
            tempRadio.foreground = if (st.isPerm) Color.GRAY else null
            permRadio.foreground = if (st.isPerm) null else Color.GRAY
            codeValue.text = st.code
            codeHint.text = if (st.isPerm) {
                "${st.hint}　（当前用永久码 ✓ —— 临时码已失效 ✓）"
            } else {
                "${st.hint}　（当前用临时码 ✓ —— 永久码已失效 ✓）"
            }
        }

        /** 问一次当前状态 ✓；[port] 为空表示服务没在跑 ✓。 */
        fun pullCodeState(port: Int?) {
            if (port == null) {
                SwingUtilities.invokeLater {
                    codeValue.text = "（服务没在跑 —— 起来后这里会显示）"
                    codeHint.text = " "
                }
                return
            }
            if (!codeBusy.compareAndSet(false, true)) return
            Thread {
                runCatching {
                    val token = LocalCode.readToken(home)
                    val r = LocalCode.call(port, token, "status")
                    SwingUtilities.invokeLater {
                        r.onSuccess { applyCodeState(it) }
                            .onFailure { codeHint.text = "读连接码失败：${it.message}" }
                    }
                }
                codeBusy.set(false)
            }.apply { isDaemon = true }.start()
        }

        /** 切模式 / 刷新 ✓ —— 都是"发一条指令给执行端" ✓，同样走后台线程 ✓。 */
        fun pushCode(action: String, mode: String?) {
            val rec = record ?: return
            if (!answers) {
                codeHint.text = "服务还没应答 —— 等一下再试 ✓"
                return
            }
            if (!codeBusy.compareAndSet(false, true)) return
            codeHint.text = "⏳ 正在让执行端换码……"
            Thread {
                runCatching {
                    val token = LocalCode.readToken(home)
                    val r = LocalCode.call(rec.port, token, action, mode)
                    SwingUtilities.invokeLater {
                        r.onSuccess { applyCodeState(it) }
                            .onFailure { codeHint.text = "换码失败：${it.message}" }
                        // 卡片是执行端重写的 ✓ → 顺手把它也读一遍 ✓（不然这里还显示旧码 ✓）
                        renderCard(rec.port)
                    }
                }
                codeBusy.set(false)
            }.apply { isDaemon = true }.start()
        }

        tempRadio.addActionListener { if (tempRadio.isSelected) pushCode("switch", "temp") }
        permRadio.addActionListener { if (permRadio.isSelected) pushCode("switch", "perm") }
        refreshCodeBtn.addActionListener { pushCode("refresh", null) }

        fun refresh() {
            record = ServiceStatus.read(home.resolve(ServiceStatus.FILE_NAME).toFile())
            val rec = record
            alive = rec != null && ServiceStatus.pidAlive(rec.pid)
            answers = rec != null && alive && ServiceStatus.portAnswers(rec.port)
            val state = DesktopAdmin.plan(rec, alive, answers)
            stateLabel.text = when (state) {
                ServiceStatus.Launch.ATTACH -> "✅ 服务运行中 —— pid=${rec?.pid} 端口=${rec?.port} 版本=${rec?.version?.ifBlank { "未知" }}"
                ServiceStatus.Launch.ATTACH_WAIT -> "⏳ 服务在启动中 —— pid=${rec?.pid} 端口=${rec?.port}（进程活着，端口还没应答）"
                ServiceStatus.Launch.START_SERVICE -> "⛔ 服务没在跑 —— 点「启动服务」起一个 ✓"
            }
            val uptime = rec?.startedAtMs?.takeIf { it > 0 }?.let {
                val sec = (System.currentTimeMillis() - it) / 1000
                "已运行 ${sec / 60} 分 ${sec % 60} 秒"
            } ?: ""
            if (uptime.isNotEmpty()) stateLabel.text += "　$uptime"

            renderCard(rec?.port)
            logArea.text = tail(DesktopAdmin.serviceLog(home), LOG_TAIL_LINES)

            // 连接码的状态得**问执行端** ✓（窗口是另一个进程 ✓，见 codePanel 的注释 ✓）。
            // ⚠️ 放**后台线程** ✓：本地调用正常几毫秒 ✓，但执行端没起来时 connectTimeout 是 1.5 秒 ✗ ——
            // 而这个函数是**定时器**在界面线程上叫的 ✓，卡在这儿整个窗口就不动了 ✗。
            pullCodeState(rec?.port)
                ?: "（还没有日志 —— 由管理端起的服务会把输出写进 ${DesktopAdmin.SERVICE_LOG_NAME} ✓）"
            startBtn.isEnabled = state == ServiceStatus.Launch.START_SERVICE
            stopBtn.isEnabled = state != ServiceStatus.Launch.START_SERVICE
            restartBtn.isEnabled = state != ServiceStatus.Launch.START_SERVICE

            val caps = InputStateFile.read(home.resolve(InputStateFile.FILE_NAME).toFile())
            // ⚠️ **两条权限分开写清** ✓✓（2026-09-25 改，用户实测反馈 ✓）：
            // 以前只显示"屏幕控制 / 文字输入" ✗ —— 那两个**都是「辅助功能」** ✓，而
            // **「屏幕录制」从来没出现在界面上** ✗✓ → 用户在系统设置里看到"AirControl 亮着" ✓
            // 就以为那个开关管画面 ✗ → 怎么对都对不上 ✓。现在**并列两行** ✓，缺哪个一目了然 ✓。
            capsLabel.text = when {
                caps == null -> "（还没有能力位信息 —— 服务启动几秒后会写一份 ✓）"
                else -> buildString {
                    append(
                        if (caps.screenOk) "✅ 看画面（屏幕录制）：已授权"
                        else "⚠️ 看画面（屏幕录制）：${caps.screenReason}",
                    )
                    append("<br>")
                    if (caps.clickOk && caps.textOk) {
                        append("✅ 控制这台电脑（辅助功能）：已授权")
                    } else {
                        append("⚠️ 控制这台电脑（辅助功能）：")
                        append(if (!caps.clickOk) caps.clickReason else caps.textReason)
                    }
                }
            }
            // Swing 的 JLabel 认简单 HTML ✓ —— 不包一层的话 `<br>` 会**原样显示**出来 ✗（这坑谁都踩过 ✓）
            // ⚠️ **同样给宽度约束** ✓✓（用户原话："权限相关的也是要合理换行" ✓）：
            // 权限那两行是长句 ✓（尤其"缺「辅助功能」权限…→ 系统设置 → 隐私与安全性 → 辅助功能 → 勾上…" ✓）
            // → 不约束宽度就**横着跑出去** ✗。520 和底部提示用同一档 ✓，视觉上对齐 ✓。
            if (caps != null) {
                capsLabel.text = "<html><body style='width:520px'>" + capsLabel.text + "</body></html>"
            }
            settingsBtn.isVisible = caps?.settingsUrl != null || caps?.screenSettingsUrl != null
            settingsBtn.text = "去开权限"
        }

        startBtn.addActionListener {
            startBtn.isEnabled = false
            stateLabel.text = "⏳ 正在起服务进程……（真实启动要 ~35 秒：自检 + 连接卡）"
            Thread {
                val pid = DesktopAdmin.startService(home, requestedPort ?: record?.port)
                if (pid == null) {
                    SwingUtilities.invokeLater { stateLabel.text = "❌ 服务没起来（看看 ${DesktopAdmin.SERVICE_LOG_NAME}）" }
                    return@Thread
                }
                val ok = DesktopAdmin.waitForService(requestedPort ?: record?.port ?: 8080)
                SwingUtilities.invokeLater {
                    stateLabel.text = if (ok) "✅ 服务已起来（pid=$pid）" else "⚠️ 起来了但 90 秒内没应答（看日志尾巴）"
                    refresh()
                }
            }.start()
        }
        stopBtn.addActionListener {
            val rec = record ?: return@addActionListener
            stopBtn.isEnabled = false
            stateLabel.text = "⏳ 正在停服务（pid=${rec.pid}）……"
            Thread {
                val ok = DesktopAdmin.stopService(rec.pid)
                SwingUtilities.invokeLater {
                    stateLabel.text = if (ok) "✅ 服务已停" else "⚠️ 服务没停下来（pid=${rec.pid}）"
                    refresh()
                }
            }.start()
        }
        dirBtn.addActionListener {
            // ⚠️ **必须用 `/usr/bin/open`** ✗✓（2026-09-25 修，实测踩到 ✓）：
            // 原来用的是 `Desktop.getDesktop().open(...)` ✗ —— 在 macOS 上它走的是 **AppleScript** ✓，
            // 于是系统弹出「**某个程序想使用 AppleScript**」的框 ✓，实测原话：
            //     "An application in **Visual Studio Code** wants to use AppleScript." ✗✓
            //（因为 app 当时是从 VS Code 的终端里 `open` 起来的 ✓，负责人就成了 VS Code ✓）
            // → 用户**完全看不懂**（"VS Code 关我什么事？"✓），而且点「不允许」之后
            //   这个按钮**静默失效** ✗（项目最忌讳的"点了没反应" ✗）。
            // 隔壁「去开权限」的注释里**早就写下这条教训**了 ✓ —— 这里跟着照做 ✓。
            runCatching {
                ProcessBuilder("/usr/bin/open", home.toFile().absolutePath).start()
            }.onFailure { JOptionPane.showMessageDialog(frame, "打不开目录：${it.message}") }
        }
        refreshBtn.addActionListener { refresh() }
        // 「去开权限」：**必须用 /usr/bin/open** ✓ —— 项目在 macOS 上踩过 `Desktop.browse`
        // 打不开系统设置页的坑（表现为"点了没反应" ✗），换成它就好了 ✓。
        settingsBtn.addActionListener {
            val url = InputStateFile.read(home.resolve(InputStateFile.FILE_NAME).toFile())?.settingsUrl ?: return@addActionListener
            runCatching { ProcessBuilder("/usr/bin/open", url).start() }
                .onFailure { JOptionPane.showMessageDialog(frame, "打不开设置页：${it.message}") }
        }
        // 「重启执行端」= 先停再起 ✓（权限授了之后要重启才生效 ✓ —— 服务自己也会检测并自动重启一次 ✓）
        restartBtn.addActionListener {
            val rec = record ?: return@addActionListener
            restartBtn.isEnabled = false
            stateLabel.text = "⏳ 正在重启执行端（pid=${rec.pid}）……"
            Thread {
                DesktopAdmin.stopService(rec.pid)
                val pid = DesktopAdmin.startService(home, requestedPort ?: rec.port)
                val ok = pid != null && DesktopAdmin.waitForService(requestedPort ?: rec.port)
                SwingUtilities.invokeLater {
                    stateLabel.text = if (ok) "✅ 已重启（pid=$pid）" else "⚠️ 重启后 90 秒内没应答（看日志尾巴）"
                    refresh()
                }
            }.start()
        }

        // ── 关闭：问，或者照记住的办 ✓ ────────────────────────────────────────
        val closeFile = home.resolve(ServiceStatus.CLOSE_FILE_NAME).toFile()

        // ── 兜底，也是**唯一一条一定跑得到**的：JVM 关闭钩子 ✓ ──────────────────
        //
        // 为什么需要它 ✓：`Cmd+Q`／菜单里的「退出」**不走** windowClosing ✗（实测 ✓），
        // 而 `Desktop.setQuitHandler` 在这台机器上也**没被触发** ✗ → 那条路本来会**绕过**"问一句" ✓，
        // 于是用户以为"一起退服务"，服务其实还在跑 ✗。关闭钩子**任何退出路径都会跑** ✓。
        //
        // 它能做与不能做 ✓：**不能弹对话框** ✗（退出过程中弹窗不可靠 ✗）。所以规矩是：
        // **记住过「一起退服务」就照办 ✓；没记住就什么都不做** ✓ —— 后者是安全默认 ✓
        //（关管理端绝不误杀服务 ✓；要停服务有按钮 ✓、也随时能再开管理端选一次 ✓）。
        Runtime.getRuntime().addShutdownHook(
            Thread {
                if (ServiceStatus.readRememberedClose(closeFile) != ServiceStatus.CloseAction.QUIT_SERVICE) {
                    return@Thread
                }
                val rec = ServiceStatus.read(home.resolve(ServiceStatus.FILE_NAME).toFile()) ?: return@Thread
                if (ServiceStatus.pidAlive(rec.pid)) {
                    println("[admin] 退出：按记住的选择一起停掉服务（pid=" + rec.pid + "）✓")
                    DesktopAdmin.stopService(rec.pid)
                }
            },
        )
        frame.addWindowListener(object : java.awt.event.WindowAdapter() {
            override fun windowClosing(e: java.awt.event.WindowEvent) {
                when (val action = ServiceStatus.decideClose(ServiceStatus.readRememberedClose(closeFile))) {
                    ServiceStatus.CloseAction.QUIT_SERVICE -> {
                        record?.takeIf { alive }?.let { DesktopAdmin.stopService(it.pid) }
                        frame.dispose()
                    }
                    ServiceStatus.CloseAction.CLOSE_WINDOW_ONLY -> frame.dispose()
                    null -> askAndClose(frame, closeFile) { refresh() }
                }
            }
        })

        refresh()
        Timer(REFRESH_MS) { refresh() }.start()
        // ⚠️⚠️ **这一行原来漏了** ✗✓（2026-09-25 修，用户报的"窗口是空的"就是这个 ✓）：
        // `root` 面板建好了 ✓（三段都在 ✓）却**从没挂到窗口上** ✗ → `pack()` 拿到的是一张空内容 ✓
        // → 窗口只有标题栏、**整片空白** ✗✓。诊断实测：`contentPane 组件数=0 / root 子组件=3 /
        // root 尺寸=0x0 / frame 尺寸=0x32` ✓ —— "内容压根没挂上" ✓，不是"挂上了没画出来" ✓。
        // （`StatusWindow` 那边一直有这一行 ✓ —— 我一开始看的就是那一份 ✗，于是张冠李戴了 ✓。）
        frame.contentPane = root
        frame.pack()
        frame.setLocationRelativeTo(null)
            frame.isVisible = true
    }

    /**
     * 问那一句 ✓ —— 三个选项**平铺**（不是"确定/取消" ✗）：
     * 这里没有"默认动作" ✓，两个选项都是正常意图 ✓，第三个是"我反悔了" ✓。
     */
    private fun askAndClose(frame: JFrame, closeFile: java.io.File, onDone: () -> Unit) {
        val remember = JCheckBox("记住我的选择（下次不再问 ✓）")
        val panel = JPanel(GridLayout(2, 1))
        panel.add(JLabel("关闭这个窗口时，服务进程要一起退出吗？"))
        panel.add(remember)
        val options = arrayOf("一起退出服务进程", "只关这个窗口", "取消")
        val choice = JOptionPane.showOptionDialog(
            frame, panel, "关闭 AirControl 管理端",
            JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[1],
        )
        val action = when (choice) {
            0 -> ServiceStatus.CloseAction.QUIT_SERVICE
            1 -> ServiceStatus.CloseAction.CLOSE_WINDOW_ONLY
            else -> return                       // 取消 / 直接关掉对话框 → 什么都不做 ✓
        }
        if (remember.isSelected) ServiceStatus.writeRememberedClose(closeFile, action)
        if (action == ServiceStatus.CloseAction.QUIT_SERVICE) {
            val rec = ServiceStatus.read(closeFile.parentFile.resolve(ServiceStatus.FILE_NAME))
            rec?.takeIf { ServiceStatus.pidAlive(it.pid) }?.let { DesktopAdmin.stopService(it.pid) }
        }
        onDone()
        frame.dispose()
    }

    /** 日志尾巴 ✓（读不动 / 没有就 null ✓ —— 窗口显示"还没有日志" ✓，不要假装有 ✗）。 */
    fun tail(file: java.io.File, lines: Int): String? = runCatching {
        if (!file.isFile) return null
        // ⚠️ **条目之间空一行** ✓✓（2026-09-25 加，用户要求④ ✓）—— 见 [separateEntries] ✓。
        separateEntries(file.readLines().takeLast(lines)).joinToString("\n")
    }.getOrNull()

    /**
     * **日志条目之间空一行** ✓✓（2026-09-25 加，用户要求④ ✓）。
     *
     * 用户原话 ✓："下面是日志框吧 ✓，每条日志应该换行 ✓，**不同条的追加日志应该隔行显示** ✓。"
     *
     * 为什么要"认出条目边界" ✗：一条日志常常占**好几行** ✓（换行开着之后更明显 ✓），
     * 无脑每行都空一行 ✗ 会把一条自己的续行也切开 ✓ —— 那就成了"更难看" ✗。
     *
     * 认法 ✓：执行端每条日志都以 `HH:MM:SS [daemon]` **开头** ✓，续行没有时间戳 ✓。
     * 所以：**遇到带时间戳的行**就在它前面空一行 ✓（第一条除外 ✓）。
     *
     * 纯函数 ✓：不碰文件 ✓，能单测 ✓（这种"看起来只是排版"的东西最容易悄悄坏掉 ✓）。
     */
    fun separateEntries(lines: List<String>): List<String> {
        val out = mutableListOf<String>()
        val stamp = Regex("^\\d{2}:\\d{2}:\\d{2}\\s")
        lines.forEach { line ->
            if (stamp.containsMatchIn(line) && out.isNotEmpty() && out.last().isNotEmpty()) out += ""
            out += line
        }
        return out
    }
}
