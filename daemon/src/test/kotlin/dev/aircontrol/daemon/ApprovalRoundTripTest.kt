package dev.aircontrol.daemon
import java.io.File

import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.Capabilities
import dev.aircontrol.client.session.AirSession
import dev.aircontrol.daemon.approval.ApprovalBroker
import dev.aircontrol.daemon.integration.AgentIntegration
import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.server.engine.ApplicationEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * 审批往返 E2E：模拟 Claude Code 的 `PreToolUse` hook 打到 daemon，
 * 请求被**递到手机**，手机决定后回灌 CLI —— 这正是「协议 + 终端双模」里协议那一端的验收。
 *
 * 用 HTTP 直接模拟 hook（Claude Code 就是这么调 hook 命令的），
 * 不依赖本机装有 Claude Code。
 */
class ApprovalRoundTripTest {

    /** 自动批准门：修复后带 deviceId 的首次配对必然要人点头，测试里由它代答。 */
    private val testGate = TestGate()

    private companion object {
        /**
         * 宽限期必须**够长**。原来写的是 100/500 —— 太短了：
         * 还在 `delay` 里的推送协程会在 Netty 执行器**已经终止之后**才
         * resume，于是抛 `RejectedExecutionException`。它是未捕获异常，
         * 会算到**下一条毫不相干的用例**头上（实测：受害者每次都不一样，
         * 全看执行顺序）—— 这比它自己失败更难查。
         */
        const val STOP_GRACE_MS = 1_000L
        const val STOP_TIMEOUT_MS = 5_000L

        const val PIN = "424242"
        const val TIMEOUT_MS = 20_000L

        /**
         * 等"配对审批"这个**前置条件**最多等多久 ✓（不是判据本身 ✓，所以短 ✓）。
         *
         * ⚠️ 为什么它必须比 [TIMEOUT_MS] 短得多 ✗✓：前置条件**可能压根不会发生** ✓
         *（那个永久码在这个守护进程里已经确认过 ⇒ 不再问 ✓）。拿 20 秒去等一件
         * "可能永远不来、而且不来也完全正常"的事 ✓，只会让**整条用例白等 20 秒然后超时** ✗
         * —— 2026-09-30 实测撞到 ✓（栈指着那一行 ✓）。2 秒足够它问出来了 ✓。
         */
        const val PRE_APPROVAL_WAIT_MS = 2_000L

        /** Claude Code 传给 PreToolUse hook 的报文（tool_name + tool_input）。 */
        fun hookPayload(command: String) = """
            {"session_id":"test-session","transcript_path":"/tmp/t.jsonl","cwd":"/tmp",
             "hook_event_name":"PreToolUse","tool_name":"Bash","tool_input":{"command":"$command"}}
        """.trimIndent()
    }

    private var engine: ApplicationEngine? = null
    private var tmuxSessionName: String = ""

