package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.RuntimeCatalog
import dev.aircontrol.daemon.agent.RuntimeHealth
import dev.aircontrol.daemon.agent.RuntimeProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 运行时目录（2026-10-29 加 ✓）。
 *
 * 界面上那一列（OpenCode / Codex / …）背后就是它 ✓；
 * 用户当时看到的是「**运行环境检测失败**」——**没有原因** ✗，所以这条测试盯的就是"失败必须能解释" ✓。
 */
class RuntimeCatalogTest {

    @Test
    fun `没装 和 起不来 要说的是两件不同的事`() {
        val list = RuntimeCatalog.build { id ->
            when (id) {
                "opencode" -> RuntimeHealth.OK
                "codex" -> RuntimeHealth.FAILED
                else -> null          // 没探测到 = 没装
            }
        }
        val byId = list.associateBy { it.id }

        assertEquals(RuntimeHealth.OK, byId.getValue("opencode").health)
        assertNull(byId.getValue("opencode").reason)

        val codex = byId.getValue("codex")
        assertEquals(RuntimeHealth.FAILED, codex.health)
        assertNotNull(codex.reason, "失败必须带原因")
        assertTrue(codex.reason!!.contains("起不来"), "要区分「装没装」与「起不起得来」：${codex.reason}")

        val qwen = byId.getValue("qwen-code")
        assertEquals(RuntimeHealth.FAILED, qwen.health)
        assertTrue(qwen.reason!!.contains("没装"), qwen.reason!!)
    }

    @Test
    fun `探测超时也要被说清`() {
        val list = RuntimeCatalog.build { RuntimeHealth.UNKNOWN }
        assertTrue(list.all { it.health == RuntimeHealth.UNKNOWN })
        assertTrue(list.all { it.reason?.contains("超时") == true })
    }

    @Test
    fun `任务协议跟真实 ACP 适配器一致 不凭名字猜测`() {
        val list = RuntimeCatalog.build { RuntimeHealth.OK }.associateBy { it.id }
        assertEquals(RuntimeProtocol.ACP, list.getValue("opencode").protocol)
        assertEquals(RuntimeProtocol.ACP, list.getValue("qwen-code").protocol)
        assertEquals(RuntimeProtocol.PTY, list.getValue("claude-code").protocol)
        assertEquals(RuntimeProtocol.PTY, list.getValue("codex").protocol)
        assertEquals(RuntimeProtocol.PTY, list.getValue("dsh").protocol)
    }

    @Test
    fun `id 唯一`() {
        val ids = RuntimeCatalog.build { RuntimeHealth.OK }.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }
}
