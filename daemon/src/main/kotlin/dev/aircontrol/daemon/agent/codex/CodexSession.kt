package dev.aircontrol.daemon.agent.codex

import dev.aircontrol.daemon.agent.AgentProcess
import dev.aircontrol.daemon.agent.JsonRpcPeer
import dev.aircontrol.daemon.agent.ServerRequest
import dev.aircontrol.daemon.agent.acp.AcpApproval
import dev.aircontrol.daemon.agent.acp.AcpOption
import kotlinx.coroutines.CoroutineScope
// ⚠️ `consumeEach` **要显式导入** ✗✓（不然编译报 Unresolved reference ✓）——
// `ReceiveChannel` 的 `for` 在两个候选实现之间有歧义 ✓，所以这边也照 ACP 那条用 consumeEach ✓。
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.Closeable

/**
 * codex `app-server` 适配器 —— L2 的另一半（[structured-agents.md] §9.2）。
 *
 * ## 为什么要有它
 *
 * 终端那条路（tmux）对任何 CLI 都能用，但**审批只能靠"在终端里按 y"** ——
 * 手机上看到的是一屏字节流，用户得自己看懂"它在问什么"再打字回答 ✗。
 * `app-server` 把这件事变成了**结构化的一问一答**：它发一个Server服务端请求，
 * 里面带着**完整命令文本**，我们回一个决定。这正是"手机上点一下批准"的底座。
 *
 * ## 与 ACP 那条的关系：**共用同一套核心与同一张审批卡**
 *
 * [JsonRpcPeer] 与 [AgentProcess] 对两者一视同仁（`AgentProcessTest` 里
 * 同一份代码先握 ACP、再握 codex 的手，是实测过的）。审批也被翻成**已有的**
 * [AcpApproval] —— 于是**Client客户端一行都不用改**，就多支持了第二大 CLI。
 *
 * ## 字段形状全部来自**官方 schema + 真机实测**，不按印象
 *
 * schema 是本机生成的：`codex app-server generate-json-schema --out DIR`（39 个文件）。
 * 三处实测踩到的形状，写在这里免得下次再猜：
 *
 * 1. **`sandbox` 是字符串**（`read-only` / `workspace-write` / `danger-full-access`），
 *    **不是对象** —— 写成 `{"type":…}` 会被顶回来：
 *    `unknown variant \`type\`, expected one of \`read-only\`, …`。
 * 2. **threadId 在 `result.thread.id`**，不是 `result.threadId`。
 * 3. **审批挂在 `item/commandExecution/requestApproval`**（文件改动是
 *    `item/fileChange/requestApproval`），**回的是 `{"decision": …}`**，
 *    取值 `accept` / `acceptForSession` / `decline` / `cancel`（后两个里
 *    `cancel` 会**连这一轮一起打断**）。
 *
 * ## 我们不替 CLI 做裁决
 *
 * 没手机在线、或者超时 → 回 `decline`（"用户没决定"），把决定权交回 codex 自己的策略。
 * 与 ACP 那条同一条规矩：**我们是管道，不替水源做决定**。
 */
