package dev.aircontrol.daemon

import dev.aircontrol.client.protocol.AcpState
import dev.aircontrol.client.protocol.AirMessage
import dev.aircontrol.client.protocol.Agents
import dev.aircontrol.client.protocol.Error
import dev.aircontrol.client.protocol.FileSearchResult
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
 * **真 codex + 真 daemon + 真 WS** 的端到端：手机搜文件，拿回**真实文件索引**里的路径。
 *
 * ## 为什么这条能跑，而审批那条跑不了
 *
 * `fuzzyFileSearch` 是**纯本地**的（codex 自带索引，不碰模型）—— 所以这台机器上
 * **模型凭据坏了也不影响它** ✓。而"审批"要模型真去跑命令，那条今天验不到
 *（见 `CodexLiveTest` 里的 401）。
 *
 * ## 它比假 agent 多验了什么
 *
 * 假 agent 验的是"我们的接线对不对"；这条验的是**真实索引那一段**：
 * roots 给得对不对（给错了就是空结果，而不是报错 ✗）、路径拼得对不对
 *（协议给的是相对 root 的）、真实文件长什么样。**这两段只有真 codex 能验。**
 *
 * 跑法（默认跳过）：
 * ```
 * AIRCONTROL_LIVE_DAEMON=1 ./gradlew :daemon:test --tests '*CodexLiveE2ETest'
 * ```
 */
class CodexLiveE2ETest {

    private val testGate = TestGate()
    private var engine: ApplicationEngine? = null
    private val sandbox: File = Files.createTempDirectory("codex-live-e2e").toFile().apply { deleteOnExit() }

    /** 用**真的** codex（不是假 agent）—— 这条的全部价值就在这儿。 */
    private fun realCodexSpec(): AgentSpec = AgentSpec(
        command = File(System.getProperty("user.home"), ".local/bin/codex").absolutePath,
        label = "Codex（真的）",
        appServerArgs = listOf("app-server"),
        evidence = "真机 live 用：codex app-server",
    )

    private fun startDaemon(): Int {
        val e = DaemonServer(
            port = 0,
            pin = PinCode(fixed = PIN),
            gate = testGate.gate,
            // ⚠️ **cwd 必须是仓库根**：文件搜索的 roots 就是它（`agentCwd()`）——
            // 给错了拿到的是空结果，而空结果看起来像"这台机器上没有这个文件" ✗
            tmux = TmuxSession("aircontrol-codex-live-${ProcessHandle.current().pid()}"),
            registry = SessionRegistry(File(sandbox, "sessions.tsv")),
            agentProvider = AgentProvider(listOf(realCodexSpec())),
            devices = DeviceTokens(File(sandbox, "devices.tsv")),
            perm = PermCode(sandbox.toPath()),
        ).start(wait = false)
        engine = e
        return kotlinx.coroutines.runBlocking { e.resolvedConnectors().first().port }
    }

    @AfterTest
    fun tearDown() {
        runCatching { engine?.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS) }
        testGate.stop()
    }

    @Test
    fun `真 codex 的文件搜索能拿回仓库里的真文件`() = runBlocking {
        // ⚠️ 用 `runBlocking` 而不是 `runTest`：这些 E2E 本来就要**真实调度器与真实时间**
        // （`runTest` 的虚拟时钟会让 `withTimeout` 立刻到期，harness 里已经为此套了一层
        //  `withContext(Dispatchers.Default)`）；而且 `runTest` 会把"测试之外冒出来的
        // 未捕获异常"算到**下一条用例**头上 —— 实测被这条坑过好几次 ✗。
        if (System.getenv("AIRCONTROL_LIVE_DAEMON") != "1") {
            println("[skip] 真机 E2E 默认不跑（要一个真的 codex）。开：AIRCONTROL_LIVE_DAEMON=1")
            return@runBlocking
        }
        val codex = File(System.getProperty("user.home"), ".local/bin/codex")
        if (!codex.canExecute()) {
            println("[skip] 本机没有可执行的 codex：${codex.path}")
            return@runBlocking
        }
        val port = startDaemon()
        val session = AirSession("127.0.0.1", port, PIN, deviceId = DEVICE_ID)
        val seen = CopyOnWriteArrayList<AirMessage>()
        withContext(Dispatchers.Default) {
            val collector = launch { session.messages.collect { seen.add(it) } }
            try {
                delay(100)
                session.connect()
                session.openAgent(realCodexSpec().command)
                // 会话就绪（thread/start 完成）—— 不然搜索会撞上"还没有结构化会话"
                val opened = awaitIn(seen, "带 threadId 的 AcpState") {
                    (it as? AcpState)?.takeIf { s -> s.sessionId != null }
                }
                println("[带外] 真 codex 会话：${opened.agentSummary}")
                println("[带外] agents 列表里有 codex 吗：" +
                    (seen.filterIsInstance<Agents>().firstOrNull()?.available?.map { it.command }))

                session.fileSearch("Codex")
                val res = awaitIn(seen, "FileSearchResult") { it as? FileSearchResult }
                println("[带外] 真机搜索命中 ${res.paths.size} 条：")
                res.paths.take(8).forEach { println("[带外]   · $it") }

                assertTrue(res.paths.isNotEmpty(), "真 codex 应当能搜到文件（空 = roots 给错了）")
                assertTrue(
                    res.paths.all { it.startsWith("/") },
                    "路径必须是绝对的：${res.paths}",
                )
                assertTrue(
                    res.paths.any { it.contains("aircontrol") || it.contains("Codex") },
                    "命中的应当是仓库里的东西：${res.paths}",
                )
                // 每条都得**真的存在**：拼错 root 的表现就是"路径看起来像真的、其实不存在" ✗
                res.paths.forEach { p ->
                    assertTrue(File(p).exists(), "搜出来的路径必须真实存在：$p")
                }
                assertTrue(
                    seen.none { it is Error && it.code == "E_NO_FILE_SEARCH" },
                    "不该回「不支持」—— 这条会话就是 codex",
                )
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
        timeoutMs: Long = 60_000,
        pick: (AirMessage) -> T?,
    ): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            seen.firstNotNullOfOrNull(pick)?.let { return it }
            delay(100)
        }
        throw AssertionError("等不到：$what。已经收到的：${seen.map { it::class.simpleName }}")
    }

    companion object {
        const val PIN = "246810"
        const val DEVICE_ID = "codex-live-e2e"
        const val STOP_GRACE_MS = 1_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
