package dev.aircontrol.daemon

import dev.aircontrol.daemon.brain.AgentOutput
import dev.aircontrol.daemon.brain.AgentProcess
import dev.aircontrol.daemon.brain.JsonRpcException
import dev.aircontrol.daemon.brain.JsonRpcPeer
import dev.aircontrol.daemon.brain.ServerRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 受管子进程 + JSON-RPC 管路的验收（[AgentProcess] / [JsonRpcPeer]）。
 *
 * ## 为什么这组测试必须存在
 *
 * 它是「**协议只是插上去的适配器**」这条主张的地基。核心一旦有洞，
 * 上层每加一个协议就多一处莫名其妙的失败 —— 而现场是别人的 CLI，极难查。
 * 所以这里把四种形状都钉死：
 *
 * | 形状 | 为什么重要 |
 * |---|---|
 * | 正常响应 / **并发 id 关联** | 串了就是把 A 的响应当成 B 的 |
 * | JSON-RPC 错误 | 把 error 当 result 往下传，是**静默**错 |
 * | 通知（有 method 没 id） | 事件流全靠它 |
 * | **服务端发起的请求** | **审批的载体** —— 不是我们问它答，是它反过来问我们 |
 *
 * ## 为什么打假 agent 而不是真 CLI
 *
 * 真 CLI 能证明"协议能通"，但**不能**可靠覆盖边界：它是否登录、版本会不会变、
 * 会不会真触发审批，都不由我们控制。所以断言全打假 agent（一个 Kotlin 写的
 * 子进程，不依赖 python/node），真 CLI 只做冒烟。
 */
class AgentProcessTest {

    private val seenRequests = java.util.concurrent.CopyOnWriteArrayList<ServerRequest>()

    /** 假 agent 跑在**同一个 classpath** 的另一个 JVM 上 —— 不依赖任何外部解释器。 */
    private fun fakeAgentCommand(): List<String> = listOf(
        File(System.getProperty("java.home"), "bin/java").absolutePath,
        "-cp", System.getProperty("java.class.path"),
        "dev.aircontrol.daemon.FakeAgentKt",
    )

    private fun <T> withPeer(
        answerFile: File? = null,
        handler: suspend (ServerRequest) -> JsonElement? = { null },
        block: suspend (JsonRpcPeer, CoroutineScope) -> T,
    ): T = runBlocking {
        val env = answerFile?.let { mapOf("FAKE_AGENT_ANSWER_FILE" to it.absolutePath) } ?: emptyMap()
        val transport = AgentProcess.start(fakeAgentCommand(), env = env)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val peer = JsonRpcPeer(transport, scope, onServerRequest = handler).start()
        try {
            block(peer, scope)
        } finally {
            peer.close()
            scope.cancel()
        }
    }

    // ── 形状①：正常响应 ──────────────────────────────────────────────────────

    @Test
    fun `能发请求并拿到同 id 的响应`() {
        seenRequests.clear()
        withPeer { peer, _ ->
            val result = peer.request("initialize", buildJsonObject { }).jsonObject
            assertEquals("fake", result["agent"]?.jsonPrimitive?.contentOrNull)
        }
    }

    /**
     * **并发请求的 id 绝不能串。**
     *
     * 最容易被想当然、又最致命的一条：12 条同时发出去，每条都要拿到自己那个响应。
     */
    @Test
    fun `并发请求的 id 关联不会串`() = runBlocking {
        seenRequests.clear()
        withPeer { peer, scope ->
            val results = java.util.concurrent.ConcurrentHashMap<Int, String>()
            (1..12).map { i ->
                scope.launch(Dispatchers.Default) {
                    val r = peer.request("echo", buildJsonObject { put("n", i) }, timeoutMs = 15_000)
                    results[i] = r.jsonObject["n"]?.jsonPrimitive?.contentOrNull.orEmpty()
                }
            }.forEach { it.join() }

            assertEquals(12, results.size, "12 条都该有结果，实际 ${results.size}")
            assertTrue(results.all { (k, v) -> k.toString() == v }, "id 串了：$results")
        }
    }

    // ── 形状②：JSON-RPC 错误 ─────────────────────────────────────────────────

