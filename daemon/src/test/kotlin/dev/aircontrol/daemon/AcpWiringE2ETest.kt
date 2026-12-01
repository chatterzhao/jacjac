package dev.aircontrol.daemon


import dev.aircontrol.daemon.desktop.DesktopAdmin
import dev.aircontrol.daemon.JavaExecutable
import dev.aircontrol.app.protocol.AcpEvent
import dev.aircontrol.app.protocol.AcpHistory
import dev.aircontrol.app.protocol.AcpState
import dev.aircontrol.app.protocol.AcpTurnDone
import dev.aircontrol.app.protocol.HostRuntimes
import dev.aircontrol.app.protocol.HostRuntimesRefresh
import dev.aircontrol.app.protocol.Pong
import dev.aircontrol.app.protocol.HostTasks
import dev.aircontrol.app.protocol.TaskApprove
import dev.aircontrol.app.protocol.TaskAttach
import dev.aircontrol.app.protocol.TaskCancel
import dev.aircontrol.app.protocol.TaskNew
import dev.aircontrol.app.protocol.TaskPrompt
import dev.aircontrol.app.protocol.AirMessage
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.Agents
import dev.aircontrol.app.protocol.Error
import dev.aircontrol.client.session.AirSession
import dev.aircontrol.daemon.integration.AgentProvider
import dev.aircontrol.daemon.integration.AgentSpec
import dev.aircontrol.daemon.agent.HostTaskService
import dev.aircontrol.daemon.agent.RuntimeHealth
import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.server.engine.ApplicationEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * **结构化（ACP）会话走真实链路**的验收：真 `DaemonServer` + 真 WS + 真 `AirSession`。
 *
 * ## 为什么必须有一条 E2E
 *
 * `AcpClient` / `AcpSession` 的单元测试证明"逻辑对"，但**证明不了接线对**：
 * 消息有没有真的发出、字段有没有丢在路上、审批有没有穿到 `ApprovalBroker`、
 * 手机收不收得到 —— 这些只有在真的 WS 上跑一遍才算数。
 *
 * ## 两个让它不飘的做法
 *
 * 1. **从 connect 之前就开始收消息。** `AirSession.messages` 是**没有 replay** 的
 *    SharedFlow —— 晚一步订阅，那一条就是**永久丢失**，而表现是"等超时"，
 *    看起来像功能坏了。所以统一个收集器，断言只在**已经收到的**里面找。
 * 2. **用假 agent，不用真 CLI。** 通过可注入的 [AgentProvider] 把
 *    "java + 假 agent 类"当成一个智能体。真 CLI（gemini 要登录、opencode 版本会变）
 *    不能作为**每次构建都要过**的依据，它们只做带外的冒烟证据
 *    （见 `AcpSessionTest` 的 `AIRCONTROL_LIVE_AGENT`）。
 */
class AcpWiringE2ETest {

    private val testGate = TestGate()
    private var engine: ApplicationEngine? = null

    /** 临时目录：绝不让测试碰到用户真实的 `~/.aircontrol`。 */
    private val sandbox: File = Files.createTempDirectory("acp-e2e").toFile().apply { deleteOnExit() }

    /**
     * [noImage] = 让假 agent **自己报** `promptCapabilities.image = false` ✓
     *（靠环境变量 ✓ —— 这也正是 `AgentSpec.env` 那个字段存在的理由之一 ✓）。
     */
    private fun fakeAgentSpec(noImage: Boolean = false, promptFile: File? = null): AgentSpec = AgentSpec(
        command = JavaExecutable.path(),
        label = "假 ACP agent",
        acpArgs = listOf(
            "-cp", System.getProperty("java.class.path"),
            "dev.aircontrol.daemon.FakeAcpAgent",
        ),
        promptImage = true,
        promptAudio = false,
        evidence = "测试用的假 agent（E2E 不依赖本机装了什么 AI CLI）",
        env = buildMap {
            if (noImage) put("FAKE_ACP_NO_IMAGE", "1")
            promptFile?.let { put("FAKE_ACP_PROMPT_FILE", it.absolutePath) }
        },
    )

