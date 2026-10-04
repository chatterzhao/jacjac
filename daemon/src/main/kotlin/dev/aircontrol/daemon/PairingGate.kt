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
         * ⚠️⚠️ **有人想接进来 —— 交给【能到前台的那个进程】去问** ✗✓（2026-10-01 重写 ✓）。
         *
         * ## 它以前是什么 ✗
         *
         * 它叫 `askByDialog` ✓，会**自己弹一个 Swing `JDialog`** ✗。
         * 而**这个框从来就没好使过** ✗✓ —— 不是"偶尔被挡住"✓，是**结构上不可能** ✓：
         *
         * 服务进程带着 `-Dapple.awt.UIElement=true` ✓（`daemon/build.gradle.kts:56` ✓，
         * **那是【故意】的** ✓：不让服务抢前台 ✓，否则用户的按键会打到它身上 ✓）。
         * ⇒ **这个进程拿不到焦点** ✗ —— 本文件下面那段对照实验**实测过** ✓：
         * ```
         * 旧顺序  visible=true alwaysOnTop=true focused=false
         * 新顺序  visible=true alwaysOnTop=true focused=false
         * ```
         * **两种顺序都是 `focused=false`** ✗✓ ⇒ `toFront()` / `requestFocus()` **都治不好** ✗。
         * ⇒ 用户为这一条**报了两次** ✓（"弹窗层级不够，躲在其他窗口后面了"✓、
         *   "弹窗同意还会在所有窗口最前面"✗）。
         *
         * **⇒ 两个目标在同一个进程里正面冲突** ✓：服务不该抢前台 ✓ vs 审批必须抢到前台 ✓。
         * **⇒ 正解只有一个：换个进程问** ✓✓。
         *
         * ## 它现在做什么 ✓（三件事，按顺序 ✓）
         *
         * 1. **写待批标记** ✓（`pending-approval` ✓ —— 桌面窗口 `refresh()` 里会看到 ✓）；
         * 2. **把桌面窗口弄到前面来** ✓：
         *    · 已经开着 ⇒ **抬起来** ✓（`raiseExistingIfAny` ✓）；
         *    · **没开着 ⇒ 起来一个** ✓✓（`DesktopAdmin.startAdmin` ✓）——
         *      ⚠️ **这一步是本轮新加的** ✗✓：以前抬不到就只剩"让人自己去看日志"✗，
         *      而现在**窗口总会被叫起来** ✓ ⇒ **旧框（下面那个 JDialog）才真能退休** ✓；
         * 3. **同时写进终端/日志 ＋ `connect.txt`** ✓ ——
         *    **给"窗口也起不来"的极端场合留一条路** ✓（那时候还能 `echo y > …/approve` ✓）。
         *
         * ## ⚠️ 删掉了什么 ✗（以及为什么现在敢删 ✓）
         *
         * **整个 Swing `JDialog`** ✗（连同 `closeDialog()` ✓、`dialog` 字段 ✓、`ALWAYS_ON_TOP_MS` ✓）。
         * **为什么以前不敢删** ✓：本文件原来那段注释写着「它是**没有桌面窗口时的唯一出路**」✗ ——
         * **而那句话是错的** ✗✓：`connect.txt` 那条路**一直在写** ✓（见下面第 3 步 ✓），
         * **所以它从来就不是"唯一"** ✓；更何况**它在这个进程里本来就拿不到焦点** ✗ ⇒ **算不上一条出路** ✓。
         * **⇒ 真正的出路是"把窗口叫起来"** ✓ —— 那正是这一步在做的事 ✓。
         *
         * ⚠️ **`decide()` 没有被绕过** ✗：窗口那边点完「同意」→ 写 `approve` 文件 →
         * `pollFile` 读到 → **`gate.decide(allow)`** ✓。**同一条正门 ✓**，只是**换了个进程去问** ✓。
         */
        fun askViaWindowOrFile(home: java.nio.file.Path, who: String, source: String) {
            // ⚠️ **不再包 `invokeLater`** ✗✓ —— 那以前是为了**建 Swing 组件** ✓（只能在 EDT 上 ✓）。
            // 现在这里没有 UI ✓，就**不该再借 EDT** ✓（那会让"到底谁在跑"更难看清 ✗）。
            runCatching {
                println("[daemon] ⚠️ 有设备想接进来：「$who」（来自 $source）")
                println("[daemon]     正解：桌面窗口会弹一个框，点里面的「同意连接」✓")
                println("[daemon]     窗口起不来时：echo y > " + home.resolve("approve") + "   # 同意")
            }
            // ① 待批标记 ✓ —— 桌面窗口 `refresh()` 里靠它知道"有人在等" ✓。
            runCatching {
                java.nio.file.Files.write(
                    home.resolve("pending-approval"),
                    ("$who\t$source\t" + (System.currentTimeMillis() + DEFAULT_TIMEOUT_MS) + "\n").toByteArray(),
                )
            }
            // ② 把窗口弄到前面 ✓：先试"抬" ✓，抬不到就"起" ✓。
            // ⚠️⚠️ **测试里【不许起真窗口】** ✗✓（2026-10-03 修 ✓✓ —— 用户点名 ✓）
            //
            // ## 症状（用户原话的意思 ✓）
            //
            // > 没有合适的时候用 computer use 看屏幕。不知道出了哪些问题。
            // > 比如弹窗需要点击不知道，或者【不该弹窗就弹窗了】等
            //
            // 实测（截图拍到过 ✓）：跑一次全量 `:daemon:test` ⇒ **桌面上真的冒出
            // "AirControl Server服务端窗口" ＋ 一个模态框** ✗（"有设备想接进来…"✓），
            // 而那些窗口【是测试起的】✓（父链：java → admin → service → floater ✓）。
            // ⇒ 后果两条 ✓：① 攒到 **12 个进程 / 68% CPU / 2 GB** ✗（用户："电脑卡死"✓）；
            //   ② ★ 那个框在**等一个永远不来的点击** ✗✓ —— 测试还会因此慢慢拖 ✗。
            //
            // ## 为什么【不能】靠 home 的名字来判断 ✗✓
            //
            // 一度想按 `test-instance-home` / `acp-e2e` / `junit` … 列一串 ✗ ——
            // 那正是本仓那条「同一个问题只能有一份判据 ✗；两份实现必然漂 ✓」。
            // ⇒ 改成【一处显式开关】✓：`daemon/build.gradle.kts` 给**所有**测试 JVM 设
            //   `-Daircontrol.testMode=true` ✓；要真起窗口的用例自己把它清掉 ✓
            //   （`PairingGateTest` 就是专门测那条路的 ✓）。
            // ⚠️⚠️ **只关掉"抬窗口"那一步** ✗✓（2026-10-03 ✓）——
            //   我第一版在这里 `return` **太早** ✗：把下面写 `connect.txt` 那段也带走了 ✓
            //   ⇒ 当场弄红两条用例 ✓：
            //     · `PairingGateJoinTest`「…并把"怎么同意"写进 connect.txt()」
            //       ⇒ `NoSuchFileException: …/connect.txt` ✓
            //     · `SessionPanelClickTest`「点「结束」——用户同意才真的结束()」✓
            //   ⇒ 教训：**"跳过一段"要精确到那一段** ✗，别顺手带走后面的 ✓。
            val testMode = System.getProperty("aircontrol.testMode") == "true"
            if (testMode) {
                println("[daemon] （测试模式：不抬窗口 ✓，只写文件信令 ✓）")
            }
            val raised = runCatching {
                dev.aircontrol.daemon.desktop.AdminWindow.raiseExistingIfAny(home)
            }.getOrNull()
            if (!testMode && (raised == null || raised == dev.aircontrol.daemon.desktop.AdminWindow.Existing.NONE)) {
                // ⚠️⚠️ **抬不到就【起来一个】✗✓**（2026-10-01 加 ✓）——
                // 以前这里就到此为止了 ✓，于是"没有窗口"的场合**只能靠人去翻日志** ✗，
                // 那正是旧 `JDialog` 当初存在的理由 ✓（而它拿不到焦点 ✗）。
                // ⇒ **把窗口叫起来，那条理由就没了** ✓，旧框才真能删 ✓。
                //
                // ⚠️ **失败要留痕** ✗✓（不然"窗口没起来"和"没人理"长得一样 ✓）。
                runCatching {
                    dev.aircontrol.daemon.desktop.DesktopAdmin.startAdmin(home, null)
                    println("[daemon] → 已经拉起一个 Server服务端窗口来问这一句 ✓")
                }.onFailure {
                    println("[daemon] ⚠️ 桌面窗口没拉起来（${it::class.simpleName}: ${it.message}）—— 请照上面那行 echo 手工同意 ✗")
                }
            } else {
                println("[daemon] → 已把 Server服务端窗口 抬到前面，由它来问 ✓")
            }
            // ③ 再写一遍 `connect.txt` ✓ —— **"窗口起不来"时的最后一条路** ✓（尽力而为 ✓）。
            runCatching {
                java.nio.file.Files.write(
                    home.resolve("connect.txt"),
                    ("\n⚠️ 有设备想接进来：「" + who + "」（来自 " + source + "）\n" +
                        "   同意：点Server服务端窗口里的「同意连接」，或执行 echo y > " +
                        home.resolve("approve") + "\n").toByteArray(),
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND,
                )
            }
            // ⚠️ **`onDecide` 这个形参【去掉了】** ✗✓（2026-10-01 ✓）——
            //   它以前用来"把用户点的结果送回 `gate.decide()`" ✓；
            //   而现在**没有任何一条路会在这里拍板** ✓（决定来自窗口写 `approve` 文件 ✓，
            //   `pollFile` 读回来 ✓ —— **同一条正门** ✓）。
            //   **留一个永远不会被调用的回调，是最难查的那种谎** ✗✓。
            //   ⇒ 宁可改两处调用点 ✓，也不留它 ✗。
        }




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
