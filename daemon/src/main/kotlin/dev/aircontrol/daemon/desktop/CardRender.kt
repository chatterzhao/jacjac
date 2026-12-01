package dev.aircontrol.daemon.desktop

// ⚠️ **从 `AdminWindow.kt` 搬出来的**（2026-10-05）。
//
// 连接卡：把一行行地址/码画出来。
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


    internal fun AdminWindow.renderCard(port: Int?) {
        cardPanel.removeAll()
        // ⚠️ 服务没在跑时**不能画上次的码/二维码** ✗✓（2026-10-23 实测）：
        // 停服务后界面一边写「服务没在跑 —— 起来后这里会显示」，
        // 一边还挂着上一次的 4 位码和大二维码 —— 用户会照着扫，然后连不上。
        // 连接卡文件是**服务写的**；port == null 就是"这次没有服务"，
        // 直接显示占位，不读旧文件。
        if (port == null) {
            cardPanel.add(JLabel("（服务没在跑 —— 启动服务后这里会显示连接码和二维码）").apply {
                font = font.deriveFont(12f)
                foreground = Color.GRAY
                alignmentX = java.awt.Component.LEFT_ALIGNMENT
            })
            cardPanel.revalidate(); cardPanel.repaint(); return
        }
        val text = ConnectCardFile.read(home.resolve(ConnectCardFile.FILE_NAME).toFile())
        if (text == null) {
            // 内部文件名不是给用户的操作指引 —— 他看到也不知道去哪找，
            // 只要知道"刚启动，稍等一下就会出来"就够了。
            cardPanel.add(JLabel("（连接码准备中 —— 刚启动稍等一下，这里会自动出现）").apply {
                font = font.deriveFont(12f)
                foreground = Color.GRAY
                alignmentX = java.awt.Component.LEFT_ALIGNMENT
            })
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
                        toolTipText = "手机扫码即连（扫不动就去「连接串」页复制）"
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
                            "用手机上的 <b>Client客户端</b>，<br>" +
                            "点 <b>「扫码连接」</b> 扫这张码" +
                            "</body></html>",
                    ).apply {
                        alignmentX = java.awt.Component.CENTER_ALIGNMENT
                        horizontalAlignment = javax.swing.SwingConstants.CENTER
                        foreground = Color.GRAY
                        font = font.deriveFont(font.size2D - 1f)
                    },
                )
            } else {
                qrPage.add(JLabel("（二维码画不出来 —— 去「连接串」页复制）").apply { foreground = Color.GRAY })
            }
        } else {
            qrPage.add(JLabel("（连接串准备中 —— 服务起来后这里会自动出现）").apply { foreground = Color.GRAY })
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
            uriPage.add(JLabel("（还没拿到连接串 —— Server服务端写卡片时会给）").apply { foreground = Color.GRAY })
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

