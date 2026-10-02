package dev.aircontrol.daemon.desktop

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Path

/**
 * 「服务进程在不在跑」—— 桌面Server服务端窗口整套逻辑的**地基**。
 *
 * ## 为什么需要一个文件来回答这个问题
 *
 * 用户要的语义是（原话）：
 * > 启动应用会检查是否有服务进程，有则只启动管理页面，关闭可以关闭服务进程也可以只关页面。
 *
 * 所以"有没有服务进程"必须**先能答对** ✓。答错的两种代价都很实在：
 *
 * | 答错 | 后果 |
 * |---|---|
 * | 明明在跑却说没跑 → 又起一个 ✗ | 两个进程抢同一个端口和状态目录 ✓，会话 / 配对 / tmux 全乱 ✓ |
 * | 明明没跑却说在跑 → 只开窗口 ✗ | 用户对着一个连不上的窗口 ✓，还不知道该干什么 ✓ |
 *
 * ## 只信 pid 是不够的（判据的核心在这）
 *
 * pid 会**被复用**，也会**留下陈迹**：`kill -9`、断电、任务管理器强杀 —— 文件都还在 ✓。
 * 所以判据是**两段**：**pid 还活着吗** + **那个端口真的在应答吗** ✓。
 * 两段都过才算"在跑" ✓；pid 活着但端口不应答 = **正在启动、或者卡住了** ✓
 *（返回 [Launch.ATTACH_WAIT]，让窗口去等一等而不是又起一个 ✗）。
 *
 * 文件是**一行、制表符分隔** ✓：人能 `cat` 着看 ✓，机器也好解 ✓，坏行一律当作"没有" ✓
 *（宁可不认，也不要拿半条记录去猜 ✓）。
 */
object ServiceStatus {

    /** 服务进程留在实例目录里的自述（[InstanceHome] 下 ✓）。 */
    data class PidRecord(val pid: Long, val port: Int, val startedAtMs: Long, val version: String)

    const val FILE_NAME: String = "service.pid"

    /** 一行文本 ✓（写文件用 ✓，同时保证单测能逐字比对 ✓）。 */
    fun render(r: PidRecord): String = listOf(r.pid, r.port, r.startedAtMs, r.version).joinToString("\t")

    /** 解一行 ✓；坏行 / 缺字段 / 越界一律 null ✓（当作"没有" ✓，别拿半条记录去猜 ✗）。 */
    fun parse(text: String): PidRecord? {
        val parts = text.trim().lines().firstOrNull()?.split('\t') ?: return null
        if (parts.size < 3) return null
        val pid = parts[0].trim().toLongOrNull() ?: return null
        val port = parts[1].trim().toIntOrNull() ?: return null
        // ⚠️⚠️ **`port == 0` 是合法的** ✗✓（2026-10-01 放宽，**踩过才改的** ✓）。
        //
        // ## 为什么 ✗
        //
        // 这个 `PidRecord` **不只服务进程在用** ✓ —— **Server服务端窗口**（`admin.pid` ✓）
        // 也用它记自己那个 pid ✓。**而窗口【压根没有端口** ✗**】** ✓（它是去 attach 服务那个 ✓）。
        //
        // **原来这里写的是 `port !in 1..65535 ⇒ return null`** ✗ ⇒
        // **窗口那条记录【整条解析不出来** ✗✓】 ⇒ `read` 得到 null ⇒
        // **"起新的先关旧的"那段代码【读不到旧 pid ⇒ 一个都没关** ✗✓】。
        //
        // ⚠️ **而它极难发现** ✗：**记录文件明明写出来了、内容看着也对** ✓，
        // **只是解析函数【不认** ✗**】** —— 我第一版就是这么白写的 ✓
        //（单元测试里我用 `port = 0` **正好把它照出来了** ✓，**而端到端那次仍漏了 6 个** ✗）。
        //
        // ## 放宽之后安全吗 ✓
        //
        // **安全** ✓ —— "服务在不在"这件事**不靠这个数** ✗：
        // [decide] / [shouldRefuseStart] 收的是**另外传进来的** `portAnswers: Boolean` ✓
        //（那是**真去连一下**问出来的 ✓）。`port == 0` 只是"这条记录不适用" ✓。
        if (pid <= 0 || port !in 0..65535) return null
        val started = parts[2].trim().toLongOrNull() ?: 0L
        return PidRecord(pid, port, started, parts.getOrNull(3)?.trim().orEmpty())
    }

