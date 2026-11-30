package dev.aircontrol.app.page

import dev.aircontrol.app.protocol.HostTasks
import dev.aircontrol.app.protocol.TaskDto
import dev.aircontrol.app.protocol.TaskNew
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 任务视图的纯逻辑（2026-10-29 加 ✓）。
 *
 * 为什么先测逻辑再画界面 ✗：这四条（状态字 / 可点性 / 排序 / 发帧）**决定界面对不对**，
 * 而它们跟像素无关 ✓ —— 先在单测里钉死 ✓，界面就只剩"摆在哪" ✓。
 */
class HostTaskLogicTest {

    private fun dto(
        id: String, state: String, runtime: String = "opencode",
        canSwitch: Boolean = true, model: String? = null,
    ) = TaskDto(id, "任务$id", "mac-air", runtime, model, state, 1, canSwitch, emptyList())

    @Test
    fun `状态字四态加取消`() {
        val m = mapOf(
            "running" to "运行中",
            "waiting_approval" to "等审批",
            "done" to "已完成",
            "failed" to "失败",
            "cancelled" to "已取消",
            "idle" to "待开始",
        )
        m.forEach { (raw, label) ->
            val t = toUiTasks(HostTasks(listOf(dto("t1", raw)))).single()
            assertEquals(label, t.stateLabel, "状态 $raw 的中文")
        }
    }

    @Test
    fun `在跑的排前面 其余按 id`() {
        val list = toUiTasks(
            HostTasks(listOf(dto("t3", "done"), dto("t2", "running"), dto("t1", "waiting_approval"))),
        )
        val sorted = sortForList(list)
        assertEquals(listOf("t1", "t2"), sorted.take(2).map { it.id },
            "两个在跑的（waiting_approval / running）必须排在前两位，且按 id 稳定")
        assertEquals("t3", sorted.last().id, "已完成排最后")
    }

    @Test
    fun `能不能换引擎完全听服务端`() {
        val running = toUiTasks(HostTasks(listOf(dto("t1", "running", canSwitch = false)))).single()
        assertFalse(running.canSwitchRuntime, "跑着 ⇒ 按钮要灰")
        val done = toUiTasks(HostTasks(listOf(dto("t2", "done", canSwitch = true)))).single()
        assertTrue(done.canSwitchRuntime)
    }

    @Test
    fun `副标题拼 runtime 和 model`() {
        val t = toUiTasks(HostTasks(listOf(dto("t1", "running", runtime = "dsh", model = "v4-pro")))).single()
        assertEquals("dsh · v4-pro", t.meta)
        val noModel = toUiTasks(HostTasks(listOf(dto("t2", "running", runtime = "codex", model = null)))).single()
        assertEquals("codex", noModel.meta)
    }

    @Test
    fun `待审批请求 ID 透传到界面`() {
        val frame = HostTasks(listOf(dto("t1", "waiting_approval").copy(pendingApprovalRequestId = "req-7")))
        assertEquals("req-7", toUiTasks(frame).single().pendingApprovalRequestId)
    }

    @Test
    fun `重连只补发有过 attempt 的任务`() {
        val targets = taskAttachTargets(
            listOf(
                dto("t1", "idle").copy(attempts = 0),
                dto("t2", "done").copy(attempts = 1),
                dto("t3", "waiting_approval").copy(attempts = 2),
            ),
        )
        assertEquals(listOf("t2", "t3"), targets.map { it.taskId })
    }

    @Test
    fun `新建任务会 trim 标题`() {
        val frame: TaskNew = newTaskFrame("  修键盘  ", "opencode", "v4-flash")
        assertEquals("修键盘", frame.title)
        assertEquals("opencode", frame.runtimeId)
    }

    @Test
    fun `失败运行时 原因不能丢`() {
        val list = toUiRuntimes(
            dev.aircontrol.app.protocol.HostRuntimes(
                listOf(
                    dev.aircontrol.app.protocol.RuntimeDto("a", "A", "acp", "ok", null, null),
                    dev.aircontrol.app.protocol.RuntimeDto("b", "B", "pty", "failed", "没装：装好后重新检测", null),
                    dev.aircontrol.app.protocol.RuntimeDto("c", "C", "pty", "ok", null, null),
                ),
            ),
        )
        assertNull(list[0].reasonLabel, "可用的不该有第二行")
        assertEquals("没装：装好后重新检测", list[1].reasonLabel)
        assertEquals("不可用", list[1].statusLabel)
        assertFalse(list[1].isUsable)
        assertEquals("仅终端", list[2].statusLabel)
        assertEquals("可在终端视图使用，暂不支持任务执行", list[2].reasonLabel)
        assertFalse(list[2].isUsable)
    }
}
