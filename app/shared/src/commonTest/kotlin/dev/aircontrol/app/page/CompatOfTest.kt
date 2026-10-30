package dev.aircontrol.app.page

import dev.aircontrol.app.protocol.Capabilities
import dev.aircontrol.app.protocol.CLIENT_PROTOCOL_VERSION
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `compatOf` 的判据（2026-10-29 加 ✓）。
 *
 * 现场：两端**审核不同步** ✓ —— 用户可能先升手机 ✓，也可能先升电脑 ✓。
 * 以前只判"Server 更新" ✗ ⇒ 反过来（**Server 更旧**）一声不吭 ✓，
 * 表现是"连上了但有些功能就是不对" ✓（旧Server服务端不懂新帧 ✓）。
 */
class CompatOfTest {

    private fun caps(protocol: Int, minClient: Int = 0) = Capabilities(
        integration = "acp",
        verified = true,
        approvals = "acp",
        cost = "none",
        protocol = protocol,
        minClient = minClient,
    )

    @Test
    fun `Server 太旧要有话说`() {
        val msg = compatOf(caps(protocol = MIN_SERVER_PROTOCOL - 1))
        assertTrue(msg.contains("Server服务端太旧"), "要说清是哪一边旧：$msg")
        assertTrue(msg.contains("升级电脑"), "要给出下一步：$msg")
    }

    @Test
    fun `窗口内的旧 Server 不拦`() {
        assertEquals("", compatOf(caps(protocol = MIN_SERVER_PROTOCOL)))
        assertEquals("", compatOf(caps(protocol = CLIENT_PROTOCOL_VERSION)))
    }

    @Test
    fun `Server 更新只提醒不拦`() {
        val msg = compatOf(caps(protocol = CLIENT_PROTOCOL_VERSION + 1))
        assertTrue(msg.contains("较新"), msg)
    }

    @Test
    fun `要求更高的 App 时说清需要哪一版`() {
        val msg = compatOf(caps(protocol = CLIENT_PROTOCOL_VERSION, minClient = CLIENT_PROTOCOL_VERSION + 1))
        assertTrue(msg.contains("要求更新的 App"), msg)
    }

    @Test
    fun `没有能力信息就当没问题`() {
        assertEquals("", compatOf(null))
    }
}
