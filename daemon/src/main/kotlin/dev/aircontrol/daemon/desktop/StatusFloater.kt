package dev.aircontrol.daemon.desktop

import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import java.nio.file.Path
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JWindow
import javax.swing.SwingConstants
import javax.swing.SwingUtilities

/**
 * **被控提示浮窗** ✓（2026-10-03 加 ✓，按用户口径 ✓）。
 *
 * ## 用户要的是什么 ✓（原话的意思 ✓）
 *
 * ```
 * ① 浮窗是【独立】的：**服务没了它不退** ✗✓ —— 它把状态改成「服务已停止」继续待着 ✓
 * ② 它显示**两样东西**：服务的运行状态（▶ 服务运行中 / ⏸ 服务已停止 ✓）＋ 已连数角标 ✓
 * ③ **关掉浮窗 = 服务、桌面、浮窗【都关】** ✓（用户 2026-10-05 点名 ✓：「都关」✓）
 * ④ **点浮窗 = 打开服务端桌面** ✓
 * ⑤ **服务或桌面，谁先起来都会拉起它** ✓（两条路都调 [DesktopAdmin.startFloater] ✓）
 * ```
 *
 * ⚠️⚠️ **①③ 原来是反的** ✗✓（2026-10-05 **用户纠正** ✓✓）：
 *   上一版写的是「① 浮窗跟着服务进程存在，进程没了浮窗也没了」✗
 *   和「③ 关掉浮窗 = 只关掉服务端进程」✗ —— 而用户的原话是：
 *   > 「**错**，浮窗不应该与服务进程生命周期一样 ✓，它应该是**独立**的 ✓，
 *   >   它应该**显示服务进程的状态** ✓，点击可以打开桌面应用界面 ✓。」
 *   > 「**都关**。服务，桌面，浮窗。」
 *   ⇒ 所以**别照着这段旧注释去"修"回去** ✗✓（这正是本仓那条"注释会撒谎"的又一例 ✓）。
 *
 * ## ⚠️ 为什么它是一个**独立进程** ✗✓（这一点不能省 ✓）
 *
 * 服务进程**被刻意**设成不拥有自己的窗口 ✓（`-Dapple.awt.UIElement=true` ✓，
 * 见 `daemon/build.gradle.kts` 与 `DesktopAdmin.kt` 的注释 ✓）——
 * 那条是**踩过坑的结论** ✓：服务一抢前台，**用户的按键就打在它身上** ✗
 * （表现成"按键没反应" ✓）。`PairingGate.kt` 也记着同一课 ✓：
 * 在服务进程里弹自己的框那套**被删掉了** ✗，正解是"**换个进程弹**" ✓。
 *
 * ## ⚠️ 它自己也**不许抢焦点** ✗✓
 *
 * `setAlwaysOnTop(true)` ＋ **`setAutoRequestFocus(false)`** ✓✓ ——
 * **两个一起用**才行 ✓：前者让它"一直看得见" ✓，后者让它"**显示出来但不把用户的按键抢走**" ✓；
 * 而用户**主动点它**时照样能拿到焦点 ✓（要打开桌面、要关服务 ✓）。
 * ⚠️ 别改成 `setFocusableWindowState(false)` ✗ —— 那样它**连点击都收不到** ✓，
 * ③④ 两条就都做不成了 ✗（我第一版差点这么写 ✓）。
 *
 * ## 谁起它、谁收它 ✓
 *
 * 服务启动时由服务拉起 ✓（`DesktopAdmin.startFloater` ✓，和拉管理窗口同一套路 ✓）；
 * 它自己**每秒看一眼** `service.pid` ✓ —— 服务一没，它**自己退出** ✓（① ✓）。
 * ⚠️ **反过来不行** ✗：用户关浮窗 ⇒ 停服务 ⇒ 浮窗也要走 ✓（不能留一个假窗口 ✓）。
 */
object StatusFloater {

    /** 心跳间隔 ✓（1 秒：够快，又不至于让一个角标把 CPU 占住 ✓）。 */
    const val TICK_MS: Long = 1_000L