    private fun startDaemon(
        spec: AgentSpec = fakeAgentSpec(),
        taskSpec: (String) -> AgentSpec? = { if (it == "opencode") spec else null },
        probe: (String) -> RuntimeHealth? = { if (it == "opencode") RuntimeHealth.OK else null },
    ): Int {
        // 顺手清扫上一次跑测试留下的残留（不引入新的 before 注解 —— 这个仓库的测试
        // 只用 @AfterTest；而 startDaemon 是每个用例都必经的地方）
        sweepStaleAcpSessions()
        // ⚠️⚠️ **实例状态目录也必须隔离** ✗✓（2026-09-30 修 —— 这是**真踩到**的 ✓✓）
        //
        // 下面那几个都老老实实传了 `sandbox` ✓（registry ✓ / devices ✓ / perm ✓），
        // **唯独 ACP 会话存储漏了** ✗ —— 它走 `InstanceHome.path()` ✓
        //（`Main.kt` 里 `AcpSessionStore(InstanceHome.path())` ✓），
        // 而 `InstanceHome` 默认是 **`~/.aircontrol`** ✓ ⇒ 于是：
        //
        //   ① **污染用户真实状态** ✗✗：那个文件里被写进了 `sess-fake-1`（假 agent 的会话 id ✓）
        //      —— 实测在用户家目录里抓到过 ✓。本文件开头那句
        //      "临时目录：绝不让测试碰到用户真实的 `~/.aircontrol`" ✓ 当时**并没有做到** ✗。
        //   ② **下一次跑测试必红** ✗✓：Server服务端启动时读到那个假 id ✓ → 拿它去 `session/load` ✓
        //      → 假 agent 不认 ✓ → **等满 60 秒超时** ✗ → 才"退回新开" ✓
        //      ⇒ 正好撞死用例自己那个 60 秒的 `awaitIn` ⇒ **4 条 ACP 用例整整齐齐全红** ✓✓
        //      （实测日志：`[acp] session/load 没成（sess-fake-1）：等待 session/load 响应超时（60000ms）` ✓）。
        //
        // ⇒ `InstanceHome.set` 的注释写着"**必须在构造任何会落盘的东西之前调用**" ✓ ——
        //   这里就是那个位置 ✓（在 `DaemonServer(...)` 之前 ✓）。
        dev.aircontrol.daemon.InstanceHome.set(sandbox.toPath())
        val e = DaemonServer(
            port = 0,
            pin = PinCode(fixed = PIN),
            gate = testGate.gate,
            tmux = TmuxSession(tmuxSessionName),
            registry = SessionRegistry(File(sandbox, "sessions.tsv")),
            // 只认这一个"智能体"：命令就是我们自己的 java
            agentProvider = AgentProvider(listOf(spec)),
            // 别落到用户真实档案里
            devices = DeviceTokens(File(sandbox, "devices.tsv")),
            perm = PermCode(sandbox.toPath()),
            hostTasks = HostTaskService(probe = probe),
            taskSpecForRuntime = taskSpec,
        ).start(wait = false)
        engine = e
        return kotlinx.coroutines.runBlocking { e.resolvedConnectors().first().port }
    }

    /**
     * **JVM 退出时把窗口收了** ✓（`@AfterTest` 兜不住的那些情况 ✓）。
     *
     * ⚠️ 为什么不能用 `sandbox.deleteOnExit()` 顶替 ✗：
     * 那只删**目录** ✓，而**窗口是个独立进程** ✗ —— 目录没了它照样活着 ✓。
     *
     * ⚠️ 为什么不用"扫进程表找 `--home <sandbox>`" ✗：
     * 平台相关 ✓、而且**认错了会杀错人** ✗。本仓已经有 pid 记录那一套 ✓
     * （`<home>/admin.pid` ✓，连 pid 复用都堵好了 ✓）⇒ **读它就行** ✓。
     */
    private val adminReaper: Thread = Thread {
        runCatching { DesktopAdmin.killPreviousAdmin(sandboxHome) }
    }.also { it.isDaemon = true }

    private val sandboxHome: java.nio.file.Path get() = sandbox.toPath()

    init {
        Runtime.getRuntime().addShutdownHook(adminReaper)
    }