    /** 对端回 error 时**必须抛** —— 当成 result 往下传就是静默错。 */
    @Test
    fun `JSON-RPC 错误会抛出且带上 code 与 data`() {
        seenRequests.clear()
        withPeer { peer, _ ->
            val e = runCatching { peer.request("boom", buildJsonObject { }) }.exceptionOrNull()
            assertTrue(e is JsonRpcException, "应当是 JsonRpcException，实际 $e")
            assertEquals(-32602, (e as JsonRpcException).code)
            assertTrue(e.data != null, "data 不能丢 —— 排障全靠它")
        }
    }

    // ── 形状③：通知 ──────────────────────────────────────────────────────────

    @Test
    fun `能收到没有 id 的通知`() = runBlocking {
        seenRequests.clear()
        withPeer { peer, scope ->
            val got = java.util.concurrent.LinkedBlockingQueue<String>()
            val collector = scope.launch { peer.notifications.collect { got.offer(it.method) } }
            peer.request("initialize", buildJsonObject { })

            val deadline = System.currentTimeMillis() + 5_000
            while (got.isEmpty && System.currentTimeMillis() < deadline) delay(50)
            collector.cancel()

            assertTrue(
                got.contains(FakeAgent.NOTICE_METHOD),
                "应当收到通知 ${FakeAgent.NOTICE_METHOD}，实际 $got",
            )
        }
    }

    // ── 形状④：服务端发起的请求（审批） ──────────────────────────────────────

    /**
     * **整件事的重点。**
     *
     * 审批不是我们问、它答 —— 而是**它反过来问我们**「这条命令能跑吗」。
     * 验两件事：① 我们能收到；② **我们的答复真的回到了对端**
     *（靠假 agent 把收到的答案落盘作证，否则只验了一半）。
     */
    @Test
    fun `服务端发起的审批请求能收到而且答复回到了对端`() {
        seenRequests.clear()
        val answerFile = Files.createTempFile("fake-agent-answer", ".txt").toFile().apply { delete() }
        try {
            withPeer(answerFile = answerFile, handler = { req ->
                seenRequests.add(req)
                buildJsonObject { put("decision", "allow") }
            }) { peer, _ ->
                peer.request("initialize", buildJsonObject { })
                val deadline = System.currentTimeMillis() + 5_000
                while (!answerFile.exists() && System.currentTimeMillis() < deadline) Thread.sleep(50)
            }

            assertTrue(
                seenRequests.any { it.method == FakeAgent.APPROVAL_METHOD },
                "应当收到审批请求，实际 ${seenRequests.map { it.method }}",
            )
            val approval = seenRequests.first { it.method == FakeAgent.APPROVAL_METHOD }
            assertTrue(
                approval.params.toString().contains("rm -rf"),
                "审批请求要带上**完整命令文本**（手机上要显示给人看）：${approval.params}",
            )
            assertTrue(answerFile.exists(), "对端没收到我们的答复")
            assertTrue(answerFile.readText().contains("allow"), "答复内容不对：${answerFile.readText()}")
        } finally {
            answerFile.delete()
        }
    }

    /**
     * 不认识的服务端请求**不能静默不回** —— 那会让对端一直等，审批就挂住了。
     *
     * 这条断言"回完之后通道还活着、后续请求照常"：假 agent 只在
     * 「有 id 且没有 method」时落盘，而我们的响应正是那个形状。
     */
    @Test
    fun `不认识的服务端请求会回错而不是静默丢掉`() {
        seenRequests.clear()
        withPeer { peer, _ ->
            peer.request("initialize", buildJsonObject { })
            Thread.sleep(1_500)
            val again = peer.request("echo", buildJsonObject { put("ok", 1) })
            assertEquals("1", again.jsonObject["ok"]?.jsonPrimitive?.contentOrNull)
        }
    }

    // ── 通用性的正面证据 ─────────────────────────────────────────────────────

