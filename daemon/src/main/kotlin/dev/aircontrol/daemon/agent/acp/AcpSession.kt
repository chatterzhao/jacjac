package dev.aircontrol.daemon.agent.acp

import dev.aircontrol.daemon.agent.AgentProcess
import dev.aircontrol.daemon.agent.JsonRpcException
import dev.aircontrol.daemon.agent.JsonRpcPeer
import dev.aircontrol.daemon.agent.ServerRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.Closeable

/**
 * 一次 **ACP 会话**（Agent Client Protocol，协议版本 1）。
 *
 * ## 这条路为什么是主线
 *
 * `feature-requirements.md` §4 已经定了：「行业走的是**结构化协议**，不是抓终端」。
 * ACP 是其中唯一**标准**的那个（不是厂商私有），已稳定到 v1，覆盖约 37 个 agent。
 *
 * ## 审批：复用**现有**那条通道，不另起炉灶
 *
 * ACP 的审批是**Server服务端发起的请求**（`session/request_permission`），
 * 形状和 codex 的 `CommandExecutionRequestApproval` 一样。这里把它翻成
 * 我们**已有的**审批卡（`ApprovalRequest` / `ApprovalDecision`）——
 * 于是Client客户端**一行都不用改**，就多支持了几十个 agent。
 *
 * ## 我们不替 CLI 做裁决
 *
 * 超时、或者**没有手机在线**时，回 `cancelled`（ACP 里表示"用户没决定"），
 * 把决定权交回 agent 自己的策略。`scope-and-differentiation.md` §4.2 定的：
 * 我们是管道，不替水源做决定。
 *
 * ## 字段全部按**官方 schema + 实测**写，不按印象
 *
 * 三处刻意的保守，每一处都对应一个真实的坑：
 *
 * 1. **`session/prompt` 的 `usage` 不是协议字段。** 官方 `PromptResponse` 只有
 *    `stopReason`；实测 opencode 会额外回 `usage`。所以这里是**机会性解析**，
 *    拿不到就是 `null` —— 当成必需字段的话 gemini / qwen / cline 全会炸。
 * 2. **能力按 agent 报的来。** `image` / `audio` / `loadSession` 都是它自报的，
 *    不是"协议支持"。实测 cline 报 `audio:false`、opencode 压根不报 audio。
 * 3. **`session/new` 的 `-32000` 就是"没登录"**（官方 `ErrorCode`：
 *    Authentication required）。这不是猜的，是规范定义的那个码 ——
 *    实测 gemini 未登录时回的正是它。
 */