    /** 启动Server服务端窗口时该做什么。 */
    enum class Launch {
        /** 已经在跑且端口应答 ✓ → 只开Server服务端窗口，连上去 ✓（**绝不起第二个** ✗）。 */
        ATTACH,

        /** pid 活着但端口不应答 ✓ → 连上去等它起来 ✓（别急着重启，可能只是慢 ✓）。 */
        ATTACH_WAIT,

        /** 没在跑（含陈旧记录 ✓）→ 起服务进程 ✓。 */
        START_SERVICE,
    }

    /**
     * 判据：**"端口上我们的服务在应答"是最硬的事实，记录只是缓存** ✓（2026-10-02 改 ✓）。
     *
     * ```
     * 我们的服务在应答    → ATTACH          ★ 排在最前（硬事实 ✓）
     * 记录都没有          → START_SERVICE
     * 记录在、pid 死了    → START_SERVICE
     * 否则（活着但没应答） → ATTACH_WAIT
     * ```
     *
     * ## ⚠️ 原顺序（记录 → pid → 端口）的漏洞 ✗✓
     *
     * `!pidAlive ⇒ START_SERVICE` **排在端口判断前面** ✗ ⇒「记录陈旧 × 端口上是**我们的**活服务」
     * ⇒ 判成"起一个" ✗ ⇒ 新起的绑不上端口、**退出前却把记录覆盖掉** ✗ ⇒ 记录指向已退出的进程
     * ⇒ 界面说"没在跑" ⇒ 用户再点 ⇒ 又起 ✗✗ ⇒ **「启动无数个 Server服务端」** ✓（用户点名的 ✓）。
     * 而那 4 个调用点当时写的是 `rec != null && alive && …` ✗ ⇒ **记录一陈旧，端口那一问压根没问** ✓。
     *
     * ## ⚠️ 为什么这个顺序现在才敢改（关键 ✓）
     *
     * 第三个参数**不再是裸 TCP 探测的结果**了 ✗ —— 它是 [ourServiceAnswers] ✓：要一个**本地令牌**
     *（`<home>/local-token` ✓），**别人的程序答不出** ✓。所以：
     * · 端口上是**我们的**服务 ⇒ ATTACH ✓（不再重复起 ✓）
     * · 端口上是**别人的**程序 ⇒ 第三个参数是 false ⇒ 仍走 START_SERVICE ✓
     *   —— `ServiceStatusTest` 里那条**刻意的**用例（"别人的程序占了 8080，也不该粘上去" ✓）
     *   **意图一字未改** ✓，只是它的输入在新语义下就是 false ✓（用例已跟着改 ✓）。
     * ⚠️ 谁要是把这个参数换回**裸 TCP** ✗ ⇒ 等于让界面去连别人的程序 ✗ —— **别这么干** ✗。
     */
    fun decide(existing: PidRecord?, pidAlive: Boolean, ourService: Boolean): Launch = when {
        ourService -> Launch.ATTACH
        existing == null -> Launch.START_SERVICE
        !pidAlive -> Launch.START_SERVICE
        else -> Launch.ATTACH_WAIT
    }

