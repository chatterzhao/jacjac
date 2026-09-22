package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.claude.ClaudeEvent
import dev.aircontrol.daemon.agent.claude.parseClaudeEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 解析 `claude --output-format stream-json` 的输出。
 *
 * ## payload 的来源，说清楚
 *
 * [REAL_ASSISTANT] 与 [REAL_RESULT_NOT_LOGGED_IN] 是**真跑出来的**（claude 2.1.278，
 * 在这台机器上执行 `claude -p … --output-format stream-json --verbose` 抓到的原样 JSON）。
 *
 * ⚠️ [SYNTHETIC_RESULT_OK] **是合成的** —— 这台机器上 claude 没登录
 *（真跑出来的是 `Not logged in`），所以我**拿不到一次成功运行的真实 payload**。
 * 它的字段名与结构照真实那行写，但数字是我编的。
 * **不要把它当成"真跑过一次成功"的证据。**
 */
class ClaudeStreamJsonTest {

    private companion object {
        /** 真实：模型的回答（只留 text 块，结构原样）。 */
        const val REAL_ASSISTANT =
            """{"type": "assistant", "message": {"diagnostics": null, "id": "81eff776-0735-4bf1-bb62-1e43ed726fef", "container": null, "model": "<synthetic>", "role": "assistant", "stop_details": null, "stop_reason": "stop_sequence", "stop_sequence": "", "type": "message", "usage": {"output_tokens_details": null, "input_tokens": 0, "output_tokens": 0, "cache_creation_input_tokens": 0, "cache_read_input_tokens": 0, "server_tool_use": {"web_search_requests": 0, "web_fetch_requests": 0}, "service_tier": null, "cache_creation": {"ephemeral_1h_input_tokens": 0, "ephemeral_5m_input_tokens": 0}, "inference_geo": null, "iterations": null, "speed": null}, "content": [{"type": "text", "text": "Not logged in · Please run /login"}], "context_management": null}, "parent_tool_use_id": null, "session_id": "b12d35d3-201f-4ff8-933c-4e4fc99d849f", "uuid": "e80da4d3-5f30-44b7-9bfa-0725b2d1350a", "timestamp": "2026-09-22T05:52:27.997Z", "error": "authentication_failed", "is_api_error_message": true}"""

        /** 真实：没登录时的结论。注意 `result` 字段就是给人看的那句话。 */
        const val REAL_RESULT_NOT_LOGGED_IN =
            """{"type": "result", "is_error": true, "result": "Not logged in · Please run /login", "total_cost_usd": 0, "usage": {"output_tokens_details": {"thinking_tokens": 0}, "input_tokens": 0, "cache_creation_input_tokens": 0, "cache_read_input_tokens": 0, "output_tokens": 0, "server_tool_use": {"web_search_requests": 0, "web_fetch_requests": 0}, "service_tier": "standard", "cache_creation": {"ephemeral_1h_input_tokens": 0, "ephemeral_5m_input_tokens": 0}, "inference_geo": "", "iterations": [], "speed": "standard"}, "duration_ms": 221, "num_turns": 1}"""

        /** **合成**的成功结论（字段名照真实那行写，数值是我编的）。 */
        const val SYNTHETIC_RESULT_OK =
            """{"type":"result","is_error":false,"result":"你好","total_cost_usd":0.0123,"usage":{"input_tokens":1234,"output_tokens":56,"cache_read_input_tokens":7890},"duration_ms":2345,"num_turns":1}"""
    }

    @Test
    fun `真实 payload：回答文本能取出来`() {
        val e = parseClaudeEvent(REAL_ASSISTANT)
        assertTrue(e is ClaudeEvent.Assistant, "应当是 Assistant，实际 $e")
        assertTrue((e as ClaudeEvent.Assistant).text.isNotBlank())
    }

    @Test
    fun `真实 payload：没登录时能读出原因（这就是要给用户看的话）`() {
        val e = parseClaudeEvent(REAL_RESULT_NOT_LOGGED_IN)
        assertTrue(e is ClaudeEvent.Result)
        e as ClaudeEvent.Result
        assertTrue(e.isError, "这一行本来就是错误")
        assertTrue(e.text.contains("login", ignoreCase = true), "原因应当是「要登录」：${e.text}")
        // 没登录时不会有成本 —— 这点也要对，否则界面上会显示 $0.0000、看着像「免费」
        assertEquals(0.0, e.costUsd)
    }

    @Test
    fun `合成的成功 payload：成本与 token 都读得出来`() {
        val e = parseClaudeEvent(SYNTHETIC_RESULT_OK) as ClaudeEvent.Result
        assertFalse(e.isError)
        assertEquals(0.0123, e.costUsd, 1e-9)
        assertEquals(1234, e.inputTokens)
        assertEquals(56, e.outputTokens)
        assertEquals(7890, e.cacheReadTokens)
        assertEquals(2345, e.durationMs)
        assertEquals(1, e.numTurns)
    }

    @Test
    fun `不认识的行一律 Ignored，绝不抛`() {
        val cases = listOf(
            "",
            "   ",
            "这不是 JSON",
            "{",
            """{"type":"system","subtype":"init"}""",
            """{"type":"未来才有的类型","x":1}""",
        )
        for (c in cases) {
            assertEquals(ClaudeEvent.Ignored, parseClaudeEvent(c), "不该认识：${'$'}c")
        }
    }

    @Test
    fun `字段缺失不抛，缺的就当 0 或空`() {
        val e = parseClaudeEvent("""{"type":"result"}""") as ClaudeEvent.Result
        assertFalse(e.isError)
        assertEquals(0.0, e.costUsd)
        assertEquals(0L, e.outputTokens)
        assertEquals("", e.text)
    }

    @Test
    fun `工具块不当作回答文本（这条通道是只读的，工具调用不归我们管）`() {
        val onlyTool = """{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Bash","input":{}}]}}"""
        assertEquals(ClaudeEvent.Ignored, parseClaudeEvent(onlyTool))
        val mixed = """{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Bash"},{"type":"text","text":"好了"}]}}"""
        assertEquals(ClaudeEvent.Assistant("好了"), parseClaudeEvent(mixed))
    }
}