class AcpSession private constructor(
    private val transport: AgentProcess,
    private val peer: JsonRpcPeer,
    private val onUpdate: suspend (AcpUpdate) -> Unit,
) : Closeable {

    /** ACP 给这个会话的 id（`session/new` 回来的）。 */
    lateinit var sessionId: String
        private set

    /** agent 自报的能力（`initialize` 回来的）——**界面要按它来**，不能按协议支持来。 */
    lateinit var agent: AcpAgentInfo
        private set

    /**
     * 已经**交出去**多少条 transcript 事件（冒烟/验收用）。
     *
     * 刻意在 [onUpdate] **之后**自增 —— 于是它是个可靠的同步点：
     * "计数到 N"就保证前 N 条的消费方已经拿到手了。反过来的话，
     * 计数到 N 只说明我们读到了 N，消费方可能还差一条。
     */
    @Volatile
    var updateCount: Int = 0
        private set

    /** 最近一次 agent 报的用量（`usage_update`）。**没有就是 null**，不显示 0。 */
    @Volatile
    var lastUsage: AcpUsage? = null
        private set

    /** agent 报的斜杠命令（`available_commands_update`）——Client客户端做命令面板用。 */
    @Volatile
    var commands: List<AcpCommand> = emptyList()
        private set

    /**
     * 跑一轮对话。
     *
     * 事件会一边来一边通过 [onUpdate] 出去（这正是"像终端一样滚动渲染"的来源）；
     * 返回这一轮怎么结束的（`end_turn` / `max_tokens` / `refusal` / `cancelled`…）。
     */
    suspend fun prompt(
        text: String,
        images: List<AcpPromptImage> = emptyList(),
        timeoutMs: Long = 10 * 60_000,
    ): AcpTurnResult {
        val result = peer.request(
            "session/prompt",
            buildJsonObject {
                put("sessionId", sessionId)
                // prompt 是 **ContentBlock[]**：文本、图片、音频、资源都往这个数组里放。
                //
                // 图片按官方 `ImageContent` 的形状（`data` + `mimeType`，两个都必填）——
                // 对着 schema 抄的，不是猜的。
                put(
                    "prompt",
                    buildJsonArray {
                        if (text.isNotBlank()) add(textBlock(text))
                        images.forEach { add(imageBlock(it.dataBase64, it.mimeType)) }
                    },
                )
            },
            timeoutMs = timeoutMs,
        ).jsonObject
        return AcpTurnResult(
            stopReason = result["stopReason"]?.jsonPrimitive?.contentOrNull ?: "unknown",
            // 机会性：只有部分 agent（实测 opencode）会带上
            usage = AcpUsage.parse(result["usage"]),
        )
    }

    /**
     * 走 agent 自己的登录流程（`authMethods` 里 `type` 不是 `terminal` 的那些）。
     *
     * `terminal` 类型的方法**不能**从这里走 —— 规范要求Client客户端**另起一个交互式进程**
     * （我们这边就是开一个 tmux 窗口跑登录 TUI）。传进去会被拒，所以这里直接拦掉。
     */
    suspend fun authenticate(methodId: String, timeoutMs: Long = 5 * 60_000) {
        val method = agent.methods.firstOrNull { it.id == methodId }
        require(method == null || !method.isTerminal) {
            "authMethods '$methodId' 是 terminal 类型：规范要求Client客户端另起交互式进程（开 tmux 窗口），不能走 authenticate"
        }
        peer.request(
            "authenticate",
            buildJsonObject { put("methodId", methodId) },
            timeoutMs = timeoutMs,
        )
    }

    /** 请求 agent 停下这一轮（`session/cancel` 是通知，不用等响应）。 */
    fun cancelTurn() {
        runCatching { peer.notify("session/cancel", buildJsonObject { put("sessionId", sessionId) }) }
    }

    override fun close() = peer.close()

    companion object {
        private const val PROTOCOL_VERSION = 1

        /** 官方 `ErrorCode`：认证未完成。`session/new` 回它就说明"得先登录"。 */
        internal const val ERR_AUTH_REQUIRED = -32000

        /**
         * 起一个 agent、握手、开一个会话。
         *
         * @param cwd agent 的工作目录。**两处都要**：进程的启动目录、以及
         *   `session/new` 里报给它的 cwd —— 只报不设的话，agent 的文件与 git
         *   操作会落在 **daemon 自己的**目录上，那是"看得见但找不到文件"的经典坑。
         * @param env 额外环境变量（API key 之类）。
         * @param onApproval 有审批要问人时调它。返回 true=允许、false=拒绝、
         *   **null=没人决定**（没有手机在线或超时）→ 回 `cancelled` 交还 CLI 自己裁决。
         * @throws AcpAuthRequiredException agent 要求先登录。带上它自己报的登录方式，
         *   让界面能说人话（而不是把 `-32000` 甩给用户）。
         */
        suspend fun open(
            command: List<String>,
            cwd: String,
            scope: CoroutineScope,
            onApproval: suspend (AcpApproval) -> Boolean?,
            onUpdate: suspend (AcpUpdate) -> Unit = {},
            env: Map<String, String> = emptyMap(),
            /**
             * 要**接着哪一轮**（`null` = 开新的 ✓）。
             *
             * ⚠️ 这是"Server服务端自己重启后还能继续"的关键 ✓（2026-09-27 加 ✓）：
             * 调用方从落盘里读出上次的 `sessionId` 传进来 ✓，
             * ⇒ 这里**优先**用 `session/load` 恢复 ✓；**失败就退回 `session/new`** ✓
             *（**不能因为恢复失败就整个用不了** ✗✓）。
             *
             * 前置验证过（`docs/testing.md` §113 ✓）：跨进程 `session/load` 真的能用 ✓。
             */
            resumeSessionId: String? = null,
        ): AcpSession {
            lateinit var session: AcpSession

            val transport = AgentProcess.start(command, workDir = java.io.File(cwd), env = env)

            // ⚠️ **必须有人消费 stderr** ✗✓ —— 不然 agent 说的话全进黑洞 ✓（见 StderrTail 的注释 ✓）。
            // 标签用命令的名字 ✓，多个 agent 同时开着时日志里分得清 ✓。
            val stderrTail = AgentProcess.StderrTail()
            val agentLabel = java.io.File(command.firstOrNull().orEmpty()).name.ifBlank { command.firstOrNull().orEmpty() }
            scope.launch {
                // ReceiveChannel 的 `for` 在两个候选实现之间有歧义 ✗（实测编译报 ambiguous ✓）
                // → 用 consumeEach ✓，语义一样：收完为止 ✓
                transport.stderr.consumeEach { line ->
                    if (stderrTail.add(line)) println("[agent $agentLabel] $line")
                }
                if (stderrTail.isEmpty().not()) {
                    println("[agent $agentLabel] （stderr 上还有更多，已省略 ✓）")
                }
            }
            println("[acp] 进程起来了，接下来握手（initialize）")
            val peer = JsonRpcPeer(
                transport,
                scope,
                onServerRequest = { request -> handleServerRequest(request, onApproval) },
            )
            session = AcpSession(transport, peer, onUpdate)

            // transcript 事件是**通知**（有 method、没 id），在这里分流。
            //
            // ⚠️ 必须用 `UNDISPATCHED`：`peer.notifications` 是**没有 replay** 的
            // SharedFlow，`tryEmit` 在**还没有订阅者**时是**直接丢**（不是缓冲）。
            // 普通 `launch` 是异步的 —— 万一读循环先跑起来，早期事件就静默消失了。
            // UNDISPATCHED 让 collect 同步注册上订阅者，再往下走；
            // 于是"先订阅、后启动"是**顺序保证**，不是碰运气。
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                peer.notifications.collect { n ->
                    if (n.method == "session/update") {
                        val update = parseUpdate(n.params)
                        // 这两样是**会话级状态**，界面要一直显示（成本条、命令面板），
                        // 不能只是滚过去就没了
                        update.usage?.let { session.lastUsage = it }
                        if (update.commands.isNotEmpty()) session.commands = update.commands
                        onUpdate(update)
                        session.updateCount++
                    }
                }
            }
            peer.start()

            // ① 握手 + 能力协商
            //
            // ⚠️ 失败时**把 agent 自己的 stderr 带上** ✓✓：这是真机上唯一能说明白
            // "它到底卡在哪"的东西 ✓（只有一句"启动失败"用户没法自救 ✗）。
            val init = try {
                peer.request(
                "initialize",
                buildJsonObject {
                    put("protocolVersion", PROTOCOL_VERSION)
                    put(
                        "clientCapabilities",
                        buildJsonObject {
                            // ⚠️ fs 这个键**必须存在，但值给 false**。
                            //
                            // ACP 默认假设Client客户端（编辑器）提供工作环境：fs/read_text_file、
                            // fs/write_text_file 都是**agent 反过来要求我们**读宿主文件。
                            // 接受它们等于新增一个信任面（agent 通过我们操作宿主）。
                            //
                            // 而我们不是编辑器 —— agent 自己有磁盘和命令工具，
                            // 我们只想要"把审批和事件带出来"。实测给 false 一样能握手。
                            put(
                                "fs",
                                buildJsonObject {
                                    put("readTextFile", false)
                                    put("writeTextFile", false)
                                },
                            )
                        },
                    )
                },
                timeoutMs = 60_000,
            ).jsonObject
            } catch (e: Exception) {
                val said = stderrTail.tail()
                throw IllegalStateException(
                    if (said.isBlank()) {
                        "和 ${command.firstOrNull()} 握手失败：${e.message}"
                    } else {
                        "和 ${command.firstOrNull()} 握手失败：${e.message}\n它自己在 stderr 上最后说：\n$said"
                    },
                    e,
                )
            }
            session.agent = AcpAgentInfo.parse(init)

            // ② 开一个会话。`mcpServers` 是必填（给空数组）
            //
            // ⚠️ **先试恢复** ✓✓（2026-09-27 加 ✓）：Server服务端重启后，
            // 上次的 `sessionId` 还在（agent 自己存着 ✓，实测跨进程有效 ✓，见 §113 ✓）
            // ⇒ 能用就接着聊 ✓，**用户的转录和上下文都还在** ✓。
            // 失败（agent 不支持 / id 过期 / 别的错 ✓）⇒ **安静地退回 `session/new`** ✓ ——
            // **恢复失败不该让整个功能用不了** ✗✓，所以这里**只记一行日志** ✓。
            // ⚠️ **不能用 `runCatching`** ✗✓ —— 它的 lambda **不是 suspend** ✓，
            // 而 `peer.request` 是 suspend ✓（编译器会报一堆莫名其妙的级联错 ✗，
            // 我踩了：从"Unresolved reference 'catch'"一直报到 Main.kt 里 ✓）。
            val resumed: JsonObject? = resumeSessionId?.let { sid ->
                try {
                    peer.request(
                        "session/load",
                        buildJsonObject {
                            put("sessionId", sid)
                            put("cwd", cwd)
                            put("mcpServers", buildJsonArray { })
                        },
                        timeoutMs = 60_000,
                    ).jsonObject
                } catch (e: Exception) {
                    println("[acp] session/load 没成（$sid）：${e.message?.take(120)} ⇒ 退回新开 ✓")
                    null
                }
            }
            val created: JsonObject = if (resumed != null) {
                println("[acp] 用 session/load 接上了：$resumeSessionId")
                resumed
            } else {
                try {
                    peer.request(
                        "session/new",
                        buildJsonObject {
                            put("cwd", cwd)
                            put("mcpServers", buildJsonArray { })
                        },
                        timeoutMs = 60_000,
                    ).jsonObject
                } catch (e: JsonRpcException) {
                    // 未登录是最常见的拦路虎（实测 gemini 就是）。把它翻成一个
                    // **界面能说人话**的异常，而不是把 -32000 甩给用户。
                    if (e.code == ERR_AUTH_REQUIRED) {
                        throw AcpAuthRequiredException(
                            message = "agent 要求先登录：${e.message}",
                            methods = session.agent.methods,
                        )
                    }
                    throw e
                }
            }
            // 恢复时 agent **可能不回 sessionId**（它已经知道是哪个 ✓）⇒ 用传进来那个兜底 ✓
            session.sessionId = created["sessionId"]?.jsonPrimitive?.contentOrNull
                ?: resumeSessionId
                ?: error("ACP session/new 没返回 sessionId：$created")

            return session
        }

        /** Server服务端发来的请求 —— 目前只处理审批这一类。 */
        private suspend fun handleServerRequest(
            request: ServerRequest,
            onApproval: suspend (AcpApproval) -> Boolean?,
        ): JsonElement? {
            if (request.method != "session/request_permission") return null
            // 参数不是对象就退回 -32601（由 JsonRpcPeer 回），不能让它抛出去
            val params = runCatching { request.params.jsonObject }.getOrNull() ?: return null
            val approval = AcpApproval.parse(params)
            val allowed = onApproval(approval)
            return permissionOutcome(approval.options, allowed)
        }

        /**
         * 把「允许/拒绝/没人决定」翻成 ACP 的 `optionId`。**纯函数，单独测。**
         *
         * ⚠️ **不能硬编码 `allow_once`**：选项是 **agent 给的**，它可能只提供
         * `allow_always` / `reject_always`。硬编码一个不存在的 optionId，
         * Client客户端会当成非法响应 —— 表现为"点了批准但没反应"。
         * 所以按 kind 挑**最接近**的那个，且**优先"仅此一次"**（更保守）。
         */
        internal fun pickOptionId(options: List<AcpOption>, allow: Boolean): String? {
            val preferred = if (allow) {
                listOf("allow_once", "allow_always")
            } else {
                listOf("reject_once", "reject_always")
            }
            for (kind in preferred) {
                options.firstOrNull { it.kind == kind }?.let { return it.id }
            }
            // 一个都不匹配（agent 用了私有 kind）：退回第一个 —— 那是它自己给的合法选项，
            // 比回一个不存在的 id 强。
            return options.firstOrNull()?.id
        }

        /**
         * 把决定翻成 ACP 的 `outcome`。
         *
         * **没人决定（[allow] 为 null）= `cancelled`** —— 那是 ACP 里表示
         * "用户没给决定"的合法值，交回 agent 自己的策略。
         * 我们**不替 CLI 裁决**（`scope-and-differentiation.md` §4.2）。
         */
        internal fun permissionOutcome(options: List<AcpOption>, allow: Boolean?): JsonElement {
            val optionId = allow?.let { pickOptionId(options, it) }
            val outcome = if (optionId == null) {
                buildJsonObject { put("outcome", "cancelled") }
            } else {
                buildJsonObject {
                    put("outcome", "selected")
                    put("optionId", optionId)
                }
            }
            return buildJsonObject { put("outcome", outcome) }
        }

        /** 文本块。 */
        internal fun textBlock(text: String): JsonObject = buildJsonObject {
            put("type", "text")
            put("text", text)
        }

        /**
         * 图片块（官方 `ImageContent`）。
         *
         * `data` 和 `mimeType` **都是必填** —— 只看 `data` 不看 mimeType 的话，
         * Client客户端要么拒（-32602），要么按错的格式解。
         */
        internal fun imageBlock(dataBase64: String, mimeType: String): JsonObject = buildJsonObject {
            put("type", "image")
            put("data", dataBase64)
            put("mimeType", mimeType)
        }

        /**
         * 官方 v1 的 **11 个** `session/update` 变体。
         *
         * 列全是为了**认出**它们：认不出的会被当成 `unknown` 兜住（不抛），
         * 但那样界面就少一块信息，而且没人知道少了什么。所以这里对着 schema 抄全。
         */
        internal val SESSION_UPDATE_KINDS = setOf(
            "user_message_chunk",
            "agent_message_chunk",
            "agent_thought_chunk",
            "tool_call",
            "tool_call_update",
            "plan",
            "available_commands_update",
            "current_mode_update",
            "config_option_update",
            "session_info_update",
            "usage_update",
        )

        /**
         * `session/update` 的通知体 → 我们能用的形状。
         *
         * ⚠️ **全程不允许抛。** 它跑在收通知的协程里 —— 抛一次就**打死那个协程**，
         * 之后整个 transcript 静默停更，而界面看上去只是"agent 不说话"，极难查。
         * 对面是**别人写的 CLI**，混进脏报文是现实而不是意外。
         * 认不出来的一律兜成 `unknown`，交上层忽略。
         */
        internal fun parseUpdate(params: JsonElement): AcpUpdate = runCatching {
            val update = params.jsonObject["update"]?.jsonObject
                ?: return@runCatching AcpUpdate(kind = "unknown", text = null, raw = params)
            val kind = update["sessionUpdate"]?.jsonPrimitive?.contentOrNull ?: "unknown"
            val text = when (kind) {
                "agent_message_chunk", "user_message_chunk", "agent_thought_chunk" -> {
                    // content 是个 ContentBlock，文本在 .text
                    update["content"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                }
                "tool_call", "tool_call_update" -> {
                    // ⚠️ **只放人能读的标题，没有就是 null** —— 绝不能退回 toolCallId。
                    //
                    // 退回 id 的后果是实测抓出来的：`tool_call_update` 通常**不带 title**，
                    // 于是它的 text 变成 "tc-1"（非 null），合并时就把好标题**覆盖掉了** ——
                    // 卡片标题被抹成一串内部 id，而它看起来像"工具名"。
                    //
                    // 这里的 `null` 表示"这条更新没带来新信息"，与"标题是空字符串"是两回事。
                    // 消费方要占位时，它手上有 toolCallId 可以用（那是它自己的事）。
                    update["title"]?.jsonPrimitive?.contentOrNull
                        ?: update["name"]?.jsonPrimitive?.contentOrNull
                }
                // plan 不进转录流（它是**会话级状态**，见 AcpUpdate.plan 的注释），
                // 但文本仍给一句摘要，日志与兜底渲染都用得上
                "plan" -> update["entries"]?.jsonArray?.size?.let { "$it 步计划" }
                "session_info_update" -> update["title"]?.jsonPrimitive?.contentOrNull
                "current_mode_update" -> update["currentModeId"]?.jsonPrimitive?.contentOrNull
                else -> update["title"]?.jsonPrimitive?.contentOrNull
            }
            AcpUpdate(
                kind = kind,
                text = text,
                raw = update,
                usage = if (kind == "usage_update") AcpUsage.parse(update) else null,
                commands = if (kind == "available_commands_update") {
                    AcpCommand.parseAll(update["availableCommands"])
                } else {
                    emptyList()
                },
                plan = if (kind == "plan") AcpPlanEntry.parseAll(update["entries"]) else emptyList(),
                toolCallId = if (kind == "tool_call" || kind == "tool_call_update") {
                    update["toolCallId"]?.jsonPrimitive?.contentOrNull
                } else {
                    null
                },
                status = if (kind == "tool_call" || kind == "tool_call_update") {
                    update["status"]?.jsonPrimitive?.contentOrNull
                } else {
                    null
                },
            )
        }.getOrElse { AcpUpdate(kind = "unknown", text = null, raw = params) }
    }
}

