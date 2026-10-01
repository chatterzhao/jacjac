package dev.aircontrol.daemon

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * **配对审批** —— 新设备拿对码也进不来，得**Server服务端这边点一下同意**。
 *
 * ## 为什么必须有这个
 *
 * 只有"对码"的话，码就是唯一的门。永久码是 6 位数字——**100 万种组合**，
 * 局域网里能枚举。限速能把成本抬上去，但那是"抬上去"，不是"挡住"。
 *
 * 加了这一层之后，**爆破成功也没用** ✗ —— 攻击者连上来只会触发一次
 * "设备 X 想连接，允许吗？"，而那个提示出在**Server服务端的终端上**，
 * 只有本人能看到和回答。**没点同意，什么都不会发生。**
 *
 * 这就是蓝牙配对、AirDrop、SSH 首次连接的做法：
 * **码不是通行证，人点的那一下才是。**
 *
 * ## 无界面的服务器怎么同意
 *
 * 提示打在**Server服务端进程的 stdout** 上。所以：
 *
 * - **在 SSH 里前台跑** → 提示直接出现在你眼前，敲 `y` 回车 ✓
 * - **用 tmux/screen 跑** → 随时 attach 回去，一样敲 `y` ✓
 * - **`nohup ... &` 起的（stdin 断开了）** → 敲不了字 ✗
 *
 * 最后那种是最常见的部署方式（服务器上谁不用 nohup），所以这里**额外认一个文件**：
 *
 * ```sh
 * echo y > ~/.aircontrol/approve    # 同意
 * echo n > ~/.aircontrol/approve    # 拒绝
 * ```
 *
 * 任何 SSH 会话都能做。**这不是降低安全性** —— 能写这个文件的人，
 * 本来就已经有这台机器的 shell 了；对"拿到码但没有 shell"的攻击者，
 * 它一点帮助都没有。
 *
 * ## 跟 [ApprovalBroker] 的区别
 *
 * 那个是 CLI（智能体）请求**执行某个工具**的许可，提示推给**手机**；
 * 这个是**新设备请求接入**，提示出在**Server服务端**。
 * 方向正好相反，所以不能复用同一套——**审批者必须是握有Server服务端的那个人**，
 * 否则等于让新人自己批自己。
 */