    /**
     * **连续多少次读不到服务，才认定它真没了** ✓✓（2026-10-03 加 ✓，真机跑出来的 ✓）。
     *
     * ## 为什么不能"读不到一次就走" ✗✓（实测现场 ✓）
     *
     * 2026-10-03 拿**打出来的那份**在本机真跑 ✓：服务明明活着 ✓（端口在听 ✓、
     * `service.pid` 里写的 pid 就是那个活着的 java ✓），而浮窗**每次都立刻退出** ✗：
     *
     * ```
     * floater.log: [floater] 服务不在了 ⇒ 浮窗自己退出 ✓     ← 可服务还活着 ✗
     * ```
     *
     * **根因是顺序** ✗✓：服务是「**先拉浮窗，后写 `service.pid`**」✓（拉起浮窗那段在
     * 绑定端口、写自述**之前** ✓）⇒ 浮窗第一秒去读 ✓ **文件还没写** ✗ ⇒
     * 判成"服务不在了"⇒ **自杀** ✓。**判据没错，错在它不容忍启动窗口** ✓。
     *
     * ## 所以给一个容忍窗口 ✓
     *
     * 1 秒一跳 × 90 次 ≈ **90 秒** ✓ —— ⚠️ **这个数是量出来的，不是拍的** ✓✓
     *（2026-10-03 真机实测 ✓）：
     *
     * ```
     *   17:00:20  服务进程起来
     *   17:00:23  服务把浮窗拉起来（浮窗开始每秒读 service.pid）
     *   17:00:41  服务**才**把 service.pid 写下去   ← 从"拉浮窗"到"写记录"要 ~18 秒
     *   17:00:33  ← 而当时给的 10 秒窗口**在这里就到期了**，浮窗放弃 ✗（只差 8 秒 ✓）
     * ```
     * ⇒ 第一版给的 10 秒**必然不够** ✗ —— 它每次都"差几秒"自杀 ✓，
     *   表现成"修复无效"✗，其实**判据没错、窗口太短** ✓。
     * 早几轮还量到：服务从起到印完连接卡、全部就绪要 **~35~40 秒** ✓ ⇒ 90 秒是"正常绝对够 ✓、
     * 真被关掉也还能在 1 分半内让浮窗消失 ✓"的量级 ✓。
     * ⚠️ **别再调回十位数** ✗ —— 那样又会"差几秒" ✓（这条就是这么踩出来的 ✓）。
     */
    const val GIVE_UP_AFTER_TICKS: Int = 90

    /**
     * **该不该认定"服务没了"？** —— 纯函数 ✓，能单测 ✓（理由见 [GIVE_UP_AFTER_TICKS] ✓）。
     *
     * ⚠️ 它只钉"**判断**"✓，不钉"真机上不会误判" ✗ —— 后者要靠真跑那条判据 ✓。
     */
    fun shouldGiveUp(consecutiveMisses: Int): Boolean = consecutiveMisses >= GIVE_UP_AFTER_TICKS

    /**
     * 浮窗的两半 ✓：**窗口**（要显示/销毁 ✓）和**角标那个标签**（每秒钟要改它 ✓）。
     *
     * ⚠️ 别把角标从组件树里"翻"出来 ✗（`contentPane.components…` 那种 ✓）—— 我第一版
     * 就是那么写的 ✓：改个布局它**静默失效** ✗（角标再也不更新，而窗口看着好好的 ✓）。
     * ⇒ **引用直接拿着** ✓。
     */
    class Floater(
        val window: JWindow,
        val badge: JLabel,
        val statusIcon: JLabel,
        val statusText: JLabel,
    )

    /**
     * 角标文字 ✓（**纯函数** ✓，能单测 ✓）。
     *
     * `null` = 还没读到 ✓ ⇒ 显示 `● ?` ✓ —— **不许显示成 0** ✗：
     * "0 个连着"和"不知道几个"是两件事 ✓（用户要的是"0 代表没有" ✓，那得是真 0 ✓）。
     */
    // ⚠️ **要说清"是什么的个数"** ✗✓（2026-10-05 改 ✓，**我自己看截图看出来的** ✓）
    //
    // 原来只有「● 0」✓ —— 我在真机截图上盯着它看了一会儿 ✓，**读不出那是什么** ✗：
    // 是几个客户端？几条会话？还是没读到的意思？✓
    // 浮窗本来就只有这一个数字 ✓，它不说清，用户就没有别的线索 ✓。
    // ⚠️ 代价是浮窗宽一点 ✓ —— 但"读得懂"比"窄"重要 ✓（这是它存在的唯一理由 ✓）。
    fun badgeText(n: Int?): String = if (n == null) "● 设备数未知" else "● $n 台设备"