/**
 * 官方 v1 的 11 个 `session/update` 变体之一。上面那块"像终端一样滚动"的区域渲染的就是它。
 */
data class AcpUpdate(
    val kind: String,
    val text: String?,
    val raw: JsonElement,
    /** 仅 `usage_update`：上下文占用与成本。 */
    val usage: AcpUsage? = null,
    /** 仅 `available_commands_update`：agent 支持的斜杠命令。 */
    val commands: List<AcpCommand> = emptyList(),
    /**
     * 仅 `plan`：agent 的**当前**计划（整份快照）。
     *
     * ACP 每次都推**全量**计划，不是增量 —— 所以消费方要**整体替换**，
     * 不能往列表后面追加（否则会看到一串过期计划）。
     */
    val plan: List<AcpPlanEntry> = emptyList(),
    /** 仅 `tool_call` / `tool_call_update`：同一张卡片的多次更新靠它配对。 */
    val toolCallId: String? = null,
    /**
     * 仅 `tool_call` / `tool_call_update`。官方 `ToolCallStatus`：
     * `pending` / `in_progress` / `completed` / `failed`。
     * 卡片要从"跑着呢"变成"跑完了"，靠的就是它。
     */
    val status: String? = null,
)

/**
 * 一个会话的上下文占用与成本（`usage_update`）。
 *
 * 官方 schema 里 `used` / `size` 是必填，`cost` 可选 —— 所以成本拿不到时
 * 是 `null` 而不是 0：**显示 0 等于撒谎**（`CostMode` 的注释里定的这条）。
 */
