package dev.aircontrol.daemon


import dev.aircontrol.daemon.JavaExecutable
import dev.aircontrol.daemon.agent.ServerRequest
import dev.aircontrol.daemon.agent.acp.AcpApproval
import dev.aircontrol.daemon.agent.codex.CodexEvent
import dev.aircontrol.daemon.agent.codex.CodexSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * codex `app-server` 适配器：**审批这条路的确定性测试**。
 *
 * ## 为什么打假 agent 上
 *
 * 真 codex 能不能通不由我们控制 —— 实测这台机器上 **codex 自己的模型凭据是坏的**
 * （`codex exec` 直接 401，见 `CodexLiveTest` 的输出），所以"模型真的跑命令、
 * 真的来问审批"这条**今天验不到** ✗。但**我们这一半必须能被确定性地验证**：
 * 报文形状对不对、决定回没回到Client客户端、没人决定时我们会回什么。
 *
 * 这些全都能在假 agent 上钉死 —— 假 agent 的报文形状**是照真 codex 抓下来的**。
 */
class CodexSessionTest {

    private fun javaBin() = JavaExecutable.path()

    /**
     * 起一个假的 codex app-server。
     *
     * 参数里那个 `app-server` 是**故意留的**：真命令就是 `codex app-server`，
     * 所以假 agent 也必须能在多一个参数的情况下跑起来（不然测试与真实调用不同构）。
     *
     * ⚠️ **[events] 必须是并发安全的列表**（默认已经给了 `CopyOnWriteArrayList`）：
     * 事件由会话的**通知协程**追加，测试线程同时在读它 —— 用普通 `MutableList`
     * 会 `ConcurrentModificationException`，而那个异常是在**协程里**抛的、
     * 逃成未捕获异常，最后算到**下一条用例**头上（实测：全量跑时看到的是别的用例红 ✗，
     * 排查了半天才发现根因在另一条用例里）。这条吃过一次，别再改回去。
     */
    private fun <T> withFakeCodex(
        decisionFile: File,
        onApproval: suspend (AcpApproval) -> Boolean?,
        events: MutableList<CodexEvent> = java.util.concurrent.CopyOnWriteArrayList(),
        ask: Boolean = true,
        block: suspend CoroutineScope.(CodexSession) -> T,
    ): T = runBlocking {
        val scope = testScope()
        val session = CodexSession.open(
            command = listOf(
                javaBin(),
                "-Dfake.codex.decisionFile=${decisionFile.absolutePath}",
                "-cp", System.getProperty("java.class.path"),
                "dev.aircontrol.daemon.FakeCodexAgent",
                "app-server",
            ),
            cwd = Files.createTempDirectory("fake-codex-cwd").toFile().absolutePath,
            scope = scope,
            onApproval = onApproval,
            onEvent = { events.add(it) },
        )
        try {
            block(session)
        } finally {
            session.close()
            scope.cancel()
        }
    }

    // ── 审批往返 ─────────────────────────────────────────────────────────

    @Test
    fun `允许 → Client客户端收到的决定是 accept`() {
        val decision = Files.createTempFile("codex-decision", ".txt").toFile().apply { delete() }
        val events = java.util.concurrent.CopyOnWriteArrayList<CodexEvent>()
        withFakeCodex(decision, onApproval = { true }, events = events) { session ->
            assertEquals("thread-fake-1", session.info?.threadId)
            assertEquals("fake-model", session.info?.model)
            session.send("跑一下 date")
            waitFor { decision.exists() && decision.readText().isNotBlank() }
            assertEquals("accept", decision.readText(), "Client客户端收到的必须是 accept")
            // ⚠️ **结束通知要等** ✓✓（2026-09-25 修，它 flaky 过一次 ✓，而发版闸是"全量绿"✓）：
            // 那条通知在**Client客户端进程收尾之后**才到 ✓ —— 块一结束就断言会撞竞态 ✗
            //（实测：全量里红一次 ✓、单独重跑三次全绿 ✓ = 典型的"跑得快就过、跑得慢就红" ✓）。
            waitFor { events.any { it is CodexEvent.TurnFinished } }
        }
        assertTrue(
            events.any { it is CodexEvent.AgentText },
            "agent 的文本增量应当被翻成事件：$events",
            )
        assertTrue(
            events.any { it is CodexEvent.TurnFinished },
            "这一轮应当有结束通知：$events",
        )
    }

    @Test
    fun `拒绝 → Client客户端收到的决定是 decline`() {
        val decision = Files.createTempFile("codex-decision", ".txt").toFile().apply { delete() }
        withFakeCodex(decision, onApproval = { false }) { session ->
            session.send("跑一下 date")
            waitFor { decision.exists() && decision.readText().isNotBlank() }
            assertEquals("decline", decision.readText())
        }
    }

