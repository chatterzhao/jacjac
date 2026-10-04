package dev.aircontrol.daemon.desktop

import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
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
 * ① 浮窗跟着**服务进程**存在：进程在 ⇒ 浮窗在（一直显示）；进程没了 ⇒ 浮窗也没了 ✓
 * ② 浮窗上一个**数字角标** = 有几个 Client客户端 连着（**0 也是数** ✓）
 * ③ **关掉浮窗 = 关掉服务端进程** ✓
 * ④ **点浮窗 = 打开服务端桌面** ✓
 * ```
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
    class Floater(val window: JWindow, val badge: JLabel)

    /**
     * 角标文字 ✓（**纯函数** ✓，能单测 ✓）。
     *
     * `null` = 还没读到 ✓ ⇒ 显示 `● ?` ✓ —— **不许显示成 0** ✗：
     * "0 个连着"和"不知道几个"是两件事 ✓（用户要的是"0 代表没有" ✓，那得是真 0 ✓）。
     */
    fun badgeText(n: Int?): String = "● " + (n?.toString() ?: "?")

    /** 服务还活着吗 ✓（判据：`service.pid` 里那个 pid ✓，`pidAlive` 会把 pid 复用挡掉 ✓）。 */
    fun serviceAlive(home: Path): Boolean {
        val rec = ServiceStatus.read(home.resolve(ServiceStatus.FILE_NAME).toFile()) ?: return false
        return ServiceStatus.pidAlive(rec)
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
        val badge = JLabel(badgeText(null), SwingConstants.CENTER).apply {
            font = font.deriveFont(Font.BOLD, 15f)
            foreground = Color(0x222222)
        }
        val hint = JLabel("AirControl", SwingConstants.CENTER).apply {
            font = font.deriveFont(9f)
            foreground = Color(0x888888)
        }
        val close = JLabel("✕", SwingConstants.CENTER).apply {
            font = font.deriveFont(Font.BOLD, 11f)
            foreground = Color(0x999999)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            border = BorderFactory.createEmptyBorder(2, 6, 2, 6)
            toolTipText = "关掉这个浮窗 = 停掉 Server服务端进程"
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) = askThenStopService(onStopService)
            })
        }
        val box = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.X_AXIS)
            isOpaque = false
            border = BorderFactory.createEmptyBorder(6, 10, 6, 4)
            add(badge)
            add(Box.createHorizontalStrut(4))
            add(hint)
            add(Box.createHorizontalStrut(6))
            add(close)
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
            // 右下角 ✓（离屏幕边缘留一点 ✓，别贴着任务栏 ✓）
            val scr = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            pack()
            setLocation(Point(scr.x + scr.width - width - 24, scr.y + scr.height - height - 48))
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
        val openDesktop = object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) = onOpenDesktop()
        }
        win.addMouseListener(openDesktop)
        box.addMouseListener(openDesktop)
        win.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        box.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        win.isVisible = true
        // ⚠️ **在 `isVisible` 之后设** ✗✓（窗口还不可见时改背景，有的 JDK 不生效 ✓）；
        //   返回 false ⇒ 没设上 ⇒ **保持不透明** ✓（那才是安全的兜底 ✓）。
        FloaterGlass.apply(win)
        return Floater(win, badge)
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
            "关掉这个浮窗，就会**停掉 Server服务端进程** ✓\n\n" +
                "（手机上正在连的会断开 ✓；下次双击图标可以再起来 ✓）\n\n确定要停吗？",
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
        val f = start(
            home = home,
            onOpenDesktop = { openDesktop(home) },
            onStopService = { stopServiceAndExit(home) },
        )
        val ticker = Thread {
            // ⚠️ **连续**读不到才算数 ✗✓ —— 头几秒读不到是**正常**的 ✓（服务先拉浮窗、后写自述 ✓），
            //   所以这里必须攒够 [GIVE_UP_AFTER_TICKS] 次 ✓（见那个常量的 KDoc ✓）。
            var misses = 0
            while (f.window.isDisplayable) {
                runCatching {
                    val n = ConnectCount.read(home)
                    SwingUtilities.invokeLater { f.badge.text = badgeText(n) }
                    if (serviceAlive(home)) {
                        misses = 0                       // 读到了 ⇒ 计数清零 ✓
                    } else {
                        misses++
                        if (shouldGiveUp(misses)) {
                            println("[floater] 服务连续 ${misses} 次不在 ⇒ 浮窗自己退出 ✓")
                            SwingUtilities.invokeLater { f.window.dispose() }
                            return@Thread
                        }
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
        kotlin.system.exitProcess(0)
    }

    /** 给测试用 ✓：不真的开窗口，只把尺寸算出来 ✓（无头环境也跑得动 ✓）。 */
    internal fun preferredSize(): Dimension = Dimension(96, 34)
}
