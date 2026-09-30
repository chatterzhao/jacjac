package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.AgentProcess
import dev.aircontrol.daemon.agent.JsonRpcPeer
import dev.aircontrol.daemon.agent.ServerRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * **真机取证**：codex `app-server` 到底会不会向Client客户端要审批、我们的答复它认不认。
 *
 * ## 为什么必须真跑一遍
 *
 * 这条链路上每一步都有"看文档以为对、实际形状不一样"的可能 ——
 * 字段名（`threadId` 还是 `thread_id`？）、`sandbox` 是字符串还是对象、
 * 审批请求挂在哪个 method 上、答复字段究竟叫 `decision` 还是 `outcome`。
 * 猜错任何一个，**症状都是"审批不出现"或"卡住"**，而日志里什么都没有 ✗。
 *
 * 所以这条测试**把真实过程走完并打印原始报文**（带外输出），
 * 后面的适配器就照它写 —— 这也是这个仓库对"通用核心"的一贯要求：
 * **核心的四种形状打假 agent 必过；真实协议能不能通，显式开启作为验收证据。**
 *
 * 跑法（默认不跑，理由同 [AgentProcessTest]：起别人的 CLI，耗时不受控）：
 * ```
 * AIRCONTROL_LIVE_AGENT=1 ./gradlew :daemon:test --tests '*CodexLiveTest'
 * ```
 */
class CodexLiveTest {

    /**
     * 全流程：握手 → 开 thread → 起一轮 → **它来问审批** → 我们答 accept → 这一轮继续。
     */
    @Test
    fun `codex 向Client客户端要命令审批并接受 accept`() = runBlocking {
        if (System.getenv("AIRCONTROL_LIVE_AGENT") != "1") {
            println("[skip] 真实 codex 默认不跑（起别人的 CLI，启动耗时不受控）。开：AIRCONTROL_LIVE_AGENT=1")
            return@runBlocking
        }
        val codex = which("codex")
        if (codex == null) {
            println("[skip] 本机没有 codex —— 这条取证没跑成")
            return@runBlocking
        }

        val workDir = File("/tmp/ac-codex-spike").apply { mkdirs() }
        val transport = AgentProcess.start(listOf(codex, "app-server"))
        val scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

        // 审批请求是**它反过来问我们**：收集起来，主流程等它出现
        val approvals = java.util.concurrent.LinkedBlockingQueue<ServerRequest>()
        // 通知从头就抄下来：审批没出现时，**"它到底干了什么"**只能从通知里看
        val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
        val peer = JsonRpcPeer(transport, scope) { request ->
            println("[带外] 收到Server服务端请求：method=${request.method}")
            println("[带外]   params=${request.params}")
            approvals.put(request)
            // 先回一个"拒绝"，后面再单独验 accept —— 这里只证明**我们能答、它认**
            buildJsonObject { put("decision", "accept") }
        }.start()
        val printer = scope.launch {
            peer.notifications.collect { n ->
                val line = "${n.method} ${n.params.toString().take(240)}"
                seen.add(line)
                println("[带外] 通知 $line")
            }
        }

        try {
            // ① 握手（形状与 AgentProcessTest 里那条一致）
            val init = peer.request(
                "initialize",
                buildJsonObject {
                    putJsonObject("clientInfo") {
                        put("name", "aircontrol")
                        put("version", "0.0.1")
                    }
                },
                timeoutMs = 90_000,
            ).jsonObject
            println("[带外] initialize → userAgent=${init["userAgent"]}")
            peer.notify("initialized", buildJsonObject { })

            // ② 开一个 thread：**approvalPolicy=untrusted**（凡是要跑命令都先问我们）
            val threadResp = peer.request(
                "thread/start",
                buildJsonObject {
                    put("cwd", workDir.absolutePath)
                    put("approvalPolicy", "untrusted")
                    // ⚠️ `sandbox` 是**字符串**（`read-only`/`workspace-write`/`danger-full-access`），
                    // 不是对象 —— 猜成 `{"type":…}` 会被它顶回来（第一次跑就踩到了）。
                    put("sandbox", "read-only")
                },
                timeoutMs = 90_000,
            ).jsonObject
            println("[带外] thread/start → $threadResp")
            val threadId = threadResp["thread"]?.jsonObject?.get("id")?.jsonPrimitive?.content
                ?: threadResp["threadId"]?.jsonPrimitive?.content
                ?: error("thread/start 没给出 threadId，实际返回：$threadResp")

            // ③ 起一轮：让它真去跑一条命令（这样才会有审批）
            val turnResp = peer.request(
                "turn/start",
                buildJsonObject {
                    put("threadId", threadId)
                    putJsonArray("input") {
                        addJsonObject {
                            put("type", "text")
                            put("text", "Run the shell command `date +%s` and tell me the output.")
                        }
                    }
                },
                timeoutMs = 90_000,
            ).jsonObject
            println("[带外] turn/start → $turnResp")

            // ④ 等审批请求（最多 3 分钟：模型要先想一下）
            val deadline = System.currentTimeMillis() + 90_000
            var approval: ServerRequest? = null
            while (approval == null && System.currentTimeMillis() < deadline) {
                approval = approvals.poll(2, java.util.concurrent.TimeUnit.SECONDS)
                // 模型那一层就断了（账号凭据坏了）→ **当场说清楚并退出**，别白等 90 秒 ✗。
                // 这不是我们的协议问题，但也不能让它伪装成"审批没来"。
                if (seen.any { it.contains("Unauthorized") || it.contains("401") }) {
                    println("[带外] ⛔ 账号/模型这条不通（见上面的 401）—— 协议全通、卡在模型调用。")
                    println("[带外]    这条用例今天**验不到审批**；账号修好后重跑即可。")
                    return@runBlocking
                }
            }
            if (approval == null) {
                println("[带外] ⚠️ 没等到审批。这 90 秒里它推来的通知 ${seen.size} 条：")
                seen.takeLast(25).forEach { println("[带外]   · $it") }
            }
            assertTrue(
                approval != null,
                "codex 没有向Client客户端要审批 —— 要么 approvalPolicy 没生效，要么审批挂在别的方法上 " +
                    "（本次收到的Server服务端请求数=${peer.serverRequestCount}，通知 ${seen.size} 条）",
            )
            val params = approval.params.jsonObject
            println("[带外] ★ 审批内容：command=${params["command"]}")
            println("[带外]   cwd=${params["cwd"]}  reason=${params["reason"]}  itemId=${params["itemId"]}")

            // ⑤ 等这一轮跑完（我们上面已经答了 accept）
            val deadline2 = System.currentTimeMillis() + 120_000
            while (System.currentTimeMillis() < deadline2 &&
                seen.none { it.startsWith("turn/completed") }
            ) {
                delay(1_000)
            }
            println("[带外] 这一轮结束时共 ${seen.size} 条通知，最后 12 条：")
            seen.takeLast(12).forEach { println("[带外]   · $it") }
            println("[带外] Server服务端请求总数=${peer.serverRequestCount}（审批走的就是这条路）")
        } finally {
            printer.cancel()
            peer.close()
            scope.cancel()
        }
    }

