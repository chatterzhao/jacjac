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
import javax.swing.ImageIcon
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
 * **Server服务端窗口** —— 桌面Server服务端窗口唯一的那张脸 ✓。
 *
 * 它和 [StatusWindow] 的分工：
 * - [StatusWindow]：**服务进程自己**弹的（.app 直接就是服务那种形态 ✓），窗口里就有连接码 ✓；
 * - 这里：**Server服务端窗口**（可能是独立进程 ✓）—— 启动时按 [DesktopAdmin.plan] 决定"只开窗"还是"先起服务" ✓，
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

    /** Server服务端窗口的"谁开着"记录 ✓（和服务的 `service.pid` 一个路子 ✓）。 */
    const val WINDOW_LOCK: String = "admin-window.pid"

    /** Server服务端窗口的标题 ✓（**一处定义** ✓：建 `JFrame` 用它 ✓，Windows 上按它找窗口也用它 ✓）。 */
    const val WINDOW_TITLE: String = "AirControl Server服务端 · Server服务端窗口"

    /**
     * 「已经有一个在跑吗」—— **三态** ✓✓（2026-09-26 改 ✓）。
     *
     * 为什么不是 `Boolean` ✗：以前只有"有/没有" ✓，于是 Windows 上（那时**没有**抬窗口的实现 ✗）
     * 照样打印「已经把它抬到前面了」✓，而屏幕上什么都没发生 ✗ —— "看起来成功了"正是最坏的一类 ✓。
     * 现在**抬没抬起来分开说** ✓：做不到就老实说"已经开着，但没能抬到前台" ✓。
     */
    enum class Existing {
        /** 没有别的窗口 ✓（**并且已经把自己记下了** ✓）。 */
        NONE,

        /** 有，而且**真的抬到前台了** ✓。 */
        RAISED,

        /** 有，但**没抬起来** ✗（比如 Windows 上按标题没找到 ✓）—— 调用方别谎报 ✓。 */
        RUNNING,
    }

    /**
     * **已经开着一个Server服务端窗口吗？开着就把那个抬到前面** ✓✓（2026-09-25 加，用户实测反馈 ✓）。
     *
     * 用户的语义 ✓："Server服务端启动的时候应该会检查是否有应用已经启动 ✓，**已经启动直接打开之前的** ✓ ——
     * 这是所有应用的逻辑吧 ✓，现在我看会打开**多个Server服务端，并行运行着**，这很迷惑" ✓。
     *
     * ⚠️ **抬窗口用 `/usr/bin/open -a`** ✓✓ —— **不用 AppleScript** ✗：
     * 那会弹「某个程序想使用 AppleScript」的框 ✓（名字还常显示成别的程序 ✓），点不允许就**静默失效** ✗
     * —— 这个坑项目在「打开实例目录」上踩过 ✓。`open -a` 对**已在运行**的 app 就是"激活它" ✓
     *（不会再起进程 ✓），正是这里要的 ✓✓。
     *
     * ⚠️ Windows 上原来**只判不抬** ✗✓（2026-09-26 补 ✓）：那边没有 `open -a` ✓，
     * 于是照样报"抬起来了"却什么都没发生 ✗ —— 现在按窗口标题抬 ✓（见 [WindowRaise] ✓）。
     *
     * ⚠️⚠️ **这个函数只"看"，不"记"** ✗✓（2026-09-26 修 ✓）：
     * 原来它在"没人在"时顺手把**调用它的进程**的 pid 记下来 ✓ ——
     * 而它现在还会被**服务进程**调用（终端里按 `a` ✓）→ 锁里存的就变成**服务的 pid** ✗✓。
     * 后果实测过 ✗：窗口关掉之后锁还在（服务还活着 ✓）→ 再按 `a` 会说
     * 「已经有一个主面板在跑」✓，然后去抬一个**已经不在的窗口** ✗ → 用户**再也打不开面板** ✗✓。
     * 所以：**登记只能由Server服务端窗口自己来** ✓（见 [register] ✓）。
     */
    fun raiseExistingIfAny(home: Path): Existing {
        val lock = home.resolve(WINDOW_LOCK)
        val alive = runCatching {
            val pid = lock.takeIf { it.toFile().isFile }?.toFile()?.readText()?.trim()?.toLongOrNull()
            pid != null && ProcessHandle.of(pid).map { it.isAlive }.orElse(false)
        }.getOrDefault(false)
        if (!alive) return Existing.NONE

        runCatching {
            bundlePath()?.let { ProcessBuilder("/usr/bin/open", "-a", it).start() }
        }
        val raised = runCatching { WindowRaise.byTitle(WINDOW_TITLE) }.getOrDefault(false)
        return if (raised) Existing.RAISED else Existing.RUNNING
    }

    /**
     * **Server服务端窗口把自己登记下来** ✓（写出自己的 pid ✓ + 退出时清掉 ✓）。
     *
     * ⚠️ 只有**真的要开窗口**的那条路才能调 ✓（`admin` 分支 ✓）；
     * **服务进程绝不能调** ✗ —— 那会把服务的 pid 记成"窗口在跑" ✓，
     * 于是窗口关掉之后用户**再也打不开**面板 ✗✓（理由见 [raiseExistingIfAny] ✓）。
     */
    fun register(home: Path) {
        runCatching {
            home.resolve(WINDOW_LOCK).toFile().writeText(ProcessHandle.current().pid().toString())
            Runtime.getRuntime().addShutdownHook(
                Thread { runCatching { home.resolve(WINDOW_LOCK).toFile().delete() } },
            )
        }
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
                .onFailure { println("[admin] Server服务端窗口没起来：${it.message}") }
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
        val frame = JFrame(WINDOW_TITLE)
        frame.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE

        // ⚠️ **「终端会话」那一区** ✓（2026-10-01 加 ✓）—— 声明在这儿是因为
        // 布局代码（下面不远 ✓）就要把它挂上去 ✓，而 `refresh()`（更下面 ✓）要用它刷新 ✓
        // ⇒ **必须先声明** ✗✓（Kotlin 的局部变量不能先用后声明 ✓）。
        // 初值 null ✓：真正 new 出来是在布局那一段 ✓。
        var sessions: SessionPanel? = null
        // ⚠️ 「连接设备」页自己持有一份会话面板 ✓（见那边的 KDoc ✓）
        var sessionPanelRef: SessionPanel? = null

        // ⚠️⚠️ **`root` 必须是 [ScrollablePanel] ✗✓**（2026-10-01 改，用户报"宽度" ✓）：
        // 它原来是光秃秃的 `JPanel` ✓ ⇒ `JViewport` 只会把它取成 `max(首选, 视口)` ✗ ——
        // **首选宽一旦大于视口就【直接切掉】✗**（横向条又设成了 `NEVER` ✗ ⇒ 连滚都滚不到 ✓）。
        // 改成 `ScrollablePanel(trackWidth = true)` 之后 ✓：**宽度【永远等于视口】✓**
        // ⇒ 内容自己换行 ✓、横向永不溢出 ✓（用户给的两个选项里选的"自适应" ✓，理由见那个类 ✓）。
        val root = ScrollablePanel(trackWidth = true).apply { layout = BorderLayout(0, 10) }
        root.border = BorderFactory.createEmptyBorder(14, 16, 14, 16)

        // ⚠️⚠️ **顶部状态拆成两行** ✓✓（2026-09-25 改，用户原话 ✓：
        // "Server服务端顶部状态，那张第一行看着**乱了** ✓，运行中、pid、端口、版本、运行时间 ✓
        //  都值得**好好布局** ✓。其中**端口**下面连接信息区域有了 ✓，所以应该**移除** ✓。"）
        //
        // 以前是一行里塞五段 ✓（`✅ 服务运行中 —— pid=… 端口=… 版本=… 已运行…`）✗ →
        // 读的人得自己在一串破折号里找重点 ✓。现在：**第一行只说状态** ✓（大字加粗 ✓），
        // **第二行小字放细节** ✓（pid · 版本 · 已运行 ✓，用中点分隔 ✓）—— 层次一眼分明 ✓。
        // ⚠️ **端口从这儿拿掉** ✓：它在下面的「连接信息」框里有专门一行 ✓（还带复制按钮 ✓），
        // 同一件事说两遍只会让人怀疑"这俩是一个吗" ✗。
        val stateLabel = JLabel(" ")
        stateLabel.font = stateLabel.font.deriveFont(Font.BOLD, 15f)
        val stateDetail = JLabel(" ")
        stateDetail.font = stateDetail.font.deriveFont(11f)
        stateDetail.foreground = Color.GRAY
        val statePanel = JPanel().apply {
            layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
            isOpaque = false
        }
        // ⚠️⚠️ **只放"状态"这一行，细节那行【单独出去占一整行】✗✓**
        //（2026-10-01 改，用户 2026-09-29 第 4(b) 条「运行时间合理布局」✓ —— 这条一直没做完 ✗）
        //
        // 病 ✓（量出来的 ✓）：第一行是 `BorderLayout(CENTER=状态, EAST=按钮)` ✓ ——
        // **`EAST` 永远先拿满自己的首选宽（491）✓，`CENTER` 拿剩下的那点 ✗**
        // ⇒ 细节行挤在 CENTER 里只剩 ~252 点 ✗ ⇒ **「已运行 1 小时…」被切成省略号** ✗✓
        //（整页图上看得清清楚楚 ✓，而它**从来没进过任何一张截图** ✗ —— 直到加了整页图 ✓）。
        //
        // ⇒ 治法是**把这行挪出被按钮挤的那个格 ✓**，让它**独占一整行 ✓**（见下面 `top` ✓）。
        statePanel.add(stateLabel)

        // ── **连接码：二选一** ✓✓（2026-09-25 加，用户要求② ✓）────────────────────
        //
        // 用户原话 ✓："连接码应该是一个**圆圈那种二选一** ✓，**默认选中临时码** ✓，显示码 ✓，
        // 后面还有给**刷新按钮** ✓，提示**刷新后之前连接将失效** ✓。勾选永久码 → 临时码也灰色 ✓
        // 提示失效 ✓；从永久码勾选临时码 → 永久码也灰色 ✓ 提示失效 ✓；**下次再选中就重新生成** ✓。"
        //
        // ⚠️ 真正的"生成/作废"在**Server服务端**里做 ✓（`/local/code` ✓ —— 窗口是另一个进程 ✓，
        // 碰不到Server服务端内存 ✓）。这里只负责**显示**和**发指令** ✓。
        val codePanel = JPanel(BorderLayout(0, 4))
        // ⚠️⚠️ **单选搬进"连接信息"框里** ✓✓（2026-09-25 改，用户原话 ✓：
        // "临时、永久选项**丢失了** ✗。应该在**连接码区域**选中哪个 ✓，**显示哪些** ✓。"）
        // —— 所以框上面只留一个「刷新」✓（用户之前说的"刷新按钮放框上面" ✓ 保留 ✓），
        // 两个选谁**贴着各自的码** ✓（选中哪个，那行就是大号、另一个灰掉写"已失效" ✓）。
        // ⚠️⚠️ **「更换连接码」不再单独占一行** ✓✓（2026-09-30 改，用户真机反馈 ✓：
        // "「更换连接码」按钮应该放在**临时码和永久码对应的行** ✓，根据选中显示 ✓ ——
        //  选中临时码，后面显示「更换连接码」✓；选中永久码，后面显示「更换连接码」按钮 ✓。
        //  **没选中的自动隐藏** ✓。"）
        //
        // 他对 ✓：这个按钮**只对"当前选中的那个码"有意义** ✓（换的就是它 ✓）——
        // 摆在框外面一行，用户得自己把"我选的哪个"和"这个按钮换的是哪个"对上 ✓，
        // 而它对没选中的那个码**根本不适用** ✗。**动作要贴着它作用的对象** ✓ ——
        // 这条规矩在这个文件里已经用过两次了（权限区的「去开权限」✓、连接码的单选 ✓）。
        //
        // 实现：按钮**只造一次** ✓，在 [codeRow] 里**只挂给 active 的那一行** ✓ ——
        // Swing 一个组件只能有一个爹 ✓，换行时它会自动从旧行摘掉 ✓（和那两个单选同一个手法 ✓）。
        val tempRadio = JRadioButton("临时码", true)
        val permRadio = JRadioButton("永久码")
        javax.swing.ButtonGroup().apply {
            add(tempRadio)
            add(permRadio)
        }
        // ⚠️ **改名** ✓✓（2026-09-25 用户实测反馈 ✓："Server服务端界面有**两个刷新按钮**到底干嘛的，不好理解" ✓）——
        // 它干的事是"**换一个连接码**" ✓（旧的立刻作废 ✓），和"重画界面"不是一回事 ✓。
            // ⚠️ 名字从「刷新连接码」改成「**更换连接码**」✓（2026-09-25 用户当场纠正 ✓：
            // "不是刷新连接码，应该改为**更换连接码**" ✓）—— 用户说得更准 ✓：这是个**换**的动作 ✓，
            // 不是"刷新" ✓；"刷新"会让人以为是把同一个码重新读一遍 ✗。
        val refreshCodeBtn = JButton("更换连接码").apply {
            toolTipText = "换一个新的连接码（正在用的那个立刻作废 ✓）"
        }
        // ⚠️⚠️ **这一行曾经被我误删过** ✗✓（2026-09-25 修）：删 `codeValue`/`codeHint` 那块时，
        // `codePanel.add(codeTop, …)` 正好在删除范围里 ✓ → 结果「刷新」和两个单选**都不在界面树里** ✗，
        // 而代码看着"都对" ✓ —— 这类"组件建了但没挂上去"的问题**从代码上很难看出来** ✓，
        // 只有**看界面**才发现 ✓（正好又印证了那条纪律：改完 UI 一定要亲眼看 ✓）。
        //
        // ⚠️ 现在这里**不再有 `codePanel.add(codeTop, …)`** ✓（2026-09-30 移走 ✓）：
        // 那个框外的一行整个没了 ✓ —— 单选跟着各自的码走 ✓、按钮也跟着 ✓，
        // 全都在**框内**由 [renderCard] 画 ✓（见 codePanel 上面那段"框内连接码要两个"的注释 ✓）。
        // ⚠️⚠️ **布局按用户给的样子重排** ✓✓（2026-09-25 ✓ 原话：
        // "还需要调整**框外的连接码去掉** ✓。**框内连接码要两个**，一个临时一个永久 ✓，
        //  **刷新按钮放框上面** ✓。**连接码说明放在框内连接码下一行，小字写** ✓。
        //  另外就是**两个框顶部应该有标题** ✓，上面一个我看应该是**连接信息** ✓，
        //  下面一个是**运行日志** ✓。"）
        //
        // 所以：**框上面**只有 [单选 + 刷新] ✓；**框里面**才是两个码 + 小字说明 ✓。
        // 码和说明都挪进 [renderCard] 里画 ✓（它们跟连接卡是同一件事 ✓）。
        // ⚠️⚠️ **操作按钮搬到状态旁边** ✓✓（2026-09-30 改，用户真机反馈 ✓，原话：
        // "Server服务端桌面布局**左上角是服务状态** ✓，但是**操作Server服务端按钮在界面底部** ✗，
        //  这是不合理的 ✓，**按钮应该移动到状态在一起** ✓。"）
        //
        // 他对 ✓：这四个按钮（启动 / 停止 / 重启 / 打开实例目录）说的**就是上面那行状态** ✓ ——
        // 状态在左上、按钮在右下，中间隔着半屏 ✓，等于让人自己把两件事连起来 ✗。
        // **动作要贴着它作用的对象** ✓ —— 这条规矩在这个文件里用过三次了
        //（权限区的「去开权限」✓、连接码的单选 ✓、「更换连接码」✓）。
        val buttons = JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0))
        val startBtn = JButton("启动服务")
        val stopBtn = JButton("停止服务")
        val restartBtn = JButton("重启Server服务端")
        val dirBtn = JButton("打开实例目录")
        buttons.add(startBtn)
        buttons.add(stopBtn)
        buttons.add(restartBtn)
        buttons.add(dirBtn)

        // 第一行：**状态（左）＋ 操作按钮（右）** ✓；第二行：连接码区 ✓
        val stateRow = JPanel(BorderLayout(8, 0))
        stateRow.add(statePanel, BorderLayout.CENTER)
        stateRow.add(buttons, BorderLayout.EAST)

        // ⚠️⚠️ **三行 —— 细节那行【独占第二行】✗✓**（2026-10-01 改 ✓）
        //
        // 原来是两行：`[状态 + 按钮]` / `[连接码]` ✗ —— 细节（版本 · pid · 已运行 ✓）
        // **塞在"状态 + 按钮"那一行的 `CENTER` 里** ✗ ⇒ 被按钮挤成 ~252 点 ✗
        // ⇒ 「已运行 1 小时…」永远显示成省略号 ✗✓（用户第 4(b) 条要的就是这个 ✓）。
        //
        // ⇒ 拆成三行 ✓：**状态/按钮一行 ✓、细节独占一行 ✓、连接码一行 ✓**。
        // 细节行**没人跟它抢宽** ✓ ⇒ 有多少字就显示多少字 ✓。
        // ⚠️⚠️ **四行，而且【不能用 `GridLayout`** ✗✓】（2026-10-01 改，**看图看出来的** ✓）。
        //
        // ## 怎么发现的 ✗
        //
        // 权限区从底部挪上来之后（四行 ✓），我拍了张图自己看 ✓ ——
        // **「版本 0.2.4 · pid … · 已运行 6 秒」和权限那两行之间【一大块死白** ✗✓】** ✓。
        //
        // ## 为什么 ✗
        //
        // `GridLayout(4, 1, 0, 6)` **把四行【均分** ✗**】** ✓ ——
        // 而它的**首选高 = 4 × 最高的那一行** ✗✓（**不是四行各自的高之和** ✓）。
        // 三行时还看不出来 ✓；**加到四行就露馅** ✗。
        //
        // ⚠️ **而这个毛病【本文件自己已经写过一次** ✓**】** ✓ ——
        // 见下面 `mid` 那段：「不能用 `BorderLayout` ✗，`CENTER` 会把最后那个拉满 ✗」✓。
        // **同一类毛病** ✓（**一个"均分/拉满"的布局管理器** ✓），**同一个解法** ✓：
        // **竖着码、每行自撑** ✓ ⇒ **首选高才等于各行之和** ✓。
        val top = JPanel().apply {
            layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
        }
        // ⚠️ **竖着码之后，每行都要【自己声明靠左** ✗✓**】** ✓（2026-10-01，**看图看出来的** ✓）。
        //
        // `BoxLayout` 按**各自的对齐方式**摆 ✓ —— 而 `JPanel` 默认是**居中** ✗
        // ⇒ 图上「版本 0.2.4 · pid … · 已运行 5 秒」**跑到右边去了** ✗✓
        //（它在 `GridLayout` 里是全宽 ✓，看不出对齐；**换过来就露馅** ✗）。
        // ⇒ 四行统一 `LEFT_ALIGNMENT` ✓ —— **它们本来就都该从左边开始** ✓。
        // ⚠️ **`capsPanel` 不在这里** ✗ —— 它**定义在后面** ✓（Swing 是先建后拼 ✓）
        // ⇒ 它那一句对齐写在它被 `top.add` 的地方 ✓。
        listOf(stateRow, stateDetail, codePanel).forEach {
            it.alignmentX = java.awt.Component.LEFT_ALIGNMENT
        }
        top.add(stateRow)
        top.add(stateDetail)
        top.add(codePanel)
        // ⚠️ **权限区（`capsPanel`）也加进 `top`** ✓ —— 而它**定义在后面** ✗
        //（Swing 那几行是先建后拼 ✓），**所以那一句写在它定义之后** ✓（见下面 ✓）。
        root.add(top, BorderLayout.NORTH)

        // ⚠️ **卡片和日志不再对半分** ✓✓（2026-09-25 改，用户说"UI 太丑" ✓）：
        // 原来 `GridLayout(2,1)` 是**各占一半** ✗ → 卡片（就五六行 ✓）被拉得空荡荡 ✓、
        // 日志（真正要看的 ✓）反而只有半屏 ✓ —— 比例完全反了 ✓。
        // 现在：卡片按**内容高度**给 ✓、日志吃掉剩下的全部 ✓✓。
        // ⚠️⚠️ **三段改成【竖着码】✗✓**（2026-10-01 改，为「终端会话」那一区让位 ✓）：
        // 原来是 `BorderLayout`（卡片 NORTH ✓、日志 CENTER ✓）✗ ——
        // 只装得下**两个** ✓，而会话区是**第三个** ✗。
        //
        // ⚠️ 而且这里**必须"各自按内容高"** ✓，不能用 `BorderLayout` ✗：
        // `CENTER` 会把最后那个拉满剩下所有空间 ✓ ⇒ 整页高度**不再等于内容之和** ✗，
        // 而整页滚动**正是靠这个和** ✓（`view` 一高，`JViewport` 才知道该滚多少 ✓）。
        // ⇒ 竖着码、每段自撑 ✓ ⇒ **谁高谁低由内容说话 ✓**。
        // ⚠️⚠️ **三段改成【页签】✗✓**（2026-10-01 改，**用户点名** ✓）。
        //
        // 用户原话 ✓：
        // > **「server服务端的布局，应该在连接状态下面就用页来分开一个，
        // >   如"连接信息|终端会话|运行日志"」**
        //
        // ## 为什么这样更好 ✓（不只是"用户说了" ✓）
        //
        // 原来是【三段竖着码、整页一起滚】✗（那是 2026-10-01 上午为"整页一个滚动"做的 ✓）——
        // 而**那三段的使用时机完全不同** ✗：
        // * **连接信息**：开机看一眼就完了 ✓；
        // * **终端会话**：管理时看 ✓；
        // * **运行日志**：出问题时看 ✓（**而且它会长** ✗）。
        // ⇒ **竖着码 ⇒ 日志一长就把另外两段顶到屏幕外** ✗ —— **想看连接码得先滚过一堆日志** ✗✓。
        // ⇒ **页签一分开，每段各占满、互不挤** ✓（**日志再长也只在自己那一页里长** ✓）。
        //
        // ⚠️ **而"整页一个滚动"那条判据【要跟着看** ✗✓**】** ✓：
        // 分了页之后，**外层那一个滚动条还在** ✓（窗口小的时候整页仍要滚 ✓）——
        // 但**日志那一页内部会不会多出一个** ✗，得跑 `scripts/check-desktop-one-scroll.sh` 看 ✓
        //（**它会报"可见的竖直滚动条有几个"** ✓，一眼就知道 ✓）。
        // ⚠️ **这个引用是给"窗口定宽之后强制重排一次"用的** ✓（见下面那条注释 ✓）。
        lateinit var outerTabs: javax.swing.JTabbedPane
        val tabs = javax.swing.JTabbedPane().apply {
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
        val mid = tabs
        // ⚠️⚠️ **卡片不再是"像输入框"的文本区了** ✓✓（2026-09-25 改，用户要求③ ✓）。
        //
        // 用户原话 ✓："我觉得现在上面显示 ip 等**放到一个类似编辑框** ✓，这样的 UI 不合适 ✓。"
        // 他对 ✓：`JTextArea` 看起来**像能编辑** ✓（其实不能 ✓），而且地址挤成一坨 ✓。
        // 现在改成**一行一行** ✓：标签 + 主机 + 说明 + **复制按钮** ✓✓ —— 一眼看清、一下抄走 ✓。
        // ⚠️ **卡片区也得是 [ScrollablePanel]** ✗✓（2026-10-01 改 ✓）—— 理由同上 ✓。
        // 量出来的证据 ✓：改之前 **`cardPanel` 的【最小宽 = 789 ✗】**，
        // 而它的视口只有 **751** ✓ ⇒ **右边 38 点被切掉 ✗**，用户看到的就是"宽度不对" ✓。
        // （撑出 789 的元凶 ✓：`JTabbedPane` 的 `min=640` 摆在 `x=136` ⇒ `136+640=776` ✓，再加边距 ✓。）
        val cardPanel = ScrollablePanel(trackWidth = true).apply {
            layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
            background = Color(0xF7, 0xF7, 0xF7)
        }
        val logArea = JTextArea(LOG_TAIL_LINES, 46).apply {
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
            rows = LOG_TAIL_LINES
        }
        // 分区标题 ✓（2026-09-25 加）：以前"地址""日志"两坨挨在一起 ✗，
        // 用原生 TitledBorder 各起个名字 ✓ —— 一眼知道哪块是什么 ✓。
                // 标题 = **连接信息** ✓（用户点名的 ✓）
        // ⚠️⚠️ **这里【不再写"连接信息"四个字** ✓**】** ✗✓（2026-10-01 改，看图看出来的 ✓）。
        //
        // 它原来是个 `TitledBorder` ✓（框上那道标题 ✓）—— 而**现在上面就是页签** ✗ ⇒
        // 图上会**连着出现两个「连接信息」** ✗✓（**页签一个 ✓、框上一个 ✓**）。
        // ⇒ **页签已经说了，框上就不必再说** ✓（**同一句话不必说两遍** ✓）。
        //
        // ⚠️ **边框本身留着** ✓ —— **它不是标题，是"这一块和外面不是一回事"的边界** ✓
        //（**三个页签的内容各有各的框，看着才分得清** ✓）。
        cardPanel.border = BorderFactory.createEmptyBorder(8, 8, 8, 8)
        // ⚠️⚠️ **卡片区【不再套滚动条】✗✓**（2026-10-01 改，用户报的第 ① 条 ✓）
        //
        // 用户原话 ✓：「好像是整个页面分了一些区域，滚动，当光标在有些位置无法触发大滚动条」✓
        // **他对 ✓** —— 这就是"**套了三个各自滚动的区域**"✗ 的症状：
        // 光标落在**内层**上时，`MouseWheelEvent` 先给内层 ✓、内层自己滚了 ✓ ⇒
        // **整页那条大滚动条一动不动** ✗；只有落在**外层的空白处 / 滚动条本身**上才滚整页 ✓。
        // 实测感受就是"**只有右边一条缝能滚**"✗✓。
        //
        // ⇒ 治法是**把内层去掉** ✓：**整页只留一个滚动条 ✓**，鼠标在哪都滚它 ✓。
        // ⚠️ 能这么改的前提是**内容必须"有界"** ✓（不然内层没了就得靠页面无限长 ✗）：
        // 卡片高度**按内容算** ✓（见 [renderCard] ✓）、日志**只留最后 $LOG_TAIL_LINES 行** ✓ —— **两个都有界 ✓**。
        tabs.addTab("连接信息", cardPanel)
        // ⚠️⚠️ **「终端会话」那一区 ✗✓**（2026-10-01 加 ✓）——
        // 补的是 `docs/roadmap.md` 第 280 条那半：**"Server服务端只是管理"** ✓。
        // ⚠️ **它一加进来，布局就得重排 ✓**：所以上面 `mid` 从 `BorderLayout` 改成了竖着码 ✓
        //（两个格装不下三段 ✓）。**先排好版再往里塞 ✗** —— 这一区的宽度需求
        //（会话名 ＋ 命令 ＋ 两个按钮 ✓）从一开始就参与了这一版布局 ✓。
        // ⚠️ **页签改名：「终端会话」→「连接设备」** ✗✓（2026-10-03 用户口径 ✓）
        //
        // 为什么换 ✗：那一页原来列的是 **tmux 会话** ✗（"哪几个终端开着" ✓），
        // 而用户要看的是 **哪几台设备连着** ✓ —— 不是一回事 ✓
        // （用户原话意思：「进去是【连接设备列表】，每个设备下面管理着终端列表」✓）。
        //
        // ⚠️ 现在这一页是**两者的合体、且如实标注** ✗✓：
        //   列表 = **设备** ✓（真数据 ✓，`devices.tsv` 端到端验过 ✓）
        //   展开区 = **整台服务器的终端会话** ✗（**不是**那台设备的 ✗ ——
        //            数据里没有"设备↔终端"的映射 ✓，见 [DevicePanel] 的 KDoc ✓）
        val devicePanel = DevicePanel(home)
        sessionPanelRef = SessionPanel(home).also { sessions = it }
        tabs.addTab("连接设备", devicePanel.component)
        // ⚠️⚠️ **日志也不再套滚动条** ✗✓（同上 ✓）——
        // 它以前那个 `preferredSize = Dimension(560, 190)` ✗ 正是"内层自己滚"的产物 ✓。
        // 现在改成**由行数自撑** ✓（`logArea.rows = LOG_TAIL_LINES` ✓，见上面 ✓）
        // ⇒ 14 行全看得见 ✓，**再也不用在内层里扒拉** ✓。
        val logPanel = JPanel(BorderLayout()).apply {
            border = BorderFactory.createTitledBorder("运行日志（最近 $LOG_TAIL_LINES 条）")
            add(logArea, BorderLayout.CENTER)
        }
        tabs.addTab("运行日志", logPanel)
        root.add(mid, BorderLayout.CENTER)

        // 能力位（屏幕控制 / 文字输入 ✓）—— 由**服务**写进 input.txt ✓，窗口只读 ✓。
        // 为什么不在窗口里现算：窗口可能是个独立进程 ✗，它根本没有 HostInput ✓；
        // 而"缺哪个权限"恰恰是用户最需要看到的东西 ✓（项目规矩：能力必须可见 ✓）。
        // ⚠️⚠️ **权限区改成"一行一条 + 缺的那条带自己的按钮"** ✓✓
        //（2026-09-25 改，用户原话 ✓："底部横排有个「去开权限」✓ 它不应该放这里 ✓
        //  应该放在**权限区域** ✓，**每个权限判断没有授权时显示** ✓，**对应打开对应位置** ✓。"）
        //
        // 他对 ✓：动作要**贴着**它所解决的问题 ✓ —— 底部那个按钮离"缺哪个权限"太远 ✓，
        // 而且它只会打开**一个**页面 ✗（辅助功能那条 ✓），屏幕录制缺了它指错地方 ✗。
        val capsPanel = JPanel().apply {
            layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
            isOpaque = false
        }
        capsPanel.alignmentX = java.awt.Component.LEFT_ALIGNMENT
        // ⚠️⚠️ **权限区加进 `top`（从底部挪上来的 ✓）** ✗✓（2026-10-01，用户点名 ✓）——
        // 见上面 `top` 那段的长注释 ✓。
        //
        // ⚠️ **这一句必须在 `apply { }` 【外面** ✓**】** ✗✓ ——
        // 我第一版插到里面去了 ✓ ⇒ `capsPanel` 那一刻**还没赋值** ✗ ⇒
        // `Unresolved reference` ✓（**编译器当场拦下，没让它过去** ✓）。
        top.add(capsPanel)

        // ⚠️ **这几个按钮已经搬到上面跟状态作伴了** ✓✓（2026-09-30 ✓ —— 见 `stateRow` 那段注释 ✓）。
        // 这里原来还有两行"删掉刷新按钮"的注释 ✓，也一并收走 ✓：
        // 它们记的是 2026-09-25 那次"两个刷新按钮不好理解"的修改 ✓，而那件事**早已落地** ✓
        //（界面上现在只有一个「更换连接码」✓，而且它还搬进了对应的码那一行 ✓）。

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

        /** 当前这一眼看到的状态 —— 按钮和关闭逻辑都用它 ✓（避免各自再探一次、得出不同结论 ✗）。 */
        var record: ServiceStatus.PidRecord? = null
        var alive = false
        var answers = false

        // 框内要显示的东西 ✓（用户要求："框内连接码要**两个**" ✓ + "说明放下一行、小字" ✓）
        // —— 由 [applyCodeState] 更新 ✓，由 [renderCard] 画 ✓。
        var lastTempCode: String? = null
        var lastPermCode: String? = null
        var lastPermSet: Boolean = false
        var lastIsPerm: Boolean = false
        var lastHint: String = "（还没读到连接码 —— Server服务端起来后这里会显示 ✓）"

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
        // ⚠️ 二维码一出现，卡片就**高了一截** ✓ → 得让窗口跟着长一次 ✓（见下面 pack ✓）
        var qrPacked = false

        // ⚠️⚠️ **记住用户选的是哪一页** ✓✓（2026-09-26 手工走查发现 ✓）：
        // 这个窗口每 2 秒**整块重建**一次卡片 ✓，而页签是在重建里 new 出来的 ✗ →
        // 不记住的话，**选中的页 2 秒内就被打回第一页** ✓✓ —— 用户根本用不了另外两页 ✓
        //（实测：切到「IP 地址」后标签高亮 ✓、但下一次刷新就回到「二维码」✓，内容也跟着回去 ✓）。
        var selectedTab = 0

        fun renderCard(port: Int?) {
            cardPanel.removeAll()
            val text = ConnectCardFile.read(home.resolve(ConnectCardFile.FILE_NAME).toFile())
            if (text == null) {
                cardPanel.add(JLabel("（还没有连接卡 —— 服务启动后会写一份到 ${ConnectCardFile.FILE_NAME} ✓）"))
                cardPanel.revalidate(); cardPanel.repaint(); return
            }
            val card = ConnectCardFile.parse(text)
            val rows = card.rows
            // ── 框内：**两个码并列** ✓（一临时一永久 ✓，用户点名的 ✓）────────────────
            // ⚠️ 永久码**只存哈希** ✓ → 明文只有"刚生成那一刻"才有 ✓（见 `PermCode` ✓）。
            // 所以没明文时**如实说"已设置"** ✓，绝不编一个出来 ✗。
            val codes = JPanel().apply {
                layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
                isOpaque = false
            }
            fun codeRow(radio: JRadioButton, title: String, value: String?, active: Boolean, copyable: String?) {
                val row = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0))
                // ⚠️ **单选就在码前面** ✓✓（用户要求：在连接码区域里选 ✓）——
                // 一个组件只能有一个爹 ✓，所以这里是**复用**那两个单选 ✓（Swing 会自动从旧位置摘掉 ✓）。
                row.add(radio)
                row.add(JLabel(title).apply { if (!active) foreground = Color.GRAY })
                val shown = value ?: "—"
                row.add(JLabel(shown).apply {
                    font = Font(Font.MONOSPACED, Font.BOLD, if (active) 20 else 15)
                    if (!active) foreground = Color.GRAY
                })
                if (copyable != null) {
                    row.add(JButton("复制").apply { addActionListener { copyToClipboard(copyable, this) } })
                }
                // ★ **「更换连接码」只挂在"当前选中"的那一行** ✓✓（2026-09-30 加，用户要求 ✓）。
                //   没选中的那一行**根本不带它** ✓（不是变灰 ✗ —— 它对那个码**不适用** ✓，
                //   摆一个灰按钮只会让人问"为什么点不了" ✗）。
                if (active) row.add(refreshCodeBtn)
                if (!active) row.add(JLabel("（已失效）").apply { foreground = Color.GRAY })
                codes.add(row)
            }
            codeRow(tempRadio, "临时码：", lastTempCode, !lastIsPerm, lastTempCode)
            codeRow(permRadio, "永久码：", lastPermCode, lastIsPerm, lastPermCode)
            cardPanel.add(codes)
            // 小字说明 ✓（用户："连接码说明放在框内连接码下一行，小字写" ✓）
            cardPanel.add(JLabel(lastHint).apply {
                font = font.deriveFont(11f)
                foreground = Color.GRAY
                // ⚠️⚠️ **这一句是【铺满的关键** ✓**】** ✗✓（2026-10-01 加 ✓）。
                //
                // ## `BoxLayout` 一条【很容易踩** ✗**】的规矩 ✓
                //
                // **只有当容器里【所有子件的 `alignmentX` 一致** ✓**】时，
                // `BoxLayout` 才把子件拉到容器整宽** ✓；
                // **只要有一个不一样** ✗ ⇒ **它就对【每一个】都改用"各按各的首选宽"** ✗✓。
                //
                // ## 这就是"内层页签怎么都不肯铺满"的真因 ✓
                //
                // 一路查下来 ✓：`cardPanel` 是 `BoxLayout(Y_AXIS)` ✓、
                // 同级 `codes` 在 `x=8` ✓（它设了 LEFT ✓），**而这一行【没设** ✗**】** ⇒
                // **默认是 `CENTER`（0.5 ✓）** ✗ ⇒ **整箱对齐方式被它带偏了** ✗✓ ⇒
                // **内层页签无论怎么设 `alignmentX` / `maximumSize` / 套 `BorderLayout`，
                // 都只能拿到首选宽 426** ✗✓（**我为此白试了三轮** ✓）。
                //
                // ⇒ **统一成 LEFT** ✓ ⇒ **`BoxLayout` 才恢复"拉满"行为** ✓。
                alignmentX = java.awt.Component.LEFT_ALIGNMENT
            })
            // ⚠️ **连接码不在这儿重复了** ✓✓（2026-09-25 改）：大号那个已经在窗口顶部 ✓，
            // 卡片里再来一遍是**同一件事说两遍** ✗ —— 用户一眼看到两个 7306 只会犯嘀咕 ✓
            //（"这俩是一个吗？"）。要复制连接码，去上面那个按钮 ✓。
            // 端口三行地址都一样 ✓ → 只在卡片顶上放一次 ✓。
            // ── **三页签：二维码 / IP 地址 / 连接串** ✓✓ ──
            // 2026-09-25 改，**用户的设计** ✓（原话："Server服务端我觉得也做页面，二维码，ip，连接串，
            // 点哪个显示哪页" ✓）—— 它顺带解决了"日志被挤得没空间" ✓：
            // 一次只显示一块 ✓，卡片高度不再被三样东西叠加撑高 ✓。
            // ⚠️ 连接码那一行 `codes` **仍然常显** ✓（它是最常用的 ✓，藏进页签反而更难点 ✓）。
            val tabs = javax.swing.JTabbedPane().apply { font = font.deriveFont(12f) }

            // 页一：IP 地址 ✓
            val addrPage = JPanel().apply {
                layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
                isOpaque = false
                border = javax.swing.BorderFactory.createEmptyBorder(8, 8, 8, 8)
            }
            // 端口三行地址都一样 ✓ → 只在顶上放一次 ✓。
            val head = JPanel(FlowLayout(FlowLayout.LEFT, 8, 2))
            if (port != null) {
                head.add(JLabel("　端口："))
                head.add(JLabel("$port").apply { font = Font(Font.MONOSPACED, Font.BOLD, 15) })
                head.add(JButton("复制端口").apply { addActionListener { copyToClipboard("$port", this) } })
            }
            head.alignmentX = java.awt.Component.LEFT_ALIGNMENT
            addrPage.add(head)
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
                row.alignmentX = java.awt.Component.LEFT_ALIGNMENT
                addrPage.add(row)
            }

            // 页二：二维码 ✓
            val qrPage = JPanel().apply {
                layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
                isOpaque = false
                border = javax.swing.BorderFactory.createEmptyBorder(8, 8, 8, 8)
                // ⚠️ **这一页【整体居中** ✓**】** ✗✓（2026-10-01，见下面那条 ✓）——
                // `BoxLayout(Y_AXIS)` 是**按每个子件自己的 `alignmentX` 摆** ✓，
                // 所以**得让这一页自己也是居中的** ✓，子件才会跟着落到中间 ✓。
                alignmentX = java.awt.Component.CENTER_ALIGNMENT
            }
            if (card.uri != null) {
                // ⚠️⚠️ **必须用位图，不能用 ASCII 字符画** ✗✓（2026-09-25 改，用户实测"扫码没反应" ✓）：
                // 字符画那张**实测解不出来**（`NotFoundException` ✓，见 `PairingQrTest` 里那条
                // "ascii qr is font-dependent" ✓）—— 模块方不方正取决于**字体格子宽高比** ✓，
                // 那是我们控制不了的 ✓。位图按像素画 ✓，必然是方的 ✓，大小也能定 ✓。
                val qrImage = runCatching {
                    dev.aircontrol.daemon.pairing.PairingQr.renderImage(card.uri!!, targetSize = 220)
                }.getOrNull()
                if (qrImage != null) {
                    qrPage.add(
                        JLabel(ImageIcon(qrImage)).apply {
                            // ⚠️⚠️ **原来是 `LEFT_ALIGNMENT`** ✗✓（2026-10-01 改，**用户点名** ✓）。
                            //
                            // ## 用户原话 ✓
                            // > **「连接信息内部页面扫码等，左侧有空白，没有居中。检查」**
                            //
                            // **他对** ✓ —— 这一行就是病灶 ✓：**`BoxLayout` 按各行自己的对齐摆** ✓，
                            // 而它被钉成靠左 ⇒ **二维码贴在左边** ✗，
                            // **右边反而空出一大块** ✗（图上量过：白卡片 `x≈285-520` ✓，
                            // 而外框 `30-660` ✓ ⇒ **左边空了 255 点** ✗）。
                            //
                            // ⚠️ **二维码这东西【天然该居中** ✓**】** ✓ ——
                            // **它是个"拿手机对着它"的目标** ✓，**视线落在中间最自然** ✓；
                            // **贴在左边会让人以为"旁边还要放点什么"** ✗。
                            alignmentX = java.awt.Component.CENTER_ALIGNMENT
                            horizontalAlignment = javax.swing.SwingConstants.CENTER
                            toolTipText = "手机扫码即连 ✓（扫不动就去「连接串」页复制 ✓）"
                        },
                    )
                    qrPage.add(JPanel().apply { preferredSize = java.awt.Dimension(1, 10); isOpaque = false })
                    // ⚠️⚠️ **写清楚"用谁扫"** ✗✓（2026-10-02 加，**用户点名** ✓）
                    //
                    // ## 用户原话 ✓
                    // > **「服务端，连接信息，应该写清楚是使用 AirControl Client客户端 的"扫码连接"」**
                    //
                    // **他说得对** ✓ —— 原来这一页**只有 tooltip**（"手机扫码即连" ✓），
                    // **得把鼠标停上去才看得到** ✗ ⇒ 一眼看过去**只有一张二维码** ✓，
                    // 而**手机那头该点哪儿【一个字都没写** ✗**】** ✓。
                    //
                    // ⚠️ 而且这里**必须指名道姓** ✓：
                    // 用户手机上可能装了好几个能扫码的 App ✓（相机、微信、浏览器 ✓）——
                    // **扫错 App 是连不上的** ✗，而他会以为"这个二维码是坏的" ✓。
                    // ⇒ 说清「**Client客户端**里的「**扫码连接**」」✓
                    //   （名字对过客户端源码 ✓：`ConsolePage.kt` 里那个开关就叫「扫码连接」✓）。
                    qrPage.add(
                        JLabel(
                            "<html><body style='width:300px;text-align:center'>" +
                                "用手机上的 <b>AirControl Client客户端</b>，<br>" +
                                "点 <b>「扫码连接」</b> 扫这张码 ✓" +
                                "</body></html>",
                        ).apply {
                            alignmentX = java.awt.Component.CENTER_ALIGNMENT
                            horizontalAlignment = javax.swing.SwingConstants.CENTER
                            foreground = Color.GRAY
                            font = font.deriveFont(font.size2D - 1f)
                        },
                    )
                } else {
                    qrPage.add(JLabel("（二维码画不出来 —— 去「连接串」页复制 ✓）").apply { foreground = Color.GRAY })
                }
            } else {
                qrPage.add(JLabel("（还没拿到连接串 —— Server服务端写卡片时会给 ✓）").apply { foreground = Color.GRAY })
            }

            // 页三：连接串 ✓（给"扫不动 / 想贴进聊天工具"的人 ✓）
            val uriPage = JPanel().apply {
                layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
                isOpaque = false
                border = javax.swing.BorderFactory.createEmptyBorder(8, 8, 8, 8)
            }
            if (card.uri != null) {
                uriPage.add(
                    JLabel("<html><body style='width:460px'>" + card.uri + "</body></html>").apply {
                        font = Font(Font.MONOSPACED, Font.PLAIN, 11)
                        alignmentX = java.awt.Component.LEFT_ALIGNMENT
                    },
                )
                uriPage.add(JPanel().apply { preferredSize = java.awt.Dimension(1, 8); isOpaque = false })
                uriPage.add(
                    JButton("复制连接串").apply {
                        alignmentX = java.awt.Component.LEFT_ALIGNMENT
                        addActionListener { copyToClipboard(card.uri!!, this) }
                    },
                )
            } else {
                uriPage.add(JLabel("（还没拿到连接串 —— Server服务端写卡片时会给 ✓）").apply { foreground = Color.GRAY })
            }

            tabs.addTab("二维码", qrPage)
            tabs.addTab("IP 地址", addrPage)
            tabs.addTab("连接串", uriPage)
            // ⚠️⚠️ **内层那条也【铺满** ✓**】** ✗✓（2026-10-01 改，**用户点名** ✓）。
            //
            // ## 用户原话 ✓
            // > **「连接信息内部页面扫码等，左侧有空白，没有居中。检查」**
            //
            // ## 量出来的数 ✓（**不是猜的** ✓）
            // 转储里：`内层 JTabbedPane bounds=213,74 440x305` ✓
            // ⇒ **左边空 197 点、右边只空 24 点** ✗✓ —— **正好就是用户说的"左侧有空白"** ✓。
            //
            // ## 为什么 ✗
            // 它是 `LEFT_ALIGNMENT` ✓，**而 `BoxLayout` 只在"对齐方式一样"时才把子件拉到整宽** ✓ ——
            // 光靠 `LEFT_ALIGNMENT` 只会**按首选宽摆在左边** ✗（首选宽 635 ✗，还被压到 440 ✓）。
            // ⇒ **把最大宽放开** ✓ ⇒ `BoxLayout` 才肯把它拉满 ✓。
            // ⚠️⚠️ **套一层 `BorderLayout` 来保证铺满** ✗✓（2026-10-01 改 ✓）。
            //
            // ## 为什么不能只靠 `alignmentX` ✗（**试过了，没用** ✓）
            //
            // 第一版写的是 `tabs.alignmentX = LEFT` ＋ `maximumSize` 放开 ✓ ——
            // **书上说那样 `BoxLayout` 就会拉满** ✓ —— **而实测【还是 `bounds=206,74 426x305`** ✗✓**】** ✓
            //（**父容器明明是 `BoxLayout(Y_AXIS)`** ✓，**同级的 `codes` 就老老实实在 `x=8`** ✓）。
            // ⇒ **那套"对齐＋最大宽"的规矩在这里没兑现** ✗ ——
            //   **而我不想再猜第三遍** ✗ ⇒ **换一个【不用猜** ✓**】的装法** ✓。
            //
            // ## `BorderLayout` 的 `CENTER` **✓
            //
            // **`CENTER` 的定义就是"吃掉中间所有空间"** ✓ —— 它**没有"按首选宽摆着"这个选项** ✗
            // ⇒ **宽度必然等于容器宽度** ✓（**本文件里这个用法已经出现过好几次** ✓）。
            val tabsHolder = JPanel(java.awt.BorderLayout()).apply {
                isOpaque = false
                add(tabs, java.awt.BorderLayout.CENTER)
            }
            tabsHolder.alignmentX = java.awt.Component.LEFT_ALIGNMENT
            // ⚠️ **最大宽也要放开** ✓ —— 否则 `BoxLayout` 又按首选宽摆它 ✗（**同样踩过** ✓）。
            tabsHolder.maximumSize = java.awt.Dimension(Int.MAX_VALUE, tabsHolder.maximumSize.height)
            cardPanel.add(tabsHolder)
            // 重建之后**把用户选的那一页还给他** ✓（见 [selectedTab] 的注释 ✓）——
            // 先装监听（用户点了就记下来 ✓），再把上次那页选回去 ✓。
            tabs.addChangeListener { selectedTab = tabs.selectedIndex }
            tabs.selectedIndex = selectedTab.coerceIn(0, tabs.tabCount - 1)
            cardPanel.add(JPanel().apply {
                layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
                isOpaque = false
            })
            cardPanel.revalidate()
            // ⚠️⚠️ **把"最小宽"那层锁打开** ✗✓（2026-10-01 加，用户报"宽度" ✓）：
            // 实测元凶**不是 `pref` 而是 `min`** ✗ —— 量出来是
            //   `cardPanel` 的 **min = 789 宽** ✗（视口只有 751 ✓）
            //   `JTabbedPane` 的 **min = 640 宽** ✓，摆在 `x=136` ⇒ `136+640=776` ✓
            // ⇒ **`BoxLayout` 取子组件的 min 之和当自己的 min** ✓ ⇒ 一路顶到 789 ✗
            // ⇒ 视口按 `NEVER` 不给横向条 ✗ ⇒ **右边 38 点被切掉、还滚不到** ✗✓。
            //
            // ⇒ 治法是**把宽度方向的最小值放开 ✓**（高度方向的留着 ✓ —— 那是布局要用的 ✓）：
            //   内容本来就会换行 ✓，宽度被压窄时**换行就够** ✓，不需要一个"最小宽"✗。
            tabs.minimumSize = java.awt.Dimension(0, tabs.minimumSize.height)
            cardPanel.minimumSize = java.awt.Dimension(0, cardPanel.minimumSize.height)
            // 按**内容实际高度**给滚动区 ✓（+12 是标题边框的余量 ✓）
            // ⚠️ 宽度这一项现在**只是"首次 `pack()` 用多宽"的开局值** ✓ ——
            // 上了 [ScrollablePanel] 之后**运行时永远跟随视口** ✓，它再也切不到东西了 ✓。
            cardPanel.preferredSize = java.awt.Dimension(540, cardPanel.preferredSize.height)
            // ⚠️⚠️ **那个 430 的高度上限【删掉了 ✗✓】**（2026-10-01 改，用户报"宽度/布局" ✓）
            //
            // 它的来历 ✓（2026-09-25 ✓）：二维码换位图之后卡片被撑高 ✗，
            // 把「运行日志」挤成 0 行 ✗ ⇒ 当时**用上限压住卡片** ✓，超出的部分
            // **让 `cardScroll` 自己滚** ✓（`coerceAtMost(430)` 就是干这个的 ✓）。
            //
            // ⚠️ **但那正是"卡片里一大片死白"的根 ✗✓**（整页图拍到的 ✓）：
            // 卡片被**钉在 430** ✗，而它真正的内容（几行码 ＋ 220 的二维码 ＋ tab 头 ✓）用不了那么高 ✓
            // ⇒ 底下空出一大块 ✗，**同时**把「运行日志」压在下面只给十几行 ✗。
            //
            // ⇒ 现在内层滚动条没了 ✓ ⇒ **不需要这个上限了** ✓：
            // **卡片按内容自然高 ✓、日志按 14 行自撑 ✓，谁高谁低由内容说话 ✓**；
            // 真装不下时**整页滚** ✓ —— 那才是用户要的"一个滚动条" ✓。
            cardPanel.revalidate()
            cardPanel.repaint()
            cardPanel.repaint()
            // ⚠️⚠️ **窗口自己不会跟着面板长** ✗✓（`pack()` 只在建窗口时调过一次 ✓）——
            // 实测症状：二维码画出来了但**被框裁掉** ✓（截图里只看到顶上一条 ✓）。
            // 所以：**第一次**画出二维码时补一次 `pack()` ✓（只补一次 ✓ —— 每 2 秒跳一下更糟 ✗）。
            if (card.uri != null && !qrPacked) {
                qrPacked = true
                runCatching {
                    frame.pack()
                    // ⚠️⚠️ **补完 `pack()` 必须【再夹一次** ✗✓**】**（2026-10-01 修用户第 ③ 条 ✓）。
                    //
                    // ## 病灶 ✗（**量出来的，不是推的** ✓）
                    //
                    // 诊断那次打出来的是 ✓：
                    // ```
                    // 窗口 738x901 @410,229 ／ 屏幕可用区 1412x923 @58,33
                    // ❌ 窗口【超出屏幕】✗
                    // ```
                    // **229 + 901 = 1130** ✗，**而可用区底是 33 + 923 = 956** ✗
                    // ⇒ **底下挂出去 174 点** ✗✓。
                    //
                    // ## 为什么 ✗
                    //
                    // 建窗口时夹过 ✓（尺寸一次 ✓、位置一次 ✓）—— **而那是【二维码还没画出来时** ✓**】** ✓。
                    // 二维码一出来 ✓，**这次 `pack()` 让窗口【长高** ✗**】** ✓
                    //（那条注释自己就写着「窗口自己不会跟着面板长」✓ —— 所以这里才补 pack ✓）。
                    // **⇒ 长完【没人再夹** ✗✓**】** ⇒ **它就那么挂到屏幕外面去了** ✓。
                    //
                    // ⚠️ **而这正是本仓那条老教训的又一个实例** ✓：
                    // **"夹过了" ≠ "以后都不用夹"** ✗ ——
                    // **尺寸会变的东西，就得在【每次变完之后** ✓**】重新夹** ✓。
                    clampToScreen(frame)
            // ⚠️⚠️ **窗口定宽之后【强制重排一次外层页签** ✓**】** ✗✓（2026-10-01 ✓）。
            //
            // ## 为什么必须补这一下 ✗
            //
            // `calculateTabWidth` 是**按"此刻的 `tabPane.width`"算的** ✓ ——
            // 而窗户刚建出来时**宽度还是小的** ✗ ⇒ 那一版算出来"三片放不下" ✓
            // ⇒ **Swing 把结果【缓存** ✗**】** ⇒ **窗口后来撑宽了，它【也不重算** ✗✓**】** ✓。
            // **图上就是这个样子** ✗：`终端会话 | 运行日志` 占一行 ✓、
            // **`连接信息` 被挤到第二行** ✗✓ —— **而这一版我已经留了 6 点余量** ✓，
            // 说明**不是余量不够，是根本没重算** ✗。
            //
            // ⇒ **`updateUI()` 让它丢掉缓存重算一遍** ✓，**再 `revalidate()` 摆一次** ✓。
            // ⚠️ **放在这里** ✓：**这是"窗口尺寸终于确定"的那一刻** ✓（夹到屏幕里之后 ✓）。
            runCatching {
                outerTabs.updateUI()
                outerTabs.revalidate()
                outerTabs.repaint()
            }
                }
            }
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
            // ⚠️ **不再补一句"当前用哪个"** ✓（2026-09-25 改）：上头的单选**已经**在说这件事 ✓，
            // 再说一遍就是长句里塞重复信息 ✗ —— 用户要的是"一眼看清" ✓，不是"信息越多越好" ✓。
            lastTempCode = st.tempCode ?: if (!st.isPerm) st.code else null
            lastPermCode = st.permCode
            lastPermSet = st.permSet
            lastIsPerm = st.isPerm
            lastHint = st.hint
            // 码/说明都在框内 ✓（renderCard 画 ✓）—— 所以这里**顺手重画一次** ✓
            renderCard(record?.port)
        }

        /** 问一次当前状态 ✓；[port] 为空表示服务没在跑 ✓。 */
        fun pullCodeState(port: Int?) {
            if (port == null) {
                SwingUtilities.invokeLater {
                    lastHint = "（服务没在跑 —— 起来后这里会显示 ✓）"
                    renderCard(null)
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
                            .onFailure {
                                // ⚠️ **别把英文异常甩给用户** ✗✓（2026-09-26 手工走查 ✓：
                                // 界面上出现过一句「读连接码失败：Read timed out」✓ ——
                                // 用户既不知道发生了什么、也不知道该做什么 ✓）。
                                // 按"发生了什么 → 会怎样 → 怎么办"写 ✓（不出现异常原文 ✓）。
                                lastHint = "和服务的连接超时了 —— 窗口每 2 秒会自己重试 ✓；" +
                                    "要是它一直这样，用下面的「重启Server服务端」✓"
                                renderCard(record?.port)
                            }
                    }
                }
                codeBusy.set(false)
            }.apply { isDaemon = true }.start()
        }

        /** 切模式 / 刷新 ✓ —— 都是"发一条指令给Server服务端" ✓，同样走后台线程 ✓。 */
        fun pushCode(action: String, mode: String?) {
            val rec = record ?: return
            if (!answers) {
                lastHint = "服务还没应答 —— 等一下再试 ✓"
                renderCard(rec.port)
                return
            }
            if (!codeBusy.compareAndSet(false, true)) return
            lastHint = "⏳ 正在让Server服务端换码……"
            renderCard(rec.port)
            Thread {
                runCatching {
                    val token = LocalCode.readToken(home)
                    val r = LocalCode.call(rec.port, token, action, mode)
                    SwingUtilities.invokeLater {
                        r.onSuccess { applyCodeState(it) }
                            .onFailure { lastHint = "换码失败：${it.message}"; renderCard(rec.port) }
                        // 卡片是Server服务端重写的 ✓ → 顺手把它也读一遍 ✓（不然这里还显示旧码 ✓）
                        renderCard(rec.port)
                    }
                }
                codeBusy.set(false)
            }.apply { isDaemon = true }.start()
        }

        tempRadio.addActionListener { if (tempRadio.isSelected) pushCode("switch", "temp") }
        permRadio.addActionListener { if (permRadio.isSelected) pushCode("switch", "perm") }
        refreshCodeBtn.addActionListener { pushCode("refresh", null) }

        /** 打开某个设置页 ✓ —— **必须走 `/usr/bin/open`** ✓✓（`Desktop.browse` 在 macOS 上会弹
         *  AppleScript 授权框并静默失效 ✗，这个坑项目踩过 ✓）。 */
        fun openSettings(url: String?) {
            if (url.isNullOrBlank()) {
                JOptionPane.showMessageDialog(frame, "Server服务端没给这一页的地址（这个平台可能没有这一页 ✓）")
                return
            }
            runCatching { ProcessBuilder("/usr/bin/open", url).start() }
                .onFailure { JOptionPane.showMessageDialog(frame, "打不开设置页：${it.message}") }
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
        fun dangerButton(text: String, onClick: () -> Unit): JButton = JButton(text).apply {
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

        /**
         * 「重新检测」按下时做什么 ✓ —— **先声明、后赋值** ✓✓（2026-09-26 加）。
         *
         * 为什么绕这一下 ✗：Kotlin 的**局部函数不能前向引用** ✗ ——
         * 按钮是在 [capsRow] 里造的（靠前 ✓），而它要调的 [refresh] 定义在**后面** ✓。
         * 所以先声明一个空的，等 [refresh] 定义好再赋值 ✓。
         */
        var recheckCaps: () -> Unit = { }
        /** 权限区的一行 ✓：✅/⚠️ + 小字说明 + **缺的时候才出现的「去开权限」** ✓（点开**对应**那一页 ✓）。 */
        fun capsRow(title: String, ok: Boolean, desc: String, reason: String, url: String?): JPanel {
            val row = JPanel(BorderLayout(8, 0))
            row.isOpaque = false
            val left = JPanel().apply {
                layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
                isOpaque = false
            }
            left.add(JLabel((if (ok) "✅ " else "⚠️ ") + title).apply {
                font = font.deriveFont(Font.BOLD, 12f)
            })
            // ⚠️ **只写一句"什么功能要用它"** ✓✓（2026-09-25 改，用户原话 ✓：
            // "权限区域**不需要写那么多内容** ✓。就两行「录屏与系统声音」✓，
            //  下面一行小字**说明应用什么功能要这个权限** ✓，后面显示一个「去开权限」直达位置 ✓；
            //  如果检测权限已有**隐藏按钮** ✓。下一行「辅助功能」✓，下面一行小字，
            //  什么功能要用这个 ✓，**不开什么功能用不了** ✓。"）
            //
            // 所以：界面上只有**一句短的** ✓；而Server服务端给的那段长理由
            //（"系统设置 → … → 勾上…"＋"列表里那条可能是旧构建留下的…" ✓）
            // **放进 tooltip** ✓ —— 想要细节的人悬停就能看到 ✓，不想看的人不被它挤 ✓。
            left.add(JLabel(desc).apply {
                font = font.deriveFont(11f)
                foreground = Color.GRAY
                if (reason.isNotBlank()) toolTipText = "<html><body style='width:420px'>$reason</body></html>"
            })
            row.add(left, BorderLayout.CENTER)
            // ⚠️⚠️ **「重新检测」不能只在 `!ok` 时才有** ✗✓（2026-09-30 修 ✓）
            //
            // 原来这一段整个包在 `if (!ok)` 里 ✗ —— 于是**这一行判为"已授权"（✅）时，按钮根本不出现** ✗✓。
            // 而**恰恰有这样一种病**：这一行显示 ✅ ✓、画面却一帧都不来 ✗ ——
            // 病根是 TCC 里那条授权记的是**旧二进制** ✓（临时签名 ⇒ 身份退化成 cdhash ⇒ **每重打一次就变** ✗✓），
            // 而 `CGPreflightScreenCaptureAccess()` **照样返回 true** ✗ ⇒ **这一行就一直是 ✅** ✓。
            // ⇒ 用户最需要"再测一次"的时候，**那个按钮偏偏不在** ✗✓
            //   （用户第 4(c) 条「重新检测根本不能准确检测权限状态」✓ 的更深一层就是这个 ✓）。
            //
            // ⇒ 改成：**「重新检测」常驻** ✓（它是"再问系统一次"的入口 ✓，任何时候都该能用 ✓）；
            //   **「去开权限」仍然只在缺的时候出现** ✓（够用了就不必再引他去设置页 ✓ ——
            //   用户原话也是"如果检测权限已有**隐藏按钮** ✓"，那句说的是「去开权限」这个 ✓）。
            run {
                val buttons = JPanel(java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0)).apply {
                    isOpaque = false
                    if (!ok) {
                        // 「去开权限」= 打开**这一条**对应的系统设置页 ✓（两条各开各的 ✓，不指错门 ✓）
                        add(dangerButton("去开权限") { openSettings(url) })
                    }
                    // 「重新检测」= 让**服务当场重测一遍** ✓（不是只重读状态文件 ✗ —— 见 [recheckCaps] ✓）
                    // ⚠️ 已经授权（✅）时也留着它 ✓：那种"显示着 ✅、其实是旧授权"的情况，
                    //    用户唯一能自己动手的就是"再测一次" ✓（[recheckCaps] 会如实说哪些行刷得出来 ✓）。
                    add(dangerButton("重新检测") { recheckCaps() })
                }
                row.add(buttons, BorderLayout.EAST)
            }
            return row
        }

        /**
         * **画权限区** ✓✓：两条权限各一行 ✓（屏幕录制 / 辅助功能 ✓）——
         * **缺的那条**自带「去开权限」✓，点开的是**它自己**那一页 ✓✓（用户要求 ✓）。
         */
        fun renderCaps(caps: InputStateFile.InputState?) {
            capsPanel.removeAll()
            if (caps == null) {
                capsPanel.add(JLabel("（还没有能力位信息 —— 服务启动几秒后会写一份 ✓）"))
            } else if (caps.platform != "macos") {
                // ⚠️⚠️ **不是 macOS ⇒ 【不套 macOS 那套说法** ✗✓**】** ✓（2026-10-01 加，**用户点名** ✓）。
                //
                // ## 用户原话 ✓
                // > **「还有权限，没有根据操作系统变，比如 windows 好像没有辅助功能什么的，
                // >   它的权限是什么型应该对应」**
                //
                // ## 为什么不能照搬那两行 ✗
                //
                // macOS 那两行（「录屏与系统声音」／「辅助功能」✓）**是 TCC 的两个授权项** ✓，
                // **而 Windows 上【根本没有这两样东西** ✗✓**】** ✓：
                // · 采集走 **Desktop Duplication** ✓、注入走 **`SendInput`** ✓，
                //   **都在当前用户的桌面会话里，不需要额外授权** ✓；
                // · **所以"辅助功能没开 ⇒ 不能操作"这句话在 Windows 上是【假的** ✗**】** ✓ ——
                //   **它会让人去找一个不存在的开关** ✗（**那正是本仓反复在治的那个病** ✓）。
                //
                // ## 那显示什么 ✓
                //
                // **只显示"能不能"** ✓（**这是每个系统都成立的事实** ✓），
                // **理由用服务给的那句** ✓（**它自己就是按系统写的** ✓），
                // **不给"去开权限"按钮** ✗（**没有那一页可去** ✗）。
                capsPanel.add(
                    capsRow(
                        if (caps.platform == "windows") "看画面（Windows 不需要额外授权）"
                        else if (caps.platform == "linux") "看画面（Linux 不需要额外授权）"
                        else "看画面",
                        caps.screenOk,
                        "「看画面」要用它 —— 不开就看不到那台电脑的画面。",
                        caps.screenReason,
                        null,
                    ),
                )
                capsPanel.add(
                    capsRow(
                        if (caps.platform == "windows") "点哪点哪 / 打得出字（Windows 不需要额外授权）"
                        else if (caps.platform == "linux") "点哪点哪 / 打得出字（Linux 不需要额外授权）"
                        else "点哪点哪 / 打得出字",
                        caps.clickOk && caps.textOk,
                        "「点哪点哪」「打得出字」要用它。",
                        if (!caps.clickOk) caps.clickReason else caps.textReason,
                        null,
                    ),
                )
            } else {
                // 标题用**系统设置里那一页的名字** ✓✓（用户点名的 ✓）——
                // 这样他去设置里能一眼对上，不用猜"屏幕录制"在哪个分类下 ✓。
                capsPanel.add(
                    capsRow(
                        "录屏与系统声音",
                        caps.screenOk,
                        "「看画面」要用它 —— 不开就看不到那台电脑的画面。",
                        caps.screenReason,
                        caps.screenSettingsUrl,
                    ),
                )
                capsPanel.add(
                    capsRow(
                        // ⚠️⚠️ **两个名字都写** ✓✓（2026-09-30 改，用户真机反馈 ✓，原话：
                        // "macOS 27，权限里的「**辅助功能**」名称变为「**设备控制和数据访问**」了" ✓）。
                        //
                        // ⚠️ **为什么不按版本判断、只显示对的那个** ✗✓：那要靠解析系统版本号 ✓，
                        // 而 macOS 在 Java 里给的是 **Darwin 内核号** ✗（macOS 15 = Darwin 24 ✓、
                        // macOS 26 = Darwin 25 ✓、macOS 27 = Darwin 26 ✓）—— 这层映射**没有官方保证** ✓，
                        // 写死了下个版本就会**指错名字** ✗，而那正是这条要修的病 ✓。
                        // 两个都写：**哪个版本的用户都能一眼对上** ✓，代价只是标题长一点 ✓。
                        "辅助功能（新系统里叫「设备控制和数据访问」）",
                        caps.clickOk && caps.textOk,
                        "「点哪点哪」「打得出字」要用它 —— 不开就只能看，不能操作。",
                        if (!caps.clickOk) caps.clickReason else caps.textReason,
                        caps.settingsUrl,
                    ),
                )
            }
            capsPanel.revalidate()
            capsPanel.repaint()
        }


        /// ⚠️ `refresh()` 是 `build()` 里的**局部函数** ✗✓ ⇒ 这个标志也必须是**局部 var** ✓
        ///（写成 `private var` 会报 "Modifier 'private' is not applicable to 'local function'" ✓ 实测 ✓）。
        var approvalDialogUp = false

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
        fun checkPendingApproval() {
            if (approvalDialogUp) return
            val homeDir = home
            val f = homeDir.resolve("pending-approval")
            if (!java.nio.file.Files.exists(f)) return
            val parts = runCatching {
                java.nio.file.Files.readString(f).trim().split("\t")
            }.getOrNull() ?: return
            approvalDialogUp = true
            val who = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: "一台设备"
                val source = parts.getOrNull(1).orEmpty()
                // 先说清楚"这是谁、从哪来" ✓ —— 盲批等于把电脑交出去 ✓
                val msg = "设备「" + who + "」想接进来" + (if (source.isNotBlank()) "（来自 " + source + "）" else "") + "。\n\n" +
                    "就是你现在正在连的那台吗？是的话点「同意连接」。\n" +
                    "不认识它就点「拒绝连接」—— 不理它，约 1 分钟后自动拒绝。"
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
                val pane = javax.swing.JOptionPane(
                    msg,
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

                // ★ 用户 2026-10-03 点名："决定从别的路来了 ⇒ 框要自己收掉" ✓
                Thread {
                    val unset = javax.swing.JOptionPane.UNINITIALIZED_VALUE
                    while (dialog.isDisplayable && pane.value == unset) {
                        val answeredElsewhere =
                            java.nio.file.Files.exists(homeDir.resolve("approve")) ||
                                !java.nio.file.Files.exists(f)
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
                    approvalDialogUp = false
                }.apply { isDaemon = true; name = "pair-answer" }.start()

        }

        fun refresh() {
            // ⚠️⚠️ **"有设备想接进来"这一句，由【能到前台】的窗口来问** ✓✓（2026-09-30 ✓）
            //
            // 为什么挪到这儿 ✗✓：服务进程带 `-Dapple.awt.UIElement=true` ✓（**故意**不让它抢前台 ✓），
            // 而对照实验实测 **`focused` 两种顺序都是 false** ✓ ⇒ 它弹的框**根本拿不到焦点** ✓，
            // 用户第二次报的"弹窗躲在其他窗口后面"就是这么来的 ✓。
            // **Server服务端窗口是普通应用** ✓ ⇒ 它来问，就**一定在前面** ✓✓。
            // 分工：Server服务端写 `pending-approval` 标记 + 把本窗口抬起来 ✓（见 `PairingGate.askByDialog` ✓）；
            // 本窗口发现标记就弹框 ✓；用户点完 ⇒ 写 `approve` ✓ ⇒ Server服务端本来就在轮询它 ✓。
            checkPendingApproval()
            record = ServiceStatus.read(home.resolve(ServiceStatus.FILE_NAME).toFile())
            val rec = record
            alive = ServiceStatus.pidAlive(rec)
            // ⚠️ **端口那一问独立地问** ✓（不许被 rec 的陈旧短路 ✗ —— 见 Main.kt 同处的长注释 ✓）：
            //   问的是「**是不是我们的**」✓ ⇒ "别人的程序占了端口"不会被当成自己人 ✓。
            answers = ServiceStatus.ourServiceAnswers(rec?.port ?: requestedPort ?: 8080, home)
            val state = DesktopAdmin.plan(rec, alive, answers)
            // 第一行：**只说状态** ✓；第二行：细节（pid · 版本 · 已运行 ✓）—— 端口不在这儿 ✗（见上面注释 ✓）
            stateLabel.text = when (state) {
                ServiceStatus.Launch.ATTACH -> "✅ 服务运行中"
                ServiceStatus.Launch.ATTACH_WAIT -> "⏳ 服务在启动中"
                ServiceStatus.Launch.START_SERVICE -> "⛔ 服务没在跑"
            }
            val uptime = rec?.startedAtMs?.takeIf { it > 0 }?.let {
                val sec = (System.currentTimeMillis() - it) / 1000
                val h = sec / 3600
                val m = (sec % 3600) / 60
                // ⚠️ **超过一小时就别再报"分 秒"** ✓（2026-09-30 改，用户要求"合理布局" ✓）：
                // 原来不管多久都写 `已运行 137 分 42 秒` ✗ —— 一小时的机器读起来要在脑子里做除法 ✓。
                // 现在三档：**不到 1 分说秒** ✓、**不到 1 小时说分** ✓、**再长说时分** ✓。
                when {
                    sec < 60 -> "已运行 $sec 秒"
                    h < 1 -> "已运行 $m 分 ${sec % 60} 秒"
                    else -> "已运行 $h 小时 $m 分"
                }
            } ?: ""
            // ⚠️ **顺序按"稳定 → 易变"排** ✓（2026-09-30 改，用户要求"版本、pid、运行时间要合理布局" ✓）：
            // 版本（装完就不变 ✓）→ pid（重启才变 ✓）→ 已运行（每 2 秒在变 ✓）。
            // 原来 pid 排在最前 ✗ —— 而它每重启一次就换一个 ✓，最容易让人以为"出事了" ✓；
            // 把最稳的放最前，扫一眼就能确认"还是那个版本" ✓。
            // 分隔符用**全角间隔**（`　·　`✓）：小字 + 半角点挤在一起会看不清 ✓。
            val details = when (state) {
                ServiceStatus.Launch.ATTACH -> listOfNotNull(
                    rec?.version?.ifBlank { null }?.let { "版本 $it" },
                    rec?.pid?.let { "pid $it" },
                    uptime.ifEmpty { null },
                )
                ServiceStatus.Launch.ATTACH_WAIT ->
                    listOfNotNull(rec?.pid?.let { "pid $it" }, "（进程活着，端口还没应答）")
                ServiceStatus.Launch.START_SERVICE -> listOf("点「启动服务」起一个 ✓")
            }
            stateDetail.text = details.joinToString("　·　")

            renderCard(rec?.port)
            // ⚠️⚠️ **日志要先"清框线"再显示** ✗✓（2026-10-01 改，整页图上看出来的花屏 ✓）：
            // 服务进程照终端格子打印了那张"用手机连这个"的卡片 ✓ ——
            // 而**终端里一个汉字正好 2 格 ✓，Swing 里不是** ✗
            //（量过 9~20 号全试 ✓，**没有一个字号能做到"中 = 2 × a"** ✗）
            // ⇒ 卡片四周的框线在窗口里**永远对不齐** ✗✓（整页图上就是花屏 ✓）。
            //
            // 而卡片上那些东西（地址 / 连接码 ✓）**「连接信息」面板里已经好好显示着** ✓ ——
            // 在日志里再印一遍是【重复 ✗】、印歪了是【花屏 ✗】。
            // 日志该回答的是「**最近发生了什么**」✓，不是开机横幅 ✗。
            // 清理规矩见 [LogCleanup] ✓（**保守两条 ✓：纯框线行丢掉 ✓、其余只去框线 ✓、文字一个不删 ✓**）。
            logArea.text = LogCleanup
                .clean(tail(DesktopAdmin.serviceLog(home), LOG_TAIL_LINES).orEmpty().lines())
                .joinToString("\n")
            // ⚠️⚠️ **会话区也要跟着刷** ✗✓（2026-10-01 加 ✓）——
            // **建了不接就是第 5 个"搬了没接上"** ✗✓：数据层（`SessionRegistry` ✓）
            // 早就算好了 ✓，接不上就等于没有 ✓。
            runCatching { sessions?.refresh() }

            // 连接码的状态得**问Server服务端** ✓（窗口是另一个进程 ✓，见 codePanel 的注释 ✓）。
            // ⚠️ 放**后台线程** ✓：本地调用正常几毫秒 ✓，但Server服务端没起来时 connectTimeout 是 1.5 秒 ✗ ——
            // 而这个函数是**定时器**在界面线程上叫的 ✓，卡在这儿整个窗口就不动了 ✗。
            pullCodeState(rec?.port)
                ?: "（还没有日志 —— 由Server服务端窗口起的服务会把输出写进 ${DesktopAdmin.SERVICE_LOG_NAME} ✓）"
            startBtn.isEnabled = state == ServiceStatus.Launch.START_SERVICE
            stopBtn.isEnabled = state != ServiceStatus.Launch.START_SERVICE
            restartBtn.isEnabled = state != ServiceStatus.Launch.START_SERVICE

            val caps = InputStateFile.read(home.resolve(InputStateFile.FILE_NAME).toFile())
            // ⚠️ **两条权限分开写清** ✓✓（2026-09-25 改，用户实测反馈 ✓）：
            // 以前只显示"屏幕控制 / 文字输入" ✗ —— 那两个**都是「辅助功能」** ✓，而
            // **「屏幕录制」从来没出现在界面上** ✗✓ → 用户在系统设置里看到"AirControl 亮着" ✓
            // 就以为那个开关管画面 ✗ → 怎么对都对不上 ✓。现在**并列两行** ✓，缺哪个一目了然 ✓。
            renderCaps(caps)
        }

        // [refresh] 定义好了 ✓ → 把「重新检测」接上 ✓
        recheckCaps = {
            // ⚠️⚠️ **光 refresh() 是没用的** ✗✓（2026-09-26 用户实测 ✓："点击重新检测，
            // 按钮没有交互，是点不动还是检测不到"✓）—— 因为 `refresh()` 只是**重读**
            // 那个状态文件 ✓，而**文件里的值是服务启动时算的** ✗ →
            // 用户后来给的权限**永远进不到这里** ✓（自检在服务里被 `by lazy` 缓存死了 ✗）。
            // 现在：**放一个信令文件**，让**服务当场重测** ✓（见 Main.kt 的 `recheck` ✓），
            // 测完它会自己把结果写回状态文件 ✓ → 下一轮刷新这里就变了 ✓。
            runCatching { java.io.File(home.toFile(), "recheck").writeText("1") }
            refresh()
            renderCard(record?.port)
            // ⚠️⚠️ **两句话不许连着说** ✗✓（2026-09-30 改）：原来这里是
            // "已请Server服务端重新检测 ✓ —— 几秒后这一行会自己刷新 ✓" **后面紧跟**另一句
            // "已重新检测 ✓ —— 结果没变的话…" ✗ ⇒ **第二句当场盖掉第一句** ✓，
            // 而 `refresh()` 就在中间 ✓ —— 可服务是**每 2 秒**才看一眼信令 ✓
            // ⇒ 那一刻**根本不可能拿到新结果** ✗，第二句"已重新检测"是**假话** ✓（而且它把
            // "几秒后会刷新"这句真话挤掉了 ✓ —— 用户就没被告知要等 ✓）。
            // 现在：**只说一次、只说真话** ✓ —— 说清"要等"，并说清**哪一条等得到、哪一条等不到** ✓。
            lastHint = "已请Server服务端重测 ✓ —— 约 2 秒后这一行会自己刷新 ✓。" +
                "⚠️ 但**「录屏与系统声音」那一行刷不出来** ✗：那个查询（CGPreflightScreenCaptureAccess）" +
                "**被系统按进程缓存** ✓，进程里问了也是旧答案 ✓ ⇒ 屏幕录制要**点「重启Server服务端」**才生效 ✓；" +
                "「辅助功能」那条重测就会变 ✓。"
            renderCard(record?.port)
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
        // ⚠️ **删掉** ✓（2026-09-25，用户反馈"两个刷新不好理解" ✓）—— 日志本来就**每 2 秒自己刷** ✓，它既多余、又和上面那个**抢名字** ✗；要重画，上面那个「更换连接码」也会顺带重画 ✓。
        // 「去开权限」：**必须用 /usr/bin/open** ✓ —— 项目在 macOS 上踩过 `Desktop.browse`
        // 打不开系统设置页的坑（表现为"点了没反应" ✗），换成它就好了 ✓。
        // 「重启Server服务端」= 先停再起 ✓（权限授了之后要重启才生效 ✓ —— 服务自己也会检测并自动重启一次 ✓）
        restartBtn.addActionListener {
            val rec = record ?: return@addActionListener
            restartBtn.isEnabled = false
            stateLabel.text = "⏳ 正在重启Server服务端（pid=${rec.pid}）……"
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
        //（关Server服务端窗口绝不误杀服务 ✓；要停服务有按钮 ✓、也随时能再开Server服务端窗口选一次 ✓）。
        Runtime.getRuntime().addShutdownHook(
            Thread {
                if (ServiceStatus.readRememberedClose(closeFile) != ServiceStatus.CloseAction.QUIT_SERVICE) {
                    return@Thread
                }
                val rec = ServiceStatus.read(home.resolve(ServiceStatus.FILE_NAME).toFile()) ?: return@Thread
                if (ServiceStatus.pidAlive(rec)) {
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

        // ⚠️⚠️ **第一次 refresh 必须等窗口【真的起来】之后再调** ✗✓（2026-09-30 修 ✓）
        //
        // ## 现场（`jstack` 抓到的 ✓）
        //
        // 原来这里是**同步** `refresh()` ✗ —— 而 `refresh()` 会走
        // `checkPendingApproval()` ✓ ⇒ **弹出模态的「有设备想接进来」对话框** ✓
        // ⇒ **EDT 就卡在 `Dialog.show()` 里** ✗ ⇒ 它后面那两句
        // `frame.contentPane = pageScroll`（约 :1046）＋ `frame.pack()`（约 :1047）
        // ＋ `frame.isVisible = true`（约 :1073）**永远走不到** ✗✗
        // ⇒ 窗口停在 `JFrame` 的默认尺寸 **80×32** ✓，**只剩一条标题栏、里面全空** ✗。
        //
        // **实测证据** ✓（不是推的 ✓）：
        //   · Swift ＋ CoreGraphics 列窗口：面板窗口 **80x32** ✓；
        //   · `screencapture -l <窗口号>` 单独截它：**只有三个红绿灯 ＋ 被截断的标题** ✗；
        //   · `jstack` 的 EDT 栈：`Dialog.show` ← `JOptionPane.showConfirmDialog`
        //     ← `build$checkPendingApproval(:810)` ← `build$refresh(:835)` ← **`build(:1020)`** ✓。
        //
        // ⚠️ **而同一段下面那条注释早就记过一次同症状的坑** ✗✓
        //（"用户报的'窗口是空的'就是这个" ✓）—— **同一个症状换了一条路又回来了** ✓。
        //
        // ⇒ 改法：**推迟到窗口可见之后** ✓（`invokeLater` ✓ 让它在 EDT 空闲时跑 ✓，
        //   那时 `frame` 已经是正常尺寸的父窗口 ✓ ⇒ 模态框会正确地挂在它上面 ✓）。
        Timer(REFRESH_MS) { refresh() }.start()
        // ⚠️⚠️ **这一行原来漏了** ✗✓（2026-09-25 修，用户报的"窗口是空的"就是这个 ✓）：
        // `root` 面板建好了 ✓（三段都在 ✓）却**从没挂到窗口上** ✗ → `pack()` 拿到的是一张空内容 ✓
        // → 窗口只有标题栏、**整片空白** ✗✓。诊断实测：`contentPane 组件数=0 / root 子组件=3 /
        // root 尺寸=0x0 / frame 尺寸=0x32` ✓ —— "内容压根没挂上" ✓，不是"挂上了没画出来" ✓。
        // （`StatusWindow` 那边一直有这一行 ✓ —— 我一开始看的就是那一份 ✗，于是张冠李戴了 ✓。）
        // ⚠️⚠️ **整页可滚动** ✓✓（2026-09-30 加，用户真机反馈 ✓，原话：
        // "这个页面应该设计为**可以滚动**的 ✓。不然布局**高度超过屏幕**就很难阅读了 ✓。"）
        //
        // 为什么非改不可 ✗：以前是 `contentPane = root` ✓ ⇒ 内容**多高窗口就多高** ✗ ——
        // 超过屏幕时底下那截（**权限区 / 关闭说明** ✓）**直接看不见** ✓，
        // 而且 `pack()` 出来的窗口可能比屏幕还高 ⇒ **标题栏被顶到屏幕外** ✓，
        // 连拖都拖不动 ✗（那才是最难受的 ✓：看不见的部分还够不着 ✓）。
        //
        // ⚠️ **不是"外面再套一个 JScrollPane"就完事** ✗✓ —— 见上面 `logScroll` 那段注释 ✓：
        // 日志区**必须**有一个有限的首选高度 ✓，否则外层会把它当成"无限长" ✗、滚动条永不出现 ✓。
        // 两个滚动条的分工：**外层滚整页** ✓、**内层滚日志本身** ✓。
        //
        // ⚠️ 横向**永远不出滚动条** ✓（`HORIZONTAL_SCROLLBAR_NEVER` ✓）：正文有 HTML 的换行宽度约束 ✓、
        // 日志也开了 `lineWrap` ✓ ⇒ 本来就不该有横向溢出 ✓；真溢出了说明**是布局出了 bug** ✓，
        // 那种时候宁可让它被切掉也别给一条横向滚动条 ✗（横着滚的窗口极难用 ✓，而且会**掩盖**那个 bug ✓）。
        val pageScroll = JScrollPane(root).apply {
            border = BorderFactory.createEmptyBorder()
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
            verticalScrollBar.unitIncrement = 16
        }
        frame.contentPane = pageScroll
        frame.pack()
        // ⚠️⚠️ **必须把窗口压进"屏幕可用区"** ✗✓（2026-09-30 加，否则上面那个滚动条**白装** ✗）：
        // `pack()` 的语义是"按**首选尺寸**给窗口" ✓ —— 而 `JScrollPane` 的首选尺寸
        // **又是由它的内容算出来的** ✗✓ ⇒ 光套一个滚动条，`pack()` **照样**把窗口撑到内容那么高 ✓，
        // 滚动条**一次都不会出现** ✗（只有用户手动把窗口拖小才出现 ✓ —— 而那正是他做不到的事：
        // 窗口比屏幕还高时，**标题栏被顶到屏幕外，连拖都拖不动** ✗✓）。
        //
        // 实测依据 ✓：加上滚动条之后窗口量出来是 1225×1568 **像素**（≈612×784 点 ✓），
        // 在 1470×956 点的屏幕上**这次装得下** ✓ ⇒ 看不出问题 ✓ ——
        // 但内容一多（日志 14 行变 30 行 ✓、权限多一条 ✓）就会长出去 ✓。
        // **"这次刚好没超"不是修好了** ✗，所以这里补上硬上限 ✓。
        //
        // 用 `maximumWindowBounds` 而不是 `screenSize` ✓：前者**已经扣掉菜单栏和 Dock** ✓
        //（`screenSize` 是物理屏幕 ✓ —— 拿它当上限，窗口底部会被 Dock 压住 ✗）。
        val natural = frame.size
        val usable = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        if (frame.height > usable.height) frame.setSize(frame.width, usable.height)
        if (frame.width > usable.width) frame.setSize(usable.width, frame.height)
        // ⚠️⚠️ **最小宽度：改成从顶栏算 ✗✓**（2026-10-01 改，见下面那段 ✓）——
        // **原来锁在"自然宽度"上 ✗**，而那个数**跟顶栏装不装得下没关系** ✓
        //（实测：拖到 708 时左上角的「已运行 42 分」被切了 ✗）。
        // 但**"要有一个最小宽"这件事本身仍然对** ✓：横向条是 `NEVER` ✓ ⇒
        // 真窄到切了，用户**既看不到、也滚不到** ✗ —— 那比给一条横向条更糟 ✓。
        // ⇒ 所以留着这条锁 ✓，只是**把数换成一个诚实的 ✓**。
        // ⚠️⚠️ **最小宽度必须【从顶栏算出来】，不能拿 `pack()` 恰好多少当数** ✗✓
        //（2026-10-01 改，量出来的 ✓）。
        //
        // 原来写的是 `natural.width` ✓ —— 而 `natural` 就是**这一刻 `pack()` 恰好给的宽度** ✗：
        // 日志行多了它就大 ✓、少了它就小 ✓ ⇒ **它跟"顶栏装不装得下"没关系** ✗✓。
        //
        // 实测证据 ✓（诊断那次拖到 708 宽 ✓）：
        // ```
        // 左上角状态行： 「已运行 42 分 …」   ← ⚠️【运行时间被切了】✗
        // ```
        // 为什么 ✗：状态行在 `BorderLayout.CENTER` ✓、按钮组在 `EAST` ✓ ——
        // **`EAST` 永远先拿满它的首选宽 ✓，CENTER 拿剩下的 ✗** ⇒ 窗口一窄，先被切的就是状态文字 ✓。
        //
        // ⇒ 正确的数是**顶栏的最小宽** ✓（`GridLayout` 会取两行里更宽的那个 ✓，
        //   而第一行 = 状态 + 按钮 ✓ ⇒ 正好是"按钮不被切、状态也不被切"的那个宽度 ✓）。
        // **⇒ 这样"最小宽"才真的兑现它的承诺 ✓：拖到最窄，一样东西都不切 ✓。**
        // ⚠️⚠️ **顶栏的最小宽【现在还不能算】✗✓**（2026-10-01 发现 ✓）——
        // 这一刻顶栏里**还是空的** ✓（`refresh()` 在 `:1133` 那个 `invokeLater` 里才填 ✓），
        // 量出来是 **504** ✓；而填完之后是 **751** ✗✓ —— **同一类错又犯了一次** ✗：
        // **拿"内容还没到位时"量出来的数，当"内容到位后"的约束** ✓
        //（原来的 `natural.width` 就是这么坏的 ✓）。
        // ⇒ **挪到 `refresh()` 之后算** ✓（见下面那个 `invokeLater` ✓）。
        //
        // ⚠️ 这一行**先给一个粗的兜底** ✓ —— 免得在 `refresh()` 跑之前
        // 用户手快拖一下、把窗口拖成一个没法看的样子 ✓。
        frame.minimumSize = java.awt.Dimension(360, 360)
        // ⚠️⚠️ **居中之后必须【夹回可用区】✗✓**（2026-10-01 改，用户第 ③ 条「打开时不要超出屏幕」✓）
        //
        // 为什么光有上面那两行 `setSize` 不够 ✗：**`setLocationRelativeTo(null)` 是按【整个屏幕】居中的** ✗
        //（它不知道菜单栏和 Dock 占了多少 ✓）——
        // 于是窗口一旦正好等于 `usable.height` ✓，**居中就会把标题栏顶到菜单栏底下** ✗✓，
        // 而标题栏拖不动 ⇒ **用户连把它挪下来都做不到** ✗（正是最难受的那种 ✓）。
        //
        // ⇒ 先居中 ✓，**再按可用区夹一次位置 ✓** —— 上边不高于 `usable.y` ✓、
        //   下边不低于 `usable` 的底 ✓、左右同理 ✓。
        // ⚠️ 夹的是**位置**不是尺寸 ✓：尺寸在上面已经夹过了 ✓，这里只管"别跑到屏幕外面去" ✓。
        frame.setLocationRelativeTo(null)
        // ⚠️ **位置夹【提成函数了** ✗✓**】**（2026-10-01 ✓）—— 见 [clampToScreen] ✓。
        //   原来这段**只在这儿跑一次** ✗，而**后面还有一次 `pack()`** ✗✓（见下面那段 ✓）——
        //   **那次会把窗口撑高、撑出去** ✗，而当时**没人再夹** ✗。
        clampToScreen(frame)
            frame.isVisible = true
        // 窗口起来了 ⇒ 现在刷第一次 ✓（见上面那段：**先可见、后刷新** ✗✓）
        SwingUtilities.invokeLater {
            runCatching { refresh() }
            // ⚠️⚠️ **刷完必须【重新量一遍】✗✓**（2026-10-01 加，这条治用户报的第 ①② 条 ✓）。
            //
            // 为什么非加不可 ✗：`pack()` 在 `:1083` 就调过了 ✓，**那时内容还是空的** ✓；
            // 而 `refresh()` 干的是【改文字 / 换图】✓ —— **Swing 里改文字【不触发 `revalidate()` ✗✓】**
            //（老坑 ✓：只有 `add`/`remove`/`setPreferredSize` 这类结构性操作才会 ✓）。
            // ⇒ `JViewport` 再也没重新量过 ✗ ⇒ view 停在旧尺寸 ✓。
            //
            // 量出来的证据 ✓（`LayoutDump` 那次 ✓）：
            // ```
            // 视口 783x788   view 783x788   view 的 pref=783x874
            //                                  ↑ 差 86 点
            // 竖向条=false   能滚到=0
            // ```
            // ⇒ **首选 874 和实际 788 差的那 86 点【永远滚不到】** ✗✓（用户第 ② 条 ✓），
            //   而"能滚到 = 0" ⇒ **滚轮滚不动是必然** ✓（用户第 ① 条 ✓）——
            //   **他报的两条，其实是【同一个根 ✗】。**
            //
            // ⇒ 这一句之后：`JViewport` 会把 view 重新取成 `max(pref=874, 视口=788) = 874` ✓
            //   ⇒ 竖向条出现 ✓、`能滚到 = 86` ✓ ⇒ **滚轮也跟着活了 ✓**（Swing 的滚轮走的就是这个模型 ✓）。
            // ⚠️⚠️ **这里是 `validate()` 而不是 `revalidate()` —— 这个字之差是量出来的** ✗✓
            //（2026-10-01 ✓，第一次量完之后发现的 ✓）：
            // 我原来写的是 `revalidate()` ✓，**而它是【异步】的 ✗**（丢进 `RepaintManager` 队列 ✓）
            // ⇒ 紧跟其后的 `LayoutDump` **量到的是"布局还没跑"的那个状态** ✗✓ ——
            // 于是数看起来**一点没变** ✓，我差点以为修没生效 ✗。
            // **⇒ 又撞上本仓那条老规矩 ✓：「量的工具自己要先验一遍」** ✓。
            //
            // `validate()` 是**同步**的 ✓（当场把这一支走完 ✓）⇒ 量到的才是**用户真正看到的那个** ✓。
            runCatching {
                root.revalidate()
                pageScroll.validate()
                pageScroll.repaint()
            }
            // ⚠️⚠️ **最小宽【在这里】算 —— 因为只有现在顶栏才是满的** ✗✓（2026-10-01 ✓）。
            //
            // 为什么不能在上面算 ✗：那时顶栏还是空的 ✓ ⇒ 量出来 504 ✗；
            // 填完之后是 **751** ✓ ⇒ **差了 247 点** ✓ —— 那个 504 会让用户把窗口拖到
            // 「状态行被压成 14 点、文字全没了」✗✓（560 宽那张转储就是证据 ✓）。
            //
            // 这个数是什么 ✓：**顶栏的最小宽 + 32**（root 的左右内边距 ✓）——
            // 也就是"按钮不被切、状态文字也不被切"的那个宽度 ✓。
            // **⇒ 这样"最小宽"才真的兑现承诺 ✓：拖到最窄，一样东西都不切 ✓。**
            runCatching {
                val topNeeds = top.minimumSize.width + 32
                val usable2 = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .maximumWindowBounds
                frame.minimumSize = java.awt.Dimension(topNeeds.coerceAtMost(usable2.width), 360)
                // **把判据打出来** ✓（项目规矩：能力/判据必须可见 ✓）——它得能被核对 ✓，不能靠我口算 ✓。
                println("[admin] 窗口最小宽度 = $topNeeds（顶栏要 ${top.minimumSize.width} ✓ —— 比它窄就会切到状态文字 ✗）")
            }
            // ⚠️ **转储必须排在 `refresh()` 后面** ✗✓（2026-10-01 加 ✓）：
            // 刷之前内容是空的 ✓ ⇒ 那样量出来的几何**不代表用户看到的那个** ✗。
            runCatching { LayoutDump.dump("创建后", home.toFile(), pageScroll) }
            // ⚠️ **再挂一个"改大小就重新量"的监听** ✗✓（2026-10-01 加 ✓）：
            // 用户报的第三条是**宽度** ✓ —— 而"宽度对不对"**只有拖窄了才看得出来** ✗
            //（`pack()` 那一版刚好装得下 ✓，光看启动那一眼什么都发现不了 ✓）。
            // 没开 `AIRCONTROL_DIAG_LAYOUT` 时它什么都不做 ✓ ⇒ 平时零开销 ✓。
            runCatching { LayoutDump.watchResize(frame, home.toFile(), pageScroll) }
        }
    }

    /**
     * **把窗口夹回屏幕可用区** ✓✓（2026-10-01 从建窗口那段提出来 ✓）。
     *
     * ## 为什么要有它 ✗
     *
     * **夹一次不够** ✗✓。实测 ✓：
     * ```
     * 窗口 738x901 @410,229 ／ 屏幕可用区 1412x923 @58,33
     * ❌ 窗口【超出屏幕】✗          ← 底下挂出去 174 点
     * ```
     * **建窗口时确实夹过** ✓ —— **可那时【二维码还没画出来** ✓**】** ✓；
     * **二维码一出来，那边补的 `pack()` 会把窗口【撑高** ✗】** ✓，
     * **而补完【没人再夹** ✗**】** ⇒ **它就挂到屏幕外面去了** ✓。
     *
     * ## 尺寸和位置【都要夹** ✓**】** ✓
     *
     * * **尺寸** ✓：`maximumWindowBounds` **已经扣掉菜单栏和 Dock** ✓
     *（**别用 `screenSize`** ✗ —— 拿它当上限，窗口底部会被 Dock 压住 ✓）；
     * * **位置** ✓：`setLocationRelativeTo(null)` **是按【整个屏幕】居中的** ✗
     *（**它不知道菜单栏和 Dock 占了多少** ✓）——
     * **窗口一旦正好等于可用高，居中就会把标题栏顶到菜单栏底下** ✗，
     * **而标题栏拖不动 ⇒ 用户连把它挪下来都做不到** ✗（**最难受的那种** ✓）。
     *
     * ⚠️ **夹位置时用 `coerceIn` 且【上界可能小于下界** ✗**】** ✓ ——
     * **窗口比可用区还大时**（理论上尺寸那一步已经挡住了 ✓，但**别指望它** ✗），
     * `coerceIn(lo, hi)` 的 `hi < lo` 会**抛异常** ✓ ⇒ 所以那里写了 `.coerceAtLeast(usable.x)` ✓。
     */
    private fun clampToScreen(frame: JFrame) {
        runCatching {
            val usable = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            // ① 尺寸：比可用区大就压到可用区 ✓
            if (frame.height > usable.height) frame.setSize(frame.width, usable.height)
            if (frame.width > usable.width) frame.setSize(usable.width, frame.height)
            // ② 位置：别跑到屏幕外面去 ✓（**上边不高于可用区顶、下边不低于可用区底** ✓）
            val b = frame.bounds
            val x = b.x.coerceIn(usable.x, (usable.x + usable.width - b.width).coerceAtLeast(usable.x))
            val y = b.y.coerceIn(usable.y, (usable.y + usable.height - b.height).coerceAtLeast(usable.y))
            if (x != b.x || y != b.y) frame.setLocation(x, y)
        }.onFailure { println("[admin] ⚠️ 夹窗口到屏幕里失败（不影响用 ✓）：$it") }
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
            frame, panel, "关闭 AirControl Server服务端窗口",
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
            rec?.takeIf { ServiceStatus.pidAlive(it) }?.let { DesktopAdmin.stopService(it.pid) }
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
     * 认法 ✓：Server服务端每条日志都以 `HH:MM:SS [daemon]` **开头** ✓，续行没有时间戳 ✓。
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
