package dev.aircontrol.daemon


import dev.aircontrol.daemon.JavaExecutable
import dev.aircontrol.app.protocol.AcpEvent
import dev.aircontrol.app.protocol.AcpHistory
import dev.aircontrol.app.protocol.AcpState
import dev.aircontrol.app.protocol.AcpTurnDone
import dev.aircontrol.app.protocol.AirMessage
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.Error
import dev.aircontrol.app.protocol.FileSearchResult
import dev.aircontrol.app.protocol.Agents
import dev.aircontrol.client.session.AirSession
import dev.aircontrol.daemon.integration.AgentProvider
import dev.aircontrol.daemon.integration.AgentSpec
import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.stop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **手机点一下批准 codex** —— 这条链路的端到端验收。
 *
 * ## 与 `CodexSessionTest` 的分工
 *
 * 那个类验的是**适配器本身**（审批往返、卡片内容、决定映射）。
 * 这个类验的是**接进主流程之后**：手机通过 WebSocket 能不能真的看到那张卡、
 * 点一下决定能不能回到 codex 手里。中间隔着一整套东西 ——
 * `AgentCatalog` 的分流、`openCodexClient`、审批 broker、
 * **以及那个"接收循环里 await 整轮"的死锁陷阱**（ACP 那边就是被
 * `AcpWiringE2ETest` 抓出来的）。**单元测试看不见这一层。**
 *
 * ## 真 codex 只做冒烟，断言打在这上面
 *
 * 真 codex 今天连模型都调不通（凭据坏了，见 `CodexLiveTest`），
 * 而"用户点了批准之后Client客户端收到什么"这件事**必须能被确定性地验证** ——
 * 所以这里用 [FakeCodexAgent]（报文形状照真 codex 抓的）。
 */
class CodexWiringE2ETest {

    private val testGate = TestGate()
    private var engine: ApplicationEngine? = null

    /** 临时目录：绝不让测试碰到用户真实的 `~/.aircontrol`。 */
    private val sandbox: File = Files.createTempDirectory("codex-e2e").toFile().apply { deleteOnExit() }

    /** 假 codex 把"收到的决定"写在这里，测试读它 —— 断言的是**Client客户端真的收到了**。 */
    private val decisionFile: File = File(sandbox, "codex-decision.txt").apply { delete() }

    private fun fakeCodexSpec(): AgentSpec = AgentSpec(
        command = JavaExecutable.path(),
        label = "假 Codex",
        // `appServerCommand()` = command + 这里这些 —— 与真实调用**同构**
        appServerArgs = listOf(
            "-Dfake.codex.decisionFile=${decisionFile.absolutePath}",
            "-cp", System.getProperty("java.class.path"),
            "dev.aircontrol.daemon.FakeCodexAgent",
            "app-server",
        ),
        evidence = "测试用的假 codex（E2E 不依赖本机装了什么 CLI，也不依赖它的账号）",
    )

    private fun startDaemon(): Int {
        val e = DaemonServer(
            port = 0,
            pin = PinCode(fixed = PIN),
            gate = testGate.gate,
            tmux = TmuxSession("aircontrol-codex-e2e-${ProcessHandle.current().pid()}"),
            // ⚠️ **工作目录要显式给** ✓（2026-09-26 加 ✓）：在 macOS 上是 **tmux** 提供的
            //（会话的 `pane_current_path` = 测试 JVM 的 cwd ✓），而 **Windows 上没有 tmux** ✗ →
            // 不给的话它会一路退到**家目录** ✓，于是这条用例去搜 `C:\Users\<你>` ✗
            //（实测：搜出来一堆 `AppData\Local\Microsoft\Edge\…` ✓）。
            // 给成 `user.dir`（= 模块目录 ✓）就等于把 tmux 在 POSIX 上提供的那件事显式补上 ✓。
            cwd = System.getProperty("user.dir"),
            registry = SessionRegistry(File(sandbox, "sessions.tsv")),
            agentProvider = AgentProvider(listOf(fakeCodexSpec())),
            devices = DeviceTokens(File(sandbox, "devices.tsv")),
            perm = PermCode(sandbox.toPath()),
        ).start(wait = false)
        engine = e
        return kotlinx.coroutines.runBlocking { e.resolvedConnectors().first().port }
    }