class CodexSession private constructor(
    private val transport: AgentProcess,
    private val peer: JsonRpcPeer,
    private val scope: CoroutineScope,
    /** 有审批要问人时调它：true=允许、false=拒绝、null=没意见（交回 CLI）。 */
    private val onApproval: suspend (AcpApproval) -> Boolean?,
    private val onEvent: suspend (CodexEvent) -> Unit,
) : Closeable {

    @Volatile
    private var threadId: String? = null

    /** 最近一次 `thread/start` 报回来的信息（Client客户端要显示模型名/工作目录）。 */
    @Volatile
    var info: CodexInfo? = null
        private set

    private var eventsJob: kotlinx.coroutines.Job? = null

    /**
     * 起一个 thread。
     *
     * [approvalPolicy] 用 `untrusted`：**凡是要跑命令都先问我们**。
     * 用户授权更宽的政策（比如 `never` + `danger-full-access`）是**用户的选择**，
     * 不该由适配器替他决定 —— 这个字段最后来自设置项。
     */
    suspend fun open(cwd: String, approvalPolicy: String = "untrusted", timeoutMs: Long = 60_000) {
        val init = peer.request(
            "initialize",
            buildJsonObject {
                putJsonObject("clientInfo") {
                    put("name", "aircontrol")
                    put("version", dev.aircontrol.daemon.protocol.DAEMON_VERSION)
                }
            },
            timeoutMs = timeoutMs,
        ).jsonObject
        peer.notify("initialized", buildJsonObject { })

        val started = peer.request(
            "thread/start",
            buildJsonObject {
                put("cwd", cwd)
                put("approvalPolicy", approvalPolicy)
                // 字符串，不是对象 —— 见类注释 ①
                put("sandbox", "read-only")
            },
            timeoutMs = timeoutMs,
        ).jsonObject
        val thread = started["thread"]?.jsonObject ?: started
        val id = thread["id"]?.jsonPrimitive?.contentOrNull
            ?: error("thread/start 没给出 id，实际返回：$started")
        threadId = id
        info = CodexInfo(
            threadId = id,
            model = started["model"]?.jsonPrimitive?.contentOrNull,
            cwd = started["cwd"]?.jsonPrimitive?.contentOrNull ?: cwd,
            approvalPolicy = started["approvalPolicy"]?.jsonPrimitive?.contentOrNull,
        )
        eventsJob = scope.launch {
            peer.notifications.collect { n -> handleNotification(n.method, n.params) }
        }
    }

    /**
     * 发一轮。返回 turnId。
     *
     * **不挂到这一轮结束**：一轮可能要几分钟，而中间它还会来问审批 ——
     * 挂住等它 = 审批答复永远处理不到（那个死锁 ACP 那边踩过，见 `AcpWiringE2ETest`）。
     */
    suspend fun send(text: String, timeoutMs: Long = 60_000): String {
        val id = threadId ?: error("还没 open() 就 send()")
        val resp = peer.request(
            "turn/start",
            buildJsonObject {
                put("threadId", id)
                putJsonArray("input") {
                    addJsonObject {
                        put("type", "text")
                        put("text", text)
                    }
                }
            },
            timeoutMs = timeoutMs,
        ).jsonObject
        return resp["turn"]?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
            ?: error("turn/start 没给出 id，实际返回：$resp")
    }

    /** 打断当前这一轮（手机上的"停"）。 */
    suspend fun interrupt(timeoutMs: Long = 15_000) {
        val id = threadId ?: return
        runCatching {
            peer.request("turn/interrupt", buildJsonObject { put("threadId", id) }, timeoutMs)
        }
    }

    /**
     * 模糊找文件 —— Phase D 的 `@` 补全要的就是它（codex 自带索引，不用我们扫盘）。
     *
     * ⚠️ **结果是"直接响应"里给的**（`{"files":[…]}`），**不是**走
     * `fuzzyFileSearch/sessionUpdated` 那套流式通知 —— 协议里两套都有，
     * 但这个方法不走通知（实测：真机 20 秒 0 条通知，而响应里 6 条命中）。
     * 想当然按通知写的话，拿到的是空数组、还不知道为什么 ✗。
     *
     * 每条结果里的 `path` 是**相对 `root`** 的（实测形状）→ 这里**拼成绝对路径**再给上层，
     * 否则手机插进输入框的路径是错的（而"路径错了"在手机上看起来只是"AI 说找不到文件" ✗）。
     *
     * ⚠️ **拼接要用 `File(root, rel)`，不能手写 `"$root/$rel"`** ✗✓（2026-09-26 修 ✓）：
     * 手写斜杠在 POSIX 上没问题 ✓，而 Windows 上会拼出
     * `C:\Users\你/src/Foo.kt` 这种**混着两种分隔符**的路径 ✗✓
     *（真机实测就是这么被测试抓住的 ✓）。`File` 在两个平台都会给出**本机规矩**的路径 ✓。
     */
    suspend fun fuzzyFileSearch(
        query: String,
        roots: List<String>,
        timeoutMs: Long = 15_000,
    ): List<CodexFileMatch> {
        if (query.isBlank()) return emptyList()
        val resp = peer.request(
            "fuzzyFileSearch",
            buildJsonObject {
                put("query", query)
                putJsonArray("roots") { roots.forEach { add(JsonPrimitive(it)) } }
            },
            timeoutMs = timeoutMs,
        )
        val files = runCatching { resp.jsonObject["files"]?.jsonArray }.getOrNull() ?: return emptyList()
        return files.mapNotNull { el ->
            val o = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
            val root = o["root"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val rel = o["path"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (rel.isEmpty()) return@mapNotNull null
            CodexFileMatch(
                // 已经是绝对路径就照用 ✓；否则按本平台规矩拼 ✓（`File(rel)` 是绝对的时 `File(root, rel)` 会忽略 root ✓）
                path = java.io.File(rel).takeIf { it.isAbsolute }?.path ?: java.io.File(root, rel).path,
                fileName = o["file_name"]?.jsonPrimitive?.contentOrNull ?: rel.substringAfterLast('/'),
                matchType = o["match_type"]?.jsonPrimitive?.contentOrNull ?: "file",
                score = o["score"]?.jsonPrimitive?.intOrNull ?: 0,
            )
        }
    }

    /** 通知 → 事件。**只翻我们真的会显示的那几种**，别的丢掉（协议有 81 种）。 */
    private suspend fun handleNotification(method: String, params: JsonElement) {
        val obj = runCatching { params.jsonObject }.getOrNull() ?: return
        when (method) {
            "item/agentMessage/delta" -> {
                val text = deltaText(obj) ?: return
                onEvent(CodexEvent.AgentText(text))
            }
            "item/commandExecution/outputDelta" -> {
                val text = deltaText(obj) ?: return
                onEvent(CodexEvent.CommandOutput(text))
            }
            "item/started" -> {
                val item = obj["item"]?.jsonObject ?: return
                if (item["type"]?.jsonPrimitive?.contentOrNull == "commandExecution") {
                    val cmd = item["command"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (cmd.isNotEmpty()) onEvent(CodexEvent.CommandStarted(cmd))
                }
            }
            "error" -> {
                val message = obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                    ?: obj["message"]?.jsonPrimitive?.contentOrNull
                if (message != null) onEvent(CodexEvent.Error(message))
            }
            // 上下文/token 用量（Phase C 的"成本透明"）。
            //
            // ⚠️ 三个数里**只有两个能用**，这个取舍要写清楚：
            // · `contextSize` = `modelContextWindow` —— 协议直接给的窗口大小 ✓
            // · `usedTokens` 取 **`last.totalTokens`**（最近一轮的输入+输出 ≈ 当前上下文占用）。
            //   **不能取 `total`** —— 那是"这个会话累计用掉多少"，会一路涨到超过窗口，
            //   界面上就会出现 `上下文 340%（…）` 这种一眼假的数字 ✗。
            // · **成本**：codex 这份通知里**没有金额**（只有 token）→ 我们就**不报成本**，
            //   界面上那条成本不显示（协议里写死：拿不到就 null，**显示 0 等于撒谎**）。
            "thread/tokenUsage/updated" -> {
                val usage = obj["tokenUsage"]?.jsonObject ?: return
                val last = usage["last"]?.jsonObject
                val used = last?.get("totalTokens")?.jsonPrimitive?.longOrNull
                val window = usage["modelContextWindow"]?.jsonPrimitive?.longOrNull
                val total = usage["total"]?.jsonObject?.get("totalTokens")?.jsonPrimitive?.longOrNull
                onEvent(CodexEvent.Usage(usedTokens = used, contextSize = window, sessionTotalTokens = total))
            }
            "turn/completed" -> {
                val turn = obj["turn"]?.jsonObject
                val status = turn?.get("status")?.jsonPrimitive?.contentOrNull ?: "completed"
                val err = turn?.get("error")?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                onEvent(CodexEvent.TurnFinished(status = status, error = err))
            }
        }
    }

    /**
     * 各种 delta 通知的文本字段名不完全一样（`delta` / `text` / `chunk`）——
     * **按 schema 里出现过的都试一遍**，而不是认定一个（认定一个的话，
     * 某个版本改了字段名，症状就是"回答不显示"，而日志里什么都没有 ✗）。
     */
    private fun deltaText(obj: JsonObject): String? =
        obj["delta"]?.jsonPrimitive?.contentOrNull
            ?: obj["text"]?.jsonPrimitive?.contentOrNull
            ?: obj["chunk"]?.jsonPrimitive?.contentOrNull

    override fun close() {
        runCatching { eventsJob?.cancel() }
        runCatching { peer.close() }
        runCatching { transport.close() }
    }

    companion object {
        /**
         * 起一个 codex app-server 会话。
         *
         * [command] 是**完整的命令行**（`listOf(codexPath, "app-server")`）——
         * 与 `AgentProcessTest` 里那条真机握手同一个形状，测试里也能整条换成假的。
         */
        fun open(
            command: List<String>,
            cwd: String,
            scope: CoroutineScope,
            onApproval: suspend (AcpApproval) -> Boolean?,
            onEvent: suspend (CodexEvent) -> Unit = {},
            approvalPolicy: String = "untrusted",
        ): CodexSession = kotlinx.coroutines.runBlocking {
            val transport = AgentProcess.start(command)
            // ⚠️⚠️ **必须有人消费 stderr** ✗✓（2026-09-27 补 ✓，真机踩到 ✓）：
            // ACP 那条路**早就有**这一段 ✓（`AcpSession` 里那份 `StderrTail` ✓），
            // 而 codex 这条路**没有** ✗ —— `AgentProcess` 给的是一个**没人读**的通道 ✓，
            // 于是 codex 临死说的话**全进黑洞** ✓✓。
            // 真机现场：手机上点「Codex」→ Server服务端只打一句"打开 -> codex" ✓ →
            // 然后**什么都没有** ✗（进程起过又没了 ✓、会话不注册 ✓、**一个字的原因都没有** ✗）——
            // 我为了这句话翻了好几轮 ✓，所以这次把 ACP 那套原样搬过来 ✓✓。
            val stderrTail = AgentProcess.StderrTail()
            val agentLabel = java.io.File(command.firstOrNull().orEmpty()).name.ifBlank { "codex" }
            scope.launch {
                transport.stderr.consumeEach { line ->
                    if (stderrTail.add(line)) println("[agent $agentLabel] $line")
                }
                if (stderrTail.isEmpty().not()) {
                    println("[agent $agentLabel] （stderr 上还有更多，已省略 ✓）")
                }
            }
            // ⚠️ 审批是**它反过来问我们**：这个 handler 必须进来就注册好，
            // 否则第一条审批会以 -32601 被顶回去（用户看到的就是"审批没出现" ✗）。
            val peer = JsonRpcPeer(transport, scope) { request ->
                handleServerRequest(request, onApproval)
            }.start()
            val session = CodexSession(transport, peer, scope, onApproval, onEvent)
            // ⚠️ 握手失败时**把 codex 自己的 stderr 带上** ✓✓（同 ACP 那条 ✓）：
            // 这是真机上唯一能说明白"它为什么起不来"的东西 ✓。
            runCatching { session.open(cwd, approvalPolicy) }.onFailure { e ->
                val said = stderrTail.tail()
                runCatching { session.close() }
                throw IllegalStateException(
                    if (said.isBlank()) {
                        "和 ${command.firstOrNull()} 握手失败：${e.message}"
                    } else {
                        "和 ${command.firstOrNull()} 握手失败：${e.message}\n它自己在 stderr 上最后说：\n$said"
                    },
                    e,
                )
            }
            session
        }

        /**
         * Server服务端请求 → 我们已有的审批卡。
         *
         * 三个 method 都认：新的两个（`item/…` 开头的那两个）+ 旧的两个（`execCommandApproval` /
         * `applyPatchApproval`）—— 旧名字在 schema 里**还在**，不同版本会走不同的那个。
         *
         * 认不出来就回 `null`，让核心按 JSON-RPC 回 `-32601`：
         * **不能静默不回**，那会让Client客户端一直等 ✗。
         */
        internal suspend fun handleServerRequest(
            request: ServerRequest,
            onApproval: suspend (AcpApproval) -> Boolean?,
        ): JsonElement? {
            val params = runCatching { request.params.jsonObject }.getOrNull() ?: return null
            val isCommand = request.method in setOf(
                "item/commandExecution/requestApproval",
                "execCommandApproval",
            )
            val isFileChange = request.method in setOf(
                "item/fileChange/requestApproval",
                "applyPatchApproval",
            )
            if (!isCommand && !isFileChange) return null

            val approval = if (isCommand) {
                commandApproval(params)
            } else {
                fileChangeApproval(params)
            }
            val allowed = onApproval(approval)
            val decision = when (allowed) {
                true -> "accept"
                false -> "decline"
                // 没人决定（没手机在线 / 超时）：交回 codex 自己的策略
                null -> "decline"
            }
            return buildJsonObject { put("decision", decision) }
        }

        /** 命令审批卡：**命令原文一定要带全**（用户要看清才敢批，见本文件顶部的说明）。 */
        internal fun commandApproval(params: JsonObject): AcpApproval {
            val command = params["command"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val cwd = params["cwd"]?.jsonPrimitive?.contentOrNull
                ?: params["cwd"]?.jsonObject?.get("path")?.jsonPrimitive?.contentOrNull
            val reason = params["reason"]?.jsonPrimitive?.contentOrNull
            val detail = buildString {
                if (cwd != null) append("目录：").append(cwd).append('\n')
                append(command)
                if (!reason.isNullOrBlank()) append("\n\n原因：").append(reason)
            }
            return AcpApproval(tool = "命令执行", detail = detail, options = CODEX_DECISIONS)
        }

        /** 文件改动审批卡：diff 原文照给。 */
        internal fun fileChangeApproval(params: JsonObject): AcpApproval {
            val reason = params["reason"]?.jsonPrimitive?.contentOrNull
            val diff = params["diff"]?.jsonPrimitive?.contentOrNull
                ?: params["patch"]?.jsonPrimitive?.contentOrNull
                ?: params["changes"]?.toString()
                ?: "（协议里没带 diff）"
            val detail = buildString {
                append(diff)
                if (!reason.isNullOrBlank()) append("\n\n原因：").append(reason)
            }
            return AcpApproval(tool = "文件改动", detail = detail, options = CODEX_DECISIONS)
        }

        /**
         * 给界面的选项。
         *
         * `acceptForSession` 是**"以后同类不再问"**（会话级），所以这里必须同时给出
         * "仅此一次"的那两个 —— 否则界面上就只剩"永久决定"两个按钮，
         * 用户以为是一次性的，实际后果是永久的 ✗（`ApprovalRequest.alwaysOnly` 那条注释）。
         */
        internal val CODEX_DECISIONS: List<AcpOption> = listOf(
            AcpOption(id = "accept", name = "允许这一次", kind = "allow_once"),
            AcpOption(id = "acceptForSession", name = "这个会话里都允许", kind = "allow_always"),
            AcpOption(id = "decline", name = "拒绝（它会继续想别的办法）", kind = "reject_once"),
            AcpOption(id = "cancel", name = "拒绝并打断这一轮", kind = "reject_always"),
        )
    }
}

/** 一条文件命中（[path] 已经是绝对路径，可以直接插进输入框）。 */
data class CodexFileMatch(
    val path: String,
    val fileName: String,
    val matchType: String,
    val score: Int,
)

/** `thread/start` 报回来的东西（Client客户端要显示的那几个）。 */
data class CodexInfo(
    val threadId: String,
    val model: String?,
    val cwd: String,
    val approvalPolicy: String?,
)

/** 我们会显示的事件（协议有 81 种通知，只翻这几种）。 */
sealed interface CodexEvent {
    data class AgentText(val text: String) : CodexEvent
    data class CommandStarted(val command: String) : CodexEvent
    data class CommandOutput(val text: String) : CodexEvent
    data class Error(val message: String) : CodexEvent

    /**
     * token/上下文用量。[usedTokens] 是**最近一轮**的规模（≈ 当前上下文占用），
     * [sessionTotalTokens] 是整个会话累计的（**别拿它当上下文占用** —— 它会超过窗口 ✗）。
     * 拿不到就是 `null`：界面上宁可不显示，也不显示 0。
     */
    data class Usage(
        val usedTokens: Long?,
        val contextSize: Long?,
        val sessionTotalTokens: Long? = null,
    ) : CodexEvent
    data class TurnFinished(val status: String, val error: String?) : CodexEvent
}