    /**
     * 端口上那个**是不是"我们的"服务** ✓✓ —— 这是上面那条漏洞的解药 ✓（2026-10-02 加 ✓）。
     *
     * ## 为什么不能只看"端口有人应答" ✗
     *
     * [decide] 的第三个参数是**裸 TCP 连接**的结果 ✓ ⇒ 别人的程序占了那个端口时它**照样 true** ✗
     * ⇒ 所以"把端口判断提到最前面"是**错的修法** ✗（界面会去连一个不是我们的东西 ✗）——
     * `ServiceStatusTest` 里那条**刻意的**用例说的正是这件事 ✓（别把它改掉 ✗）。
     *
     * ## 怎么认出自己 ✓（用仓里现成的通道 ✓，别自己写 HTTP ✗）
     *
     * `/local/code`（见 `LocalCode` ✓）：**只认本机** ✓ ＋ 要一个**本地令牌**
     *（Server服务端启动时写在 `<home>/local-token` ✓）✓，而且**不做外网查询** ✓ ——
     * 这正是当初把 `/update` 换掉的原因 ✓。
     * ⇒ 别人的程序**答不出**这个带令牌的请求 ✓✓ ⇒ 它才是能拿来当判据的"在跑" ✓。
     *
     * ## 拿它干什么（**下一步才接线** ✗，别急着改 [decide] 的顺序 ✗）
     *
     * 把 [decide] 的第三个数换成它 ✓，顺序才能安全地改成"**确认是我们的 ⇒ ATTACH**" ✓：
     * 那时"记录陈旧 × 端口上是我们的活服务"⇒ ATTACH ✓（不再重复起 ✗），
     * 而"端口上是别人的程序"⇒ 仍走 START_SERVICE ✓（那条刻意的用例照样过 ✓）。
     * ⚠️ 还有两处要一起改 ✓：`writeIfFree`（**自己的服务在应答时不许覆盖记录** ✗）
     * 和记录里的**真端口** ✓（`adf55af6` 已经踩过"写 0 ⇒ 整条解析不出来" ✗）。
     *
     * ⚠️ 代价（如实记 ✓）：它比裸 TCP 慢 ✗（`LocalCode.call` 连接/读取超时 1.5s/2.5s ✓）⇒
     * **只在决定"要不要起服务"那一步调** ✓，别放进界面每秒刷新的那条路 ✗。
     * ⚠️ 读不到令牌（服务从没起来过 ✓）⇒ **false** ✓：那本来也说明"没有我们的服务在跑" ✓。
     */
    fun ourServiceAnswers(port: Int, home: Path): Boolean {
        val token = LocalCode.readToken(home) ?: return false
        return LocalCode.call(port, token, "status").isSuccess
    }

    /** 关闭窗口时的三个去处 ✓（[CANCEL] 不在这里 —— 取消不产生动作 ✓）。 */
    enum class CloseAction { QUIT_SERVICE, CLOSE_WINDOW_ONLY }

    /**
     * 关闭时到底做什么 ✓。
     *
     * - 这次选了 → 用这次的 ✓（并且记住与否由调用方决定 ✓）
     * - 没选（比如直接点 X ✓）但**记住过** → 用记住的 ✓（不再打扰 ✓）
     * - 都没有 → **null = 必须问** ✓（"很多应用都这样"的那一问 ✓）
     */
    fun decideClose(remembered: CloseAction?, justChosen: CloseAction? = null): CloseAction? =
        justChosen ?: remembered

    // ── 「记住我的选择」 ─────────────────────────────────────────────────────
    //
    // 用户要的关闭语义是**三选一** ✓；而"很多应用都这样"的那一半，是**记住之后别再问** ✓。
    // 存成一行小文件（`close-action` ✓）而不是塞进别的配置 ✗ —— 它只管这一件事 ✓，坏了也只坏这一件 ✓。

    const val CLOSE_FILE_NAME: String = "close-action"

    fun renderClose(action: CloseAction): String = when (action) {
        CloseAction.QUIT_SERVICE -> "quit-service"
        CloseAction.CLOSE_WINDOW_ONLY -> "close-window"
    }

    fun parseClose(text: String): CloseAction? = when (text.trim()) {
        "quit-service" -> CloseAction.QUIT_SERVICE
        "close-window" -> CloseAction.CLOSE_WINDOW_ONLY
        else -> null          // 认不出来就当作"没记住" ✓ —— 重新问一次比乱猜好 ✓
    }

    fun readRememberedClose(file: File): CloseAction? =
        runCatching { if (file.isFile) parseClose(file.readText()) else null }.getOrNull()

    fun writeRememberedClose(file: File, action: CloseAction) {
        file.parentFile?.mkdirs()
        file.writeText(renderClose(action) + "\n")
    }

    // ── 文件与探测：薄薄一层，判据都在上面 ✓ ────────────────────────────────

    fun read(file: File): PidRecord? =
        runCatching { if (file.isFile) parse(file.readText()) else null }.getOrNull()

    fun write(file: File, record: PidRecord) {
        file.parentFile?.mkdirs()
        file.writeText(render(record))
    }

