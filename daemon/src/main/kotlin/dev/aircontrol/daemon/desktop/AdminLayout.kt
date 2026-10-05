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

/** 把顶部那一排装好：三个子面板左对齐、依次加进 top，再把 top 挂到 root 的北边。 */
internal fun AdminWindow.installTop() {
    listOf(stateRow, stateDetail, codePanel).forEach {
        it.alignmentX = java.awt.Component.LEFT_ALIGNMENT
    }
    top.add(stateRow)
    top.add(stateDetail)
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
