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

// 从 AdminWindow.build() 里抽出来的（2026-10-05）。
//
// 这个文件装的是「把控件装成窗口的布局」—— 原来它们是 build() 里的一串线性语句，
// 而现在每一个区域都有名字。
//
// 怎么验的（判据不是「编译过」）：
//     bash scripts/dump-admin-window.sh /tmp/before
//     ...改...
//     bash scripts/dump-admin-window.sh /tmp/after
//     python3 scripts/compare-admin-dumps.py /tmp/before /tmp/after
//   两半分级：bounds 零容差（实测同码两次逐字节一致）；PNG 比差异率、门限 2%
//   （实测基线噪声 0.871%，是字体抗锯齿抖动，不是布局变化）。

/**
 * **应用菜单**：给"面板被收起来以后怎么回来"一条**一定走得通**的路 ✓（2026-10-29 加 ✓）。
 *
 * 为什么需要它 ✗：JDK 17 拿不到 Dock 的 reopen 事件 ✓（见 [installCloseHandlers] 里那段实测 ✓），
 * 于是"关掉面板"之后，纯 Java 这边**没有系统入口**把它叫回来 ✗。
 * ⇒ 菜单里放一条「显示面板」（⌘0）✓ —— macOS 上每个 App 都有菜单栏 ✓，这是用户本来就会看的地方 ✓。
 */
internal fun AdminWindow.installMenuBar() {
    frame.jMenuBar = javax.swing.JMenuBar().apply {
        add(
            javax.swing.JMenu("窗口").apply {
                add(
                    javax.swing.JMenuItem("显示面板").apply {
                        accelerator = javax.swing.KeyStroke.getKeyStroke("meta 0")
                        addActionListener {
                            frame.isVisible = true
                            frame.toFront()
                            refresh()
                        }
                    },
                )
            },
        )
    }
}

/** 把顶部那一排装好：三个子面板左对齐、依次加进 top，再把 top 挂到 root 的北边。 */
internal fun AdminWindow.installTop() {
    listOf(stateRow, stateDetail, codePanel).forEach {
        it.alignmentX = java.awt.Component.LEFT_ALIGNMENT
    }
    top.add(stateRow)
    top.add(stateDetail)
    // 「显示浮窗」单独一行 ✗✓（2026-10-29 改 ✓，**截图量出来的** ✓）：
    // 第一版把它塞进右上角那排按钮里 ✓ ⇒ 状态行的可用宽度被吃掉 ✓
    // ⇒ 截图上「服务运行中」被压成了「服务运…」✗。
    // ⇒ 单独一行、左对齐（和 stateDetail / 权限区同一条左边线 ✓）。
    top.add(
        JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0)).apply {
            isOpaque = false
            alignmentX = java.awt.Component.LEFT_ALIGNMENT
            add(floaterToggle)
        },
    )
    top.add(codePanel)
    // ⚠️ **权限区（`capsPanel`）也加进 `top`** ✓ —— 而它**定义在后面** ✗
    //（Swing 那几行是先建后拼 ✓），**所以那一句写在它定义之后** ✓（见下面 ✓）。
    root.add(top, BorderLayout.NORTH)
}

/** 把三个页签装好：连接信息 / 连接设备 / 运行日志，整块挂进 root 中间。 */
internal fun AdminWindow.installTabs() {
    cardPanel = ScrollablePanel(trackWidth = true).apply {
        layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
        background = Color(0xF7, 0xF7, 0xF7)
    }
    logArea = buildLogArea()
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
    devicePanel = DevicePanel(home)
    sessionPanelRef = SessionPanel(home).also { sessions = it }
    tabs.addTab("连接设备", devicePanel.component)
    // ⚠️⚠️ **日志也不再套滚动条** ✗✓（同上 ✓）——
    // 它以前那个 `preferredSize = Dimension(560, 190)` ✗ 正是"内层自己滚"的产物 ✓。
    // 现在改成**由行数自撑** ✓（`logArea.rows = LOG_TAIL_LINES` ✓，见上面 ✓）
    // ⇒ 14 行全看得见 ✓，**再也不用在内层里扒拉** ✓。
    logPanel = JPanel(BorderLayout()).apply {
        border = BorderFactory.createTitledBorder("运行日志（最近 $LOG_TAIL_LINES 条）")
        add(logArea, BorderLayout.CENTER)
    }
    tabs.addTab("运行日志", logPanel)
    root.add(mid, BorderLayout.CENTER)
}


/** 四个按钮按下做什么：启动 / 停止 / 打开实例目录 / 重启服务。 */
internal fun AdminWindow.wireButtons() {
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
        }.onFailure { Dialogs.message(frame, "打不开目录：${it.message}") }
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
}

/** 把窗口的尺寸和位置定下来：按内容 pack 之后钳到屏幕可用区、给最小尺寸、居中。 */
internal fun AdminWindow.fitWindowToScreen() {
    natural = frame.size
    usable = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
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
}