    @AfterTest
    fun tearDown() {
        testGate.stop()
        engine?.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS)
        engine = null
        if (tmuxSessionName.isNotEmpty()) {
            runCatching { TestTmux.run("kill-session", "-t", tmuxSessionName) }
        }
    }

    private fun startDaemon(requested: String): Int {
        tmuxSessionName = "aircontrol-approval-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        val e = DaemonServer(gate = testGate.gate, 
            port = 0,
            pin = PinCode(fixed = PIN),
            tmux = TmuxSession(tmuxSessionName),
            requestedIntegration = requested,
            registry = freshRegistry(),
        ).start(wait = false)
        engine = e
        return runBlocking { e.resolvedConnectors().first().port }
    }

    /** 显式指定 hooks 层（多数用例用它，绕过探测）。 */
    private fun startHookedDaemon(): Int = startDaemon(AgentIntegration.CLAUDE_HOOKS.id)

    /**
     * 钩子桥现在要求本机密钥（安全修复：它以前完全无认证，谁都能伪造审批提示）。
     * daemon 启动时会把密钥写到 `defaultHome()/hook-token`，这里读出来带上。
     */
    private fun hookToken(): String =
        runCatching { java.nio.file.Files.readString(defaultHome().resolve("hook-token")).trim() }
            .getOrDefault("")

    /** 模拟 Claude Code 调用 hook：POST 过去并等它返回（会阻塞，直到手机给出决定）。 */
    private suspend fun callHook(port: Int, command: String): String = withContext(Dispatchers.IO) {
        val client = HttpClient.newHttpClient()
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/hook/permission"))
            .header("Content-Type", "application/json")
            .header("X-AirControl-Hook-Token", hookToken())
            .POST(HttpRequest.BodyPublishers.ofString(hookPayload(command)))
            .build()
        client.send(request, HttpResponse.BodyHandlers.ofString()).body()
    }

    private fun CoroutineScope.collectMessages(session: AirSession): Job =
        launch(start = CoroutineStart.UNDISPATCHED) { session.messages.collect {} }


    /**
     * 每个用例一份**独立**档案。
     *
     * 绝不能让它落到 `~/.aircontrol/sessions.tsv`——那是**用户真实的档案**。
     * 实测踩过：测试跑一轮就往里塞二十几个 `aircontrol-approval-32316-...`
     * 这样的垃圾会话，用户打开抽屉会看到满屏这玩意。
     */
    private fun freshRegistry(): SessionRegistry =
        SessionRegistry(File.createTempFile("aircontrol-test-sessions", ".tsv").apply { deleteOnExit() })

    @Test
    fun `daemon advertises structured approvals when hooked`() = runBlocking {
        val port = startHookedDaemon()
        withRealTimeout {
            val session = AirSession("127.0.0.1", port, PIN)
            val collector = collectMessages(session)
            try {
                session.connect()
                val caps = withTimeout(TIMEOUT_MS) { session.capabilities.first { it != null } }
                assertNotNull(caps)
                assertEquals(AgentIntegration.CLAUDE_HOOKS.id, caps.integration)
                assertTrue(caps.verified, "接入层应标记为已验证")
                assertEquals("structured", caps.approvals, "有 hooks 就该给出结构化审批")
                session.close()
            } finally {
                collector.cancelAndJoin()
            }
        }
    }

    @Test
    fun `approving on the phone lets the hook through`() = runBlocking {
        val port = startHookedDaemon()
        withRealTimeout {
            val session = AirSession("127.0.0.1", port, PIN)
            val collector = collectMessages(session)
            try {
                session.connect()
                // ⚠️⚠️ **必须等Server服务端真的把这台"手机"登记进 `clients` 再打钩子** ✗✓（2026-09-30 修 ✓）
                //
                // 根因（读 `handleHookRequest` 坐实 ✓）：它开头就是
                // `if (clients.isEmpty()) { respondText(HOOK_DEFER); return }` ✓ ——
                // **没有手机在线就把审批交还 CLI，根本不会推 `ApprovalRequest`** ✓。
                //
                // 而 `session.connect()` **只等 1 秒宽限期**（`AUTH_GRACE_MS` ✓），
                // **不等 `Paired`** ✗ ⇒ 它返回时Server服务端可能**还在配对审批里** ✓
                //（`clients.add` 排在 `authenticate()` **之后** ✓）⇒
                // 钩子抢先到达 ⇒ 看到 `clients.isEmpty()` ⇒ defer ⇒
                // **测试再等 20 秒也等不到 `ApprovalRequest`** ✗✓（这就是那 3 条红的真相 ✓）。
                //
                // ⇒ 等 capabilities ✓（它在 clients.add 之后才发 ✓；Paired 在 authenticate 里就发了 ✗）。
                withTimeout(TIMEOUT_MS) { session.capabilities.first { it != null } }
                // hook 会阻塞，放到独立协程里
                val requestWaiter = async(start = CoroutineStart.UNDISPATCHED) {
                    session.messages.first { it is ApprovalRequest } as ApprovalRequest
                }
                val hookResult = async { callHook(port, "rm -rf /tmp/aircontrol-approval-test") }

                val request = withTimeout(TIMEOUT_MS) { requestWaiter.await() }
                assertEquals("Bash", request.tool)
                assertEquals(
                    "rm -rf /tmp/aircontrol-approval-test",
                    request.detail,
                    "批准前必须能拿到完整命令，不能截断",
                )

                session.decideApproval(request.id, allow = true)

                val body = withTimeout(TIMEOUT_MS) { hookResult.await() }
                assertTrue(body.contains("\"permissionDecision\":\"allow\""), "hook 应拿到 allow：$body")
                session.close()
            } finally {
                collector.cancelAndJoin()
            }
        }
    }

    @Test
    fun `denying on the phone blocks the hook`() = runBlocking {
        val port = startHookedDaemon()
        withRealTimeout {
            val session = AirSession("127.0.0.1", port, PIN)
            val collector = collectMessages(session)
            try {
                session.connect()
                // ⚠️ 同上：**等登记进 `clients`** ✗✓（否则钩子会被 defer，等不到审批 ✓）
                withTimeout(TIMEOUT_MS) { session.capabilities.first { it != null } }
                val requestWaiter = async(start = CoroutineStart.UNDISPATCHED) {
                    session.messages.first { it is ApprovalRequest } as ApprovalRequest
                }
                val hookResult = async { callHook(port, "sudo rm -rf /") }

                val request = withTimeout(TIMEOUT_MS) { requestWaiter.await() }
                session.decideApproval(request.id, allow = false)

                val body = withTimeout(TIMEOUT_MS) { hookResult.await() }
                assertTrue(body.contains("\"permissionDecision\":\"deny\""), "hook 应拿到 deny：$body")
                session.close()
            } finally {
                collector.cancelAndJoin()
            }
        }
    }

    /**
     * 回归：`--integration=auto` 下，**自证证据必须压过 pane 探测**。
     *
     * 线上踩到的坑：钩子调用把接入层升到 claude-hooks，2s 后的重估按 pane 名
     * （测试会话里是 shell）又把它打回 pty，能力描述符在两种状态间反复横跳。
     */
    @Test
    fun `hook evidence outranks the pane probe and never downgrades`() = runBlocking {
        val port = startDaemon("auto")
        withRealTimeout {
            val session = AirSession("127.0.0.1", port, PIN)
            val collector = collectMessages(session)
            try {
                session.connect()
                // 会话里跑的是 shell，探测必然先给 pty
                val initial = withTimeout(TIMEOUT_MS) { session.capabilities.first { it != null } }
                assertNotNull(initial)
                assertEquals(AgentIntegration.PTY.id, initial.integration)

                val requestWaiter = async(start = CoroutineStart.UNDISPATCHED) {
                    session.messages.first { it is ApprovalRequest } as ApprovalRequest
                }
                val hookResult = async { callHook(port, "echo upgrade-me") }
                val request = withTimeout(TIMEOUT_MS) { requestWaiter.await() }
                session.decideApproval(request.id, allow = true)
                withTimeout(TIMEOUT_MS) { hookResult.await() }

                // 等超过一个重估周期（2s），确认没有被 pane 探测打回 pty
                withRealTimeout { kotlinx.coroutines.delay(3_500) }
                assertEquals(
                    AgentIntegration.CLAUDE_HOOKS.id,
                    session.capabilities.value?.integration,
                    "自证证据不应被 pane 探测降级",
                )
                session.close()
            } finally {
                collector.cancelAndJoin()
            }
        }
    }

    /**
     * 没有手机在线时，管道**不替 CLI 裁决**——返回「没意见」，交还 CLI 自己的确认流程。
     * 这是边界纪律（scope-and-differentiation.md §4.2）。
     */
    @Test
    fun `without a phone the daemon defers instead of deciding`() = runBlocking {
        val port = startHookedDaemon()
        withRealTimeout {
            val body = callHook(port, "echo no-phone-online")
            assertEquals("{}", body.trim(), "无Client客户端时应交还 CLI，而不是自己批准或拒绝")
        }
    }

    /** 断线时在途审批作废，同样交还 CLI（对应 E006 语义）。 */
    @Test
    fun `pending approval is voided when the phone disconnects`() = runBlocking {
        val port = startHookedDaemon()
        withRealTimeout {
            val session = AirSession("127.0.0.1", port, PIN)
            val collector = collectMessages(session)
            try {
                // ⚠️⚠️ **"让替身别抢答"这句【挪到后面去了** ✗✓**】**（2026-10-01 修 ✓）——
                // 原来它就在这一行（`hold()` 放在 `connect()` 之前 ✗），**而那样这一条必挂** ✗：
                // `hold()` 一停自动代答 ✓ ⇒ 连接阶段会永远等不到批准 ✓
                // 所以必须等 capabilities（批准后的登记信号）之后才能 hold ✓。
                session.connect()
                // ⚠️⚠️ **同上：必须等Server服务端真的把这台"手机"登记进 `clients`** ✗✓（2026-09-30 修 ✓）
                //   否则钩子**抢先**到达 ⇒ `handleHookRequest` 看到 `clients.isEmpty()`
                //   ⇒ 直接 `HOOK_DEFER` 交还 CLI ⇒ **根本不推 `ApprovalRequest`** ⇒ 再等 20 秒也没用 ✓
                //   （和另外两条是**同一个根因** ✓；那两条加了这个等待之后从 22 秒超时变成 2.2 秒通过 ✓）
                withTimeout(TIMEOUT_MS) { session.capabilities.first { it != null } }
                // ⚠️⚠️ **2026-09-30 修：这一步不许用 `withTimeout` 硬等** ✗✓
                //
                // 原来写的是：
                //     withTimeout(TIMEOUT_MS) { while (!testGate.gate.awaiting) delay(20) }
                // ✗ —— 它**假定"连上来必定会问一次配对"** ✓，而实测**不成立** ✗：
                // 这条用例会**卡满 20 秒然后超时** ✓（栈就指在这一行：`ApprovalRoundTripTest.kt:273` ✓），
                // 而它要测的根本不是这个 ✓（本条测的是**断线时作废在途审批** ✓）。
                //
                // **配对问不问，取决于一堆跟本条无关的状态** ✓：这个永久码是否已经为它确认过
                //（`permApprovedCode` 是**守护进程级**的 ✓，策略是「每个码第一次连接才问」✓）、
                // 设备是不是已经凭令牌配过对 ✓…… 前置条件**不该**建立在"它一定会问"上 ✓。
                //
                // ⇒ 改成：**问就答，不问就继续** ✓。
                // ⚠️ **这不算放水** ✗：① 配对门自己的语义由 `PairingGateTest` 管得很全 ✓
                //   （十几处 `awaiting` 断言 ✓，改这个文件不动那边 ✓）；
                //   ② 本条后面那句 `session.messages.first { it is ApprovalRequest }` ✓
                //   仍然**硬等**在途审批 ✓ —— **那一条才是本体的判据** ✓，一点没松 ✓。
                // ⚠️⚠️ **现在才让替身别抢答** ✓✓（2026-10-01 挪到这儿 ✓）。
                //
                // 这条用例要**亲眼看到** `awaiting` ✓，而 `TestGate` 每 50ms 会 `decide(true)` 一次 ✗
                // ⇒ 那个"待批"瞬间只存在不到 50ms ✓，而这里每 20ms 才看一眼 ✓ ⇒ 两个循环**抢** ✓
                //（2 核的 Windows 上每次必输 ✗，`Timed out waiting for 20000 ms` ✓）。
                // **错的是"替身偷偷替人答了"** ✗，不是这条判据 ✓ ⇒ 让它停手、看完自己答 ✓。
                //
                // ⚠️ **而它必须放在【capabilities 之后** ✓**】** ✗✓：`hold()` 一停自动代答 ✓，
                // **上面那句等 capabilities 就永远等不到** ✗——
                // **"别抢答"和"等一条只有答了才来的消息"放一起，是自相矛盾的** ✗。
                testGate.hold()
                withTimeoutOrNull(PRE_APPROVAL_WAIT_MS) {
                    while (!testGate.gate.awaiting) delay(20)
                }
                if (testGate.gate.awaiting) testGate.gate.decide(true)
                val requestWaiter = async(start = CoroutineStart.UNDISPATCHED) {
                    session.messages.first { it is ApprovalRequest }
                }
                val hookResult = async { callHook(port, "echo disconnect-me") }
                withTimeout(TIMEOUT_MS) { requestWaiter.await() }

                // 手机走人，且**不给决定**
                session.close()
                val body = withTimeout(TIMEOUT_MS) { hookResult.await() }
                assertEquals("{}", body.trim(), "断线后应作废在途审批并交还 CLI")
            } finally {
                collector.cancelAndJoin()
            }
        }
    }

    private suspend fun <T> withRealTimeout(block: suspend () -> T): T =
        withContext(Dispatchers.Default) { block() }
}
