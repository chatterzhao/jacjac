package dev.aircontrol.daemon.desktop

// ⚠️ **从 `AdminWindow.kt` 搬出来的**（2026-10-05）。
//
// 权限区：两条权限各一行，缺的那条自带「去开权限」。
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


    /**
     * 「重新检测」按下时做什么 ✓ —— **先声明、后赋值** ✓✓（2026-09-26 加）。
     *
     * 为什么绕这一下 ✗：Kotlin 的**局部函数不能前向引用** ✗ ——
     * 按钮是在 [capsRow] 里造的（靠前 ✓），而它要调的 [refresh] 定义在**后面** ✓。
     * 所以先声明一个空的，等 [refresh] 定义好再赋值 ✓。
     */
    /** 权限区的一行 ✓：✅/⚠️ + 小字说明 + **缺的时候才出现的「去开权限」** ✓（点开**对应**那一页 ✓）。 */
    internal fun AdminWindow.capsRow(title: String, ok: Boolean, desc: String, reason: String, url: String?): JPanel {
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
                    add(dangerButton("去开权限") { openSettings(frame, url) })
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
    internal fun AdminWindow.renderCaps(caps: InputStateFile.InputState?) {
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