    /**
     * **`fuzzyFileSearch` 到底长什么样** —— 这条是给 Phase D 的 `@` 补全取证的。
     *
     * 为什么必须真跑：schema 里**只有请求参数**（`query` / `roots`），
     * 结果的形状得从 `fuzzyFileSearch/sessionUpdated` 通知里看，
     * 而"结果是不是走通知、`roots` 该给什么、一次给几条"这些**文档里没写**。
     * 好消息是**它不需要模型**（纯本地文件搜索）—— 所以这台机器模型凭据坏了也能验 ✓。
     */
    @Test
    fun `fuzzyFileSearch 的真实形状`() = runBlocking {
        if (System.getenv("AIRCONTROL_LIVE_AGENT") != "1") {
            println("[skip] 真实 codex 默认不跑。开：AIRCONTROL_LIVE_AGENT=1")
            return@runBlocking
        }
        val codex = which("codex") ?: run { println("[skip] 本机没有 codex"); return@runBlocking }
        val transport = AgentProcess.start(listOf(codex, "app-server"))
        val scope = testScope()
        val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
        val peer = JsonRpcPeer(transport, scope) { null }.start()
        val printer = scope.launch {
            peer.notifications.collect { n ->
                if (n.method.startsWith("fuzzy")) {
                    seen.add("${n.method} ${n.params}")
                    println("[带外] 搜索通知 ${n.method}: ${n.params.toString().take(400)}")
                }
            }
        }
        try {
            peer.request(
                "initialize",
                buildJsonObject { putJsonObject("clientInfo") { put("name", "aircontrol"); put("version", "0.0.1") } },
                timeoutMs = 90_000,
            )
            peer.notify("initialized", buildJsonObject { })
            // ⚠️ 测试 JVM 的工作目录**就是模块目录**（…/daemon）—— 再拼一层 `daemon/`
            // 会指到一个不存在的地方，而它的表现是"搜出来 0 个文件"（不是报错）✗。
            // 实测：第一次就是这么拿到 `{"files":[]}` 的。
            val roots = listOf(System.getProperty("user.dir") + "/src/main/kotlin")
            val resp = peer.request(
                "fuzzyFileSearch",
                buildJsonObject {
                    put("query", "Codex")
                    putJsonArray("roots") { roots.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
                },
                timeoutMs = 60_000,
            )
            println("[带外] fuzzyFileSearch 的**直接响应**：$resp")
            // ⚠️ **结果是直接响应里给的**（`{"files":[…]}`），不是走通知 ——
            // 协议里另有 `fuzzyFileSearch/sessionUpdated` 那套**流式**通知，
            // 但 `fuzzyFileSearch` 这个方法不走它（实测：20 秒 0 条通知）。
            // 我第一次就是想当然按通知写，拿到的是空数组还不知道为什么 ✗。
            val files = resp.jsonObject["files"]?.jsonArray ?: error("响应里没有 files：$resp")
            println("[带外] 命中 ${files.size} 条；第一条 = ${files.firstOrNull()}")
            assertTrue(files.isNotEmpty(), "应当能搜到文件（roots 给对的话）：$resp")
            val first = files.first().jsonObject
            assertTrue(
                first["path"] != null && first["root"] != null,
                "每条结果带 root + path（path 是**相对 root** 的）：$first",
            )
            println("[带外] 20 秒内收到 ${seen.size} 条 fuzzy 通知（本来是 0 —— 见上面的注释）")
        } finally {
            printer.cancel()
            peer.close()
            scope.cancel()
        }
    }

    private fun which(name: String): String? = runCatching {
        val p = ProcessBuilder("which", name).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor()
        out.ifEmpty { null }
    }.getOrNull()
}