    @AfterTest
    fun tearDown() {
        runCatching { engine?.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS) }
        testGate.stop()
        // ⚠️ **这里原来漏了杀 tmux 会话** —— 而这个类的会话名是
        // `aircontrol-acp-e2e-<本次测试 JVM 的 pid>`：**每次跑测试都是新名字**，
        // 所以漏掉的那一个**永远没人清**。实测攒了 13 个残留会话（15:20 到 20:39）。
        // 别的测试类都杀了，只有这个类没杀。
        killSession(tmuxSessionName)
        // ⚠️⚠️ **窗口也要收** ✗✓（2026-10-01 加，用户点名 ✓）。
        //
        // ## 怎么漏的 ✗
        //
        // 用户原话 ✓：
        // > **「你看看现在有启动了很多个，按正常逻辑，启动新的应该自动关闭旧的调试进程对吧，
        // >   不然电脑资源很快耗尽」**
        //
        // **实测数出来 3 个** ✗✓：
        // ```
        // MainKt admin --home /Users/…/.aircontrol                        ← 用户自己那个 ✓
        // MainKt admin --home /var/folders/…/acp-e2e11853295409093949075  ← 本类留的 ✗
        // MainKt admin --home /var/folders/…/acp-e2e1405991633117595337   ← 本类留的 ✗
        // ```
        //
        // **路径** ✓：本条用例让守护去问"要不要同意这台设备"✓ ⇒ 配对门发现**没有窗口** ✓
        // ⇒ 自己调 [dev.aircontrol.daemon.desktop.DesktopAdmin.startAdmin] 拉一个 ✗
        // ⇒ **而它是独立进程** ✓（那是**故意的** ✓：关窗口 = 停服务那条铁律 ✓）
        // ⇒ **测试跑完【谁都不管它** ✗✓】，**每个都吃一份 JVM 的内存** ✗。
        //
        // ## 两道保险 ✓（和上面 tmux 那条**同思路** ✓）
        //
        // ① 这里（`@AfterTest`）正常收 ✓；
        // ② [adminReaper] —— **JVM 兜底** ✓：这个类自己的注释就写着
        //    「`--rerun-tasks`／中断／CI 超时下 `@AfterTest` 根本不会执行」✓，
        //    **窗口和 tmux 会话是同一个处境** ✓ ⇒ 用**同一个办法**兜 ✓。
        DesktopAdmin.killPreviousAdmin(sandboxHome)
    }



    private val tmuxSessionName = "aircontrol-acp-e2e-${ProcessHandle.current().pid()}"

    /**
     * 清扫**上一次跑测试留下的**残留会话。
     *
     * ## 为什么需要它（光靠 `@AfterTest` 不够）
     *
     * 会话名里带着"那一次跑测试的 JVM pid"。如果那个 JVM 是被**硬杀**的
     *（`--rerun-tasks`、中断、CI 超时），`@AfterTest` 根本不会执行 —— 于是
     * 每跑一轮就多留一个，实测攒到过 13 个。
     *
     * ## 为什么按 pid 判断死活（而不是一律清掉）
     *
     * 一律清 `aircontrol-acp-e2e-*` 会**误杀正在跑的并发测试**。
     * 名字里既然有 pid，那就查它还在不在 —— 只有**确认已死**的才清。
     */
    private fun sweepStaleAcpSessions() {
        val ourPid = ProcessHandle.current().pid()
        val names = runCatching {
            ProcessBuilder(TestTmux.args("ls", "-F", "#{session_name}")).start()
                .inputStream.bufferedReader().readLines()
        }.getOrDefault(emptyList())

        names.filter { it.startsWith("aircontrol-acp-e2e-") }.forEach { name ->
            val pid = name.removePrefix("aircontrol-acp-e2e-").toLongOrNull() ?: return@forEach
            if (pid == ourPid) return@forEach
            if (ProcessHandle.of(pid).isPresent) return@forEach   // 还活着：那是别的并发跑，别动
            killSession(name)
        }
    }

    private fun killSession(name: String) {
        runCatching { TestTmux.run("kill-session", "-t", name) }
    }

    private companion object {
        const val PIN = "135790"
        const val DEVICE_ID = "e2e-acp-device"
        const val TIMEOUT_MS = 60_000L
        /**
         * 宽限期必须**够长**（见 DaemonE2ETest 里同一段说明）：
         * 还在 `delay` 里的推送协程会在 Netty 执行器**已经终止之后**才 resume，
         * 抛出的 `RejectedExecutionException` 是未捕获异常，会算到**下一条
         * 毫不相干的用例**头上。
         */
        const val STOP_GRACE_MS = 1_000L
        const val STOP_TIMEOUT_MS = 5_000L

        /** 假探测：**每个**运行时卡这么久，5 个合计 [PROBE_TOTAL_MS]（真探测上限是 3 秒/个）。 */
        const val PROBE_EACH_MS = 400L
        const val PROBE_TOTAL_MS = PROBE_EACH_MS * 5

        /**
         * 心跳预算 ✓：收帧循环没被探测占住时，Pong 是毫秒级；
         * 被占住时至少要等满 [PROBE_TOTAL_MS]（2 秒）。
         * 取 1 秒 —— 比正常值宽两个数量级，又明确短于"被卡住"的下限 ✓。
         */
        const val PONG_BUDGET_MS = 1_000L
    }

    /**
     * 起 daemon、连上、**先挂收集器再 connect**，然后跑 [block]。
     * [seen] 是这一条连接上收到的**全部**消息。
     */
    private fun runWithSession(
        spec: AgentSpec = fakeAgentSpec(),
        probe: (String) -> RuntimeHealth? = { if (it == "opencode") RuntimeHealth.OK else null },
        block: suspend CoroutineScope.(AirSession, CopyOnWriteArrayList<AirMessage>) -> Unit,
    ) = runBlocking {
        val port = startDaemon(spec, probe = probe)
        val session = AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
        val seen = CopyOnWriteArrayList<AirMessage>()
        // ⚠️ 必须切到**真实**调度器。`runTest` 用的是虚拟时钟，
        // `connect()` 内部的 `withTimeout(10_000)` 会在虚拟时间里**立刻到期** ——
        // 表现是"握手超时"，而实际上一次都没等。
        withContext(Dispatchers.Default) {
            val collector = launch { session.messages.collect { seen.add(it) } }
            try {
                // 先把订阅挂上，再握手 —— 否则握手期间推来的帧会丢
                delay(100)
                session.connect()
                block(this, session, seen)
            } finally {
                collector.cancelAndJoin()
                runCatching { session.close() }
                // 停引擎**之前**先让在途的推送协程落定。否则它们会在 Netty 执行器
                // 已经终止之后才 resume，抛出 `RejectedExecutionException` ——
                // 那是未捕获异常，会算到**下一条用例**头上。
                delay(300)
            }
        }
    }

    /**
     * 等 [seen] 里出现满足条件的消息；超时**失败**并报告**已经收到了什么**。
     *
     * 报告"收到了什么"很关键：这条测试最常见的失败原因是"消息根本没发"还是
     * "发的是别的形状"，没有这份清单就得靠猜。
     */
    private suspend fun <T : AirMessage> awaitIn(
        seen: List<AirMessage>,
        what: String,
        timeoutMs: Long = TIMEOUT_MS,
        pick: (AirMessage) -> T?,
    ): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            seen.firstNotNullOfOrNull(pick)?.let { return it }
            delay(50)
        }
        throw AssertionError(
            "等不到：$what（等了 ${timeoutMs}ms）。已经收到的：${seen.map { it::class.simpleName }}",
        )
    }

    @Test
    fun `AHP 快照 刷新 与新建任务走真实 WS`() = runWithSession { session, seen ->
        val runtimes = awaitIn(seen, "HostRuntimes") { it as? HostRuntimes }
        assertEquals("ok", runtimes.items.first { it.id == "opencode" }.health)
        awaitIn(seen, "HostTasks") { it as? HostTasks }

        seen.clear()
        session.sendFrame(HostRuntimesRefresh)
        val refreshed = awaitIn(seen, "刷新后的 HostRuntimes") { it as? HostRuntimes }
        assertEquals(5, refreshed.items.size)

        session.sendFrame(TaskNew("修键盘", "mac-air", "opencode", null))
        val tasks = awaitIn(seen, "新建后的 HostTasks") { frame ->
            (frame as? HostTasks)?.takeIf { it.items.isNotEmpty() }
        }
        val task = tasks.items.single()
        assertEquals("idle", task.state)
        assertEquals(0, task.attempts)

        session.sendFrame(TaskNew("坏任务", "mac-air", "qwen-code", null))
        val error = awaitIn(seen, "不可用运行时错误") { it as? Error }
        assertEquals("E_TASK_INVALID", error.code)
        assertTrue(error.message.contains("没装"))
    }

    /**
     * **探测运行时期间，同一条连接上的其它帧必须照常走** ✓（2026-12-01 加 ✓）。
     *
     * ## 它钉的是哪个缺陷
     *
     * `HostRuntimesRefresh` / `TaskNew` 都要真的起进程问版本（每个上限 3 秒 ✓）。
     * 曾经这两条**直接在收帧循环里同步做** ✗ ⇒ 5 个运行时 = 最长 15 秒不收帧 ✗，
     * 同一连接上的心跳、按键、审批、屏幕输入全排队 ⇒ 手机上就是"点了没反应" ✓。
     *
     * ## 判据为什么是"心跳延迟"
     *
     * 心跳和刷新走**同一条连接的收帧循环** ✓ —— 循环被占住，Pong 只能排队 ✓。
     * 所以"Pong 多快回来"就是"循环有没有被占住"的直接读数 ✓，不需要看日志猜 ✓。
     *
     * ⚠️ **反方向也验了** ：回包之后立刻断言"目录帧还没到" ✓ ——
     * 否则一条**同步**实现也会通过（它先等 2 秒，再依次回两个帧，测试若只看
     * "最后都收到了"就永远是绿的 ✗）。
     */
    @Test
    fun `探测运行时期间同一条连接的心跳照常回`() = runWithSession(probe = slowProbe()) { session, seen ->
        awaitIn(seen, "首帧 HostRuntimes") { it as? HostRuntimes }

        // ── 刷新 ──
        seen.clear()
        session.sendFrame(HostRuntimesRefresh)
        val refreshMs = pongLatency(session, seen)
        assertTrue(refreshMs < PONG_BUDGET_MS, "刷新期间心跳用了 ${refreshMs}ms（预算 ${PONG_BUDGET_MS}ms）")
        assertTrue(seen.none { it is HostRuntimes }, "心跳都回了，目录帧却也到了 —— 说明探测其实已经做完，判据不成立")
        awaitIn(seen, "刷新完成后的 HostRuntimes", timeoutMs = PROBE_TOTAL_MS * 3) { it as? HostRuntimes }

        // ── 新建任务（它也要探一次）──
        seen.clear()
        session.sendFrame(TaskNew("慢探测", "mac-air", "opencode", null))
        val newTaskMs = pongLatency(session, seen)
        assertTrue(newTaskMs < PONG_BUDGET_MS, "新建任务期间心跳用了 ${newTaskMs}ms（预算 ${PONG_BUDGET_MS}ms）")
        assertTrue(seen.none { it is HostTasks }, "心跳都回了，任务快照却也到了 —— 判据不成立")
        awaitIn(seen, "新建后的 HostTasks", timeoutMs = PROBE_TOTAL_MS * 3) { it as? HostTasks }
    }

    /** 发一次心跳，返回**从发到收到 Pong** 的毫秒数 ✓。 */
    private suspend fun pongLatency(session: AirSession, seen: List<AirMessage>): Long {
        val t0 = System.currentTimeMillis()
        session.ping()
        awaitIn(seen, "心跳回包", timeoutMs = 5_000) { it as? Pong }
        return System.currentTimeMillis() - t0
    }

    /** 每个运行时都卡 [PROBE_EACH_MS] ✓（形状与真探测一致：opencode 可用，其余没装）。 */
    private fun slowProbe(): (String) -> RuntimeHealth? = {
        Thread.sleep(PROBE_EACH_MS)
        if (it == "opencode") RuntimeHealth.OK else null
    }

    /**
     * 记探测的并发峰值与总次数 ✓ —— 用来验串行闸本身 ✓。
     * 光测"心跳不卡"挡不住有人日后把闸删掉 ✓：删掉后心跳照样快，
     * 只是连点两次会同时起 10 个进程 ✗。
     */
    private class ProbeLoad {
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)
        val total = AtomicInteger(0)

        fun reset() {
            active.set(0)
            peak.set(0)
            total.set(0)
        }

        fun enter() {
            val now = active.incrementAndGet()
            peak.updateAndGet { maxOf(it, now) }
            total.incrementAndGet()
        }

        fun leave() {
            active.decrementAndGet()
        }
    }

    private fun countedProbe(load: ProbeLoad): (String) -> RuntimeHealth? = {
        load.enter()
        try {
            Thread.sleep(PROBE_EACH_MS)
            if (it == "opencode") RuntimeHealth.OK else null
        } finally {
            load.leave()
        }
    }

    @Test
    fun `连点两次刷新只跑一轮探测`() {
        val load = ProbeLoad()
        runWithSession(probe = countedProbe(load)) { session, seen ->
            // 握手期那一次探测不计入：这里只量用户连点出来的两轮。
            awaitIn(seen, "首帧 HostRuntimes") { it as? HostRuntimes }
            load.reset()
            seen.clear()

            session.sendFrame(HostRuntimesRefresh)
            session.sendFrame(HostRuntimesRefresh)

            val deadline = System.currentTimeMillis() + PROBE_TOTAL_MS * 4
            while (seen.count { it is HostRuntimes } < 2 && System.currentTimeMillis() < deadline) {
                delay(50)
            }
            assertEquals(
                2, seen.count { it is HostRuntimes },
                "两次刷新应各回一份目录帧，实际收到：${seen.map { it::class.simpleName }}",
            )
            assertEquals(1, load.peak.get(), "两轮探测重叠了（峰值 ${load.peak.get()}）：串行闸没生效")
            assertEquals(10, load.total.get(), "5 个运行时探两轮应是 10 次；实际 ${load.total.get()} 次")
        }
    }

    @Test
    fun `空白 prompt 明确报错且不会创建 attempt`() {
        val port = startDaemon()
        runBlocking {
            val direct = dev.aircontrol.client.session.AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
            val directSeen = CopyOnWriteArrayList<AirMessage>()
            val collector = launch { direct.messages.collect { directSeen.add(it) } }
            try {
                delay(100)
                direct.connect()
                direct.sendFrame(TaskNew("空消息", "mac-air", "opencode", null))
                val task = awaitIn(directSeen, "任务创建") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.isNotEmpty() }
                }.items.single()
                directSeen.clear()
                direct.sendFrame(TaskPrompt(task.id, "   "))
                val error = awaitIn(directSeen, "空白 prompt 被拒绝") {
                    (it as? Error)?.takeIf { e -> e.code == "E_TASK_INVALID" }
                }
                assertEquals(task.id, error.taskId)
                assertTrue(error.message.contains("不能为空"))

                direct.sendFrame(TaskAttach(task.id))
                val snapshot = awaitIn(directSeen, "空白 prompt 后的任务快照") { it as? HostTasks }
                val unchanged = snapshot.items.single { it.id == task.id }
                assertEquals("idle", unchanged.state)
                assertEquals(0, unchanged.attempts)
            } finally {
                collector.cancelAndJoin()
                runCatching { direct.close() }
                delay(300)
            }
        }
    }

    @Test
    fun `任务 prompt 绑定独立 ACP 会话 流式事件 审批与重连快照都可达`() {
        val promptFile = File(sandbox, "task-prompt.txt")
        val permissionFile = File(sandbox, "task-permission.txt")
        val spec = fakeAgentSpec(promptFile = promptFile).copy(
            env = fakeAgentSpec(promptFile = promptFile).env + ("FAKE_ACP_PERMISSION_FILE" to permissionFile.absolutePath),
        )
        val port = startDaemon(spec)
        runBlocking {
            val direct = dev.aircontrol.client.session.AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
            val directSeen = CopyOnWriteArrayList<AirMessage>()
            val collector = launch { direct.messages.collect { directSeen.add(it) } }
            try {
                delay(100)
                direct.connect()
                direct.sendFrame(TaskNew("修键盘", "mac-air", "opencode", null))
                val task = awaitIn(directSeen, "任务创建") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.isNotEmpty() }
                }.items.single()

                directSeen.clear()
                direct.sendFrame(TaskPrompt(task.id, "修键盘"))
                awaitIn(directSeen, "任务进入运行中") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.any { it.id == task.id && it.state == "running" } }
                }
                val approval = awaitIn(directSeen, "任务审批卡") { it as? ApprovalRequest }
                assertEquals(task.id, approval.taskId)
                assertTrue(approval.detail.contains("rm -rf /tmp/whatever"))
                val allow = approval.options.first { it.kind == "allow_once" }
                val reject = approval.options.first { it.kind == "reject_once" }
                direct.sendFrame(TaskApprove(task.id, approval.id, true, reject.id))
                val stale = awaitIn(directSeen, "矛盾审批选项被拒绝") {
                    (it as? Error)?.takeIf { e -> e.code == "E_TASK_APPROVAL_STALE" }
                }
                assertEquals(task.id, stale.taskId)
                awaitIn(directSeen, "矛盾选项没有改变任务状态") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.any { t -> t.id == task.id && t.state == "waiting_approval" } }
                }
                direct.sendFrame(TaskApprove(task.id, approval.id, true, allow.id))

                val done = awaitIn(directSeen, "任务轮次结束") { it as? AcpTurnDone }
                assertEquals(task.id, done.taskId)
                assertEquals("end_turn", done.stopReason)
                val finished = awaitIn(directSeen, "任务完成快照") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.any { it.id == task.id && it.state == "done" } }
                }.items.single { it.id == task.id }
                assertEquals(1, finished.attempts)

                val events = directSeen.filterIsInstance<AcpEvent>().filter { it.taskId == task.id }
                assertTrue(events.any { it.kind == "agent_message_chunk" })
                assertTrue(events.any { it.kind == "tool_call" && it.toolCallId == "tc-1" })
                assertTrue(events.none { it.kind == "unknown" })
                assertEquals("text:3", promptFile.readText().trim())
                assertTrue(permissionFile.readText().contains("selected"))

                directSeen.clear()
                direct.sendFrame(TaskAttach(task.id))
                val history = awaitIn(directSeen, "任务历史快照") { it as? AcpHistory }
                assertEquals(task.id, history.taskId)
                assertTrue(history.events.isNotEmpty())
                assertTrue(history.events.all { it.taskId == task.id })
            } finally {
                collector.cancelAndJoin()
                runCatching { direct.close() }
                delay(300)
            }
        }
    }

    @Test
    fun `两个任务各有独立 ACP 会话与互不阻塞的审批`() {
        val port = startDaemon()
        runBlocking {
            val direct = dev.aircontrol.client.session.AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
            val directSeen = CopyOnWriteArrayList<AirMessage>()
            val collector = launch { direct.messages.collect { directSeen.add(it) } }
            try {
                delay(100)
                direct.connect()
                direct.sendFrame(TaskNew("任务 A", "mac-air", "opencode", null))
                direct.sendFrame(TaskNew("任务 B", "mac-air", "opencode", null))
                val tasks = awaitIn(directSeen, "两个任务") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.size == 2 }
                }.items
                directSeen.clear()
                tasks.forEach { direct.sendFrame(TaskPrompt(it.id, "并行测试")) }
                val approvals = awaitIn(directSeen, "两张任务审批卡") { frame ->
                    frame as? ApprovalRequest
                }
                val second = awaitIn(directSeen, "第二张任务审批卡") {
                    (it as? ApprovalRequest)?.takeIf { req -> req.id != approvals.id }
                }
                val byTask = listOf(approvals, second).associateBy { it.taskId }
                assertEquals(tasks.map { it.id }.toSet(), byTask.keys)
                val firstTask = tasks.first { it.id == approvals.taskId }
                val firstAllow = approvals.options.first { it.kind == "allow_once" }
                direct.sendFrame(TaskApprove(firstTask.id, approvals.id, true, firstAllow.id))
                awaitIn(directSeen, "A 完成而 B 仍等审批") { frame ->
                    (frame as? HostTasks)?.takeIf { snapshot ->
                        snapshot.items.first { it.id == firstTask.id }.state == "done" &&
                            snapshot.items.first { it.id != firstTask.id }.state == "waiting_approval"
                    }
                }
                val secondTask = tasks.first { it.id == second.taskId }
                val secondAllow = second.options.first { it.kind == "allow_once" }
                direct.sendFrame(TaskApprove(secondTask.id, second.id, true, secondAllow.id))
                awaitIn(directSeen, "两个任务都完成") { frame ->
                    (frame as? HostTasks)?.takeIf { snapshot -> snapshot.items.all { it.state == "done" } }
                }
            } finally {
                collector.cancelAndJoin()
                runCatching { direct.close() }
                delay(300)
            }
        }
    }

    @Test
    fun `重复 prompt 明确忙 不排队执行第二轮`() {
        val port = startDaemon()
        runBlocking {
            val direct = dev.aircontrol.client.session.AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
            val directSeen = CopyOnWriteArrayList<AirMessage>()
            val collector = launch { direct.messages.collect { directSeen.add(it) } }
            try {
                delay(100)
                direct.connect()
                direct.sendFrame(TaskNew("忙任务", "mac-air", "opencode", null))
                val task = awaitIn(directSeen, "任务创建") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.isNotEmpty() }
                }.items.single()
                directSeen.clear()
                direct.sendFrame(TaskPrompt(task.id, "第一条"))
                val approval = awaitIn(directSeen, "第一轮待审批") { it as? ApprovalRequest }
                direct.sendFrame(TaskPrompt(task.id, "第二条"))
                val busy = awaitIn(directSeen, "重复 prompt 被拒绝") {
                    (it as? Error)?.takeIf { it.code == "E_TASK_BUSY" }
                }
                assertEquals(task.id, busy.taskId)
                val allow = approval.options.first { it.kind == "allow_once" }
                direct.sendFrame(TaskApprove(task.id, approval.id, true, allow.id))
                val finished = awaitIn(directSeen, "第一轮完成") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.any { it.id == task.id && it.state == "done" } }
                }.items.single { it.id == task.id }
                assertEquals(1, finished.attempts, "第二条不许偷偷排队成第二个 attempt")
            } finally {
                collector.cancelAndJoin()
                runCatching { direct.close() }
                delay(300)
            }
        }
    }

    @Test
    fun `拒绝审批会取消 agent 轮次并结束 attempt`() {
        val permissionFile = File(sandbox, "rejected-permission.txt")
        val spec = fakeAgentSpec().copy(
            env = fakeAgentSpec().env + ("FAKE_ACP_PERMISSION_FILE" to permissionFile.absolutePath),
        )
        val port = startDaemon(spec)
        runBlocking {
            val direct = dev.aircontrol.client.session.AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
            val directSeen = CopyOnWriteArrayList<AirMessage>()
            val collector = launch { direct.messages.collect { directSeen.add(it) } }
            try {
                delay(100)
                direct.connect()
                direct.sendFrame(TaskNew("拒绝任务", "mac-air", "opencode", null))
                val task = awaitIn(directSeen, "任务创建") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.isNotEmpty() }
                }.items.single()
                directSeen.clear()
                direct.sendFrame(TaskPrompt(task.id, "危险操作"))
                val approval = awaitIn(directSeen, "待拒绝审批") { it as? ApprovalRequest }
                val reject = approval.options.first { it.kind == "reject_once" }
                direct.sendFrame(TaskApprove(task.id, approval.id, false, reject.id))
                val done = awaitIn(directSeen, "拒绝后轮次取消") { it as? AcpTurnDone }
                assertEquals("cancelled", done.stopReason)
                assertEquals(task.id, done.taskId)
                awaitIn(directSeen, "拒绝后任务取消") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.any { it.id == task.id && it.state == "cancelled" } }
                }
                assertTrue(permissionFile.readText().contains(reject.id))
            } finally {
                collector.cancelAndJoin()
                runCatching { direct.close() }
                delay(300)
            }
        }
    }

    @Test
    fun `任务取消会结束当前轮 重连不再补回旧审批`() {
        val port = startDaemon()
        runBlocking {
            val direct = dev.aircontrol.client.session.AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
            val directSeen = CopyOnWriteArrayList<AirMessage>()
            val collector = launch { direct.messages.collect { directSeen.add(it) } }
            try {
                delay(100)
                direct.connect()
                direct.sendFrame(TaskNew("取消任务", "mac-air", "opencode", null))
                val task = awaitIn(directSeen, "任务创建") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.isNotEmpty() }
                }.items.single()
                directSeen.clear()
                direct.sendFrame(TaskPrompt(task.id, "等审批"))
                val approval = awaitIn(directSeen, "待审批") { it as? ApprovalRequest }
                assertEquals(task.id, approval.taskId)

                direct.sendFrame(TaskCancel(task.id))
                awaitIn(directSeen, "任务已取消") { frame ->
                    (frame as? HostTasks)?.takeIf { it.items.any { it.id == task.id && it.state == "cancelled" } }
                }
                val done = awaitIn(directSeen, "取消轮次结束") { it as? AcpTurnDone }
                assertEquals("cancelled", done.stopReason)
                assertEquals(task.id, done.taskId)

                directSeen.clear()
                direct.sendFrame(TaskAttach(task.id))
                awaitIn(directSeen, "取消后的历史快照") { it as? AcpHistory }
                assertFalse(directSeen.any { it is ApprovalRequest && it.taskId == task.id })
            } finally {
                collector.cancelAndJoin()
                runCatching { direct.close() }
                delay(300)
            }
        }
    }

    // ── ① 列表里能看到"这个智能体支持结构化" ──────────────────────────────────

    /**
     * 手机要知道**哪些 CLI 能开转录视图** —— 而这个判断只能由Server服务端做
     * （"验证过没有"是Server服务端的事实，手机无从验证）。所以 `Agents` 里带着 `acp`。
     */
    @Test
    fun `智能体列表里带上了结构化能力`() = runWithSession { _, seen ->
        val agents = awaitIn(seen, "Agents") { it as? Agents }
        val mine = agents.available.firstOrNull { it.acp }
        assertNotNull(mine, "应当有一个标注了结构化的条目：${agents.available}")
        assertEquals(true, mine.promptImage, "图片能力要带出来（决定输入框按钮是否可用）")
        assertEquals(false, mine.promptAudio, "agent 报 audio=false 就不能当成支持")
    }

    // ── ② 打开 → 状态 + 转录快照真的发出来了 ────────────────────────────────

    @Test
    fun `打开结构化智能体会推来状态与转录快照`() = runWithSession { session, seen ->
        session.openAgent(fakeAgentSpec().command)

        val st = awaitIn(seen, "AcpState") { it as? AcpState }
        assertEquals(
            FakeAcpAgent.SESSION_ID,
            awaitIn(seen, "带 sessionId 的 AcpState") { (it as? AcpState)?.takeIf { s -> s.sessionId != null } }
                .sessionId,
            "会话 id 要发到手机上（状态帧可能会先到一条还没 sessionId 的）",
        )
        assertTrue(st.agent.isNotBlank(), "要知道开的是哪个智能体")
        // 转录快照也要到 —— 否则界面接不上"上面那块区域"
        awaitIn(seen, "AcpHistory") { it as? AcpHistory }
    }

    // ── ③ 一轮：事件边来边推 + Client客户端说的 stopReason ──────────────────────────

    /**
     * **这条是转录视图的核心。**
     *
     * 不是等一轮跑完才给结果，而是每来一块推一块 —— 这就是"像终端一样滚动"。
     * 而且 `stopReason` 必须是**Client客户端说的**（`end_turn`），不是我们猜的。
     */
    @Test
    fun `一轮跑起来事件边来边推并且带回 stopReason`() = runWithSession { session, seen ->
        session.openAgent(fakeAgentSpec().command)
        awaitIn(seen, "会话就绪") { (it as? AcpState)?.takeIf { s -> s.sessionId != null } }

        session.acpPrompt("你好")

        // 假 agent 会问一条审批；这一轮的结束依赖它
        val approval = awaitIn(seen, "审批卡") { it as? ApprovalRequest }
        assertTrue(
            approval.detail.contains("rm -rf /tmp/whatever"),
            "审批卡上要有**完整命令**（不截断）：${approval.detail}",
        )
        assertEquals(false, approval.alwaysOnly, "这批选项里有 allow_once/reject_once，不该标成'只有永久'")
        session.decideApproval(approval.id, allow = true)

        val done = awaitIn(seen, "AcpTurnDone") { it as? AcpTurnDone }
        assertEquals("end_turn", done.stopReason, "stopReason 要是**Client客户端说的**")

        // 事件真的到了手机上，而且种类认得出来
        val events = seen.filterIsInstance<AcpEvent>()
        val kinds = events.map { it.kind }
        assertTrue(kinds.contains("agent_message_chunk"), "正文要推出来：$kinds")
        assertTrue(kinds.contains("agent_thought_chunk"), "思考要单独推（界面要分开渲染）：$kinds")
        assertTrue(kinds.contains("tool_call"), "工具卡片要推出来：$kinds")
        assertTrue(kinds.none { it == "unknown" }, "有变体没被认出来：$kinds")
        assertTrue("usage_update" in kinds, "成本和上下文占用要推出来（界面要有成本条）：$kinds")

        // 工具卡片的身份与状态要带出来（否则手机只能刷出两张卡）
        val tool = events.first { it.kind == "tool_call" }
        assertEquals("tc-1", tool.toolCallId)
        assertEquals("in_progress", tool.status)
        assertTrue(
            events.any { it.kind == "tool_call_update" && it.toolCallId == "tc-1" && it.status == "completed" },
            "工具卡片的后续更新要带上同一个 id 与状态：$events",
        )

        // 成本条的数据也要能到（会话级状态，不是"某条消息"）
        val withUsage = awaitIn(seen, "带用量的 AcpState") {
            (it as? AcpState)?.takeIf { s -> s.usedTokens != null }
        }
        assertEquals(200_000L, withUsage.contextSize, "上下文窗口要报给手机")
        assertNotNull(withUsage.costCurrency, "货币单位要带上")

        // **计划也要能到手机**，而且是**整份快照**（三种状态各一个条目）。
        //
        // 它是会话级状态：agent 每次推全量，界面要一直看得见"现在做到第几步"。
        // 真 CLI 里实测 opencode **不发** plan（六种 kind 里没有它），
        // 所以这条路只能由假 agent 来验 —— 这就是它的价值。
        val withPlan = awaitIn(seen, "带计划的 AcpState") {
            (it as? AcpState)?.takeIf { s -> s.plan.isNotEmpty() }
        }
        assertEquals(3, withPlan.plan.size, "计划的步骤数不对：${withPlan.plan}")
        assertEquals(
            listOf("completed", "in_progress", "pending"),
            withPlan.plan.map { it.status },
            "每一步的状态要带出来 —— 界面靠它显示'正在做哪步'",
        )
        assertEquals("读一下 README", withPlan.plan[0].content)
        assertEquals("high", withPlan.plan[0].priority)
    }

    // ── ④ 拒绝也要真的走通 ──────────────────────────────────────────────────

    /**
     * 审批这条链上有四段（ACP → AcpClient → ApprovalBroker → 手机 → 回Client客户端）。
     * **拒绝**这条路最容易只做一半：用户点了拒绝，但 CLI 还在等我们的答复，
     * 界面上就是"卡住了"。
     */
    @Test
    fun `拒绝之后这一轮也要正常收尾`() = runWithSession { session, seen ->
        session.openAgent(fakeAgentSpec().command)
        awaitIn(seen, "会话就绪") { (it as? AcpState)?.takeIf { s -> s.sessionId != null } }

        session.acpPrompt("删掉它")
        val approval = awaitIn(seen, "审批卡") { it as? ApprovalRequest }
        session.decideApproval(approval.id, allow = false)

        val done = awaitIn(seen, "AcpTurnDone") { it as? AcpTurnDone }
        assertEquals(
            "end_turn",
            done.stopReason,
            "拒绝之后这一轮也要收尾 —— 收不了尾就是 CLI 还在等我们的答复",
        )
    }

    // ── ⑤ 没打开就发：明确报错，不是静默 ────────────────────────────────────

    /**
     * 没打开结构化会话就发消息 → 必须**明确报错**。
     * 静默丢弃的话，用户看到的是"我发了但它不理我"，而那看起来像网络坏了。
     */
    /**
     * ★ **agent 说不支持图片时，图要明确回绝、而不是默默丢掉** ✓✓。
     *
     * 为什么要这条 ✓：Server服务端有两道门（界面一道 ✓、`handleAcpPrompt` 一道 ✓），
     * 界面那道在 app 的测试里验了 ✓（`AcpImageRules` ✓）；这道**Server服务端的**门在这里验 ✓ ——
     * 老版本 Client客户端、或者有人直接发协议帧，都会走到它 ✓。
     *
     * 判据是**两边** ✓：Client客户端收到明确的 `E_NO_IMAGE` 错误 ✓，
     * **而且**假 agent 那边**一条都没收到** ✓（它自己的记账文件不存在 ✓）——
     * 只验"我们回了错误"是不够的 ✗：图要是也偷偷发过去了，用户会以为"说没发，其实发了" ✓。
     */
    @Test
    fun `agent 不支持图片时明确回绝，而且图一张都没发过去`() = runWithSession(spec = fakeAgentSpec(noImage = true)) { session, seen ->
        val promptFile = File(sandbox, "fake-acp-prompt.txt")
        // 按**命令**打开（Server服务端就是这么匹配的 ✓）—— env 已经配在上面的 spec 里了 ✓：
        // 让假 agent 自己报"不支持图片" ✓ + 记账（这次它**不该**有任何记录 ✓）
        session.openAgent(fakeAgentSpec(noImage = true, promptFile = promptFile).command)
        awaitIn(seen, "会话就绪") { (it as? AcpState)?.takeIf { st -> st.sessionId != null } }
        session.acpPrompt("看看这张", listOf(dev.aircontrol.app.protocol.AcpImage(dataBase64 = "AAAA", mimeType = "image/png")))
        val err = awaitIn(seen, "E_NO_IMAGE") { (it as? Error)?.takeIf { e -> e.code == "E_NO_IMAGE" } }
        assertTrue(err.message.isNotBlank(), "错误要带一句人话（说清是哪个 CLI 不支持、以及还能怎么做）：${err.message}")
        assertTrue(err.message.contains("图片"), "要说清「图片没发出去」：${err.message}")
        assertFalse(promptFile.exists(), "**图不该偷偷发过去** —— 假 agent 那边一条记录都不该有：${promptFile.takeIf { it.exists() }?.readText()}")
    }

    @Test
    fun `没打开结构化会话就发消息会被明确拒绝`() = runWithSession { session, seen ->
        session.acpPrompt("在吗")
        val err = awaitIn(seen, "E_NO_ACP") { (it as? Error)?.takeIf { e -> e.code == "E_NO_ACP" } }
        assertTrue(err.message.isNotBlank(), "错误要带一句人话：${err.message}")
    }
}
