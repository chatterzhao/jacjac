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
    fun `没有 ACP 的实现要降级到 PTY 而不是消失`() {
        val list = RuntimeCatalog.build { RuntimeHealth.OK }
        val qwen = list.first { it.id == "qwen-code" }
        assertEquals(RuntimeProtocol.PTY, qwen.protocol)
        val opencode = list.first { it.id == "opencode" }
        assertEquals(RuntimeProtocol.ACP, opencode.protocol)
    }

    @Test
    fun `id 唯一`() {
        val ids = RuntimeCatalog.build { RuntimeHealth.OK }.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }
}
