package dev.aircontrol.daemon

import dev.aircontrol.daemon.protocol.MIN_SUPPORTED_CLIENT_PROTOCOL
import dev.aircontrol.daemon.protocol.PROTOCOL_VERSION
import dev.aircontrol.daemon.protocol.SERVED_CAPS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **兼容窗口**（2026-10-29 加 ✓）。
 *
 * ## 为什么要有这条测试
 *
 * `MIN_SUPPORTED_CLIENT_PROTOCOL` 原来是**手写的 `2`** ✗ —— 而它当时正好等于 `PROTOCOL_VERSION` ✓。
 * 也就是说：**协议只要升到 3，所有 0.2.9 / 0.2.10 的 Client客户端会当场被全拒** ✗✓。
 * 而两端**审核不同步**（App Store 慢 ✓）⇒ "新 Server服务端 + 旧 App" 是**常态** ✓，不是异常 ✓。
 *
 * ⇒ 不变量：**下限永远只落后一档** ✓（`PROTOCOL_VERSION - 1` ✓），并且它是**算出来的** ✓，
 *   不是抄下来的 ✗ —— 这条测试就是钉这个的 ✓。
 */
class ProtocolCompatTest {

    @Test
    fun `最低客户端协议 永远只落后一档`() {
        assertEquals(
            PROTOCOL_VERSION - 1,
            MIN_SUPPORTED_CLIENT_PROTOCOL,
            "下限必须 = PROTOCOL_VERSION - 1（手写数字会在下次升版时忘掉）",
        )
    }

    @Test
    fun `窗口内的旧客户端要被接受`() {
        // 上一个协议（正常升级后就是这一档）⇒ 必须能连，否则审核不同步会直接打死用户
        assertTrue(clientAccepted(PROTOCOL_VERSION - 1))
        assertTrue(clientAccepted(PROTOCOL_VERSION))
    }

    @Test
    fun `落后两档及以上要拒绝`() {
        assertTrue(!clientAccepted(PROTOCOL_VERSION - 2))
        assertTrue(!clientAccepted(0), "老版本 App 不带 protocol（缺省 0）⇒ 也要明确拒绝")
    }

    @Test
    fun `能力位非空且只增不减的本意要写清楚`() {
        assertTrue(SERVED_CAPS.isNotEmpty())
        // 这些话是给后来人的：删一个位等于悄悄收回能力
        assertTrue(SERVED_CAPS.contains("screen") && SERVED_CAPS.contains("term"))
    }

    /** 与 `DaemonServer` 里那条判断**同一个语义** ✓（那里是内联的 ✓，这里复刻判据 ✓）。 */
    private fun clientAccepted(clientProto: Int): Boolean =
        clientProto >= MIN_SUPPORTED_CLIENT_PROTOCOL
}