data class AcpUsage(
    val used: Long?,
    val size: Long?,
    val costAmount: Double?,
    val costCurrency: String?,
) {
    companion object {
        fun parse(element: JsonElement?): AcpUsage? {
            val obj = runCatching { element?.jsonObject }.getOrNull() ?: return null
            val cost = runCatching { obj["cost"]?.jsonObject }.getOrNull()
            val used = obj["used"]?.jsonPrimitive?.longOrNull
            val size = obj["size"]?.jsonPrimitive?.longOrNull
            if (used == null && size == null && cost == null) return null
            return AcpUsage(
                used = used,
                size = size,
                costAmount = cost?.get("amount")?.jsonPrimitive?.doubleOrNull,
                costCurrency = cost?.get("currency")?.jsonPrimitive?.contentOrNull,
            )
        }
    }
}

/**
 * 计划里的一步（官方 `PlanEntry`：`content` / `priority` / `status` 三个都必填）。
 */
data class AcpPlanEntry(val content: String, val priority: String, val status: String) {
    companion object {
        fun parseAll(element: JsonElement?): List<AcpPlanEntry> = runCatching {
            element?.jsonArray?.mapNotNull { e ->
                val o = runCatching { e.jsonObject }.getOrNull() ?: return@mapNotNull null
                val content = o["content"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                AcpPlanEntry(
                    content = content,
                    priority = o["priority"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    status = o["status"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
            }.orEmpty()
        }.getOrDefault(emptyList())
    }
}

/** agent 报的一个斜杠命令（`available_commands_update`）。 */
data class AcpCommand(val name: String, val description: String) {
    companion object {
        fun parseAll(element: JsonElement?): List<AcpCommand> =
            runCatching {
                element?.jsonArray?.mapNotNull { e ->
                    val o = runCatching { e.jsonObject }.getOrNull() ?: return@mapNotNull null
                    val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    AcpCommand(name, o["description"]?.jsonPrimitive?.contentOrNull.orEmpty())
                }.orEmpty()
            }.getOrDefault(emptyList())
    }
}

/**
 * 随 prompt 发出去的一张图片。
 *
 * 刻意用「原始 base64 + mimeType」而不是字节数组：base64 在手机侧就已经编好
 * （那边有现成的 API），到这里只是把它放进 ContentBlock，不用再转一次。
 */
data class AcpPromptImage(val dataBase64: String, val mimeType: String)

/** 一轮的结果。`usage` 是**机会性**的，见 [AcpSession] 的类注释。 */
data class AcpTurnResult(
    val stopReason: String,
    val usage: AcpUsage? = null,
)

/** ACP 给的一个可选项。 */
data class AcpOption(val id: String, val name: String, val kind: String)

/** 一次审批请求。 */
data class AcpApproval(val tool: String, val detail: String, val options: List<AcpOption>) {
    companion object {
        fun parse(params: JsonObject): AcpApproval {
            val toolCall = params["toolCall"]?.jsonObject
            // 工具名 + **完整内容**（不截断）—— 盲批等于安全漏洞
            val tool = toolCall?.get("title")?.jsonPrimitive?.contentOrNull
                ?: toolCall?.get("kind")?.jsonPrimitive?.contentOrNull
                ?: "tool"
            val detail = toolCall?.get("rawInput")
                ?.let { if (it is JsonNull) null else it.toString() }
                ?: toolCall?.toString().orEmpty()
            val options = params["options"]?.jsonArray?.mapNotNull { o ->
                val obj = runCatching { o.jsonObject }.getOrNull() ?: return@mapNotNull null
                AcpOption(
                    id = obj["optionId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null,
                    name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    kind = obj["kind"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
            }.orEmpty()
            return AcpApproval(tool, detail, options)
        }
    }
}

/** agent 报的一种登录方式（`authMethods` 的一项）。 */
data class AcpAuthMethod(
    val id: String,
    val name: String,
    val description: String?,
    /**
     * `type == "terminal"`：规范要求**Client客户端另起一个交互式进程**跑登录 TUI，
     * 而且**禁止**把它传给 `authenticate`。我们这边就是开一个 tmux 窗口。
     */
    val isTerminal: Boolean,
)

/**
 * agent 说"先登录"。
 *
 * 这不是错误处理的花活 —— 它是实测里**最常见**的拦路虎（gemini 未登录时
 * `session/new` 直接回 `-32000`）。带上它自己报的登录方式，界面才能给出
 * 一条可走的路，而不是让用户对着一个失败的会话发呆。
 */
class AcpAuthRequiredException(
    override val message: String,
    val methods: List<AcpAuthMethod>,
) : Exception(message)

/** agent 在 `initialize` 里自报的东西。**界面要按它来**，不能按"协议支持"来。 */
data class AcpAgentInfo(
    val protocolVersion: Int,
    /** agent 报的登录方式。空 = 不需要登录（或它没报）。 */
    val methods: List<AcpAuthMethod>,
    val loadSession: Boolean,
    val promptImage: Boolean,
    val promptAudio: Boolean,
    val promptEmbeddedContext: Boolean,
) {
    /** 登录方式的 id 列表（界面做选项、日志用）。 */
    val authMethods: List<String> get() = methods.map { it.id }

    /**
     * 一句话摘要（**要给人看** ✓，会出现在手机顶栏 ✓）。
     *
     * ⚠️⚠️ **措辞改过** ✗✓（2026-09-27 ✓）：原来写的是
     * `认证 ${authMethods.ifEmpty { listOf("不需要") }}` ✓ ——
     * 而 `authMethods` 是 **agent 自报的"支持哪些登录方式"** ✓
     *（来自 `initialize` 成功响应里的 `authMethods` 字段 ✓，见 [AcpAgentInfo.parse] ✓），
     * **不是"当前需要登录"** ✗。
     *
     * 实测踩到 ✓：界面显示「需要认证：opencode-login」✓，
     * **而同一时刻对话是通的** ✓（`session/prompt` 有回应 ✓、回了 `Hi!` ✓）——
     * 看起来自相矛盾 ✓，其实**只是那句话被读错了** ✗。
     *
     * ⇒ 改成 **`可登录：…`** ✓（"可"说明是"能用的手段" ✓，不是"当前状态" ✗）；
     * 空的时候写 **`无需登录`** ✓（比 `不需要` 更像人话 ✓）。
     */
    fun summary(): String =
        "ACP v$protocolVersion；可登录：${authMethods.ifEmpty { listOf("无需登录") }.joinToString("、")}；会话恢复 $loadSession" +
            "提示 image=$promptImage audio=$promptAudio embeddedContext=$promptEmbeddedContext"

    companion object {
        fun parse(result: JsonObject): AcpAgentInfo {
            val caps = result["agentCapabilities"]?.jsonObject
            val prompt = caps?.get("promptCapabilities")?.jsonObject
            fun bool(o: JsonObject?, k: String) =
                o?.get(k)?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false
            return AcpAgentInfo(
                protocolVersion = result["protocolVersion"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                methods = result["authMethods"]?.jsonArray?.mapNotNull { e ->
                    val o = runCatching { e.jsonObject }.getOrNull() ?: return@mapNotNull null
                    val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    AcpAuthMethod(
                        id = id,
                        name = o["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        description = o["description"]?.jsonPrimitive?.contentOrNull,
                        // 缺 type 时官方规定按 `agent` 处理 —— 所以只有显式
                        // "terminal" 才算 terminal
                        isTerminal = o["type"]?.jsonPrimitive?.contentOrNull == "terminal",
                    )
                }.orEmpty(),
                loadSession = bool(caps, "loadSession"),
                promptImage = bool(prompt, "image"),
                promptAudio = bool(prompt, "audio"),
                promptEmbeddedContext = bool(prompt, "embeddedContext"),
            )
        }
    }
}

