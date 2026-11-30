package dev.aircontrol.daemon


import dev.aircontrol.daemon.JavaExecutable
import dev.aircontrol.daemon.agent.acp.AcpClient
import dev.aircontrol.daemon.agent.acp.AcpBusyException
import dev.aircontrol.daemon.agent.acp.AcpTranscriptEntry
import dev.aircontrol.daemon.integration.AgentSpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **会话生命期与状态**的验收（[AcpClient]）。
 *
 * [dev.aircontrol.daemon.agent.acp.AcpSession] 只管协议；这个类管的是**用起来对不对**：
 * 轮次能不能并发、转录会不会断、卡片会不会刷成两串、未登录时界面有没有路可走。
 *
 * 「点一下没反应」和「看到一行明确的解释」是两种完全不同的体验，
 * 而这个类里几乎每个错都属于**沉默**的那一类 —— 所以每条都要有断言。
 */
class AcpClientTest {

    private val cwd = Files.createTempDirectory("acp-agent-cwd").toFile()

    /**
     * 假 agent 装成一个 [AgentSpec]。
     *
     * `command` 是 `java`，`acpArgs` 把 classpath 和入口类拼上去 ——
     * 于是 `spec.acpCommand()` 就是一条真能起子进程的命令，
     * 不依赖本机装没装 AI CLI。
     */
    private fun fakeSpec(): AgentSpec = AgentSpec(
        command = JavaExecutable.path(),
        label = "假 ACP agent",
        acpArgs = listOf(
            "-cp", System.getProperty("java.class.path"),
            "dev.aircontrol.daemon.FakeAcpAgent",
        ),
        promptImage = true,
        promptAudio = false,
        evidence = "测试用的假 agent",
    )

    private fun tempFile(): File =
        Files.createTempFile("acp-agent", ".txt").toFile().apply { delete() }

    private fun <T> withAgent(
        env: Map<String, String> = emptyMap(),
        events: MutableList<AcpTranscriptEntry>? = null,
        onApproval: suspend (dev.aircontrol.daemon.agent.acp.AcpApproval) -> String? =
            { a -> a.options.firstOrNull { it.kind == "allow_once" }?.id ?: a.options.firstOrNull()?.id },
        // 接收者给 CoroutineScope：测试里要 launch 一个"跑到半路"的轮次，
        // 所以 lambda 内必须有作用域可用
        block: suspend CoroutineScope.(AcpClient) -> T,
    ): T = runBlocking {
        val scope = testScope()
        val agent = AcpClient(
            spec = fakeSpec(),
            cwd = cwd.absolutePath,
            scope = scope,
            onApproval = onApproval,
            onEvent = { events?.add(it) },
        )
        try {
            agent.open(env)
            block(this, agent)
        } finally {
            runCatching { agent.close() }
            scope.cancel()
        }
    }

    private suspend fun awaitTrue(what: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val ok = withTimeoutOrNull(timeoutMs) {
            while (!condition()) delay(20)
            true
        }
        assertEquals(true, ok, "等不到：$what")
    }

    // ── ① 打开会话：状态要齐 ────────────────────────────────────────────────

    /**
     * 打开之后，界面需要的那几样**一次拿到**：会话 id、agent 自报的能力、
     * 成本、命令表。少一样界面就得靠猜。
     */
    @Test
    fun `打开后状态里该有的都有`() = withAgent { agent ->
        val st = agent.state()
        assertEquals(FakeAcpAgent.SESSION_ID, st.sessionId)
        assertNotNull(st.agentSummary, "agent 自报的能力要能显示")
        assertTrue(st.agentSummary!!.contains("ACP v1"), "摘要要带协议版本：${st.agentSummary}")

        // 能力按 **agent 报的**来：假 agent 故意报 image=true / audio=false
        assertEquals(true, st.promptImage)
        assertEquals(false, st.promptAudio, "agent 报 audio=false 就不能当成支持")
        assertEquals(false, st.busy)
        assertTrue(st.authRequired.isEmpty(), "这个 agent 不用登录")
    }

    // ── ② 一轮：转录顺序、成本、命令表 ──────────────────────────────────────