    /**
     * **要不要因为这个 home 里已经有活实例，而拒绝启动** ✓。
     *
     * 直接把 [decide] 的结论翻过来用 —— **只有一份判断** ✓，不要在这里再写一遍"什么算在跑" ✗
     *（两处判断迟早会分叉 ✓，而这种分叉的表现就是"Server服务端窗口说没在跑、其实在跑" ✗）。
     */
    fun shouldRefuseStart(existing: PidRecord?, pidAlive: Boolean, ourService: Boolean): Boolean =
        decide(existing, pidAlive, ourService) != Launch.START_SERVICE

    /**
     * 写自己的记录 —— **但绝不覆盖一个还活着的实例的记录** ✓✓。
     *
     * ## 这条是踩出来的（2026-09-24 真机 ✓）
     *
     * 原来的写法是无条件 [write] ✓。实测：第二个实例（同 home 同端口 ✓）先把自己的 pid 写进去 ✗
     * → 覆盖掉第一个的记录 → 随后绑定端口失败 → 退出时按"清自己的"把它删掉 ✓
     * → 结果**第一个还在监听，记录却没了** ✗✓，`daemon status` 会说"没在跑" ✗。
     * 而Server服务端窗口正是拿这句话决定"要不要起服务"的 ✓ —— 于是它会去起第二个 ✗。
     *
     * @return true = 写成功 ✓；false = **这里有活实例，拒绝覆盖** ✓（调用方应当据此拒绝启动 ✓）。
     */
    fun writeIfFree(
        file: File,
        record: PidRecord,
        alive: (PidRecord) -> Boolean = ::pidAlive,
        // ⚠️ **名字和含义都换了** ✓（2026-10-02 ✓）：问的是「**端口上是不是我们的服务**」✓。
        //   原来那个 `portAnswers` 是**裸 TCP** ✗ ⇒ 它分不出"我们的服务"和"别人的程序" ✗
        //   ⇒ 别人的程序占了端口时，会把一次**合法启动**也挡掉 ✗（反过来那种糟法见 [decide] 的注释 ✓）。
        //   默认值就地取 home ✓（默认参数可以引用前面的参数 ✓）⇒ 调用方不传也是对的 ✓。
        ourService: (Int) -> Boolean = { p -> ourServiceAnswers(p, file.parentFile.toPath()) },
    ): Boolean {
        val existing = read(file)
        if (existing != null && existing.pid != record.pid &&
            shouldRefuseStart(existing, alive(existing), ourService(existing.port))
        ) {
            return false
        }
        write(file, record)
        return true
    }

    /**
     * 退出时清掉自己的记录 ✓ —— **但只清自己的** ✗：
     * 先起的进程退出时，不该把**后起那个**的记录删掉 ✓（否则Server服务端窗口会以为"没在跑" ✗）。
     */
    fun clearIfOurs(file: File, pid: Long): Boolean {
        val mine = read(file)?.pid == pid
        return if (mine) runCatching { file.delete() }.getOrDefault(false) else false
    }