class PairingGate(
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** 待批的设备名 + 它的答复通道。同时只允许一个待批，见 [requestApproval]。 */
    /**
     * @param key **去重键** ✓ —— 必须**跨通道一致** ✗✓：一台手机同时连 `/ws`、`/term`、`/screen` ✓，
     *   三条都要批准 ✓，只有键相同才能"搭同一个答复" ✓。
     *   ⚠️ **不能用显示名当键** ✗：`/ws` 拿得到设备名 ✓，而 `/term`/`/screen` 只有 deviceId ✓
     *   ⇒ 用名字去重会**永远搭不上** ✓（三条各问一次 ✓，又回到"分不清哪个 y"✗）。
     */
    private class Pending(val key: String, val name: String, val deferred: CompletableDeferred<Boolean?>)

    @Volatile
    private var pending: Pending? = null

    /**
     * 请求批准一个设备的接入。
     *
     * **同一时刻只允许一个待批**：并发来两个请求、终端上先后打两行
     * "允许吗"，用户根本分不清哪个 y 是回答谁的——**分辨不清的确认
     * 比没有确认更危险**（用户会以为自己批了 A，其实批了 B）。
     * 后来的请求直接拒绝，让攻击者排队等时间窗口。
     *
     * @param onAsk 把提示写到**Server服务端**（终端）。
     * @return true 批准 / false 拒绝 / null 超时或没人回答
     */
    suspend fun requestApproval(
        key: String,
        name: String = key,
        onAsk: (String) -> Unit,
    ): Boolean? {
        var joined = false
        val p = synchronized(this) {
            val cur = pending
            // ⚠️⚠️ **同一台设备已经在等 ⇒ 搭同一个答复** ✓✓（2026-09-30 加 ✓）——
            //
            // 为什么必须这样 ✗✓：一台手机同时连**三条**通道（`/ws` 会话 ✓、`/term` 终端 ✓、
            // `/screen` 画面 ✓），它们各自都要批准 ✓。按原来那句"有别的在等就直接拒" ✗
            // ⇒ **同一台设备的第 2、3 条会被当成攻击者拒掉** ✗✓
            //（真机上实测过 ✓：`/ws` 还在等人点同意时 `/term` 就已经在跑了 ✓ —— 那还是旧的、
            //  不需要批准的版本 ✓；改成三条都要批准之后，这个碰撞会变成常态 ✗）。
            //
            // ⚠️ 而**"同一时刻只允许一个待批"这条设计本身要保住** ✓（见上面那段注释 ✓）：
            //   它防的是"用户分不清哪个 y 是回答谁的" ✓ ——
            //   **同一台设备**只问一次 ✗✓ ⇒ 不会出现两条提示 ✓ ⇒ 原意不受损 ✓；
            //   **不同设备**仍然直接拒 ✓ ⇒ 防攻击者的行为**一字未改** ✓。
            if (cur != null && cur.key == key) { joined = true; cur }
            else if (cur != null) null
            else Pending(key, name, CompletableDeferred()).also { pending = it }
        }
        // 不同设备在等 ⇒ 维持原行为：直接拒（让攻击者排队等时间窗口 ✓）
        if (p == null) return false
        return try {
            // ⚠️ **搭车的那一条不要再弹一次提示** ✗✓ —— 同一个决定，问一次就够 ✓
            if (!joined) onAsk(name)
            withTimeoutOrNull(timeoutMs) { p.deferred.await() }
        } finally {
            // ⚠️ 只有**发起**的那一条负责收摊 ✓（搭车的清掉会把发起者的 pending 抹掉 ✗）
            if (!joined) synchronized(this) { if (pending === p) pending = null }
        }
    }

    /**
     * 终端上敲了 y / n。返回是否命中一个真的待批项（幂等）。
     */
    fun decide(allow: Boolean): Boolean {
        val p = synchronized(this) { pending } ?: return false
        // 只 complete 一次：重复敲 y 不该重复生效
        return p.deferred.complete(allow)
    }

    /** 有没有正在等回答的。终端用它决定"这一行 y/n 是回答谁"。 */
    val awaiting: Boolean get() = pending != null

    /** ⚠️ **只为测试** ✓：当前待批的键（null = 没人在等 ✓）—— 测试要等"真的挂上了"再发第二条 ✓。 */
    internal val pendingKeyForTest: String? get() = synchronized(this) { pending?.key }

    /**
     * 轮询文件形式的答复 —— 给**没有 tmux、又是 nohup 起的**服务器用。
     *
     * 每 500ms 看一次 `~/.aircontrol/approve`：有内容就当作答复并**立刻删掉**
     * （删掉是为了"一次答复只生效一次"——留着的话下一个设备会被自动批准，
     * 那等于把审批变成了常开）。
     */
    private fun pollFile(home: java.nio.file.Path) {
        val f = home.resolve("approve")
        Thread({
            while (true) {
                runCatching {
                    if (java.nio.file.Files.exists(f)) {
                        val txt = java.nio.file.Files.readString(f).trim().lowercase()
                        java.nio.file.Files.deleteIfExists(f)
                        if (txt.isNotEmpty()) decide(txt.startsWith("y"))
                    }
                }
                try { Thread.sleep(500) } catch (_: InterruptedException) { return@Thread }
            }
        }, "aircontrol-approve-file").apply { isDaemon = true }.start()
    }

    /** 启动文件轮询。构造函数里不自动起——测试不该在后台留线程。 */
    fun watchApprovalFile(home: java.nio.file.Path) = pollFile(home)

    /** 关掉时把在途的作废（不当作拒绝——连接断了不等于用户拒绝）。 */
    fun cancelAll() {
        pending?.deferred?.complete(null)
        pending = null
    }

    companion object {
        /**
         * **这个进程能不能问到人** ✓✓（2026-09-25 加，用户要求 ✓）。
         *
         * 用户原话 ✓："当有设备连接时，应该**弹窗同意** ✓。**只有Server服务端是在终端启动**才是终端回复 y ✓。"
         *
         * 怎么判断 ✓：`System.console()` 只有在 **stdin/stdout 都是终端**时才非空 ✓ ——
         * 项目里 `StatusWindow.shouldShow()` 用的也是这一条 ✓（同一个判断，别搞两套 ✓）。
         * 从 .app 双击启动、或 app 起的服务子进程 ✓ → 都是 null ✓ → 那就该**弹框** ✓。
         */
        fun hasTerminal(): Boolean = System.console() != null

        /**
         * **弹一个确认框** ✓✓（GUI 形态的审批 ✓ —— app 起的服务没有终端 ✓，不弹框就等于没有路 ✗）。
         *
         * ⚠️⚠️ **别用 `JOptionPane.showConfirmDialog`** ✗✓（2026-09-25 按用户实测反馈改的 ✓）：
         * 它是**模态**的 ✓，而且**没人管超时** ✗ —— 用户原话 ✓：
         * "同一台设备连接的弹窗应该是**替换**的 ✓（后面发前面反正失效了 ✓），
         *  弹窗应该合理处理**不要有很多个** ✓……点了**不关闭** ✗，还是有**太多个弹窗** ✗"。
         * 病根 ✓：手机每次重试 → 60 秒超时后 `pending` 被清掉 ✓ → 下一次**又弹一个** ✗，
         * 而旧的那些**谁也不去关** ✗ → 屏幕上堆一排，点哪个都像"没反应" ✓。
         *
         * 现在四条 ✓：① 只留**一个**实例 ✓（新的来了先关旧的 ✓ = 用户说的"替换" ✓）；
         * ② **非模态** ✓（不冻住Server服务端窗口 ✓）；③ 按钮是动词：「**同意连接**」「**拒绝连接**」✓；
         * ④ 收尾时由调用方叫 [closeDialog] ✓ **自己关掉** ✓（超时也关 ✓）。
         */
        fun askByDialog(who: String, source: String, onDecide: (Boolean) -> Unit) {
            javax.swing.SwingUtilities.invokeLater {
                runCatching {
                    dialog?.dispose()          // ① 替换：同一时刻只留一个 ✓
                    var answered = false
                    val d = javax.swing.JDialog(null as java.awt.Frame?, "有设备想接进来", false)
                    // ⚠️⚠️ **2026-09-29 ④：无终端这条路以前只弹窗、而且很容易看不见** ✗✓ ——
                    // 现场：发布脚本 detach 起的Server服务端带 `-Dapple.awt.UIElement=true` ✓（不在 Dock 里 ✓），
                    // 弹窗被别的窗口盖住 ⇒ **用户什么都没看到** ✗ ⇒ 60 秒后静默超时 ✗ ⇒
                    // 手机上只看到"连接失败"、完全不知道要去电脑上点同意 ✓（用户原话：
                    // 「正常应该是连接转圈并提示请去Server服务端点弹窗的同意」✓）。
                    // 现在两件事：① **同时写进终端输出/日志** ✓（无终端的人也能在日志里看到 ✓，
                    // 而且"设备名 + 来源"都在 ✓）；② 弹窗**置顶并抢到前面** ✓，别让它静默超时 ✗。
                    println("[daemon] ⚠️ 有设备想接进来：「$who」（来自 $source）")
                    println("[daemon]     有桌面：点它弹窗里的「同意」；无桌面/看不见弹窗：")
                    // ⚠️⚠️ **这里必须打印【真实路径】** ✗✓（2026-09-30 修 ✓）——
                    //   原来写的是 `${'$'}{…}` ✓：那个 `${'$'}` 把美元符**转义**了 ✗ ⇒
                    //   打印出来是**字面量** `${dev.aircontrol.daemon.InstanceHome.path()}/approve` ✗✓ ——
                    //   用户照着这条命令抄，拿到的是一个**跑不通的字符串** ✓（实测在日志里看到过 ✓）。
                    //   ⇒ 转义在这里**没有任何理由** ✗：这就是普通字符串插值 ✓。
                    println("[daemon]     echo y > " + dev.aircontrol.daemon.InstanceHome.path() + "/approve   # 同意")
                    // ⚠️⚠️ **别在这儿置顶/抢前台** ✗✓（2026-09-30 修，用户第二次报同一个问题 ✓）：
                    //   原来这两句写在这儿 ✓ —— 而**这一刻对话框还没显示** ✗（`isVisible = true` 在下面很远 ✓）。
                    //   `Window.toFront()` 对**尚未显示**的窗口是**空操作** ✗✓（AWT 的规矩 ✓），
                    //   而 `setAlwaysOnTop` 在窗口还没被 order-in 之前设的层级**也会被随后的显示覆盖** ✗✓。
                    //   ⇒ 所以"上一次的修"等于没修 ✓：用户第二次报的还是同一句
                    //     「弹窗层级不够，躲在其他窗口后面了」✓✓ —— **加在了错的位置** ✗。
                    //   ⇒ 挪到 `isVisible = true` **之后**（见下面 ✓）。**顺序**才是这两句的成败关键 ✓。
                    // ⚠️ 2026-09-29 ④ 的另一半：**同一句提示也要落到 `connect.txt`** ✓✓ ——
                    // 那是用户抄码/抄动作的那个文件 ✓；而"看不见弹窗"的人只会去翻它 ✓。
                    // 只**追加**、失败也不影响审批 ✓（`connect.txt` 随后会被连接卡重写 ✓，
                    // 所以这只是尽力而为 —— 这一条在注释里说清楚 ✓）。
                    // ⚠️⚠️ **正解的一半：让能到前台的那个进程来问** ✓✓（2026-09-30 ✓）
                    //
                    // 上面那段对照实验说明了：**UIElement 进程拿不到焦点** ✗ ⇒
                    // 这个弹窗再怎么调 `toFront()` 都可能躲在别的窗口后面 ✓。
                    // 而**Server服务端窗口是普通应用** ✓（能到前台 ✓）⇒ 让它来问这一句 ✓。
                    //
                    // 分工 ✓：
                    //   · Server服务端（本进程）：写出**待批标记** ✓ ＋ **把Server服务端窗口抬起来** ✓（现成的 ✓）；
                    //   · Server服务端窗口：`refresh()` 里发现标记 ⇒ 弹一个显眼的框 ✓
                    //     ⇒ 用户点「同意」⇒ 写 `approve` 文件 ✓ ⇒ 本进程本来就在轮询它 ✓✓。
                    // ⇒ **两个目标不再冲突** ✓：服务仍然不抢前台 ✓，而"要人点头"这件事由**能到前台的窗口**完成 ✓。
                    runCatching {
                        val pend = dev.aircontrol.daemon.InstanceHome.path().resolve("pending-approval")
                        java.nio.file.Files.write(
                            pend,
                            ("$who\t$source\t" + (System.currentTimeMillis() + 60_000L) + "\n").toByteArray(),
                        )
                    }
                    // ⚠️⚠️ **抬到了桌面窗口 ⇒ 就【不再自己弹框】✗✓**（2026-10-01 ✓，
                    //   用户第二次报「弹窗同意还会在所有窗口最前面」✓）。
                    //
                    // 为什么现在才敢这么改 ✗✓：前几相一直卡在"**服务进程带 `-UIElement=true`，
                    // 它弹的框拿不到焦点**"这件事上 ✓ —— 而**这一版的 `AdminWindow` 已经能到前台了** ✓
                    //（`AdminWindow.kt:841` 那段注释写的分工 ✓，`checkPendingApproval()` 已经建好 ✓）。
                    // ⇒ 所以现在可以**让旧路退居二线** ✓：**有桌面窗口时它不弹** ✗。
                    //
                    // ⚠️ **为什么不是直接删掉那个 JDialog** ✗：它是**没有桌面窗口时的唯一出路** ✓
                    //（Server服务端跑在 SSH 会话里 / 用户按了 `a` 之前 ✓）——
                    // 删了那些场景就**再也没人问"同意吗"** ✗，只能等 60 秒超时 ✗。
                    // ⇒ 所以本轮做的是**分工** ✓，不是删除 ✓：抬得到 ⇒ 归桌面窗口 ✓；抬不到 ⇒ 它兜底 ✓。
                    val raised = runCatching {
                        dev.aircontrol.daemon.desktop.AdminWindow.raiseExistingIfAny(
                            dev.aircontrol.daemon.InstanceHome.path(),
                        )
                    }.getOrNull()
                    val adminWillAsk =
                        raised != null &&
                            raised != dev.aircontrol.daemon.desktop.AdminWindow.Existing.NONE
                    if (adminWillAsk) {
                        // 桌面窗口已经在前面了 ✓ ⇒ 它自己会弹 ✓（`checkPendingApproval` ✓）。
                        // ⚠️ **这里必须 return ✗** —— 否则下面还会建那个 alwaysOnTop 的旧框 ✓，
                        //   于是**两个框同时出现** ✗（用户看到的就是"怎么又冒出来一个、还压着所有窗口"✓）。
                        println("[daemon] → 已把 Server服务端窗口 抬到前面，由它来问（服务进程不再自己弹框）✓")
                        return@runCatching
                    }
                    runCatching {
                        val f = dev.aircontrol.daemon.InstanceHome.path().resolve("connect.txt")
                        val line = "\n⚠️ 有设备想接进来：「" + who + "」（来自 " + source + "）\n" +
                            "   同意：点Server服务端弹窗里的「同意」，或执行 echo y > " +
                            dev.aircontrol.daemon.InstanceHome.path().resolve("approve") + "\n"
                        java.nio.file.Files.write(
                            f, line.toByteArray(),
                            java.nio.file.StandardOpenOption.CREATE,
                            java.nio.file.StandardOpenOption.APPEND,
                        )
                    }
                    fun answer(allow: Boolean) {
                        if (answered) return   // 只算一次 ✓（重复点不该重复生效 ✓）
                        answered = true
                        // 已经有人拍板了 ⇒ 把待批标记撤掉 ✓（不然Server服务端窗口那边还会弹一次 ✓）
                        runCatching {
                            java.nio.file.Files.deleteIfExists(
                                dev.aircontrol.daemon.InstanceHome.path().resolve("pending-approval"),
                            )
                        }
                        onDecide(allow)
                        d.dispose()
                        if (dialog === d) dialog = null
                    }
                    d.layout = java.awt.BorderLayout(0, 12)
                    (d.contentPane as javax.swing.JComponent).border =
                        javax.swing.BorderFactory.createEmptyBorder(16, 18, 14, 18)
                    d.add(
                        javax.swing.JLabel(
                            "<html><body style='width:320px'>设备「" + who + "」想连到这台电脑。<br>" +
                                "它来自 " + source + "。<br><br>" +
                                "如果就是你现在正连的那台，点「同意连接」；<br>" +
                                "不认识它就点「拒绝连接」。<br>" +
                                "<span style='color:gray'>不理它的话 " +
                                (DEFAULT_TIMEOUT_MS / 1000) + " 秒后自动拒绝。</span></body></html>",
                        ),
                        java.awt.BorderLayout.CENTER,
                    )
                    val buttons = javax.swing.JPanel(java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 8, 0))
                    buttons.add(javax.swing.JButton("拒绝连接").apply { addActionListener { answer(false) } })
                    buttons.add(javax.swing.JButton("同意连接").apply { addActionListener { answer(true) } })
                    d.add(buttons, java.awt.BorderLayout.SOUTH)
                    // ⚠️ **关掉框 = 拒绝** ✓（"没看见"绝不能被当成"同意" ✗）
                    d.addWindowListener(object : java.awt.event.WindowAdapter() {
                        override fun windowClosing(e: java.awt.event.WindowEvent?) = answer(false)
                    })
                    d.pack()
                    d.setLocationRelativeTo(null)
                    d.isVisible = true
                    // ⚠️⚠️ **必须【先显示、后抢前台】** ✓✓（2026-09-30 修 —— 这两句的位置是成败关键 ✓）：
                    //   见上面那段注释 ✓：`toFront()` 对未显示的窗口是空操作 ✗，
                    //   而层级要在窗口被 order-in 之后设才留得住 ✓。
                    //   用户为这一条报过**两次** ✓（原话："弹窗层级不够，躲在其他窗口后面了" ✓）——
                    //   第一次的修就错在**只加了这两句、没挪位置** ✗✓。**"加了代码"不等于"加对了地方"** ✓。
                    //
                    // ⚠️ **这一条的实测结果（2026-09-30，做了对照实验 ✓ —— 它否掉了我一半的假设 ✗）**：
                    //
                    // 拿一个独立程序（同一个 UIElement 进程 ✓）分别用**旧顺序 / 新顺序**弹同一个对话框 ✓：
                    //     旧：visible=true alwaysOnTop=true focused=false
                    //     新：visible=true alwaysOnTop=true focused=false
                    // ⇒ 两条结论 ✓：
                    //   ① **`isAlwaysOnTop` 两种顺序都成立** ✗ —— 我原来以为"层级会被随后的显示覆盖"是**错的** ✓
                    //      （AWT 会保住这个标志 ✓）。**挪位置修的是 `toFront()` 的空操作** ✓，不是层级 ✓。
                    //   ② **`focused` 两种顺序都是 false** ✗✓ ⇒ **UIElement 进程根本拿不到焦点** ✓
                    //      ⇒ 这才是**主导因素** ✓ ⇒ `toFront()`/`requestFocus()` 很可能**都治不好**
                    //      "躲在别的窗口后面"这件事 ✗。
                    //
                    // ⇒ **所以这个修复很可能不够** ✗（如实记 ✓）：真正卡住的是"服务被刻意设成
                    //   不能成为活跃应用"✓（`-Dapple.awt.UIElement=true` ✓，那是**故意**的 ✓ ——
                    //   不让服务抢前台 ✓）。**两个目标在这里正面冲突** ✓：
                    //   服务不该抢前台 ✓ vs 审批弹窗必须抢到前台 ✓。
                    // ⇒ **正解应当是换个进程弹** ✓✓：让**Server服务端窗口**（普通应用 ✓，能到前台 ✓）来问这一句 ✓ ——
                    //   Server服务端把"有人想连进来"写进 `connect.txt` ✓（下面已经在做 ✓）并**把Server服务端窗口抬起来/拉起来** ✓
                    //   （`AdminWindow.raiseExistingIfAny` / `DesktopAdmin.startAdmin` 都有现成的 ✓），
                    //   Server服务端窗口那边发现有待批请求就弹一个显眼的框 ✓，用户点完写 `approve` 文件 ✓
                    //   （那条路Server服务端本来就在轮询 ✓）。
                    //   **这一块是下一轮的正事** ✓，本轮只把顺序修对 + 把这个结论钉在这儿 ✗（免得下次又以为"改了顺序就好了"✓）。
                    // ⚠️⚠️ **`alwaysOnTop` 只亮几秒，不许常驻** ✗✓（2026-10-01 修 ✓，用户第二次报 ✓）。
                    //
                    // 用户原话（第二次）：「**弹窗同意还会在所有窗口最前面**」✓。
                    //
                    // 读代码坐实：上一相为了治"躲在别的窗口后面"✗，把 `isAlwaysOnTop` 设成 **true 并且
                    // 再也没关过** ✗ ⇒ 从"够不着"变成了"**甩不掉**"✗ ——
                    // 它会把**别的 App 的窗口**也一起压住 ✓，直到 60 秒超时或用户点掉为止 ✓。
                    //
                    // ⇒ 拆成两件事 ✓：
                    //   · **要"看得见"** ✓ ⇒ 设 true ＋ `toFront()` ✓ —— 那一瞬间它一定在最前 ✓。
                    //   · **不要"一直压着"** ✗ ⇒ **几秒后自己放掉** ✓ —— 之后它就是个普通窗口 ✓，
                    //     用户切到别的 App 就能盖住它 ✓，但它**还在那儿等着** ✓（不会因此消失 ✗）。
                    //
                    // ⚠️ **为什么是"几秒"而不是"立刻放掉"** ✗✓：`toFront()` 生效需要一个可见的窗口 ✓，
                    //   而人眼要**几百毫秒**才反应过来 ✓ ⇒ 太短等于没抢 ✓（就退回上一相那个病 ✗）。
                    //
                    // ⚠️⚠️ **这只是止血 ✓，不是正解** ✗ —— 正解是 `AdminWindow.kt:841` 那段注释写的
                    //   **"由能到前台的那个进程来问"** ✓（那边**已经建好了** ✓：`checkPendingApproval()` ✓）。
                    //   真正要做的下一件事：**把这个 JDialog 整个退休** ✗，`askByDialog` 只留
                    //   「写 `pending-approval` 标记 ＋ 抬 AdminWindow」✓ —— **本轮不动它**，
                    //   因为那是结构性改动 ✓，得单独一轮做 + 单独验 ✓。
                    runCatching { d.isAlwaysOnTop = true }
                    runCatching { d.toFront() }
                    runCatching { d.requestFocus() }
                    // ⭐ **几秒后放掉"永远在最前"** ✓ —— 见上面那段（**别删这一句** ✗）。
                    runCatching {
                        javax.swing.Timer(ALWAYS_ON_TOP_MS) { e ->
                            runCatching { (e.source as? javax.swing.Timer)?.stop() }
                            runCatching { d.isAlwaysOnTop = false }
                        }.apply { isRepeats = false; start() }
                    }
                    dialog = d
                }
            }
        }

        /** 把当前那个确认框关掉 ✓（超时 / 收尾时由调用方叫 ✓ —— 不能让框留在屏幕上 ✗）。 */
        fun closeDialog() {
            javax.swing.SwingUtilities.invokeLater {
                runCatching { dialog?.dispose() }
                dialog = null
            }
        }

        /**
         * 「抢前台」亮多久 ✓（毫秒 ✓）—— 见 [askByDialog] 里那段注释 ✓。
         *
         * 3 秒：够人眼从**别的 App** 上把注意力挪过来 ✓，又不至于让人**没法把它盖住** ✗。
         * ⚠️ **不要调到几百毫秒** ✗ —— 那就等于没抢 ✓（退回"躲在别的窗口后面"那个病 ✗）。
         */
        private const val ALWAYS_ON_TOP_MS = 3000

        /** 只留一个 ✓（用户要求"不要有很多个" ✓）—— 见 [askByDialog] 的注释 ✓。 */
        @Volatile
        private var dialog: javax.swing.JDialog? = null

        /**
         * 等待时限。
         *
         * 60 秒：够用户从手机看到提示、走到电脑前按下 y；
         * 又不至于让攻击者占着这一个待批位太久（一次只能一个，等于把
         * "爆破"变成了"每次都要等 60 秒"）。
         */
        const val DEFAULT_TIMEOUT_MS = 60_000L
    }
}
