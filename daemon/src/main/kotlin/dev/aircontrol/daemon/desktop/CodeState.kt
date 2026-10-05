package dev.aircontrol.daemon.desktop

// ⚠️ **从 `AdminWindow.kt` 搬出来的**（2026-10-05）。
//
// 连接码的状态机：读、写、重画。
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


    /** 把一次结果贴到界面上 ✓（**必须在界面线程上调** ✓）。 */
    internal fun AdminWindow.applyCodeState(st: LocalCode.State?) {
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
    internal fun AdminWindow.pullCodeState(port: Int?) {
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
    internal fun AdminWindow.pushCode(action: String, mode: String?) {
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

