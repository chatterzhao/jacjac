package dev.aircontrol.daemon.agent.acp

// 从 AcpSession.kt 里【整块搬出来】的（2026-10-05）。
// 这是【拆文件】：主类留在原处，这一份是它用到的【数据模型】。
// 同包 ⇒ 调用点一字不改。

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull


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
data class AcpApproval(
    val tool: String,
    val detail: String,
    val options: List<AcpOption>,
    /** 对应 ACP `toolCall.toolCallId`；界面用它把“等待批准”标在正确那张工具卡上。 */
    val toolCallId: String = "",
) {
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
            val toolCallId = toolCall?.get("toolCallId")?.jsonPrimitive?.contentOrNull.orEmpty()
            return AcpApproval(tool, detail, options, toolCallId)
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
