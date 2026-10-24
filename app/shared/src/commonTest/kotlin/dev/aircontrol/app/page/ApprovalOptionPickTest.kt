package dev.aircontrol.app.page

import dev.aircontrol.app.protocol.ApprovalOptionInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ApprovalOptionPickTest {
    private val opts = listOf(
        ApprovalOptionInfo("once", "允许一次", "allow_once"),
        ApprovalOptionInfo("always", "总是允许", "allow_always"),
        ApprovalOptionInfo("reject", "拒绝", "reject_once"),
    )

    @Test
    fun `批准优先选 allow_once，没有则 allow_always`() {
        assertEquals("once", pickApprovalOptionId(opts, allow = true))
        assertEquals("always", pickApprovalOptionId(opts.filter { it.kind != "allow_once" }, true))
    }

    @Test
    fun `拒绝选 reject，旧数据回 null`() {
        assertEquals("reject", pickApprovalOptionId(opts, allow = false))
        assertNull(pickApprovalOptionId(emptyList(), allow = true))
    }
}
