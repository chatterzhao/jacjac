package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.AttemptOutcome
import dev.aircontrol.daemon.agent.TaskRegistry
import dev.aircontrol.daemon.agent.TaskState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 任务模型（2026-10-29 加 ✓）。盯两条最容易做错的语义：
 * ① 活会话不热切运行时；② 多端审批只生效一次。
 */
class TaskRegistryTest {

    private fun reg() = TaskRegistry { 1_000L }

    @Test
    fun `换运行时只能在轮次之间`() {
        val r = reg()
        val t = r.create("修键盘", "mac-air", "opencode")
        assertTrue(r.canSwitchRuntime(t.id), "还没开始时可以换")

        r.startAttempt(t.id, "opencode", "v4-flash")
        assertFalse(r.canSwitchRuntime(t.id), "跑着呢，不许热切")
        assertNull(r.switchRuntime(t.id, "codex", null), "热切必须被拒")

        r.finishAttempt(t.id, AttemptOutcome.OK, "单测通过")
        assertTrue(r.canSwitchRuntime(t.id), "这一轮结束了，可以换")
        val switched = r.switchRuntime(t.id, "codex", null)
        assertEquals("codex", switched?.runtimeId)
    }

    @Test
    fun `换运行时等于新开一轮 且保留上一轮摘要`() {
        val r = reg()
        val t = r.create("迁移 AHP", "mac-air", "opencode")
        r.startAttempt(t.id, "opencode", "v4-flash")
        r.finishAttempt(t.id, AttemptOutcome.FAILED, "网络超时")
        r.switchRuntime(t.id, "dsh", "v4-pro")
        val after = r.startAttempt(t.id, "dsh", "v4-pro")
        assertEquals(2, after?.attempts?.size, "换引擎要留下两条 attempt")
        assertEquals("网络超时", after?.attempts?.first()?.summary, "上一轮摘要要留着")
        assertEquals("dsh", after?.currentAttempt?.runtimeId)
    }

    @Test
    fun `多端审批只生效一次`() {
        val r = reg()
        val t = r.create("改配置", "mac-air", "opencode")
        r.startAttempt(t.id, "opencode", null)
        r.askApproval(t.id, "req-7")

        assertTrue(r.approve(t.id, "req-7", true), "第一个客户端应答生效")
        assertFalse(r.approve(t.id, "req-7", false), "第二个客户端再答就必须无效（单点裁决）")
        assertEquals(TaskState.RUNNING, r.get(t.id)?.state, "状态不该被第二票改掉")
    }

    @Test
    fun `审批必须匹配当前真实请求 ID`() {
        val r = reg()
        val t = r.create("改配置", "mac-air", "opencode")
        r.startAttempt(t.id, "opencode", null)
        r.askApproval(t.id, "req-real")
        assertFalse(r.approve(t.id, "req-forged", true))
        assertEquals(TaskState.WAITING_APPROVAL, r.get(t.id)?.state)
        assertNull(r.askApproval(t.id, "req-second"), "同一时刻只允许一个待批请求")
        assertEquals("req-real", r.get(t.id)?.pendingApprovalRequestId)
    }

    @Test
    fun `审批超时与用户批准互斥 先完成者生效`() {
        val approvedFirst = reg()
        val a = approvedFirst.create("先批准", "mac-air", "opencode")
        approvedFirst.startAttempt(a.id, "opencode", null)
        approvedFirst.askApproval(a.id, "req-a")
        assertTrue(approvedFirst.approve(a.id, "req-a", true))
        assertNull(approvedFirst.timeoutApproval(a.id, "req-a"))
        assertEquals(TaskState.RUNNING, approvedFirst.get(a.id)?.state)

        val timedOutFirst = reg()
        val b = timedOutFirst.create("先超时", "mac-air", "opencode")
        timedOutFirst.startAttempt(b.id, "opencode", null)
        timedOutFirst.askApproval(b.id, "req-b")
        assertNotNull(timedOutFirst.timeoutApproval(b.id, "req-b"))
        assertFalse(timedOutFirst.approve(b.id, "req-b", true))
        assertEquals(TaskState.CANCELLED, timedOutFirst.get(b.id)?.state)
        assertEquals("审批超时", timedOutFirst.get(b.id)?.currentAttempt?.summary)
    }

    @Test
    fun `没在等审批时 审批无效`() {
        val r = reg()
        val t = r.create("空转", "mac-air", "opencode")
        r.startAttempt(t.id, "opencode", null)
        assertFalse(r.approve(t.id, "req-1", true), "没有待批请求时，审批不该改变任何东西")
    }

    @Test
    fun `拒绝审批把任务收掉 而不是留在运行中`() {
        val r = reg()
        val t = r.create("危险命令", "mac-air", "opencode")
        r.startAttempt(t.id, "opencode", null)
        r.askApproval(t.id, "req-9")
        assertTrue(r.approve(t.id, "req-9", false))
        assertEquals(TaskState.CANCELLED, r.get(t.id)?.state)
        assertEquals(1_000L, r.get(t.id)?.currentAttempt?.endedAtMs, "拒绝时必须结束当前 attempt")
        assertEquals("用户拒绝审批", r.get(t.id)?.currentAttempt?.summary)
        assertEquals(null, r.get(t.id)?.pendingApprovalRequestId)
        assertTrue(r.canSwitchRuntime(t.id), "被拒之后应该能换运行时重来")
    }

    @Test
    fun `证据链按顺序累积`() {
        val r = reg()
        val t = r.create("看它点了哪", "mac-air", "opencode")
        r.addEvidence(t.id, "term:work-2")
        r.addEvidence(t.id, "screen:frame-42")
        assertEquals(listOf("term:work-2", "screen:frame-42"), r.get(t.id)?.evidence)
        assertNotNull(r.get(t.id))
    }
}