    /** 服务还活着吗 ✓（判据：`service.pid` 里那个 pid ✓，`pidAlive` 会把 pid 复用挡掉 ✓）。 */
    fun serviceAlive(home: Path): Boolean {
        val rec = ServiceStatus.read(home.resolve(ServiceStatus.FILE_NAME).toFile()) ?: return false
        return ServiceStatus.pidAlive(rec)
    }

    /** 桌面窗口还活着吗 ✓（读 `admin-window.pid` ✓，和读 `service.pid` 一个套路 ✓）。 */
    fun desktopAlive(home: Path): Boolean {
        val rec = ServiceStatus.read(home.resolve(AdminWindow.WINDOW_LOCK).toFile()) ?: return false
        return ServiceStatus.pidAlive(rec)
    }

    /**
     * 状态图标 ✓（**纯函数** ✓，能单测 ✓）。
     *
     * ⚠️ **两个状态必须一眼分得开** ✗✓（2026-10-05 用户点名 ✓）：
     * 「▶ = 在跑 / ⏸ = 停了」—— 用户原话就是「一个 pause 那样的状态图标」✓。
     * ⚠️ 别用 emoji ✗（本仓那条"零 emoji"是硬规矩 ✓：各平台字形差异大 ✓）。
     */
    fun statusIconText(alive: Boolean): String = if (alive) "\u25B6" else "\u23F8"

    /** 状态文字 ✓（**纯函数** ✓）—— 用户点名的这两句 ✓：「服务运行中」/「服务已停止」。 */
    fun statusLabel(alive: Boolean): String = if (alive) "服务运行中" else "服务已停止"

    /**
     * 浮窗**停靠**在哪儿 ✓（`<home>/floater.pos` ✓，和 `service.pid` 一个路子 ✓）。
     *
     * 为什么值得存 ✗：用户把浮窗拖到左边了 ✓，下次起来又回到右边 ⇒ 每次都得重拖 ✗。
     * ⚠️ 读不动就**当没存过** ✓（回默认位置 ✓）—— **绝不许因为它起不来** ✗
     *   （本仓那条"浮窗起不来只是少个角标，不该连累服务" ✓）。
     */
    const val POS_FILE_NAME: String = "floater.pos"

    /** 贴边时留的边距 ✓（和默认位置那个 24 是同一个意思 ✓ —— 别贴死屏幕边 ✓）。 */
    const val EDGE_MARGIN: Int = 24

    /**
     * 拖动和点击的分界 ✓（像素）。
     *
     * ⚠️ **必须有它** ✗✓：浮窗同时是"点一下开桌面" ✓ 和"拖着走" ✗
     * ⇒ 手一抖（1~2 像素）就会被当成拖动 ✓ ⇒ 桌面再也打不开 ✗。
     */
    const val DRAG_SLOP: Int = 4

    /** 上次停在哪 ✓（`true` = 贴左边 ✓）。读不动 / 没存过 ⇒ null ✓。 */
    fun readDock(home: Path): Pair<Boolean, Int>? = runCatching {
        val f = home.resolve(POS_FILE_NAME).toFile()
        if (!f.isFile) return null
        val parts = f.readText().trim().split(" ")
        if (parts.size != 2) return null
        val left = when (parts[0]) { "left" -> true; "right" -> false; else -> return null }
        left to (parts[1].toIntOrNull() ?: return null)
    }.getOrNull()

    /** 记下停靠位置 ✓（写不动就算了 ✓ —— 位置而已，不影响用 ✓）。 */
    fun writeDock(home: Path, left: Boolean, y: Int) {
        runCatching {
            home.resolve(POS_FILE_NAME).toFile().writeText((if (left) "left" else "right") + " " + y)
        }
    }

    /** 贴哪一边的 x ✓（**纯函数** ✓，能单测 ✓）。 */
    fun dockX(left: Boolean, winWidth: Int, scrX: Int, scrWidth: Int): Int =
        if (left) scrX + EDGE_MARGIN else scrX + scrWidth - winWidth - EDGE_MARGIN

