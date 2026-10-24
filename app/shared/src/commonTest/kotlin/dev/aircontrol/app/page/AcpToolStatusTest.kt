package dev.aircontrol.app.page

import kotlin.test.Test
import kotlin.test.assertEquals

class AcpToolStatusTest {
    @Test
    fun `等待审批时提前到的 in_progress 显示等待批准`() {
        assertEquals("等待批准", acpToolStatusLabel("in_progress", waitingForApproval = true))
    }

    @Test
    fun `没有审批时保持原状态`() {
        assertEquals("跑着呢", acpToolStatusLabel("in_progress", waitingForApproval = false))
        assertEquals("跑完了", acpToolStatusLabel("completed", waitingForApproval = true))
    }
}
