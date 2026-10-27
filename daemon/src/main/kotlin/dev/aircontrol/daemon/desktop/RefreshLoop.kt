package dev.aircontrol.daemon.desktop

// ⚠️ **从 `AdminWindow.kt` 搬出来的**（2026-10-05）。
//
// 那条 1.2 秒的刷新循环。
//
// 它们是 `AdminWindow` 的【扩展函数】而不是成员 —— Kotlin 不允许在别的文件里写成员。
// ⇒ 代价：它们要读的那些字段从 `private` 放开成了 `internal`（28 个）。这是记过账的。
// 体是原样的（含注释）；调用点一个字没改。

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


    internal fun AdminWindow.refresh() {
        // ⚠️⚠️ **"有设备想接进来"这一句，由【能到前台】的窗口来问** ✓✓（2026-09-30 ✓）
        //
        // 为什么挪到这儿 ✗✓：服务进程带 `-Dapple.awt.UIElement=true` ✓（**故意**不让它抢前台 ✓），
        // 而对照实验实测 **`focused` 两种顺序都是 false** ✓ ⇒ 它弹的框**根本拿不到焦点** ✓，
        // 用户第二次报的"弹窗躲在其他窗口后面"就是这么来的 ✓。
        // **Server服务端窗口是普通应用** ✓ ⇒ 它来问，就**一定在前面** ✓✓。
        // 分工：Server服务端写 `pending-approval` 标记 + 把本窗口抬起来 ✓（见 `PairingGate.askByDialog` ✓）；
        // 本窗口发现标记就弹框 ✓；用户点完 ⇒ 写 `approve` ✓ ⇒ Server服务端本来就在轮询它 ✓。
        checkPendingApproval(frame, home)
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
            ServiceStatus.Launch.START_SERVICE -> listOf("点「启动服务」起一个")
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
            ?: "（还没有日志 —— 由Server服务端窗口起的服务会把输出写进 ${DesktopAdmin.SERVICE_LOG_NAME}）"
        // ★ 「显示浮窗」开关回写状态 ✓（2026-10-26 加 ✓）——
        // ⚠️ 必须过 [syncingFloaterToggle] 那道闸 ✗：`isSelected=` 会**触发监听器** ✓，
        //   那个监听器会真去起/停浮窗进程 ✗ ⇒ 刷新一次就把用户的浮窗开关了 ✓（经典自激 ✓）。
        runCatching {
            val rec2 = ServiceStatus.read(DesktopAdmin.floaterPidFile(home))
            val floaterAlive = rec2 != null && ServiceStatus.pidAlive(rec2)
            if (floaterToggle.isSelected != floaterAlive) {
                syncingFloaterToggle = true
                floaterToggle.isSelected = floaterAlive
                syncingFloaterToggle = false
            }
        }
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