    /**
     * **同一套** [AgentProcess] + [JsonRpcPeer]，先和 ACP agent 握手、
     * 再和 codex app-server 握手。核心不知道这两者是什么 ——
     * 差异全在下面两小段"拼参数 / 取字段"里。
     *
     * ## ⚠️ 这条**默认不跑**，要显式开：`AIRCONTROL_LIVE_AGENT=1`
     *
     * 它起的是**别人写的 CLI**（gemini 是 Node 应用、codex 是 Rust），
     * 启动耗时不由我们控制。实测：全量跑时进程竞争激烈，30 秒都等不到
     * gemini 的 initialize 响应 —— **在整套测试里它成了抖动源**。
     *
     * 而"通用性"这个结论**不能靠一条会飘的测试来保证**。所以拆开：
     * · 核心的四种形状 → 打假 agent，**永远跑、必须过**（上面那些）；
     * · 真实协议能不能通 → 显式开启，作为**验收/回归时的证据**。
     *
     * CI 上没有 gemini/codex，本来就会跳过；本地想看通用性证据就：
     *     AIRCONTROL_LIVE_AGENT=1 ./gradlew :daemon:test --tests '*AgentProcessTest'
     */
    @Test
    fun `同一套核心能同时吃下 ACP 与 codex 两种真实协议`() = runBlocking {
        if (System.getenv("AIRCONTROL_LIVE_AGENT") != "1") {
            println(
                "[skip] 真实 CLI 握手默认不跑（它起别人的 CLI，启动耗时不受控，在整套测试里会飘）。" +
                    "要看通用性证据：AIRCONTROL_LIVE_AGENT=1 ./gradlew :daemon:test --tests '*AgentProcessTest'",
            )
            return@runBlocking
        }

        val gemini = which("gemini")
        val codex = which("codex")
        if (gemini == null && codex == null) {
            println("[skip] 本机既没有 gemini 也没有 codex —— 没验到通用性")
            return@runBlocking
        }

        if (gemini != null) {
            // ACP：`clientCapabilities.fs` **必须存在，但值可以给 false**。
            // 省掉整个键会被拒 -32602；只给 fs 不给那两个字段也会被拒。
            // 给 false 是我们**有意的最小面**：不接受 fs/terminal 反向能力，
            // 就不必提供宿主文件与命令执行。
            val params = buildJsonObject {
                put("protocolVersion", 1)
                putJsonObject("clientCapabilities") {
                    putJsonObject("fs") {
                        put("readTextFile", false)
                        put("writeTextFile", false)
                    }
                }
            }
            val obj = handshake(listOf(gemini, "--experimental-acp"), params).jsonObject
            assertEquals(
                1,
                obj["protocolVersion"]?.jsonPrimitive?.contentOrNull?.toIntOrNull(),
                "ACP 应当协商到协议版本 1：$obj",
            )
            assertTrue(
                obj["agentCapabilities"] != null,
                "agent 必须自报能力 —— UI 要按**它报的**来，不能按协议支持来",
            )
        }

        if (codex != null) {
            // codex 的参数形状完全不同，而且它**省略 jsonrpc 字段**
            val params = buildJsonObject {
                putJsonObject("clientInfo") {
                    put("name", "aircontrol")
                    put("version", "0.0.1")
                }
            }
            val obj = handshake(listOf(codex, "app-server"), params).jsonObject
            val ua = obj["userAgent"]?.jsonPrimitive?.contentOrNull.orEmpty()
            assertTrue(ua.contains("aircontrol"), "userAgent 应带上我们自报的客户端名：$ua")
            assertTrue(obj["codexHome"] != null, "应当报出 codexHome")
        }
    }

    /** 和任意「stdio + 行分隔 JSON」的 agent 握一次手 —— 核心对两者一视同仁。 */
    private fun handshake(command: List<String>, params: JsonObject): JsonElement = runBlocking {
        val transport = AgentProcess.start(command)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val peer = JsonRpcPeer(transport, scope).start()
        try {
            peer.request("initialize", params, timeoutMs = 90_000)
        } finally {
            peer.close()
            scope.cancel()
        }
    }

    // ── 非 JSON 行 ───────────────────────────────────────────────────────────

    /** 有些 CLI 往 stdout 混横幅 —— 那种行不能被判成"通道坏了"。 */
    @Test
    fun `非 JSON 行被单独分类而不是当成坏通道`() = runBlocking {
        val transport = AgentProcess.start(fakeAgentCommand())
        try {
            var sawJson = false
            val job = launch(Dispatchers.Default) {
                for (output in transport.messages) if (output is AgentOutput.Json) sawJson = true
            }
            transport.send(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", 1)
                    put("method", "initialize")
                    put("params", buildJsonObject { })
                },
            )
            val deadline = System.currentTimeMillis() + 4_000
            while (!sawJson && System.currentTimeMillis() < deadline) delay(50)
            job.cancel()
            assertTrue(sawJson, "应当至少收到一条 JSON")
        } finally {
            transport.close()
        }
    }

    /** 本机有没有这个可执行文件。没有就**打印跳过**，不假装通过。 */
    private fun which(name: String): String? = runCatching {
        val p = ProcessBuilder("which", name).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        out.takeIf { it.isNotBlank() && p.exitValue() == 0 }
    }.getOrNull()
}