/** 窗口显示之后的收尾（LayoutDump 的挂载、可见性、那一批 invokeLater 里的事）。 */
internal fun AdminWindow.afterShown() {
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

/** 装顶部那一行：状态标签、连接码面板、四个按钮、以及把它们拼成的 stateRow。 */
internal fun AdminWindow.installTopRow() {
    stateLabel = JLabel(" ")
    stateLabel.font = stateLabel.font.deriveFont(Font.BOLD, 15f)
    stateDetail = JLabel(" ")
    stateDetail.font = stateDetail.font.deriveFont(11f)
    stateDetail.foreground = Color.GRAY
    statePanel = JPanel().apply {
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
    codePanel = JPanel(BorderLayout(0, 4))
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
    tempRadio = JRadioButton("临时码", true)
    permRadio = JRadioButton("永久码")
    javax.swing.ButtonGroup().apply {
        add(tempRadio)
        add(permRadio)
    }
    // ⚠️ **改名** ✓✓（2026-09-25 用户实测反馈 ✓："Server服务端界面有**两个刷新按钮**到底干嘛的，不好理解" ✓）——
    // 它干的事是"**换一个连接码**" ✓（旧的立刻作废 ✓），和"重画界面"不是一回事 ✓。
        // ⚠️ 名字从「刷新连接码」改成「**更换连接码**」✓（2026-09-25 用户当场纠正 ✓：
        // "不是刷新连接码，应该改为**更换连接码**" ✓）—— 用户说得更准 ✓：这是个**换**的动作 ✓，
        // 不是"刷新" ✓；"刷新"会让人以为是把同一个码重新读一遍 ✗。
    refreshCodeBtn = JButton("更换连接码").apply {
        toolTipText = "换一个新的连接码（正在用的那个立刻作废）"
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
    buttons = JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0))
    startBtn = JButton("启动服务")
    stopBtn = JButton("停止服务")
    restartBtn = JButton("重启Server服务端")
    dirBtn = JButton("打开实例目录")
    // ★ 「显示浮窗」开关 ✓✓（2026-10-26 加 ✓，**用户点名** ✓）：
    // 用户原话：「**在服务端页面要有个显示浮窗的滑块按钮。当用户关闭后，可以在服务端打开。**
    //           **否则默认启动服务就显示。**」✓
    // ⇒ 它是个**复选框**（Swing 里最接近"滑块开关"的原生控件 ✓，跟着系统外观走 ✓），
    //   勾上 = 起浮窗进程 ✓，取消 = 关掉浮窗进程 ✓（**不动服务** ✓）。
    floaterToggle = JCheckBox("显示浮窗").apply {
        toolTipText = "浮窗显示在屏幕角落，点它能打开这个面板；关掉浮窗不影响服务"
        isOpaque = false
        addItemListener {
            if (syncingFloaterToggle) return@addItemListener
            if (isSelected) {
                println("[admin] 勾上「显示浮窗」⇒ 起一个浮窗 ✓")
                DesktopAdmin.startFloater(home)
            } else {
                println("[admin] 取消「显示浮窗」⇒ 关掉浮窗 ✓（服务不动 ✓）")
                DesktopAdmin.killPreviousFloater(home)
            }
        }
    }
    buttons.add(startBtn)
    buttons.add(stopBtn)
    buttons.add(restartBtn)
    buttons.add(dirBtn)

    // 第一行：**状态（左）＋ 操作按钮（右）** ✓；第二行：连接码区 ✓
    stateRow = JPanel(BorderLayout(8, 0))
    stateRow.add(statePanel, BorderLayout.CENTER)
    stateRow.add(buttons, BorderLayout.EAST)
}


/** 关窗收尾：JVM 关闭钩子 + 窗口监听器（问一句还是照记住的办）。 */
internal fun AdminWindow.installCloseHandlers() {
    // ⚠️ **关面板窗口：每次都问一句「只关窗口 / 停止服务」** ✗✓（2026-10-26 用户口径 ✓）
    //
    // 用户原话：「**都弹窗询问只关闭窗还是停止服务**」✓
    // 所以恢复三选一 ✓（[askAndClose] ✓：一起退出服务 / 只关这个窗口 / 取消 ✓，
    // 默认落在 **只关这个窗口** ✓ —— 回车不会误停服务 ✓）。
    // ⚠️ "只关这个窗口" ⇒ 只 `isVisible=false` ✓（dispose 会让进程退出 ⇒ Dock 图标没了 ⇒ 再也点不回来 ✗）。
    frame.addWindowListener(object : java.awt.event.WindowAdapter() {
        override fun windowClosing(e: java.awt.event.WindowEvent) {
            askAndClose(frame, closeFile) { refresh() }
        }
    })
    // ⚠️⚠️ **Dock 点图标"重新打开"在 JDK 17 上做不到** ✗✓（2026-10-29 实测 ✓）
    //
    // 实测两条都失败 ✓：
    //   · `com.apple.eawt.ApplicationListener` —— **类已经没了** ✗（ClassNotFoundException ✓）；
    //   · `com.apple.eawt.Application` —— 存在但**未导出** ✗
    //     （`… does not export com.apple.eawt to unnamed module`）；
    //     就算加 `--add-exports` ✓，JDK 17 的 `Application` 也**没有 reopen 注册入口** ✗。
    // ⇒ 纯 Java 拿不到那个事件 ✗。**不装死了**：给两条一定能用的入口 ✓
    //   · 应用菜单「显示面板」✓（macOS 用户习惯从这里回来 ✓，见 [installMenuBar]）；
    //   · 点浮窗 ✓（`StatusFloater.openDesktop` ✓，那条实测一直好用 ✓）。
    // 下面这段仍然留着 ✓：万一将来 JDK 恢复了 API ✓，它自动生效 ✓（失败只打一行日志 ✓）。
    // ★ Dock 图标点一下 ⇒ 把隐藏的面板再显示出来 ✓（不在 macOS 上 / 反射失败 ⇒ 只打一行日志 ✓）
    installDockReopenHandler {
        frame.isVisible = true
        frame.toFront()
        frame.requestFocus()
        refresh()
    }
}

/** 窗口骨架：接住两个参数、建 JFrame、建那个整页滚动面板 root。 */
// ⚠️ 它【必须】收这两个参数，不能读同名字段 ✗✓（2026-10-05 被一个真 bug 逼出来）：
//   搬成成员函数之后，裸名 `home` 解析到的是【字段】而不是 build() 的参数 ⇒
//   `this.home = home` 变成【把未初始化的字段赋给自己】⇒
//   真机症状：`lateinit property home has not been initialized`，窗口根本打不开。
internal fun AdminWindow.createWindowShell(home: java.nio.file.Path, requestedPort: Int?) {
    this.home = home
    this.requestedPort = requestedPort
    frame = JFrame(WINDOW_TITLE)
    frame.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE

    // ⚠️ **「终端会话」那一区** ✓（2026-10-01 加 ✓）—— 声明在这儿是因为
    // 布局代码（下面不远 ✓）就要把它挂上去 ✓，而 `refresh()`（更下面 ✓）要用它刷新 ✓
    // ⇒ **必须先声明** ✗✓（Kotlin 的局部变量不能先用后声明 ✓）。
    // 初值 null ✓：真正 new 出来是在布局那一段 ✓。
    // ⚠️ 「连接设备」页自己持有一份会话面板 ✓（见那边的 KDoc ✓）

    // ⚠️⚠️ **`root` 必须是 [ScrollablePanel] ✗✓**（2026-10-01 改，用户报"宽度" ✓）：
    // 它原来是光秃秃的 `JPanel` ✓ ⇒ `JViewport` 只会把它取成 `max(首选, 视口)` ✗ ——
    // **首选宽一旦大于视口就【直接切掉】✗**（横向条又设成了 `NEVER` ✗ ⇒ 连滚都滚不到 ✓）。
    // 改成 `ScrollablePanel(trackWidth = true)` 之后 ✓：**宽度【永远等于视口】✓**
    // ⇒ 内容自己换行 ✓、横向永不溢出 ✓（用户给的两个选项里选的"自适应" ✓，理由见那个类 ✓）。
    root = ScrollablePanel(trackWidth = true).apply { layout = BorderLayout(0, 10) }
    root.border = BorderFactory.createEmptyBorder(14, 16, 14, 16)
}


/** 权限面板：建它、左对齐、加进顶部那一列。 */
internal fun AdminWindow.installCapsPanel() {
    capsPanel = JPanel().apply {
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
}


/** 连接码的接线：两个单选的切换、以及「重新检测」按下时做什么。 */
internal fun AdminWindow.wireCodeControls() {
    tempRadio.addActionListener { if (tempRadio.isSelected) pushCode("switch", "temp") }
    permRadio.addActionListener { if (permRadio.isSelected) pushCode("switch", "perm") }
    refreshCodeBtn.addActionListener { pushCode("refresh", null) }






    /// ⚠️ `refresh()` 是 `build()` 里的**局部函数** ✗✓ ⇒ 这个标志也必须是**局部 var** ✓
    ///（写成 `private var` 会报 "Modifier 'private' is not applicable to 'local function'" ✓ 实测 ✓）。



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
        lastHint = "已请Server服务端重测 —— 约 2 秒后这一行会自己刷新。" +
            "⚠️ 但「录屏与系统声音」那一行刷不出来：那个查询（CGPreflightScreenCaptureAccess）" +
            "被系统按进程缓存，进程里问了也是旧答案 ⇒ 屏幕录制要点「重启Server服务端」才生效；" +
            "「辅助功能」那条重测就会变。"
        renderCard(record?.port)
    }
}

/** 把整页装进滚动面板、设成窗口内容、`pack()` 一次（尺寸这一刻定下来）。 */
internal fun AdminWindow.installWindowContent() {
    pageScroll = JScrollPane(root).apply {
        border = BorderFactory.createEmptyBorder()
        horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        verticalScrollBar.unitIncrement = 16
    }
    frame.contentPane = pageScroll
    frame.pack()
}
