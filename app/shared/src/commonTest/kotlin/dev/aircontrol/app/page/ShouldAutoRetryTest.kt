package dev.aircontrol.app.page

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「这次失败还值不值得自动重试」（2026-10-30 加 ✓）。
 *
 * 现场催生的：服务端明说"连接码不对" ✓，而手机一直在自动重试 ✓，界面被钉死在失败态 ✗。
 * 码不会自己变对 ✓ ⇒ 这类失败只能人去抄新码 ✓，重试是白费 ✓。
 */
class ShouldAutoRetryTest {

    @Test
    fun `码不对 和 等人点同意 都不该自动重试`() {
        assertFalse(shouldAutoRetry(ConnectFault.BAD_PIN), "码不会自己变对")
        assertFalse(shouldAutoRetry(ConnectFault.NEEDS_APPROVAL), "要人去电脑上点，等不出来")
    }

    @Test
    fun `网络那几种值得再试`() {
        assertTrue(shouldAutoRetry(ConnectFault.SERVER_DOWN), "服务端可能正在起")
        assertTrue(shouldAutoRetry(ConnectFault.HOST_WRONG), "换了网络可能就好了")
    }
}
