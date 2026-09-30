package dev.aircontrol.daemon.agent.claude

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 解析 `claude -p <提示> --output-format stream-json --verbose` 吐出来的**一行**。
 *
 * ## 为什么走这条路（L3）
 *
 * claude 没有 ACP（`claude --acp` 直接退出），所以我们拿不到结构化会话。
 * 但它有个**官方支持的**结构化输出 `--output-format stream-json` ——
 * 于是「手机指挥 Claude」不必依赖任何非官方接口，这是"只做管道"这条边界的正解。
 *
 * ## 形状是实测的（claude 2.1.278）
 *
 * 一次 `-p` 输出三行：`system` / `assistant` / `result`。
 * 我们只关心后两种：
 *
 * - `assistant` —— 模型的回答文本（这条通道**只读**，工具审批不归我们管）
 * - `result` —— 一轮的**结论**：成本、token、耗时、成功还是失败
 *
 * 其余一律 [Ignored]。**不认识的东西不能让整条流崩掉**：
 * Client客户端的格式随时可能加字段、加新类型。
 */
sealed interface ClaudeEvent {

    /** 模型的回答文本。 */
    data class Assistant(val text: String) : ClaudeEvent

    /**
     * 一轮的结论 —— **L3 最值钱的那部分**：成本与 token 只在这里拿得到。
     *
     * [isError] 为真时 [text] 是给**人看**的失败原因（实测拿到的是
     * `Not logged in · Please run /login`）—— 比异常栈有用得多，
     * 它直接告诉你该去做什么。
     */
    data class Result(
        val isError: Boolean,
        val text: String,
        val costUsd: Double,
        val inputTokens: Long,
        val outputTokens: Long,
        val cacheReadTokens: Long,
        val durationMs: Long,
        val numTurns: Long,
    ) : ClaudeEvent

    /** 不认识的行 / 空行。 */
    data object Ignored : ClaudeEvent
}

private val json = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

/** 解析一行。**绝不抛**：混进一行坏数据不该让整条管道断掉。 */
fun parseClaudeEvent(line: String): ClaudeEvent {
    val trimmed = line.trim()
    if (trimmed.isEmpty()) return ClaudeEvent.Ignored
    val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
        ?: return ClaudeEvent.Ignored

    return when (obj["type"]?.jsonPrimitive?.contentOrNull) {
        "assistant" -> {
            val text = textBlocksOf(obj)
            if (text.isBlank()) ClaudeEvent.Ignored else ClaudeEvent.Assistant(text)
        }

        "result" -> {
            val usage = obj["usage"] as? JsonObject
            ClaudeEvent.Result(
                isError = obj["is_error"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                text = obj["result"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                costUsd = obj["total_cost_usd"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0,
                inputTokens = usage.long("input_tokens"),
                outputTokens = usage.long("output_tokens"),
                cacheReadTokens = usage.long("cache_read_input_tokens"),
                durationMs = obj["duration_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                numTurns = obj["num_turns"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
            )
        }

        else -> ClaudeEvent.Ignored
    }
}

/** `message.content` 里所有 `type == "text"` 的块拼起来（工具块直接跳过）。 */
private fun textBlocksOf(obj: JsonObject): String {
    val message = obj["message"] as? JsonObject ?: return ""
    val content = message["content"] as? JsonArray ?: return ""
    return content.mapNotNull { el ->
        val block = el as? JsonObject ?: return@mapNotNull null
        if (block["type"]?.jsonPrimitive?.contentOrNull != "text") return@mapNotNull null
        block["text"]?.jsonPrimitive?.contentOrNull
    }.joinToString("")
}

private fun JsonObject?.long(key: String): Long =
    this?.get(key)?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
