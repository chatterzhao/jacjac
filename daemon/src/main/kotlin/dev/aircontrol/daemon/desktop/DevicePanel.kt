package dev.aircontrol.daemon.desktop

import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Path
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.SwingUtilities
import javax.swing.Timer

/**
 * 「**连接设备**」页 ✓（2026-10-03 加 ✓，原名「终端会话」✗）。
 *
 * ## 用户口径（2026-10-03 原话意思 ✓）
 * ```
 *   ① 页签「终端会话」改名「连接设备」✓          ← 本类接管的就是它 ✓
 *   ② 进去是【设备列表】✓（不是 tmux 会话列表 ✗）← 本类做 ✓
 *   ③ 每个设备【下面】管理它的终端列表 ✓          ← ⚠️ 见下面那条【做不到】的 ✗
 *   ④ ★ 只有一个设备 ⇒ 默认展开它 ✓              ← [DeviceList] 算好 ✓，本类照画 ✓
 *   ⑤ ★ 多个设备     ⇒ 全部折叠 ✓                ← 同上 ✓
 * ```
 *
 * ## ✅ ③ 做到了 ✓（2026-10-03 ✓ —— 原来是"做不到，如实说明"✗）
 *
 * ```
 *   用户口径：「每个设备【下面】管理它的终端列表」✓
 *   ⇒ 每行末尾显示【这台设备建的】终端数 ✓
 *   ⇒ 展开某台 ⇒ 面板里【只列它自己的】✓（`SessionPanel.refresh(onlyOwnedBy)` ✓）
 * ```
 *
 * 归属从哪来：**服务端在建会话那一刻记的** ✓（[SessionOwners] => `session-owners.tsv` ✓）——
 * ⚠️ 非走文件不可 ✗：桌面窗口是**另一个 JVM** ✓（见那个类的 KDoc ✓）。
 *
 * 数据里**没有**"这台设备用的是哪个终端" ✗✓：
 * ```
 *   sessionDevices   只有 deviceId ✗
 *   tmux.current     一个 DaemonServer 【只有一个】TmuxSession ✗（Main.kt:344 ✓）
 *   ⇒ 现在是"一台服务器一个共享的 tmux 挂接"✗，不是"一台设备一个终端"✗✓
 * ```
 * ⇒ 展开区里先放**现有的终端会话面板** ✓（它本来就有 ✓，设计文档也建议"并进展开区"✓），
 *   **并在标题上写明它不按设备分** ✗✓ —— 用户看得见实话 ✓，而不是以为坏了 ✗。
 *
 * ## 数据从哪来 ✓
 *
 * [ConnectedDevices] 的两个文件 ✓（**服务写、窗口读** ✓ —— 见那个类的 KDoc 讲清了为什么
 * 非走文件不可 ✗：窗口是另一个进程 ✓）。那个文件的形状**有 13 条测试钉着** ✓，可以放心用 ✓。
 */
class DevicePanel(private val home: Path) {

    /** ⚠️ **同一个 home 只建一次** ✗✓：`SessionPanel` 内部有自己的定时器和 tmux 调用 ✓， 多建一份会多刷一份 ✓。 */
    private val sessions: SessionPanel = SessionPanel(home)

    val component: JPanel = JPanel(BorderLayout())

    private val head = JLabel(" ")
    private val list = JPanel()
    private val scroller = JScrollPane(list)

    /** 用户手动展开/收起的那些 ✓（**盖过**默认规则 ✓ —— 用户点过就以用户为准 ✗）。 */
    private val toggled = mutableMapOf<String, Boolean>()

    init {
        head.border = BorderFactory.createEmptyBorder(6, 8, 6, 8)
        component.add(head, BorderLayout.NORTH)
        list.layout = BoxLayout(list, BoxLayout.Y_AXIS)
        scroller.border = BorderFactory.createEmptyBorder()
        component.add(scroller, BorderLayout.CENTER)
        // 跟着刷新 ✓（和 [SessionPanel] 一样走定时器 ✓ —— 浮窗那边也是这个路子 ✓）
        Timer(REFRESH_MS) { refresh() }.start()
        refresh()
    }

