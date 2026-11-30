package dev.aircontrol.daemon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「这一次连接要不要确认」这条规矩的用例 ✓（2026-09-29 ✓）。
 *
 * 用户的新策略：**永久码也要"每个码第一次连接"确认一次** ✓
 * （旧实现是永久码一律放行 ✗ —— 那正是"手机直接就连上了、Server服务端一声不响"的原因之一 ✓）。
 */
class PermApprovalTest {

    @Test
    fun `一次性码每次都要确认`() {
        assertTrue(permNeedsApproval(isOneTime = true, currentCode = "1234", approvedCode = null))
        // 就算"记过"也不放行 ✓（一次性码用完即废 ✓，不能靠记忆跳过 ✓）
        assertTrue(permNeedsApproval(isOneTime = true, currentCode = "1234", approvedCode = "1234"))
    }

    @Test
    fun `永久码第一次要确认、同一个码第二次不再问`() {
        assertTrue(
            permNeedsApproval(isOneTime = false, currentCode = "AB12CD", approvedCode = null),
            "永久码第一次连接**必须**确认（这是用户 2026-09-29 的新要求）",
        )
        assertFalse(
            permNeedsApproval(isOneTime = false, currentCode = "AB12CD", approvedCode = "AB12CD"),
            "同一个码已经确认过 ⇒ 不再打扰",
        )
    }

    @Test
    fun `换了码就要重新确认`() {
        assertTrue(
            permNeedsApproval(isOneTime = false, currentCode = "NEW999", approvedCode = "AB12CD"),
            "换了码（或重启后清空）⇒ 重新确认",
        )
    }

    @Test
    fun `拒绝或超时不记住永久码，只有真批准才记`() {
        assertNull(nextPermApprovedCode(false, "AB12CD", false, null))
        assertNull(nextPermApprovedCode(false, "AB12CD", null, null))
        assertEquals("OLD999", nextPermApprovedCode(false, "AB12CD", false, "OLD999"))
        assertEquals("AB12CD", nextPermApprovedCode(false, "AB12CD", true, null))
        assertNull(nextPermApprovedCode(true, "AB12CD", true, null), "一次性码不能留下免确认记忆")
    }
}
