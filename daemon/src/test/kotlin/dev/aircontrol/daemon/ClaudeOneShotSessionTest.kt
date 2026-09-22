package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.claude.ClaudeEvent
import dev.aircontrol.daemon.agent.claude.ClaudeOnce
import dev.aircontrol.daemon.agent.claude.ClaudeOneShotSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Claude 一次性问答 → 转录事件/状态 的桥接。
 *
 * 这几条钉住的是**语义**（不是实现细节）：命令判据、只读声明、失败也要有文本、
 * 以及"拿不到的数字一律 null"。
 */
class ClaudeOneShotSessionTest {

    @Test
    fun `命令判据：认得 claude 的各种写法`() {
        assertTrue(ClaudeOneShotSession.isClaude("claude"))
        assertTrue(ClaudeOneShotSession.isClaude("/usr/local/bin/claude"))
        assertTrue(ClaudeOneShotSession.isClaude("airctl-claude-anthropic-sonnet-ask"))
        assertFalse(ClaudeOneShotSession.isClaude("qwen"))
        assertFalse(ClaudeOneShotSession.isClaude("opencode"))
        assertFalse(ClaudeOneShotSession.isClaude(""))
    }

    @Test
    fun `只读这条要说到做到：不打图片音频入口，也没有审批方式`() {
        val st = ClaudeOneShotSession.state(busy = true)
        assertFalse(st.promptImage, "一次性模式没有图片输入")
        assertFalse(st.promptAudio, "一次性模式没有音频输入")
        assertTrue(st.authRequired.isEmpty(), "没有登录方法可报 —— 那是 ACP 才有的东西")
        assertTrue(st.busy)
    }

    @Test
    fun `成本进成本栏，但不塞进上下文用量（语义不同，宁可留白）`() {
        val st = ClaudeOneShotSession.state(busy = false, costUsd = 0.0123, inputTokens = 100, outputTokens = 5)
        assertEquals(0.0123, st.usage!!.costAmount!!, 1e-9)
        assertEquals("USD", st.usage!!.costCurrency)
        // ⚠️ `used` 在 ACP 里是"上下文已用 token"，一次性模式只有这一轮的输入输出量 ——
        // 语义不同，塞进去会让上下文条显示一个假数。
        assertNull(st.usage!!.used)
        assertNull(st.usage!!.size)
    }

    @Test
    fun `拿不到就不填 0`() {
        val st = ClaudeOneShotSession.state(busy = false)
        assertNull(st.usage, "没有成本信息时整块 usage 就该是 null")
    }

    @Test
    fun `失败时也要推一条文本，内容是 claude 自己给的那句话`() {
        val outcome = ClaudeOnce.Outcome(
            text = "",
            result = ClaudeEvent.Result(
                isError = true,
                text = "Not logged in · Please run /login",
                costUsd = 0.0, inputTokens = 0, outputTokens = 0,
                cacheReadTokens = 0, durationMs = 0, numTurns = 1,
            ),
            stderr = "", exitCode = 1, timedOut = false,
        )
        val entries = ClaudeOneShotSession.entries(outcome, atMs = 123)
        assertEquals(1, entries.size)
        val e = entries.first()
        assertEquals(ClaudeOneShotSession.KIND_AGENT_MESSAGE, e.kind)
        assertTrue(e.text!!.contains("login"), "要让用户直接看到该怎么办：${e.text}")
        assertEquals(123, e.atMs)
    }

    @Test
    fun `成功时推的是回答本身`() {
        val outcome = ClaudeOnce.Outcome(
            text = "你好呀",
            result = ClaudeEvent.Result(false, "你好呀", 0.01, 1, 2, 0, 3, 1),
            stderr = "", exitCode = 0, timedOut = false,
        )
        assertEquals("你好呀", ClaudeOneShotSession.entries(outcome, atMs = 1).first().text)
    }

    @Test
    fun `超时没有 result 时，摘要也要能当文本推出去`() {
        val outcome = ClaudeOnce.Outcome("", null, "", -1, timedOut = true)
        val e = ClaudeOneShotSession.entries(outcome, atMs = 1).first()
        assertTrue(e.text!!.contains("超时"), e.text!!)
    }
}
