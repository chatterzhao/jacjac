package dev.aircontrol.daemon.brain.acp

import dev.aircontrol.daemon.brain.AgentProcess
import dev.aircontrol.daemon.brain.JsonRpcPeer
import dev.aircontrol.daemon.brain.ServerRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
 * ACP 的审批是**服务端发起的请求**（`session/request_permission`），
 * 形状和 codex 的 `CommandExecutionRequestApproval` 一样。这里把它翻成
 * 我们**已有的**审批卡（`ApprovalRequest` / `ApprovalDecision`）——
 * 于是手机端**一行都不用改**，就多支持了几十个 agent。
 *
 * ## 我们不替 CLI 做裁决
 *
 * 超时、或者**没有手机在线**时，回 `cancelled`（ACP 里表示"用户没决定"），
 * 把决定权交回 agent 自己的策略。`scope-and-differentiation.md` §4.2 定的：
 * 我们是管道，不替水源做决定。
 */
class AcpSession private constructor(
    private val transport: AgentProcess,
    private val peer: JsonRpcPeer,
    private val onUpdate: (AcpUpdate) -> Unit,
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

    /**
     * 跑一轮对话。
     *
     * 事件会一边来一边通过 [onUpdate] 出去（这正是"像终端一样滚动渲染"的来源）；
     * 返回的是这一轮的停止原因（`end_turn` / `max_tokens` / `refusal` / `cancelled`…）。
     */
    suspend fun prompt(text: String, timeoutMs: Long = 10 * 60_000): String {
        val result = peer.request(
            "session/prompt",
            buildJsonObject {
                put("sessionId", sessionId)
                // 现在只发文本。图片/音频/资源就是往这个数组里加别的 ContentBlock ——
                // 协议本来就支持（image / audio / resource_link / resource），
                // 那条要按 agent 的 promptCapabilities 来开，见 AcpAgentInfo。
                put("prompt", buildJsonArray { add(textBlock(text)) })
            },
            timeoutMs = timeoutMs,
        )
        return result.jsonObject["stopReason"]?.jsonPrimitive?.contentOrNull ?: "unknown"
    }

    /** 请求 agent 停下这一轮（`session/cancel` 是通知，不用等响应）。 */
    fun cancelTurn() {
        runCatching { peer.notify("session/cancel", buildJsonObject { put("sessionId", sessionId) }) }
    }

    override fun close() = peer.close()

    companion object {
        private const val PROTOCOL_VERSION = 1

        /**
         * 起一个 agent、握手、开一个会话。
         *
         * @param cwd agent 的工作目录。**两处都要**：进程的启动目录、以及
         *   `session/new` 里报给它的 cwd —— 只报不设的话，agent 的文件与 git
         *   操作会落在 **daemon 自己的**目录上，那是"看得见但找不到文件"的经典坑。
         * @param env 额外环境变量（API key 之类）。
         * @param onApproval 有审批要问人时调它。返回 true=允许、false=拒绝、
         *   **null=没人决定**（没有手机在线或超时）→ 回 `cancelled` 交还 CLI 自己裁决。
         */
        suspend fun open(
            command: List<String>,
            cwd: String,
            scope: CoroutineScope,
            onApproval: suspend (AcpApproval) -> Boolean?,
            onUpdate: (AcpUpdate) -> Unit = {},
            env: Map<String, String> = emptyMap(),
        ): AcpSession {
            lateinit var session: AcpSession

            val transport = AgentProcess.start(command, workDir = java.io.File(cwd), env = env)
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
                        onUpdate(parseUpdate(n.params))
                        session.updateCount++
                    }
                }
            }
            peer.start()

            // ① 握手 + 能力协商
            val init = peer.request(
                "initialize",
                buildJsonObject {
                    put("protocolVersion", PROTOCOL_VERSION)
                    put(
                        "clientCapabilities",
                        buildJsonObject {
                            // ⚠️ fs 这个键**必须存在，但值给 false**。
                            //
                            // ACP 默认假设客户端（编辑器）提供工作环境：fs/* 与
                            // terminal/* 都是**agent 反过来要求我们**读文件、执行命令。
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
            session.agent = AcpAgentInfo.parse(init)

            // ② 开一个会话。`mcpServers` 是必填（给空数组）
            val created = peer.request(
                "session/new",
                buildJsonObject {
                    put("cwd", cwd)
                    put("mcpServers", buildJsonArray { })
                },
                timeoutMs = 60_000,
            ).jsonObject
            session.sessionId = created["sessionId"]?.jsonPrimitive?.contentOrNull
                ?: error("ACP session/new 没返回 sessionId：$created")

            return session
        }

        /** 服务端发来的请求 —— 目前只处理审批这一类。 */
        private suspend fun handleServerRequest(
            request: ServerRequest,
            onApproval: suspend (AcpApproval) -> Boolean?,
        ): JsonElement? {
            if (request.method != "session/request_permission") return null
            val params = request.params.jsonObject
            val approval = AcpApproval.parse(params)
            val allowed = onApproval(approval)
            return permissionOutcome(approval.options, allowed)
        }

        /**
         * 把「允许/拒绝/没人决定」翻成 ACP 的 `optionId`。**纯函数，单独测。**
         *
         * ⚠️ **不能硬编码 `allow_once`**：选项是 **agent 给的**，它可能只提供
         * `allow_always` / `reject_always`。硬编码一个不存在的 optionId，
         * 对端会当成非法响应 —— 表现为"点了批准但没反应"。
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

        /** 文本块。图片/音频就是往数组里加别的 ContentBlock —— 协议本来就支持。 */
        internal fun textBlock(text: String): JsonObject = buildJsonObject {
            put("type", "text")
            put("text", text)
        }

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
                    update["title"]?.jsonPrimitive?.contentOrNull
                        ?: update["toolCallId"]?.jsonPrimitive?.contentOrNull
                }
                else -> update["title"]?.jsonPrimitive?.contentOrNull
            }
            AcpUpdate(kind = kind, text = text, raw = update)
        }.getOrElse { AcpUpdate(kind = "unknown", text = null, raw = params) }
    }
}

/** 一条 transcript 事件。上面那块"像终端一样滚动"的区域渲染的就是它。 */
data class AcpUpdate(val kind: String, val text: String?, val raw: JsonElement)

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

/** agent 在 `initialize` 里自报的东西。**界面要按它来**，不能按"协议支持"来。 */
data class AcpAgentInfo(
    val protocolVersion: Int,
    val authMethods: List<String>,
    val loadSession: Boolean,
    val promptImage: Boolean,
    val promptAudio: Boolean,
    val promptEmbeddedContext: Boolean,
) {
    fun summary(): String =
        "ACP v$protocolVersion；认证 $authMethods；会话恢复 $loadSession；" +
            "提示 image=$promptImage audio=$promptAudio embeddedContext=$promptEmbeddedContext"

    companion object {
        fun parse(result: JsonObject): AcpAgentInfo {
            val caps = result["agentCapabilities"]?.jsonObject
            val prompt = caps?.get("promptCapabilities")?.jsonObject
            fun bool(o: JsonObject?, k: String) =
                o?.get(k)?.jsonPrimitive?.contentOrNull?.toBoolean() ?: false
            return AcpAgentInfo(
                protocolVersion = result["protocolVersion"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                authMethods = result["authMethods"]?.jsonArray
                    ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
                    .orEmpty(),
                loadSession = bool(caps, "loadSession"),
                promptImage = bool(prompt, "image"),
                promptAudio = bool(prompt, "audio"),
                promptEmbeddedContext = bool(prompt, "embeddedContext"),
            )
        }
    }
}