    /**
     * **没人决定**（没手机在线 / 超时）→ `decline`，交回 codex 自己的策略。
     *
     * 与 ACP 那条同一条规矩：**我们是管道，不替水源做决定**。
     * 更不能"默认允许" —— 那等于偷偷替用户点了批准 ✗。
     */
    @Test
    fun `没人决定时回 decline 而不是偷偷允许`() {
        val decision = Files.createTempFile("codex-decision", ".txt").toFile().apply { delete() }
        withFakeCodex(decision, onApproval = { null }) { session ->
            session.send("跑一下 date")
            waitFor { decision.exists() && decision.readText().isNotBlank() }
            assertEquals("decline", decision.readText(), "没人决定时绝不能回 accept")
        }
    }

    /** 没有问题要问时，这一轮照样能正常收尾（不能把"没有审批"当成异常）。 */
    @Test
    fun `没有审批的一轮也能正常收尾`() {
        val events = java.util.concurrent.CopyOnWriteArrayList<CodexEvent>()
        val decision = Files.createTempFile("codex-decision", ".txt").toFile().apply { delete() }
        withFakeCodex(decision, onApproval = { true }, events = events, ask = false) { session ->
            session.send("随便聊聊")
            waitFor { events.any { it is CodexEvent.TurnFinished } }
        }
        assertTrue(events.any { it is CodexEvent.TurnFinished }, "应当收到 turn/completed：$events")
    }

    /**
     * **token 用量必须取"最近一轮"，不能取"会话累计"** —— 这条守的是一个会一眼露馅的错。
     *
     * `last.totalTokens` 是当前上下文占用（这里 1250），`total.totalTokens` 是会话累计（9400）。
     * 拿错了，手机上那条占用条会一路涨到超过窗口，显示成 `上下文 4700%` ✗ ——
     * 而"百分比超过 100"是用户一眼就知道在撒谎的数字。
     */
    @Test
    fun `用量取最近一轮而不是会话累计`() {
        val events = java.util.concurrent.CopyOnWriteArrayList<CodexEvent>()
        val decision = Files.createTempFile("codex-decision", ".txt").toFile().apply { delete() }
        withFakeCodex(decision, onApproval = { true }, events = events) { session ->
            session.send("跑一下 date")
            waitFor { events.any { it is CodexEvent.Usage } }
        }
        val usage = events.filterIsInstance<CodexEvent.Usage>().first()
        assertEquals(1250L, usage.usedTokens, "上下文占用要取 last.totalTokens，不是 total.totalTokens")
        assertEquals(200_000L, usage.contextSize, "窗口大小取 modelContextWindow")
        assertEquals(9400L, usage.sessionTotalTokens, "会话累计单独给，不冒充上下文占用")
        assertTrue(
            (usage.usedTokens ?: 0L) < (usage.contextSize ?: 1L),
            "占用不该大于窗口（拿错字段就会这样）",
        )
    }

    // ── 审批卡的内容（纯函数，不需要起进程）──────────────────────────────

    /**
     * 卡片上必须带着**完整命令原文** —— 用户要看清才敢批。
     *
     * 这不是"顺手多给点信息"：手机上的批准按钮一点就是真的执行 ✗，
     * 只给一句"要跑一条命令"等于让用户盲批（`ApprovalRequest` 的注释里写过这条）。
     */
    @Test
    fun `命令审批卡带全命令原文和目录`() {
        val card = CodexSession.commandApproval(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"command":"rm -rf /tmp/xx","cwd":"/Users/me/project","reason":"清理"}""",
            ).let { it as kotlinx.serialization.json.JsonObject },
        )
        assertEquals("命令执行", card.tool)
        assertTrue(card.detail.contains("rm -rf /tmp/xx"), "命令原文必须在卡上：${card.detail}")
        assertTrue(card.detail.contains("/Users/me/project"), "工作目录也要（在哪跑很关键）：${card.detail}")
        assertTrue(card.detail.contains("清理"), "它给的原因要转达（用户凭这个判断）：${card.detail}")
    }

    /**
     * 选项里**必须有"仅此一次"**，否则界面上只剩"永久决定"两个按钮 ✗。
     *
     * 这条和 `ApprovalRequest.alwaysOnly` 是同一个坑：用户以为是这一次，
     * 实际后果是"这个会话里都允许" —— 盲批等于安全漏洞。
     */
    @Test
    fun `审批选项里有仅此一次的`() {
        val kinds = CodexSession.CODEX_DECISIONS.map { it.kind }
        assertTrue(kinds.any { it == "allow_once" }, "必须有「仅此一次」：$kinds")
        assertTrue(kinds.any { it == "reject_once" }, "拒绝也要有一次性的：$kinds")
    }

    /**
     * 认不出的Server服务端请求 → 回 `null`（核心按 JSON-RPC 回 -32601）。
     *
     * **不能静默不回**：那会让Client客户端一直等 ✗（审批就是这么挂住的）。
     */
    @Test
    fun `认不出的Server服务端请求返回 null`() = runBlocking {
        val unknown = ServerRequest(
            id = kotlinx.serialization.json.JsonPrimitive(1),
            method = "item/tool/requestUserInput",
            params = buildJsonObject { put("question", "?") },
        )
        assertNull(CodexSession.handleServerRequest(unknown) { true })
    }

    private suspend fun waitFor(timeoutMs: Long = 20_000, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && !check()) delay(50)
    }
}
