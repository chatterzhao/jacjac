package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.AgentProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * **agent 说的话不能被丢掉** ✓✓。
 *
 * 为什么值得单独测（2026-09-24 真机踩到 ✓）：在手机上开 Gemini 的结构化会话时，
 * Server服务端"打开 -> gemini"之后就**再没输出** ✗ —— 而 gemini 真正想说的（要登录 / 参数不对 / 崩了）
 * 全在 stderr 上 ✓，那条通道**早就读出来了，却没有任何人消费** ✗。
 * 这里钉住的就是"收下来"这件事本身 ✓：留最近几行 ✓、日志限流 ✓、tail 拼得出来 ✓。
 */
class StderrTailTest {

    @Test
    fun `留最近几行，老的挤掉`() {
        val t = AgentProcess.StderrTail(limit = 3)
        listOf("一", "二", "三", "四", "五").forEach { t.add(it) }
        val tail = t.tail()
        assertTrue(tail.contains("五") && tail.contains("四") && tail.contains("三"), "要留最近的：$tail")
        assertFalse(tail.contains("一"), "最老的应当被挤掉：$tail")
        assertFalse(tail.contains("二"), "同上：$tail")
    }

    @Test
    fun `日志只打前若干行，但 tail 照样留全`() {
        val t = AgentProcess.StderrTail(limit = 100)
        val printed = (1..50).map { t.add("行 $it") }
        assertEquals(
            AgentProcess.StderrTail.LOG_LIMIT,
            printed.count { it },
            "日志只该打 LOG_LIMIT 行（有些 CLI 在 stderr 上很吵 ✗）",
        )
        assertTrue(t.tail().contains("行 50"), "tail 不受日志限流影响 ✓")
    }

    @Test
    fun `一行都没有时 tail 是空的（错误信息里就不会多出一段空白）`() {
        val t = AgentProcess.StderrTail()
        assertTrue(t.isEmpty())
        assertEquals("", t.tail())
    }
}
