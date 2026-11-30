package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.AttemptOutcome
import dev.aircontrol.daemon.agent.HostTaskService
import dev.aircontrol.daemon.agent.RuntimeHealth
import dev.aircontrol.daemon.protocol.TaskApprove
import dev.aircontrol.daemon.protocol.TaskNew
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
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
    fun `建任务先待开始 不伪装成已经运行`() {
        val s = svc()
        val frame = s.newTask(TaskNew(" 修键盘 ", "mac-air", "opencode", "v4-flash"))
        val t = frame.items.single()
        assertEquals("修键盘", t.title)
        assertEquals("idle", t.state)
        assertEquals(0, t.attempts)
        assertTrue(t.canSwitchRuntime, "还没开始 ⇒ 可以换运行时")
    }

    @Test
    fun `不可用运行时不能建任务`() {
        val s = svc()
        val error = assertFailsWith<IllegalArgumentException> {
            s.newTask(TaskNew("修键盘", "mac-air", "qwen-code", null))
        }
        assertTrue(error.message!!.contains("没装"))
    }

    @Test
    fun `已安装但没有 ACP 适配器的运行时不能建任务`() {
        val s = HostTaskService(
            probe = { RuntimeHealth.OK },
            now = { 1_000L },
        )
        val error = assertFailsWith<IllegalArgumentException> {
            s.newTask(TaskNew("终端任务", "mac-air", "claude-code", null))
        }
        assertTrue(error.message!!.contains("终端视图"))
        assertTrue(s.tasksFrame().items.isEmpty())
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
        assertTrue(s.registryForTests().startAttempt(id, "opencode", null) != null)
        assertTrue(s.askApproval(id, "r1"))
        assertEquals("r1", s.tasksFrame().items.single().pendingApprovalRequestId)

        val first = s.approve(TaskApprove(id, "r1", true)).items.single()
        assertEquals("running", first.state)
        assertEquals(null, first.pendingApprovalRequestId)

        // 第二个客户端（桌面面板）点了「拒绝」—— 必须无效
        val second = s.approve(TaskApprove(id, "r1", false)).items.single()
        assertEquals("running", second.state, "第二票不许改状态")
    }

    @Test
    fun `完成一轮之后才能换引擎`() {
        val s = svc()
        val id = s.newTask(TaskNew("迁移", "mac-air", "opencode", null)).items.single().id
        assertTrue(s.registryForTests().startAttempt(id, "opencode", null) != null)
        assertTrue(s.finish(id, AttemptOutcome.OK, "做完"))
        val after = s.tasksFrame().items.single()
        assertEquals("done", after.state)
        assertTrue(after.canSwitchRuntime)
    }
}