    @Test
    fun `跑完一轮后转录顺序正确、成本和命令表都拿到`() = tempFile().let { f ->
        val events = CopyOnWriteArrayList<AcpTranscriptEntry>()
        withAgent(
            env = mapOf("FAKE_ACP_PERMISSION_FILE" to f.absolutePath),
            events = events,
        ) { agent ->
            val turn = agent.send("你好")
            assertEquals("end_turn", turn.stopReason)

            // 精确到条数：8 条原始更新里，工具卡片的两条合成 1 条 → 7
            awaitTrue("转录补满") {
                agent.transcript().size == FakeAcpAgent.TRANSCRIPT_ENTRIES_PER_TURN
            }
            assertEquals(
                FakeAcpAgent.TRANSCRIPT_ENTRIES_PER_TURN,
                agent.transcript().size,
                "合并没发生的话这里会多一条",
            )
            val kinds = agent.transcript().map { it.kind }

            // 顺序是"边来边渲染"的地基：正文在思考之后、工具在最后
            assertEquals("agent_message_chunk", kinds.first(), "第一条应当是正文：$kinds")
            assertTrue(
                kinds.indexOf("agent_thought_chunk") > kinds.indexOf("agent_message_chunk"),
                "思考块应当排在正文之后：$kinds",
            )
            // 官方 v1 的 11 个变体都要认得，不能落进 unknown
            assertTrue(kinds.none { it == "unknown" }, "有变体没被认出来：$kinds")

            // 会话级状态：成本条要能亮
            val st = agent.state()
            assertNotNull(st.usage, "成本/上下文条要有数据")
            assertEquals(200_000L, st.usage!!.size)
            assertEquals(17223L, st.usage!!.used)
            assertEquals("USD", st.usage!!.costCurrency)
            // 命令面板
            assertEquals(listOf("review"), st.commands.map { it.name })
            assertEquals(false, st.busy, "跑完了就不该还是忙")
        }
        Unit
    }

    /**
     * **同一张工具卡片就地更新，不能刷成两张。**
     *
     * agent 发的是 `tool_call`（开始）+ 若干 `tool_call_update`（进度）。
     * 追加的话手机上会刷出一串几乎一样的卡片，而它们其实是**同一件事**。
     *
     * 而且更新报文**故意不带 title** —— 覆盖式的写法会把卡片标题抹成空，
     * 于是卡片变成一张没有说明的空白。这条同时验这两点。
     */
    @Test
    fun `工具卡片的多次更新合成一张而且不丢标题`() = tempFile().let { f ->
        withAgent(env = mapOf("FAKE_ACP_PERMISSION_FILE" to f.absolutePath)) { agent ->
            agent.send("随便")
            awaitTrue("转录补满") {
                agent.transcript().size == FakeAcpAgent.TRANSCRIPT_ENTRIES_PER_TURN
            }

            val tools = agent.transcript().filter { it.toolCallId == "tc-1" }
            assertEquals(1, tools.size, "同一张卡片只能有一条：$tools")
            assertEquals(
                "rm -rf /tmp/whatever",
                tools[0].text,
                "更新报文没带 title，**不能把已有标题抹掉**",
            )
            assertEquals(
                "completed",
                tools[0].status,
                "状态要跟着更新（卡片要从'跑着呢'变成'跑完了'）",
            )
            assertEquals("tool_call", tools[0].kind, "卡片身份不变，始终是工具卡片")
        }
        Unit
    }

    // ── ③ 一轮没跑完就再发一条：明确拒绝，不排队 ────────────────────────────

    /**
     * **不排队，明确报错。**
     *
     * ACP 一个会话同时只有一轮。排队的话，用户连敲三条会按他没想到的顺序执行，
     * 而他以为只是"发得快了点" —— 这跟 `ApprovalBroker` 拒绝第二条待批
     * 是同一条原则：分辨不清的次序比明确的拒绝更危险。
     *
     * 这里让审批卡**按住不动**，于是第一轮真的停在半路。
     */
    @Test
    fun `上轮未完时再发一条会被明确拒绝而不是排队`() = tempFile().let { f ->
        val gate = CompletableDeferred<String?>()
        withAgent(
            env = mapOf("FAKE_ACP_PERMISSION_FILE" to f.absolutePath),
            onApproval = { gate.await() },
        ) { agent ->
            // async 而不是 launch：要拿它这一轮的结果（Result<AcpTurnResult>）
            val first = async(Dispatchers.Default) { runCatching { agent.send("第一条") } }
            awaitTrue("第一轮进入忙状态") { agent.state().busy }

            val e = runCatching { agent.send("第二条") }.exceptionOrNull()
            assertTrue(e is AcpBusyException, "应当是明确的忙错误，实际 $e")
            assertTrue(
                e!!.message!!.contains("还在跑"),
                "错误信息要能直接给人看：${e.message}",
            )

            // 放开审批，第一轮照常跑完 —— 拒绝第二条不该影响第一条
            gate.complete("opt-0-allow_once")
            val r = first.await().getOrNull()
            assertEquals("end_turn", r?.stopReason, "第一条应当正常结束")
            awaitTrue("忙状态解除") { !agent.state().busy }
        }
        Unit
    }

    @Test
    fun `发送条件不满足时 prompt 不会写到 agent`() = tempFile().let { f ->
        withAgent(env = mapOf("FAKE_ACP_PROMPT_FILE" to f.absolutePath)) { agent ->
            val result = agent.send("这条不该发", canSend = { false })
            assertEquals("cancelled", result.stopReason)
            assertFalse(f.exists(), "prompt 被取消时不能偷偷写到 agent")
        }
    }

