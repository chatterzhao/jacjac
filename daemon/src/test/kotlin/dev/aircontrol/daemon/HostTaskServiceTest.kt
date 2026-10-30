package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.AttemptOutcome
import dev.aircontrol.daemon.agent.HostTaskService
import dev.aircontrol.daemon.agent.RuntimeHealth
import dev.aircontrol.daemon.protocol.TaskApprove
import dev.aircontrol.daemon.protocol.TaskNew
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * AHP 任务层的服务级测试（2026-10-29 加 ✓）—— 不碰 socket、不碰 GUI ✓。
 */
class HostTaskServiceTest {

    private fun svc() = HostTaskService(
        probe = { id -> if (id == "opencode") RuntimeHealth.OK else null },
        now = { 1_000L },
    )

    @Test
    fun `建任务会真的开第一轮`() {
        val s = svc()
        val frame = s.newTask(TaskNew("修键盘", "mac-air", "opencode", "v4-flash"))
        val t = frame.items.single()
        assertEquals("running", t.state)
        assertEquals(1, t.attempts)
        assertFalse(t.canSwitchRuntime, "刚开跑 ⇒ 不许换引擎")
    }

    @Test
    fun `runtimes 帧里 没装 与 可用 都在`() {
        val items = svc().runtimesFrame().items
        assertEquals("ok", items.first { it.id == "opencode" }.health)
        val qwen = items.first { it.id == "qwen-code" }
        assertEquals("failed", qwen.health)
        assertTrue(qwen.reason!!.contains("没装"))
    }

    @Test
    fun `两端同时审批 只有第一次改变状态`() {
        val s = svc()
        val id = s.newTask(TaskNew("危险", "mac-air", "opencode", null)).items.single().id
        assertTrue(s.askApproval(id, "r1"))

        val first = s.approve(TaskApprove(id, "r1", true)).items.single()
        assertEquals("running", first.state)

        // 第二个客户端（桌面面板）点了「拒绝」—— 必须无效
        val second = s.approve(TaskApprove(id, "r1", false)).items.single()
        assertEquals("running", second.state, "第二票不许改状态")
    }

    @Test
    fun `完成一轮之后才能换引擎`() {
        val s = svc()
        val id = s.newTask(TaskNew("迁移", "mac-air", "opencode", null)).items.single().id
        assertTrue(s.finish(id, AttemptOutcome.OK, "做完"))
        val after = s.tasksFrame().items.single()
        assertEquals("done", after.state)
        assertTrue(after.canSwitchRuntime)
    }
}