    /**
     * 这条记录**现在还算数**吗 ✓✓ —— 两问都要过：**pid 活着** ✓ ＋ **它确实是记录里那个进程** ✓。
     *
     * ## 为什么要问第二句（2026-09-29 真机逮到 ✓，是在 Windows 上跑「一起退出服务进程」时暴露的 ✓）
     *
     * `pidAlive(pid)` 只回答了"**有这么个进程**" ✓ —— 而 pid 是**会被系统复用**的 ✗。
     * 平时这没事 ✓（记录写完就被 `clearIfOurs` 删掉 ✓），但有两条路会**留下陈旧记录** ✗：
     *
     * * **硬杀** ✗：`kill -9` / 任务管理器 / 断电 ✓ —— 退出钩子跑不到 ✓，文件留下了 ✓；
     * * ⭐ **Windows 上 `ProcessHandle.destroy()` 本身就是硬杀** ✗✓（实测 ✓）：
     *   Windows 没有 `SIGTERM` ✓，Java 的 `destroy()` 落到 `TerminateProcess` ✓
     *   ⇒ `Main` 里那个 `addShutdownHook { clearIfOurs(...) }` **一行都不会跑** ✓
     *   ⇒ Server服务端每点一次「一起退出服务进程」就留一份陈旧记录 ✓（macOS/Linux 上没这问题 ✓）。
     *
     * 而陈旧的 pid 一旦被**别的程序**领走 ✓，只问第一句就会答"在跑" ✗ ⇒
     * [decide] 给出 `ATTACH_WAIT` ✓ ⇒ Server服务端窗口**不起服务** ✓、`Main` 还会 `exitProcess(3)` **拒绝启动** ✓
     * ⇒ 用户双击之后**屏幕上什么都没有** ✗✓ —— 正是这个项目最怕的那种"双击没反应" ✓。
     *
     * ## 怎么识破：记录里有 `startedAtMs` ✓，进程自己也知道自己什么时候起的 ✓
     *
     * 两个时刻**必须对得上** ✓（记录是进程起来之后马上写的 ✓，所以差值是秒级 ✓）。
     * 差得远 ⇒ 这个 pid 上挂的是**另一个进程** ✓。
     *
     * ⚠️ 拿不到信息时**不猜** ✓（老记录没填 `startedAtMs` ✓、或系统不给启动时刻 ✓）⇒
     * 退回今天的行为（当作还是我们的 ✓）—— 宁可维持现状，也不要凭猜把一个真在跑的服务判死 ✗。
     */
    fun pidAlive(rec: PidRecord?): Boolean {
        if (rec == null || !pidAliveRaw(rec.pid)) return false
        if (rec.startedAtMs <= 0L) return true          // 老记录没这个字段 ⇒ 不猜 ✓
        val real = runCatching {
            ProcessHandle.of(rec.pid).map { it.info().startInstant().orElse(null) }.orElse(null)
        }.getOrNull() ?: return true                    // 系统不给 ⇒ 不猜 ✓
        return kotlin.math.abs(real.toEpochMilli() - rec.startedAtMs) <= PID_REUSE_SLACK_MS
    }

    /** `startedAtMs` 与"进程真实启动时刻"允许差多少 ✓ —— 记录是起来之后马上写的 ✓，60 秒足够宽 ✓。 */
    const val PID_REUSE_SLACK_MS: Long = 60_000

    /**
     * **这个 pid 上有活进程吗** ✓ —— 只是 [pidAlive] 的前半句 ✓。
     *
     * ⚠️ 特意**不公开** ✗：外面只问"pid 活着吗"就会踩上面那个 pid 复用的坑 ✓
     * （实测就是这么踩的 ✓）。要用就用 [pidAlive] ✓，编译器替你记住这一条 ✓。
     */
    private fun pidAliveRaw(pid: Long): Boolean =
        pid > 0 && runCatching { ProcessHandle.of(pid).map { it.isAlive }.orElse(false) }.getOrDefault(false)

    /**
     * 端口真的在应答吗 ✓ —— 打我们自己的 `/update`（它不需要认证 ✓，回一小段 JSON ✓）。
     *
     * 用**短超时** ✓：这是启动路径上的探测 ✓，卡住会让窗口迟迟不出来 ✓；
     * 卡住 = 不应答 ✓（保守：宁可多起一次服务，也别让用户对着空窗口等 ✓）。
     */
    fun portAnswers(port: Int, timeoutMs: Int = 800): Boolean = runCatching {
        // ⚠️⚠️ **只做 TCP 连接，不打 `/update`** ✗✓（2026-09-28 改）：
        //   原来探的是 `http://127.0.0.1:$port/update` 且要求 2xx ✗ ——
        //   而那个端点**会去做外网查询**（它的响应里带着 `"source":"gitee"` ✓）
        //   ⇒ 网络一慢就超过这 800ms ✗ ⇒ **一个健康的Server服务端被判成"端口还没应答（正在启动 / 卡住）"** ✗✓
        //   （实测撞到：daemon 明明在服务、app 也连着，`status` 却说"卡住" ✗ ——
        //    而人看到"卡住"会去重启它，那才是真的把好好的服务弄断 ✓）。
        //   ⭐ 而这个函数问的问题本来就是"**端口答不答**" ✓ ⇒ 一次 TCP 连接就够，
        //     快、确定、不依赖Client客户端业务逻辑 ✓。
        java.net.Socket().use { sock ->
            sock.connect(java.net.InetSocketAddress("127.0.0.1", port), timeoutMs)
            true
        }
    }.getOrDefault(false)
}