    /** 与 `AcpWiringE2ETest` 同一套常量（同一个包，直接用）。 */
    companion object {
        const val PIN = "135790"
        const val DEVICE_ID = "codex-e2e-device"
        // ⚠️⚠️ **这一条 2026-09-26 从 8 秒放到 60 秒** ✗✓ —— 两条理由，都是实测出来的 ✓：
        //
        // ① **原来那个 8 秒是给 `runTest` 让路的** ✓（它的默认超时 10 秒 ✓，短一点才能
        //    先打印"我等的是什么、已经收到了什么" ✓）。而这个类**早就改成 `runBlocking`** 了 ✓
        //    （真实调度器 + 真实时间 ✓，见 `runWithSession` ✓）→ 那个上界**不存在了** ✓，
        //    8 秒纯粹是**从别处抄来的** ✓。
        // ② 这条链路里有**两个 JVM 子进程**要起 ✓（假 codex 自己是一个 JVM ✓；
        //    Windows 上还要现场拉起 psmux 的 server ✓）—— 在 2 核机器上，
        //    **光起进程就能吃掉好几秒** ✓，于是"会话就绪"经常赶不上 8 秒 ✗
        //（真机实测：同一个类从 0 红变成 6 红 ✓，而每条单独跑都过 ✓）。
        //    60 秒与 `AcpWiringE2ETest` 对齐 ✓ —— 那个数是被"卡死"验过的 ✓（不是被"慢"逼出来的 ✓）。
        const val TIMEOUT_MS = 60_000L
        const val STOP_GRACE_MS = 1_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }

    @AfterTest
    fun tearDown() {
        runCatching { engine?.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS) }
        testGate.stop()
    }

    private fun runWithSession(
        block: suspend CoroutineScope.(AirSession, List<AirMessage>) -> Unit,
    ) = runBlocking {
        decisionFile.delete()
        val port = startDaemon()
        val session = AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
        val seen = CopyOnWriteArrayList<AirMessage>()
        // 真实调度器：`runTest` 的虚拟时钟会让 connect() 的 withTimeout 立刻到期
        withContext(Dispatchers.Default) {
            val collector = launch { session.messages.collect { seen.add(it) } }
            try {
                delay(100)
                session.connect()
                block(this, session, seen)
            } finally {
                collector.cancelAndJoin()
                runCatching { session.close() }
                delay(300)
            }
        }
    }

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

    private suspend fun waitForDecision(timeoutMs: Long = TIMEOUT_MS): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (decisionFile.exists() && decisionFile.readText().isNotBlank()) return decisionFile.readText()
            delay(50)
        }
        throw AssertionError("codex 那一侧没收到任何决定（文件一直是空的）")
    }

    // ── ① 列表里要说清"这个 CLI 支持结构化"（哪怕底下不是 ACP）──────────────

    /**
     * 手机只关心"能不能开转录视图"，不关心底下是 ACP 还是 app-server。
     * 判据只能由Server服务端给 —— "这个版本的 CLI 真能握手"是Server服务端的事实。
     */
    @Test
    fun `app-server 型的 CLI 在列表里也算结构化`() = runWithSession { _, seen ->
        val agents = awaitIn(seen, "Agents") { it as? Agents }
        // ⚠️ 用**文件名开头**匹配，别用 `endsWith("java")` ✗✓（2026-09-26 ✓）：
        // Windows 上假 codex 的命令是 `…\bin\java.exe` ✓ —— `endsWith("java")` 会漏掉它 ✓
        //（真机实测：列表里明明有它 ✓，断言却报"空" ✗ —— 因为过滤那一步先把它筛掉了 ✓）。
        val fake = agents.available.firstOrNull { File(it.command).name.startsWith("java") }
        assertTrue(fake != null, "假 codex 应当在列表里：${agents.available.map { it.command }}")
        assertTrue(
            fake.acp,
            "配了 app-server 的 CLI 必须标成能开转录视图（否则界面只会给终端）",
        )
    }

    // ── ② 打开 codex 会话：状态 + 转录快照 ─────────────────────────────────

    @Test
    fun `打开 codex 会推来状态与转录快照`() = runWithSession { session, seen ->
        session.openAgent(fakeCodexSpec().command)

        val st = awaitIn(seen, "带 sessionId 的 AcpState") {
            (it as? AcpState)?.takeIf { s -> s.sessionId != null }
        }
        assertEquals("thread-fake-1", st.sessionId, "threadId 要发到手机上")
        assertTrue(
            (st.agentSummary ?: "").contains("app-server"),
            "状态里要说清这条结构化会话是 codex app-server：${st.agentSummary}",
        )
        awaitIn(seen, "AcpHistory") { it as? AcpHistory }
    }

    // ── ③ ★ 核心：手机点"允许" → codex 收到 accept ─────────────────────────

    /**
     * **这就是 L2 那一半的价值所在**：
     * codex 问"这条命令能跑吗" → 手机上出现一张卡（带**完整命令原文**）
     * → 点"允许" → Client客户端收到的决定是 `accept`。
     *
     * 断言打在**假 codex 落盘的决定**上，而不是"我们这边没报错" ——
     * 后者在"我们的答复根本没发出去"时也是绿的 ✗（实测踩过：假 agent 先把
     * 响应分支写错了，两边日志都干净，只有落盘文件能揭穿）。
     */
    @Test
    fun `手机允许之后 codex 收到 accept`() = runWithSession { session, seen ->
        session.openAgent(fakeCodexSpec().command)
        awaitIn(seen, "会话就绪") { (it as? AcpState)?.takeIf { s -> s.sessionId != null } }

        session.acpPrompt("跑一下 date")
        val approval = awaitIn(seen, "审批卡") { it as? ApprovalRequest }

        // 卡片上必须带着完整命令原文 —— 盲批等于安全漏洞
        assertTrue(
            approval.detail.contains("date +%s"),
            "审批卡上要有完整命令原文：${approval.detail}",
        )
        assertTrue(
            approval.detail.contains("/tmp"),
            "工作目录也要（在哪跑很关键）：${approval.detail}",
        )

        session.decideApproval(approval.id, allow = true)
        assertEquals("accept", waitForDecision(), "Client客户端收到的必须是 accept")
    }

    // ── ④ 手机点"拒绝" → codex 收到 decline，而且这一轮照样收尾 ────────────

    /**
     * 拒绝之后**这一轮必须收尾**：收不了尾就说明 CLI 还在等我们的答复，
     * 而界面上会一直显示"正在跑" ✗。
     */
    @Test
    fun `手机拒绝之后 codex 收到 decline 且这一轮收尾`() = runWithSession { session, seen ->
        session.openAgent(fakeCodexSpec().command)
        awaitIn(seen, "会话就绪") { (it as? AcpState)?.takeIf { s -> s.sessionId != null } }

        session.acpPrompt("删掉它")
        val approval = awaitIn(seen, "审批卡") { it as? ApprovalRequest }
        session.decideApproval(approval.id, allow = false)

        assertEquals("decline", waitForDecision())
        awaitIn(seen, "AcpTurnDone") { it as? AcpTurnDone }
    }

    // ── ④.5 ★ token 用量要能到手机上（Phase C 的"成本透明"）─────────────

    /**
     * 手机上的"上下文占用条"靠 `AcpState.usedTokens/contextSize` ——
     * 这两个数必须**真的从 codex 的通知里流到Client客户端**。
     *
     * 断言的是**具体数字**（1250 / 200000）而不是"字段非空"：
     * 非空只能证明"有个数"，证明不了**取的是哪个数** ——
     * 而取错字段（会话累计）正是这里最容易犯、界面上又一眼假的错 ✗。
     */
    @Test
    fun `codex 的 token 用量会流到手机的状态帧上`() = runWithSession { session, seen ->
        session.openAgent(fakeCodexSpec().command)
        // 必须先等会话就绪：openAgent 是异步的，早发的 Prompt 会撞上「还没有结构化会话」
        // → 收到 E_NO_ACP（实测踩到：拿到的是 Error，而 awaitIn 的超时信息里看不出来）。
        awaitIn(seen, "会话就绪") { (it as? AcpState)?.takeIf { s -> s.sessionId != null } }
        session.acpPrompt("跑一下 date")

        val st = awaitIn(seen, "带用量的 AcpState") {
            (it as? AcpState)?.takeIf { s -> s.usedTokens != null && s.contextSize != null }
        }
        assertEquals(1250L, st.usedTokens, "上下文占用要取最近一轮（不是会话累计 9400）")
        assertEquals(200_000L, st.contextSize, "窗口大小要取 modelContextWindow")
        assertTrue(
            (st.usedTokens ?: 0L) * 100 / (st.contextSize ?: 1L) < 100,
            "界面上会算百分比 —— 这个数必须小于 100，否则一眼假",
        )
        // 收尾（假 codex 在等答复，不收尾会漏到下一条用例头上）
        val approval = awaitIn(seen, "审批卡") { it as? ApprovalRequest }
        session.decideApproval(approval.id, allow = true)
        awaitIn(seen, "AcpTurnDone") { it as? AcpTurnDone }
    }

    // ── ④.7 ★ `@` 补全：手机搜文件 → 候选回到手机上 ─────────────────────────

    /**
     * Phase D 的「`@` 文件补全」在协议这一层的样子。
     *
     * 断言两点：① 候选**真的回来了**（不是靠"我们发了请求"就算 ✓）；
     * ② 路径是**绝对路径**（协议给的是相对 root 的 —— 拼错了，手机上插进输入框的
     * 就是一条不存在的路径，而用户只会看到"AI 说找不到文件" ✗）。
     */
    @Test
    fun `手机搜文件会拿回可直接插入的绝对路径`() = runWithSession { session, seen ->
        session.openAgent(fakeCodexSpec().command)
        awaitIn(seen, "会话就绪") { (it as? AcpState)?.takeIf { s -> s.sessionId != null } }

        session.fileSearch("Codex")
        val res = awaitIn(seen, "FileSearchResult") { it as? FileSearchResult }
        assertEquals("Codex", res.query, "回来的结果要带着是哪次查询（手机可能连发几次）")
        assertTrue(res.paths.isNotEmpty(), "应当有候选：$res")
        assertTrue(
            // ⚠️ **不能断言 `startsWith("/")`** ✗✓（POSIX 专属 ✓）：Windows 的绝对路径长这样
            // `C:\Users\…\CodexSession.kt` ✓ —— 用 `File(...).isAbsolute` 才是两边都对的说法 ✓。
            res.paths.all { java.io.File(it).isAbsolute },
            "路径必须是绝对的（协议给的是相对 root 的）：${res.paths}",
        )
        assertTrue(
            res.paths.any { it.endsWith("CodexSession.kt") },
            "至少要有那条最像的：${res.paths}",
        )
        assertEquals(res.paths.size, res.names.size, "paths 与 names 必须一一对应")
    }

    /**
     * 没有 codex 会话时搜文件 → **明确回绝**，不能回一个空列表。
     *
     * 空列表的意思是"这台机器上没有这个文件"，而真相是"这条路现在不支持" ——
     * 混起来用户会去找一个根本不存在的问题 ✗。
     */
    @Test
    fun `没有 codex 会话时搜文件走Server服务端自己的兜底搜索`() = runWithSession { session, seen ->
        // ⚠️ **这条断言的期望被改过（2026-09-23）**，因为它描述的行为被改掉了 ✓：
        // 以前没有 codex 就回一句 `E_NO_FILE_SEARCH`（"文件搜索要 codex 会话"）✗ ——
        // 而"想引用一个文件"跟用哪个 AI **毫无关系** ✗。现在Server服务端自己有一份
        // **有界**的模糊搜索（`files/FileSearch` ✓），codex 只是"更快的那条路" ✓。
        // 保留这条用例，是为了把**新契约**钉在这儿：非 codex 会话**必须拿到结果** ✓。
        session.fileSearch("Codex")
        val res = awaitIn(seen, "FileSearchResult") { it as? FileSearchResult }
        assertTrue(
            seen.none { it is Error && it.code == "E_NO_FILE_SEARCH" },
            "不该再回「要 codex 会话」✗ —— 兜底搜索就是为这个加的 ✓",
        )
        // 结果本身可能为空（临时目录里未必有叫 Codex 的文件 ✓），但**必须给出结果帧** ✓
        assertTrue(res.query == "Codex", "结果要带上查询词（界面据此丢弃过期结果）：${res.query}")
    }

    // ── ⑤ 事件流：agent 的话与命令卡都要来 ─────────────────────────────────

    @Test
    fun `codex 的文本与命令卡都以事件推过来`() = runWithSession { session, seen ->
        session.openAgent(fakeCodexSpec().command)
        awaitIn(seen, "会话就绪") { (it as? AcpState)?.takeIf { s -> s.sessionId != null } }

        session.acpPrompt("跑一下 date")
        awaitIn(seen, "agent 文本事件") {
            (it as? AcpEvent)?.takeIf { e -> e.kind == "agent_message_chunk" && !e.text.isNullOrBlank() }
        }
        val card = awaitIn(seen, "命令卡") {
            (it as? AcpEvent)?.takeIf { e -> e.kind == "tool_call" }
        }
        assertTrue(
            (card.text ?: "").contains("date"),
            "命令卡上要显示命令本身：${card.text}",
        )
        // ⚠️ **必须把这一轮收尾**：假 codex 在等我们的答复，不收尾的话
        // 测试结束时它还挂着 —— 表现是下一条用例开头冒 `UncaughtExceptionsBeforeTest` ✗
        // （跨用例泄漏的报错会算到**别人**头上，最难查）。
        val approval = awaitIn(seen, "审批卡") { it as? ApprovalRequest }
        session.decideApproval(approval.id, allow = true)
        awaitIn(seen, "AcpTurnDone") { it as? AcpTurnDone }
    }
}
