package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.RuntimeCatalog
import dev.aircontrol.daemon.agent.RuntimeHealth
import dev.aircontrol.daemon.agent.TaskRegistry
import dev.aircontrol.daemon.protocol.HostRuntimes
import dev.aircontrol.daemon.protocol.HostTasks
import dev.aircontrol.daemon.protocol.RuntimeDto
import dev.aircontrol.daemon.protocol.TaskApprove
import dev.aircontrol.daemon.protocol.TaskDto
import dev.aircontrol.daemon.protocol.TaskNew
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * AHP 帧的往返 + 语义投影（2026-10-29 加 ✓）。
 *
 * 为什么单独一条：`host_runtimes` / `host_tasks` 是**手机与桌面面板共同的数据源** ✓，
 * 一旦字段名或取值漂了 ✓，症状是"列表空着但也不报错" ✓ —— 最难查的一类 ✓。
 */
class HostFramesTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun `host_runtimes 往返且把失败原因带过去`() {
        val items = RuntimeCatalog.build { id ->
            if (id == "opencode") RuntimeHealth.OK else null
        }.map {
            RuntimeDto(
                id = it.id, name = it.name, protocol = it.protocol.name.lowercase(),
                health = it.health.name.lowercase(), reason = it.reason,
            )
        }
        val frame = HostRuntimes(items)
        val back = json.decodeFromString(HostRuntimes.serializer(), json.encodeToString(HostRuntimes.serializer(), frame))
        assertEquals(items.size, back.items.size)
        val qwen = back.items.first { it.id == "qwen-code" }
        assertEquals("failed", qwen.health)
        assertTrue(qwen.reason!!.contains("没装"), "失败原因必须过线：${qwen.reason}")
        assertEquals("acp", qwen.protocol, "qwen 使用已验证 ACP 适配器")
        assertEquals("pty", back.items.first { it.id == "claude-code" }.protocol)
    }

    @Test
    fun `host_tasks 把任务状态和能不能换运行时带过去`() {
        val reg = TaskRegistry { 1_000L }
        val t = reg.create("修键盘", "mac-air", "opencode", "v4-flash")
        reg.startAttempt(t.id, "opencode", "v4-flash")
        val running = reg.get(t.id)!!

        val dto = TaskDto(
            id = running.id, title = running.title, host = running.host,
            runtimeId = running.runtimeId, model = running.model,
            state = running.state.name.lowercase(),
            attempts = running.attempts.size,
            canSwitchRuntime = running.canSwitchRuntime,
            pendingApprovalRequestId = running.pendingApprovalRequestId,
        )
        val back = json.decodeFromString(
            HostTasks.serializer(),
            json.encodeToString(HostTasks.serializer(), HostTasks(listOf(dto))),
        )
        val one = back.items.single()
        assertEquals("running", one.state)
        assertEquals(false, one.canSwitchRuntime, "跑着呢 ⇒ 界面上的换引擎要灰掉")
        assertEquals(1, one.attempts)
        assertEquals(null, one.pendingApprovalRequestId)
    }

    @Test
    fun `task_new 与 task_approve 的字段名是客户端要拼的那几个`() {
        val raw = json.encodeToString(TaskNew.serializer(), TaskNew("标题", "mac-air", "opencode", null))
        assertTrue(raw.contains("\"title\"") && raw.contains("\"runtimeId\""), raw)
        val ap = json.encodeToString(TaskApprove.serializer(), TaskApprove("t1", "r7", true))
        assertTrue(ap.contains("\"taskId\"") && ap.contains("\"requestId\"") && ap.contains("\"allow\""), ap)
    }

    @Test
    fun `拒绝审批后任务确实收掉了`() {
        val reg = TaskRegistry { 1_000L }
        val t = reg.create("危险", "mac-air", "opencode")
        reg.startAttempt(t.id, "opencode", null)
        reg.askApproval(t.id, "r1")
        assertTrue(reg.approve(t.id, "r1", false))
        val task = reg.get(t.id)!!
        assertEquals("cancelled", task.state.name.lowercase())
        assertEquals(1_000L, task.currentAttempt?.endedAtMs)
    }
}