    // ── ④ 取消：真的能停下当前这一轮 ────────────────────────────────────────

    /**
     * 取消要真的把那一轮停掉，而且**忙状态要跟着解除** ——
     * 否则用户取消之后界面还是"正在跑"，他就卡在一个假的运行态里。
     */
    @Test
    fun `取消能把当前这轮停下并解除忙状态`() = tempFile().let { f ->
        val gate = CompletableDeferred<String?>()
        withAgent(
            env = mapOf("FAKE_ACP_PERMISSION_FILE" to f.absolutePath),
            onApproval = { gate.await() },
        ) { agent ->
            val turn = async(Dispatchers.Default) { runCatching { agent.send("跑着") } }
            awaitTrue("进入忙状态") { agent.state().busy }

            agent.cancelTurn()

            val r = turn.await().getOrNull()
            assertEquals("cancelled", r?.stopReason, "取消后这一轮应当以 cancelled 结束")
            awaitTrue("忙状态解除") { !agent.state().busy }
            gate.complete(null)   // 放掉被按住的审批，不留悬挂协程
        }
        Unit
    }

    // ── ⑤ 未登录：不能卡住，要给出可走的路 ──────────────────────────────────

    /**
     * **未登录是最常见的拦路虎**（实测 gemini 就是这样）。
     *
     * 这里刻意**不抛异常**：抛了调用方只剩"报错"一种表达，而用户需要的是
     * "用哪种方式登录"。所以状态里带上 agent 自报的登录方式，
     * 而且**区分 terminal 型** —— 那种要另开一个终端窗口。
     */
    @Test
    fun `未登录时状态里给出登录方式而不是卡住`() = withAgent(
        env = mapOf("FAKE_ACP_AUTH_REQUIRED" to "1"),
    ) { agent ->
        val st = agent.state()
        assertEquals(
            listOf("fake-login", "fake-terminal-login"),
            st.authRequired.map { it.id },
            "要把 agent 报的登录方式带出来，界面才有路可走",
        )
        assertEquals(
            listOf(false, true),
            st.authRequired.map { it.isTerminal },
            "terminal 型的要标出来（那种得开终端窗口）",
        )
        assertEquals(null, st.sessionId, "没登录就没有会话")
        assertNotNull(st.agentSummary, "要给一句人能读的说明")

        // 这时候发消息要给出**人话**，不是 NPE 或者一句"会话还没打开"
        val e = runCatching { agent.send("在吗") }.exceptionOrNull()
        assertTrue(e is IllegalStateException, "实际 $e")
        assertTrue(
            e!!.message!!.contains("登录"),
            "要直接说清是登录的问题：${e.message}",
        )
    }

    // ── ⑥ 转录有上限，不会无限涨 ────────────────────────────────────────────

    /**
     * 转录要**有上限**。手机屏幕上看不到几百条，而 daemon 是长驻的 ——
     * 无限涨就是一条慢性内存泄漏。
     */
    @Test
    fun `转录缓冲不会无限增长`() = runBlocking {
        val scope = testScope()
        val f = tempFile()
        val agent = AcpClient(
            spec = fakeSpec(),
            cwd = cwd.absolutePath,
            scope = scope,
            onApproval = { a -> a.options.firstOrNull { it.kind == "allow_once" }?.id ?: a.options.firstOrNull()?.id },
            bufferLimit = 10,
        )
        try {
            agent.open(mapOf("FAKE_ACP_PERMISSION_FILE" to f.absolutePath))
            // 跑两轮，每轮 8 条 —— 超过上限就该开始丢最老的
            repeat(2) { agent.send("第 $it 轮") }
            awaitTrue("转录超过上限") { agent.transcript().size >= 10 }
            assertEquals(
                10,
                agent.transcript().size,
                "超出上限就该丢掉最老的，实际 ${agent.transcript().size}",
            )
        } finally {
            runCatching { agent.close() }
            scope.cancel()
            f.delete()
        }
    }

    /** 审批的决定真的照原样传给Client客户端（这条在 AcpSessionTest 里验过，这里验**经过本类之后**仍然如此）。 */
    @Test
    fun `审批决定经由本类之后仍然原样到达Client客户端`() = tempFile().let { f ->
        val count = AtomicInteger()
        withAgent(
            env = mapOf("FAKE_ACP_PERMISSION_FILE" to f.absolutePath),
            onApproval = { a -> count.incrementAndGet(); a.options.firstOrNull { it.kind == "reject_once" }?.id ?: a.options.lastOrNull()?.id },
        ) { agent ->
            agent.send("别删")
            awaitTrue("Client客户端收到答复") { f.exists() }
            assertEquals(1, count.get(), "审批应当正好问了一次")
            assertTrue(f.readText().contains("opt-1-reject_once"), "拒绝该选 reject_once：${f.readText()}")
        }
        Unit
    }
}