    /** 重新读那两个文件、重画 ✓。 */
    fun refresh() {
        val live = ConnectedDevices.readLive(home)
        val history = ConnectedDevices.readHistory(home)
        val rows = DeviceList.build(live, history)
        // ⚠️ **每台设备建了几个终端** ✗✓（2026-10-03 加 ✓✓）——
        //   数据是 [SessionOwners] 记的 ✓（服务写、窗口读 ✓；见那个类的 KDoc 讲清了
        //   为什么非走文件不可 ✗ —— 桌面窗口是**另一个 JVM** ✓）。
        //   ⚠️ 读不出来就是空表 ✓ ⇒ 每台都显 0 ✓（**不假装**✗）。
        val owners = SessionOwners.read(home)
        val ownedByDevice: Map<String, Int> = owners.values.groupingBy { it }.eachCount()
        SwingUtilities.invokeLater {
            // ⚠️⚠️ **这句跟着事实走** ✗✓（2026-10-03 改 ✓✓）——
            //   原来写的是「终端是【整台服务器】的，还没按设备分 ✗」✓
            //   而现在 [SessionOwners] 已经记下了"哪个会话是哪台设备建的"✓
            //   ⇒ 每台设备那一行**会显示它自己有几个终端** ✓。
            //   （⚠️ 这一段随【事实】改 ✗ —— 见下面那条注释 ✓）
            //   （⚠️ 这一段随【事实】改 ✗ —— 见下面那条注释 ✓）
            head.text = "  " + DeviceList.summary(rows) +
                "　（展开看终端；每行末尾是【这台设备建的】终端数 ✓，" +
                "展开后【只列它自己的】✓）"
            list.removeAll()
            if (rows.isEmpty()) {
                list.add(JLabel("  还没有设备连过 ✓　用手机上的 Client客户端 扫码连一次就会出现在这里 ✓"))
            } else {
                val now = System.currentTimeMillis() / 1000
                rows.forEach { list.add(deviceRow(it, now, ownedByDevice[it.deviceId] ?: 0)) }
            }
            list.revalidate()
            list.repaint()
        }
    }

    /** 一台设备一行 ✓（可点 ⇒ 展开/收起 ✓）。 */
    /**
     * 一台设备一行 ✓（可点 ⇒ 展开/收起 ✓）。
     *
     * @param ownedSessions **这台设备建了几个终端** ✓（来自 [SessionOwners] ✓）——
     *   0 也照显 ✓（**不假装** ✗）。
     */
    private fun deviceRow(row: DeviceList.Row, nowEpochSec: Long, ownedSessions: Int): JPanel {
        val expanded = toggled[row.deviceId] ?: row.expanded
        val box = JPanel()
        box.layout = BoxLayout(box, BoxLayout.Y_AXIS)
        box.alignmentX = 0f
        box.border = BorderFactory.createEmptyBorder(2, 4, 2, 4)

        val dot = if (row.connected) "●" else "○"
        val title = buildString {
            append("  ").append(dot).append("  ")
            append(row.deviceId)
            append("　").append(DeviceList.credLabel(row.cred))
            append("　").append(DeviceList.describe(row, nowEpochSec))
            // ★【这台设备建的】终端数 ✓ —— 用户那句
            //   「一个连接设备，可以创建无数终端会话」✓
            append("　·　").append(ownedSessions).append(" 个终端")
            append("　").append(if (expanded) "▾" else "▸")
        }
        val head = JLabel(title)
        head.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        head.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                toggled[row.deviceId] = !expanded
                refresh()
            }
        })
        box.add(head)

        if (expanded) {
            val body = JPanel(BorderLayout()).apply {
                border = BorderFactory.createEmptyBorder(2, 24, 6, 4)
                preferredSize = Dimension(600, 180)
            }
            // ★ **只列这台设备的** ✓✓（2026-10-03 改 ✓）——
            //   归属来自 [SessionOwners] ✓（建会话那一刻服务端记的 ✓）；过滤在 [SessionPanel.refresh] 里 ✓。
            body.add(sessions.component, BorderLayout.CENTER)
            // ★ **只看这台设备的** ✓（2026-10-03 改 ✓✓）——
            //   原来这里只是"把全部会话面板塞进来"✗，界面上那句实话就是
            //   「终端是【整台服务器】的，还没按设备分 ✗」✓。
            //   现在归属有了（[SessionOwners] ✓）⇒ 按 `row.deviceId` 过滤 ✓✓。
            sessions.refresh(onlyOwnedBy = row.deviceId)
            box.add(body)
        }
        box.maximumSize = Dimension(Int.MAX_VALUE, box.preferredSize.height)
        return box
    }

    private companion object {
        const val REFRESH_MS = 2_000
    }
}
