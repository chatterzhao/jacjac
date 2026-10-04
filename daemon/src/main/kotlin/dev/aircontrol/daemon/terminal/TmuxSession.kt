package dev.aircontrol.daemon.terminal

import java.io.IOException
import dev.aircontrol.daemon.InstanceHome

/**
 * tmux 会话封装：capture-pane 拉全量画面，send-keys 注入输入。
 *
 * ## 「会话」指的是 tmux 会话，不是窗口
 *
 * 早先这里把 current 写死成启动参数给的那一个，**只列它的窗口**。
 * 结果是用户机器上已有的 `work-1`/`work-2`/`work-3` 在 App 里**根本不存在**——
 * 而用户脑子里的「会话」就是他建的那些 tmux 会话。
 *
 * 现在：App 的「会话」= **tmux 会话**，[current] 指向当前挂接的那一个，可切换。
 * 窗口降级为会话内部的东西（「打开一个智能体」仍然是在**当前会话里**开新窗口）。
 */
class TmuxSession(
    initialSession: String = DEFAULT_SESSION_NAME,
    /**
     * **私有的 tmux server 名** ✗✓（`tmux -L <name>` ✓）—— 2026-10-03 加 ✓✓。
     *
     * ⚠️ **测试会碰到用户的真实会话** ✗✓：tmux 默认「一个 server 管所有会话」✓ ⇒
     * 用户自己开的 `work-1` 那些也在里面 ✓，而测试里有**破坏性的**（建成、杀会话 ✓）。
     * 实测：`SessionPanelClickTest` 用 `findButton(…, "结束")` 取【第一个】按钮 ✗ ⇒
     * 杀掉的是别人那条 ✓（日志：`结束了终端会话「aircontrol-list-e2e-21583」`✓）。
     *
     * 默认读 `aircontrol.tmuxSocket` ✓ ⇒ `daemon/build.gradle.kts` 给所有测试 JVM 设 ✓。
     * ⚠️ 生产不设 ⇒ 行为完全不变 ✓。
     *
     * ⚠️⚠️ **第一次做没生效** ✗✓：只在 [tmuxRun] 加了 `-L` ✗，而本文件有**两处绕过它**
     * 自己拼命令（`new-session` ／ `new-window` ✓）⇒ 建会话仍落在默认 server ✗。
     * ⇒ 这一版加 [tmuxArgs]：**所有**拼命令都走它 ✓（一处判据 ✓）。
     */
    private val socket: String? =
        // ⚠️⚠️ **环境变量优先** ✗✓（2026-10-03 加 ✓✓ —— 这是"最后一步"的关键 ✓）
        //
        // ## 为什么非得是环境变量 ✗（实测驱动 ✓）
        //
        // 跑全量时，用户真实的 server 里仍会多出几条 ✓，而它们的会话名是**传给产品的** ✓
        // ⇒ 唯一解释：那些用例起了**真实的 daemon 子进程** ✓（`DaemonE2ETest` 就是"真起、再杀"✓）
        // ⇒ 而 `-Daircontrol.tmuxSocket` 只设给了【测试 JVM】✗
        //   ⇒ ★【子进程不继承系统属性】✗✓ ⇒ 子进程用【默认 server】✓
        // ⇒ ★ 环境变量**会被子进程继承** ✓✓ —— 这是它和系统属性的唯一区别 ✓
        //   （本仓在别处也撞过同族：`AIRCONTROL_HOME` 就是环境变量 ✓ 见 [InstanceHome] ✓）
        //
        // ⚠️ 两个都认 ✓：环境变量优先 ✓，系统属性兜底 ✓（`-D` 那条路保持能用 ✓）。
        System.getenv("AIRCONTROL_TMUX_SOCKET")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("aircontrol.tmuxSocket")?.takeIf { it.isNotBlank() },
) {
    /**
     * 当前挂接的会话名。
     *
     * 所有 capture/send/type 都打到它上面。切换它就是用户眼里的「切会话」。
     */
    var current: String = initialSession
        private set

    @Volatile
    private var tmuxProbe: ProcessResult? = null

    /**
     * 用哪个 tmux —— **只是个缓存，[refreshAvailability] 会重算** ✓✓（2026-09-26 修 ✓）。
     *
     * 不裸写 `"tmux"`：我们自己可能往 `~/.aircontrol/bin/` 装了一份，
     * 而它**不一定在用户的 PATH 上**（我们不该替他改 PATH —— 那会污染他所有终端）。
     * 详见 [Tmux.executable]。
     *
     * ⚠️⚠️ **这里原来是 `val`（构造时定死）** ✗✓ —— 而"装一份进去"正是我们的常规路径 ✓
     *（首次启动自动装 ✓、用户手工卸载后下次启动再装 ✓，见 `DepsCli.install` ✓）：
     * 服务启动时那份**还不存在** ✓ → `val` 里存的是裸 `"tmux"` ✓ → 后来自动装好了 ✓，
     * `refreshAvailability()` 清掉了探测缓存 ✓，**却仍然拿着旧的裸名字去跑** ✗ →
     * `available` 永远是 false ✓✓（真机实测：会话没建出来 ✓ 而文件明明在托管目录里 ✓）。
     * 一句话：**"装好了却用不上"** —— 这个项目反复踩过的那一类 ✗。
     */
    private var tmuxBin: String = Tmux.executable() ?: "tmux"

    /**
     * **拼一条 tmux 命令** ✓✓ —— 加了私有 socket 之后，这里必须是**唯一**的拼装点 ✓。
     *（原来有三处各拼各的 ✓；只改一处 ⇒ 另两处仍打到默认 server ✗ ⇒ 看着像"配置没生效"✓。）
     */
    private fun tmuxArgs(vararg args: String): MutableList<String> =
        if (socket == null) {
            mutableListOf(tmuxBin, *args)
        } else {
            mutableListOf(tmuxBin, "-L", socket, *args)
        }

    /** 跑一条 tmux 命令（自动带上 [tmuxBin] 与私有 socket ✓）。 */
    private fun tmuxRun(vararg args: String): ProcessResult = run(*tmuxArgs(*args).toTypedArray())

    private fun probe(): ProcessResult =
        tmuxProbe ?: synchronized(this) {
            tmuxProbe ?: tmuxRun("-V").also { tmuxProbe = it }
        }

    /** tmux 在不在。理由见 [tmuxProbe]。 */
    val available: Boolean get() = probe().exitCode == 0

    /** tmux 不可用时给人看的原因（`tmux -V` 自己的报错最准）。 */
    internal val tmuxMissingReason: String get() = probe().stderr.ifBlank { "tmux 未安装" }

    /**
     * 重新探测一次。
     *
     * 只在**刚把它装上**之后调 ✓（首次启动自动装 ✓、或用户手工装回来 ✓）——
     * 装之前那次探测的结果已经不作数了，不刷新的话 `available` 会一直说"没有"，
     * 刚装好的那份**白装** ✗。
     *
     * ⚠️ **可执行文件的名字也要重算** ✗✓（2026-09-26 修 ✓）：它原来只在构造时算一次 ✓，
     * 于是"启动时没有 → 后台自动装好"这条路上，探测缓存清是清了 ✓，
     * 跑的却还是裸 `tmux` ✗ → 依旧 `available=false` ✓（真机踩到 ✓）。
     *
     * 平时**不要调**：这条判定会被每 300ms 的推流循环问到，
     * 反复起进程去问 `tmux -V` 那是拿用户机器做拒绝服务。
     */
    fun refreshAvailability() {
        synchronized(this) {
            tmuxBin = Tmux.executable() ?: "tmux"
            tmuxProbe = null
        }
    }

    /** 首次接入时确保会话存在；已存在则挂接（重连语义）。 */
    fun ensureSession() {
        // ⚠️ **先校验 tmux 配置引用还在不在** ✗✓（2026-10-03 加 ✓ —— 真实故障驱动 ✓）
        //   实测：用户配置里有 `source-file ~/.aircontrol/tmux.conf` ✓，而那个文件不在 ✗
        //   ⇒ tmux 每次启动报错 ✓。这里补一刀 ✓（幂等 ✓，都好时什么都不做 ✓）。
        //   ⚠️ home 传的是 `InstanceHome.path()` ✓ —— **不是** `user.home` ✗：
        //     前者是"这个实例"的家 ✓（真实场景下就是 `~` ✓，测试里是临时目录 ✓✓）。
        runCatching { TmuxConfig.ensureApplied(InstanceHome.path()) }
            .onFailure { println("[daemon] tmux 配置自愈没成功（不影响会话）：$it") }
        val exists = tmuxRun("has-session", "-t", current).exitCode == 0
        if (!exists) {
            val code = tmuxRun("new-session", "-d", "-s", current).exitCode
            check(code == 0) { "failed to create tmux session '$current'" }
        }
        configureSession(current)
    }

    /**
     * 把一个会话配置成「给手机用」的样子。
     *
     * ## 为什么只动**会话级**选项
     *
     * AirControl 的会话和用户自己手建的 tmux 会话**共用同一个 tmux server**
     *（这是有意的：[listSessions] 要能列出他手建的 `work-1` 那些）。
     * 所以任何 `-g`（全局）或 server 级设置都会**波及他自己的会话** ——
     * 那不能偷偷改。下面这些全是 `set-option -t <会话>`，只影响这一个。
     *
     * ## 每一项为什么在
     *
     * - **`mouse on`**：手机上的滑动/点按要能落到 tmux 上。不设的话滚轮事件被
     *   pane 里的程序吃掉，**手机上就翻不了历史**。开了之后滚轮会命中 tmux 的
     *   `WheelUpPane`，由它进 copy-mode 滚动 —— 屏幕归 tmux 管，滚动也就归它管。
     * - **`status off`**：状态栏是 **tmux 的 UI**，而我们对用户暴露的概念是「会话」，
     *   tmux 只是实现细节（docs/scope-and-differentiation.md §4.1「去 SSH 化」）。
     *   不关的话手机终端底部会挂一条 `[aircontrol] 0:zsh`，概念直接泄漏到界面上。
     * - **`history-limit`**：**tmux 默认才 2000 行**，手机上往上翻两下就到底了。
     *   调大是纯收益（代价只是内存，几万行文本也就几 MB）。
     *   ⚠️ 它只对**之后新建的 pane** 生效，已存在的 pane 不会追溯变大 ——
     *   所以要在会话刚建出来时（[ensureSession] / [createSession]）就设。
     *
     * 这三条是**照着「Client客户端到底需要什么」挑的**：状态栏美化、分屏快捷键、
     * `mode-keys vi` 那些是给键盘准备的，手机上没有键盘，用不上。
     */
    private fun configureSession(name: String) {
        // 显式设，**不依赖用户自己的 tmux 全局配置** —— 他可能压根没配过。
        tmuxRun("set-option", "-t", name, "mouse", "on")
        tmuxRun("set-option", "-t", name, "status", "off")
        tmuxRun("set-option", "-t", name, "history-limit", HISTORY_LIMIT.toString())
    }

    /**
     * 给新会话起一个**好认的**名字。
     *
     * 从 `session-1` 开始往上找没用过的。为什么不用 tmux 自己的编号：
     * 它的编号是"当前最大索引 +1"，用户会看到 `251` 这种——**看得见但看不懂**。
     */
    private fun nextFreeName(): String {
        val used = listSessions().map { it.name }.toSet()
        var i = 1
        while ("session-$i" in used) i++
        return "session-$i"
    }

    /** 一个 tmux 会话。[windows] 是它下面的窗口数，[active] 表示当前挂接的是不是它。 */
    data class SessionSummary(
        val name: String,
        val windows: Int,
        val active: Boolean,
        /** tmux 给的创建时间（**Unix 秒 ✓**）。拿不到是 `0`（**"不知道" ⇒ 不记档 ✓**）。 */
        val createdSec: Long = 0L,
    )

    /**
     * 本机**所有** tmux 会话。
     *
     * 这是用户眼里的「会话」清单——包括不是本 daemon 建的那些
     * （用户自己 `tmux new -s work-1` 建的也在里面）。
     *
     * 用 `|` 分隔：会话名里可能有空格。
     */
    fun listSessions(): List<SessionSummary> {
        val result = tmuxRun(
            "list-sessions",
            // ⚠️ **带上创建时间** ✓（2026-09-28 加 ✓）：判断"这个会话值不值得记档"要靠它 ✓
            //（**tmux 自己就知道 ÷ 【比【我们【记【第一次【看到【的【时间【更【准 ✓**，
            //  而【重启 daemon ✗ 【也【不【会【丢 ✓）。
            "-F", "#{session_name}|#{session_windows}|#{session_created}",
        )
        // tmux 没在跑时 list-sessions 会非零退出——那不是错误，就是"一个会话都没有"
        if (result.exitCode != 0) return emptyList()
        return result.stdout.lines().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size < 2) return@mapNotNull null
            val name = parts[0].trim()
            if (name.isEmpty()) return@mapNotNull null
            SessionSummary(
                name = name,
                windows = parts[1].toIntOrNull() ?: 1,
                active = name == current,
                // 拿不到就是 0（**"不知道" ⇒ 不记档 ✓**，见 worthRemembering ✓）
                createdSec = parts.getOrNull(2)?.trim()?.toLongOrNull() ?: 0L,
            )
        }
    }

    /** 切到另一个会话。切完所有操作都打到新的上面。 */
    fun switchTo(name: String): Boolean {
        if (tmuxRun("has-session", "-t", name).exitCode != 0) return false
        current = name
        // 新会话同样要配好（理由见 configureSession）
        configureSession(name)
        return true
    }

    /**
     * 新建一个会话。
     *
     * [name] 为空时交给 tmux 自己起名（它会用递增的数字），然后我们把实际名字读回来——
     * 让用户先想名字是多余的负担。
     */
    fun createSession(name: String?, command: String? = null, cwd: String? = null): String? {
        if (!available) return null
        // 用户没给名字时**我们自己起一个好认的**，而不是甩给 tmux 编号。
        // tmux 的默认编号是"当前最大索引 +1"，实测新会话叫 `251`——
        // 用户看到这个完全不知道是什么。（**让用户先想名字是多余的负担，
        // 但甩一个 `251` 给他更糟**。）
        val picked = name?.takeIf { it.isNotBlank() } ?: nextFreeName()
        val args = tmuxArgs("new-session", "-d")
        args.addAll(listOf("-s", picked))
        // 目录：重开旧会话时必须回到**原来那个目录**，否则 CLI 读不到工程、
        // 等于开了个空壳（而且 CLI 的「接着上次」也是按目录找的）。
        if (!cwd.isNullOrBlank() && java.io.File(cwd).isDirectory) args.addAll(listOf("-c", cwd))
        if (!command.isNullOrBlank()) args.add(command)
        if (run(*args.toTypedArray()).exitCode != 0) return null
        configureSession(picked)
        return picked
    }

    /**
     * **结束一个会话** ✓（2026-10-01 加 ✓）。
     *
     * ⚠️ 为什么以前没有 ✗：会话一直是**Client客户端**那边在管 ✓
     *（它 attach 上去、断开就断开 ✓），**桌面窗口从来没列过会话** ✗ ⇒
     * 就没人需要"结束"这个动作 ✓。现在桌面窗口要能**管理**了 ✓
     *（见 `docs/roadmap.md` 第 280 条 ✓：「终端集成在Server服务端安装 ✓、进程共用 ✓、
     * **Server服务端只是管理** ✓」）⇒ 它是必须的那一个 ✓。
     *
     * ⚠️ **它是有破坏性的** ✗✓（那个会话里可能正跑着活儿 ✓）——
     * 所以调用方**必须先问一句** ✓，不能点了就杀 ✗（界面见 `AdminWindow` 那个确认框 ✓）。
     *
     * @return 真杀掉了才算 `true` ✓；会话本来就不在 / tmux 不可用都算 `false` ✓（**如实回报 ✓**）。
     */
    fun killSession(name: String): Boolean {
        if (name.isBlank()) return false
        if (tmuxRun("has-session", "-t", name).exitCode != 0) return false
        val ok = tmuxRun("kill-session", "-t", name).exitCode == 0
        // 杀掉的是"当前"那个 ⇒ 得把指针挪开 ✓，否则后面所有操作都打在一个不存在的会话上 ✗。
        // 挪到"还剩的第一个" ✓；一个都不剩就回到构造时那个默认名 ✓（下次 attach 会把它重新建出来 ✓）。
        if (ok && current == name) {
            current = listSessions().firstOrNull()?.name ?: DEFAULT_SESSION_NAME
        }
        return ok
    }

    /**
     * 列出一个窗口的信息：索引、名字、pane 里在跑什么、是不是当前窗口。
     * 用 `|` 当分隔符——窗口名里可能有空格。
     */
    data class WindowInfo(val index: Int, val name: String, val command: String, val active: Boolean)

    /**
     * 本会话下的全部窗口。
     *
     * 对用户的说法是「**会话**」（一个会话 = 一个在跑的智能体），
     * 「窗口」是实现细节——[docs/scope-and-differentiation.md] 要求去 SSH 化，
     * 界面不该暴露 tmux 的概念。
     */
    fun listWindows(): List<WindowInfo> {
        val result = tmuxRun(
            "list-windows", "-t", current,
            "-F", "#{window_index}|#{window_name}|#{pane_current_command}|#{window_active}",
        )
        if (result.exitCode != 0) return emptyList()
        return result.stdout.lines().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size < 4) return@mapNotNull null
            val index = parts[0].toIntOrNull() ?: return@mapNotNull null
            WindowInfo(index = index, name = parts[1], command = parts[2], active = parts[3] == "1")
        }
    }

    /**
     * 给 pane 里正在跑的程序发 Ctrl-C（`0x03`）。
     *
     * 切换智能体的第一步：**先请当前智能体退位**。由内核行规程翻成 SIGINT，
     * 我们不需要知道跑的是什么。
     */
    fun interruptForeground(): Boolean =
        tmuxRun("send-keys", "-t", current, "C-c").exitCode == 0

    /**
     * 在 pane 里敲一行命令（切换智能体的第二步：新智能体上朝）。
     * 与 [sendLine] 的区别是这里**不**默认补回车之外的语义，单纯注入一行。
     */
    fun typeLine(line: String): Boolean =
        tmuxRun("send-keys", "-t", current, "-l", line).exitCode == 0 &&
            tmuxRun("send-keys", "-t", current, "Enter").exitCode == 0

    /** 切到某个窗口——这就是「一机多智能体」的切换动作。 */
    fun selectWindow(index: Int): Boolean =
        tmuxRun("select-window", "-t", "$current:$index").exitCode == 0

    /** 「打开一个智能体」的结果。tmux 缺失要单独区分，好让上层报 E004 而不是「打开失败」。 */
    data class OpenResult(val ok: Boolean, val tmuxMissing: Boolean = false, val message: String = "")

    /**
     * **打开**一个智能体：新建一个窗口跑 [command]，成功后 tmux 会自动切到它。
     *
     * 与 [interruptForeground] + [typeLine] 那套「切换智能体」的区别是根本性的：
     * 切换智能体是**终止当前窗口里的东西再换成别的**（一次只能有一个智能体）；
     * 打开是**再开一个**，当前跑着的东西一点不碰——多个智能体可以同时活着。
     *
     * 工作目录取当前 pane 的，否则 CLI 会从 home 起，读不到工程。
     */
    fun openWindow(command: String): OpenResult {
        if (!available) {
            return OpenResult(ok = false, tmuxMissing = true, message = tmuxMissingReason)
        }
        val cwd = tmuxRun("display-message", "-p", "-t", current, "#{pane_current_path}")
            .takeIf { it.exitCode == 0 }
            ?.stdout?.trim()?.ifBlank { null }
        // 窗口名取命令名，会话清单里一眼能认出跑的是什么
        val name = command.substringAfterLast('/').substringBefore(' ')

        // ⚠️ **不能把命令直接交给 `new-window`。**
        //
        // 实测（同一条别名，两种发法）：
        //   A. `tmux new-window "airctl-xxx"`        → **别名不展开**，什么也没发生
        //   B. 先 `new-window`（不带命令）再 send-keys 发命令 + 回车 → ✅ 正常
        //
        // 原因：带了命令的 new-window 不走交互式 shell，**不读 `.zshrc`**，
        // 所以别名不存在。
        //
        // 而我们的「快速启动」**正是靠别名**——别名里带着 `--settings` 指向
        // 那个档案的配置。用 A 的话，用户点了半天，起来的还是个默认配置的 CLI。
        //
        // 所以必须先建窗口（拿到一个交互式 shell），再把命令**当键盘输入发进去**。
        val args = tmuxArgs("new-window", "-t", current, "-n", name)
        cwd?.let { args.addAll(listOf("-c", it)) }
        val result = run(*args.toTypedArray())
        if (result.exitCode == 0 && command.isNotBlank()) {
            // 给新窗口的 shell 一点启动时间（要读 .zshrc，别抢在它前面发）
            Thread.sleep(SHELL_READY_MS)
            typeLine(command)
        }
        return if (result.exitCode == 0) {
            OpenResult(ok = true)
        } else {
            OpenResult(ok = false, message = result.stderr.ifBlank { "exit ${result.exitCode}" })
        }
    }

    /**
     * 读一个会话「在跑什么、在哪个目录」——用来记档案。
     *
     * 拿不到就返回 null，**不猜**：宁可档案里空着，也不要写一个错的命令进去，
     * 那会让"重新打开"起一个用户没要求的东西。
     */
    fun describe(name: String): Pair<String?, String?> {
        fun field(f: String): String? =
            tmuxRun("display-message", "-p", "-t", name, f)
                .takeIf { it.exitCode == 0 }
                ?.stdout?.trim()?.ifBlank { null }
        return field("#{pane_current_command}") to field("#{pane_current_path}")
    }

    /** 全量画面（含 ANSI 颜色转义），直接喂给 xterm.js。 */
    fun captureScreen(): String {
        val result = tmuxRun("capture-pane", "-p", "-e", "-t", current)
        check(result.exitCode == 0) { "capture-pane failed: ${result.stderr}" }
        return result.stdout
    }

    /**
     * 当前 pane 里跑的是什么命令——用于接入层探测（ADR-8）。
     * 拿不到时返回 null，调用方按最保守的 L4 处理。
     */
    fun currentCommand(): String? {
        val result = tmuxRun("display-message", "-p", "-t", current, "#{pane_current_command}")
        return if (result.exitCode == 0) result.stdout.trim().ifEmpty { null } else null
    }

    /** 注入一行命令并回车；shell 元数据由 tmux 侧负责转义。 */
    fun sendLine(line: String) {
        // send-keys 的 -l 表示 literal，避免 tmux 解释按键名；换行单独发
        val code = tmuxRun("send-keys", "-t", current, "-l", line)
        check(code.exitCode == 0) { "send-keys failed: ${code.stderr}" }
        tmuxRun("send-keys", "-t", current, "Enter")
    }

    /**
     * 跑一条外部命令，**永远不抛**。
     *
     * ⚠️ `ProcessBuilder(...).start()` 在**可执行文件不存在时抛 `IOException`** ——
     * 最典型的就是"没装 tmux"。
     *
     * 这里踩过一个大坑：原来 try/catch 包在 `waitFor()` 上，
     * 而 `waitFor()` 抛的是 `InterruptedException` 不是 `IOException` ✗ ——
     * 那个 catch 是**死代码**，真正的异常从 `start()` 直接飞了出去。
     *
     * 后果很严重：没装 tmux 时 `listSessions()` 抛异常 → 推会话清单的协程中断
     * → **整条 WebSocket 断掉** → 手机上表现为**一直"重连中"** ✗
     * （实测复现：把 tmux 从 PATH 藏掉，连接就卡死；lefi 上也是同一个原因。）
     *
     * 现在统一兜住：命令跑不起来就当作「退出码 -1 + 一句原因」，
     * 让上层那些本来就有的 `exitCode != 0` 分支去处理 ——
     * **功能降级，而不是整条连接崩掉** ✓
     */
    private companion object {
        /**
         * 每个会话的回滚行数。
         *
         * tmux 默认 **2000** 行 —— 手机上往上翻两下就到底了，而"翻历史"正是
         * 小屏上最常用的动作之一。5 万行文本也就几 MB，纯收益。
         */
        const val HISTORY_LIMIT = 50_000

        /**
         * 新建窗口后等多久再发命令。
         *
         * 新窗口的 shell 要先读 `.zshrc` 才会认识我们的别名——抢在它前面
         * `send-keys` 的话，命令会在别名定义出来之前就被执行，报 command not found。
         * 实测这个值是够的；宁可多等一点，也不要让用户点了没反应。
         */
        const val SHELL_READY_MS = 400L

        /**
         * **默认那个会话名** ✓（2026-10-01 提出来 ✓）。
         *
         * ⚠️ 为什么要给它一个名字 ✗：它原来**只作为构造参数的默认值**出现 ✓ ——
         * 别处想用就只能**再抄一遍 `"aircontrol"`** ✗✓，抄错了没人拦 ✓。
         * `killSession` 要"把指针挪回默认那个" ✓（见那边 ✓），正好需要它 ✓。
         */
        const val DEFAULT_SESSION_NAME = "aircontrol"
    }

    private fun run(vararg cmd: String): ProcessResult {
        val proc = try {
            ProcessBuilder(*cmd).start()
        } catch (e: Exception) {
            // 命令不存在 / 没权限 / 系统限制 —— 都归到这里
            return ProcessResult(-1, "", e.message ?: e.toString())
        }
        val stdout = runCatching { proc.inputStream.bufferedReader().use { it.readText() } }.getOrDefault("")
        val stderr = runCatching { proc.errorStream.bufferedReader().use { it.readText() } }.getOrDefault("")
        val exitCode = try {
            proc.waitFor()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            -1
        }
        return ProcessResult(exitCode, stdout, stderr)
    }

    data class ProcessResult(val exitCode: Int, val stdout: String, val stderr: String)
}