    /** y 夹在可用区里 ✓（**纯函数** ✓）—— 拖出屏幕外就再也抓不到了 ✗，所以必须夹 ✓。 */
    fun clampY(y: Int, winHeight: Int, scrY: Int, scrHeight: Int): Int {
        val lo = scrY + EDGE_MARGIN
        val hi = (scrY + scrHeight - winHeight - EDGE_MARGIN).coerceAtLeast(lo)
        return y.coerceIn(lo, hi)
    }

    /**
     * 让浮窗**能拖** ＋ **松手自动贴边** ✓（2026-10-05 加 ✓，**用户点名** ✓✓）。
     *
     * 用户原话 ✓：
     * > 「浮窗应该是**可以拖动到屏幕左侧或者右侧** ✓，并且**上下可以移动** ✓。**自动靠边** ✓。」
     *
     * ## 两条要点 ✗✓
     *
     * ① **拖动和"点一下开桌面"要分开** ✓ —— 判据是**位移够不够** [DRAG_SLOP] 像素 ✓，
     *    不是"按的哪个键" ✓（浮窗没有标题栏，本来就没有别的拖法 ✓）。
     * ② **松手才贴边** ✓（拖的过程中跟手走 ✓）—— 拖一半就吸过去，手感是"拽不动" ✗。
     *
     * ⚠️ 监听器要装在**每一个能按到的组件**上 ✓（`win` ＋ `box` ＋ 两行面板 ✓）——
     *   因为按下事件先到**最上面那个子组件** ✓（那段"为什么挂两处"的老注释说过同一件事 ✓）。
     *   所以这里把**同一对监听器对象**装到所有目标上 ✓（状态共享 ✓，不然拖动会断 ✓）。
     */
    internal fun installDrag(
        win: JWindow,
        home: Path,
        targets: List<java.awt.Component>,
        onOpenDesktop: () -> Unit,
    ) {
        var press: java.awt.Point? = null
        var moved = false
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                press = e.point
                moved = false
            }
            override fun mouseReleased(e: MouseEvent) {
                val p = press
                press = null
                if (p == null) return
                if (!moved) { onOpenDesktop(); return }        // 没动过 ⇒ 算"点一下" ✓
                val scr = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
                val left = win.x + win.width / 2 < scr.x + scr.width / 2
                val y = clampY(win.y, win.height, scr.y, scr.height)
                win.setLocation(dockX(left, win.width, scr.x, scr.width), y)
                writeDock(home, left, y)
                println("[floater] 停靠：" + (if (left) "左" else "右") + "边 y=" + y + "")
            }
        }
        val motion = object : MouseMotionAdapter() {
            override fun mouseDragged(e: MouseEvent) {
                val p = press ?: return
                if (!moved && (kotlin.math.abs(e.x - p.x) + kotlin.math.abs(e.y - p.y)) < DRAG_SLOP) return
                moved = true
                win.setLocation(win.x + e.x - p.x, win.y + e.y - p.y)
            }
        }
        targets.forEach {
            it.addMouseListener(mouse)
            it.addMouseMotionListener(motion)
        }
    }

    /**
     * 把浮窗显示出来 ✓（**调用方负责在它消失后退出进程** ✓ —— 见 [run] ✓）。
     *
     * @param onOpenDesktop 点它时干什么 ✓（打开服务端桌面 ✓）
     * @param onStopService 关它时干什么 ✓（停服务 ✓；**已经问过用户了** ✓）
     */
    fun start(
        home: Path,
        onOpenDesktop: () -> Unit,
        onStopService: () -> Unit,
    ): Floater {
        // ── 第一行：状态图标 ＋ 状态文字 ＋ 关闭 ─────────────────────
        //
        // ⚠️ **状态图标和文字是两个独立的标签** ✗✓（不是拼一个字符串 ✓）——
        //   因为图标要**单独上色** ✓（在跑＝绿 ✓、停了＝琥珀 ✓），拼一起就染不了 ✓。
        val statusIcon = JLabel(statusIconText(false), SwingConstants.CENTER).apply {
            font = font.deriveFont(Font.BOLD, 13f)
            foreground = STOPPED_COLOR
        }
        val statusText = JLabel(statusLabel(false)).apply {
            font = font.deriveFont(Font.BOLD, 11.5f)
            foreground = Color(0x333333)
        }
        // ⚠️⚠️ **✕ 是"收起浮窗"，【绝不能】顺手停服务** ✗✗✓（2026-10-26 改 ✓，**用户实测点名** ✓✓）
        //
        // 用户原话：**「浮窗关闭按钮布局看着不那么明显或者漂亮」** ✓ ——
        // 而实测更糟的地方在**语义**上 ✗✓：原来这个 ✕ 的 tooltip 是
        // 「关掉这个浮窗 = 停掉 Server服务端进程」✓ —— **一个窗户的 ✕，按下去把你正在用的服务停掉** ✗。
        // 窗口管理器的惯例是"✕ = 收起这块组件" ✓，而这里却是**破坏性动作** ✗；
        // 它还只有 11pt、`#999999` ✓ ⇒ 又小又灰又危险 ✓。
        //
        // ⇒ 改三件事 ✓：
        //   ① **✕ 只收起浮窗** ✓（服务照跑 ✓，面板照开 ✓）；
        //   ② 从 11pt/灰 改成 **14pt / #666** ✓，留 6×6 的内边距 ⇒ 命中区 ~22×22pt ✓（原 ~14×18 ✓）；
        //   ③ 悬停变深色 ✓（有反馈 ✓），tooltip 说清"服务继续运行" ✓。
        // 「停服务」留在**面板上那个明确的按钮**里 ✓（那里有名字、有二次确认 ✓）。
        val close = JLabel("✕", SwingConstants.CENTER).apply {
            font = font.deriveFont(Font.BOLD, 14f)
            foreground = Color(0x666666)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            border = BorderFactory.createEmptyBorder(4, 8, 4, 6)
            toolTipText = "收起浮窗（服务继续运行；要停服务去面板上点「停止服务」）"
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    // ⚠️ **都要问一句：只关浮窗 / 连服务一起停** ✗✓（2026-10-26 用户口径 ✓）
                    // 默认项一律是**安全的那一边**（只关浮窗 ✓）—— 回车不会把服务停掉 ✓。
                    val opts = arrayOf("只关闭浮窗（服务继续运行）", "停止服务并关闭浮窗", "取消")
                    val i = Dialogs.choose(
                        null,
                        "关闭这个浮窗时，Server服务端要一起停掉吗？\n\n" +
                            "· 只关闭浮窗：Server服务端照跑，手机上照常能连；" +
                            "以后可以从 Server服务端面板上再打开浮窗。\n" +
                            "· 停止服务：手机上的连接会断开。",
                        "关闭浮窗",
                        opts,
                        defaultIndex = 0,
                    )
                    when (i) {
                        0 -> {
                            println("[floater] 只关浮窗（服务不动 ✓）")
                            (javax.swing.SwingUtilities.getWindowAncestor(e.component) as? java.awt.Window)?.dispose()
                        }
                        1 -> {
                            println("[floater] 用户选：停服务并关浮窗 ✓")
                            onStopService()
                        }
                        else -> Unit // 取消 ⇒ 什么都不做 ✓
                    }
                }
                override fun mouseEntered(e: MouseEvent) {
                    foreground = Color(0x111111)
                }
                override fun mouseExited(e: MouseEvent) {
                    foreground = Color(0x666666)
                }
            })
        }
        // ── 第二行：已连数角标 ──────────────────────────────────────
        val badge = JLabel(badgeText(null)).apply {
            font = font.deriveFont(Font.PLAIN, 10f)
            foreground = Color(0x777777)
        }
        val row1 = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.X_AXIS)
            isOpaque = false
            add(statusIcon)
            add(Box.createHorizontalStrut(3))
            add(statusText)
            add(Box.createHorizontalGlue())      // ★ 把 ✕ 顶到最右 ✓
            add(close)
        }
        val row2 = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.X_AXIS)
            isOpaque = false
            add(badge)
            add(Box.createHorizontalGlue())
        }
        val box = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            border = BorderFactory.createEmptyBorder(7, 11, 7, 5)
            add(row1)
            add(Box.createVerticalStrut(1))
            add(row2)
        }
        val win = JWindow().apply {
            contentPane = box
            // ⚠️ 这两句是"看得见但不抢焦点"的正解 ✓ —— 别只留一句 ✗（见 KDoc ✓）
            isAlwaysOnTop = true
            setAutoRequestFocus(false)
            // ⚠️ **半透明要走"先判再设"** ✗✓：macOS 上不支持逐像素时**会抛** ✓，
            //   而浮窗是"服务起来顺手拉的" ✓ ⇒ **一抛它整个起不来** ✗✓，
            //   用户只看到"服务在跑但没有浮窗"✓ —— **看不出是因为透明** ✗（本仓最怕那类 ✓）。
            // ⇒ [FloaterGlass.apply] 自己判、自己兜底 ✓（不支持就留不透明 ✓，绝不抛 ✓）。
            background = Color(0xF2F2F2)
            // 位置 ✓：**存过的停靠优先** ✓（用户拖过一次就别每次复位 ✓），没有才右下角 ✓
            val scr = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            pack()
            val dock = readDock(home)
            val px: Int
            val py: Int
            if (dock != null) {
                val (left, dy) = dock
                px = dockX(left, width, scr.x, scr.width)
                py = clampY(dy, height, scr.y, scr.height)
            } else {
                // 默认右下角 ✓（离屏幕边缘留一点 ✓，别贴着任务栏 ✓）
                px = scr.x + scr.width - width - EDGE_MARGIN
                py = scr.y + scr.height - height - 48
            }
            setLocation(Point(px, py))
            // ⚠️ **打一行位置** ✗✓（2026-10-05 加 ✓）：浮窗是**无边框 JWindow** ✓
            //   ⇒ 它**不进系统的窗口列表** ✗ ⇒ 排障时"浮窗到底在哪"**没有任何别的办法看** ✓
            //   （`screencapture` 要屏幕醒着 ✓、AX 树里没有它 ✓）。这一行是唯一的线索 ✓。
            println(
                "[floater] 位置：" + (if (dock != null) "沿用停靠" else "默认右下角") +
                    " ⇒ x=" + px + " y=" + py + "（可用区 " + scr.x + "," + scr.y +
                    " " + scr.width + "x" + scr.height + "）",
            )
        }
        // 点它 = 打开服务端桌面 ✓（✕ 那个标签自己消费掉点击 ✓，不会走到这儿 ✓）
        //
        // ⚠️ **挂在【窗口】和【box】两处** ✓（2026-10-03 加 ✓）
        //
        // 理由只有一条 ✓：`box` 里装着三个**子组件**（`badge` / `hint` / `close` ✓），
        // 它们**铺满整块可见区** ✓ ⇒ 鼠标落在**子组件**上时，事件先到子组件 ✓，
        // **`box` 只在"点到它自己没被盖住的地方"时才收到** ✗。
        // 而 `JWindow` 是最外层 ✓ ⇒ 挂它身上，**点在哪个子组件上都能兜住** ✓。
        // `close` 自己那个监听器**照旧先吃掉** ✓ ⇒ 点 ✕ 仍是"问要不要停服务" ✓，不会误开桌面 ✓。
        //
        // ⚠️⚠️ **这一笔【不是】任何 bug 的修复** ✗✓ —— 别把它当"修好了什么" ✓
        //
        // 2026-10-03 我一度断言"点浮窗没反应、`onOpenDesktop` 压根没被调到" ✗✓，
        // 还写进了提交里 ✓。**那个结论是错的** ✗✗ —— 错在**我的验证手段** ✗：
        // ```
        //   我用的自动化点击返回的是 "pressed the background element via AX" ✓
        //   ⇒ 那是一次【辅助功能动作】✗，不是鼠标事件 ✓
        //   ⇒ Swing 的无边框 JWindow 根本不响应它 ✓ ⇒ 当然"点不动" ✗
        //   而换成真的 CGEvent 点下去 ⇒ 桌面窗口【立刻正常打开】✓✓（截图为证 ✓）
        // ```
        // ⇒ **原代码本来是对的** ✓；这一笔只是**让它更稳** ✓。
        // ⇒ 教训（本仓同族的那条）✗✓：
        //   **"我的工具没做到" ≠ "代码没做到"** ✗✓ ——
        //   下结论前先问一句"**这个判据本身可靠吗**" ✓（同 AGENTS.md §2 那条 ✓）。
        // ⚠️ **点击和拖动共用一对监听器** ✗✓（见 [installDrag] 的 KDoc ✓）——
        //   原来这里是个只认 `mouseClicked` 的监听器 ✓，那样**拖不动** ✗，
        //   而且 `box` 上那个会和 `win` 上那个**各收一半事件** ✓（按在子组件上时只有 box 收到 ✓）。
        installDrag(win, home, listOf(win, box, row1, row2), onOpenDesktop)
        win.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        box.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        win.isVisible = true
        // ⚠️ **在 `isVisible` 之后设** ✗✓（窗口还不可见时改背景，有的 JDK 不生效 ✓）；
        //   返回 false ⇒ 没设上 ⇒ **保持不透明** ✓（那才是安全的兜底 ✓）。
        FloaterGlass.apply(win)
        return Floater(win, badge, statusIcon, statusText)
    }

    /** 关浮窗前的确认 ✓ —— **绝不静默把服务停掉** ✗（那是用户正在用的东西 ✓）。 */
    fun askThenStopService(onStopService: () -> Unit) {
        // ⚠️⚠️ **走那道闸** ✗✓（2026-10-03 改 ✓✓ —— 是 `scripts/check-no-raw-dialogs.sh` 抓出来的 ✓）
        //   这是全仓最后一处裸的对话框 ✓，而且它是 `showConfirmDialog` ✗ ——
        //   我之前只数了 `showMessageDialog` ✓ ⇒ **漏了它** ✓（守卫一跑就现形 ✓）。
        //   ⇒ `Dialogs.confirm`：测试模式下当【拒绝】✓（安全方向：不假装用户点了同意 ✓，
        //     也就不会真把服务停掉 ✓）。
        val ok = Dialogs.confirm(
            null,
            "关掉这个浮窗，就会停掉 Server服务端进程\n\n" +
                "（手机上正在连的会断开；下次双击图标可以再起来）\n\n确定要停吗？",
            "停掉 Server服务端？",
        )
        if (ok) onStopService()
    }

    /**
     * 跑起来 ✓：显示浮窗 ＋ 每秒看一眼服务还在不在 ✓ —— **服务没了就自己退出** ✓。
     *
     * ⚠️ 结束时**必须 `exitProcess`** ✗✓：AWT 的事件线程是**非守护线程** ✓ ⇒
     * 光 `dispose()` 窗口，JVM **不会自己退出** ✗（本仓刚在别处踩过"窗口留着 ⇒ JVM 退不出去" ✓）。
     */
    fun run(home: Path) {
        // ★ 点 Dock 图标 ⇒ 打开面板（2026-10-26 加 ✓，用户实测点名 ✓）
        //   放在 start 之前 ✓：用户可能一看到图标就点 ✓。
        installDockReopenFor(home)
        // ⚠️ 面板是**另一个进程** ✓（起 JVM 要几秒 ✗）⇒ 点完必须先给一句反馈 ✓，
        //    否则用户看到的是"点了没反应" ✗（实测就是这种感觉 ✓）。
        var self: Floater? = null
        val f = start(
            home = home,
            onOpenDesktop = {
                self?.statusText?.text = "正在打开面板…"
                openDesktop(home)
            },
            onStopService = { stopServiceAndExit(home) },
        )
        self = f
        val ticker = Thread {
            // ⚠️⚠️ **浮窗不再"服务一没就退出"** ✗✓（2026-10-05 改 ✓，**用户点名** ✓✓）
            //
            // 用户原话 ✓：
            // > 「**错**，浮窗不应该与服务进程生命周期一样 ✓，它应该是**独立**的 ✓，
            // >   它应该**显示服务进程的状态** ✓，点击可以打开桌面应用界面 ✓。」
            // > 「**服务已停止 / 服务运行中** ✓……当服务没有运行，应该显示一个 pause 那样的状态图标 ✓。」
            //
            // ⇒ 所以服务没了**不是**退出的理由 ✓ —— 那只是**状态变成"已停止"** ✓。
            //   退出条件改成**两个都没有** ✓（服务没了、桌面窗口也没了 ⇒ 这才真没人需要它 ✓）——
            //   正是用户那句「服务，桌面，浮窗。**都关**」✓。
            var misses = 0
            while (f.window.isDisplayable) {
                runCatching {
                    val n = ConnectCount.read(home)
                    val alive = serviceAlive(home)
                    val desktop = desktopAlive(home)
                    SwingUtilities.invokeLater {
                        f.badge.text = badgeText(n)
                        f.statusIcon.text = statusIconText(alive)
                        f.statusText.text = statusLabel(alive)
                        // 颜色跟着状态走 ✓：在跑＝绿 ✓、停了＝琥珀 ✓（两处一起改，别只改一处 ✗）
                        f.statusIcon.foreground = if (alive) RUNNING_COLOR else STOPPED_COLOR
                    }
                    // ⚠️⚠️ **浮窗的生命周期 = 服务** ✗✓（2026-10-26 改 ✓，用户口径 ✓✓）
                    //
                    // 用户原话：
                    // > 「**浮窗服务进程控制的吧，停止服务，浮窗消失。启动服务浮窗显示。**」✓
                    // 所以这里不再"服务没了还留着显示「服务已停止」" ✗ ——
                    // 那条是 2026-10-05 按当时的口径改的 ✓，现在按新口径改回**跟服务走** ✓。
                    if (!alive) {
                        misses++
                        if (shouldGiveUp(misses)) {
                            println("[floater] 服务不在了 ⇒ 浮窗跟着消失 ✓（连续 ${misses} 次）")
                            SwingUtilities.invokeLater { f.window.dispose() }
                            return@Thread
                        }
                    } else {
                        misses = 0
                    }
                }
                Thread.sleep(TICK_MS)
            }
        }.apply { isDaemon = true; name = "floater-ticker" }
        ticker.start()
        // 等服务消失（或用户关掉浮窗）⇒ 退出 ✓
        while (f.window.isDisplayable) Thread.sleep(TICK_MS)
        println("[floater] 窗口没了 ⇒ 退出进程 ✓")
        kotlin.system.exitProcess(0)
    }

    /** 点浮窗 ⇒ 打开服务端桌面 ✓：已经在就把那个抬到前面 ✓，没有才起 ✓（**绝不起第二个** ✗）。 */
    fun openDesktop(home: Path) {
        runCatching {
            val existing = AdminWindow.raiseExistingIfAny(home)
            if (existing == AdminWindow.Existing.NONE) {
                val rec = ServiceStatus.read(home.resolve(ServiceStatus.FILE_NAME).toFile())
                DesktopAdmin.startAdmin(home, rec?.port?.takeIf { it > 0 })
            }
        }.onFailure { println("[floater] 打开服务端桌面没成：${it.message}") }
    }

    /** 关浮窗 ⇒ **体面地**停服务 ✓（`stopService` 走 SIGTERM ✓，服务自己的 shutdown hook 会收尾 ✓）。 */
    fun stopServiceAndExit(home: Path) {
        runCatching {
            val rec = ServiceStatus.read(home.resolve(ServiceStatus.FILE_NAME).toFile())
            if (rec != null) DesktopAdmin.stopService(rec.pid)
        }.onFailure { println("[floater] 停服务没成：${it.message}") }
        // ⚠️⚠️ **桌面窗口也一起关** ✗✓（2026-10-05 加 ✓，**用户点名** ✓✓）
        //
        // 用户原话 ✓：「**都关**。服务，桌面，浮窗。」——
        // 关掉浮窗就是"把这一整套收掉" ✓，不是只收服务那一个 ✓。
        // ⚠️ 顺序要紧 ✓：**先停服务、再关窗口** ✓ —— 反过来的话窗口会先看到"服务没了"，
        //   弹一次「服务没在跑」的提示 ✓（虽然无害，但用户已经决定关了，不该再问 ✓）。
        runCatching { DesktopAdmin.killPreviousAdmin(home) }
            .onFailure { println("[floater] 关桌面窗口没成：${it.message}") }
        kotlin.system.exitProcess(0)
    }

    /** 给测试用 ✓：不真的开窗口，只把尺寸算出来 ✓（无头环境也跑得动 ✓）。 */
    internal fun preferredSize(): Dimension = Dimension(150, 52)

    /** 「在跑」的绿 ✓（和 App 里那个"已连接"的绿同一族 ✓，一眼认得出 ✓）。 */
    private val RUNNING_COLOR: Color = Color(0x1FA84E)

    /** 「停了」的琥珀 ✓（**不用红** ✗ —— 停服务是正常状态 ✓，红色会让人以为出事了 ✓）。 */
    private val STOPPED_COLOR: Color = Color(0xD08A2A)
}
