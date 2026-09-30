package dev.aircontrol.app.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * `awaiting_approval` 能不能被**Client客户端的解码器**认出来 ✓✓（2026-09-30 ✓）。
 *
 * ## 为什么要这条
 *
 * 真机上实测：Server服务端**确实发出去了** ✓（`已告知…（已发出 ✓）` ✓），
 * 而Client客户端**连一句"收到"都没打** ✗ —— 说明这一帧在**进 `when` 之前就没了** ✓。
 * `when (val msg = decodeMessageOrNull(text))` 前面**没有任何过滤** ✓
 * ⇒ 只剩一种可能：**解码返回了 null** ✓。
 *
 * ⚠️ 这条测试就钉住"解码这一环" ✓ —— 它红了说明**协议类本身**有问题 ✓
 *（而不是界面、不是连接 ✓），省得又在真机上来回试 ✗。
 */
class AwaitingApprovalDecodeTest {

    @Test
    fun 这帧能被解出来() {
        val json = """{"type":"awaiting_approval","hint":"请在 Server服务端电脑上点一下「同意连接」","deadlineMs":1790770000000}"""
        val msg = decodeMessageOrNull(json)
        assertNotNull(msg, "解不出来 ⇒ Client客户端永远看不到这句提示（真机上就是这个现象）")
        assertTrue(msg is AwaitingApproval, "解出来的应当是 AwaitingApproval，实际是 ${msg::class.simpleName}")
        assertEquals("请在 Server服务端电脑上点一下「同意连接」", msg.hint)
        assertEquals(1790770000000L, msg.deadlineMs)
    }

    @Test
    fun 缺字段也要能解() {
        val msg = decodeMessageOrNull("""{"type":"awaiting_approval"}""")
        assertNotNull(msg, "字段缺省时也必须能解（否则版本错配时会静默丢帧 ✗）")
    }

    @Test
    fun `它是 AirMessage 家族的一员`() {
        val msg = decodeMessageOrNull("""{"type":"awaiting_approval","hint":"h","deadlineMs":1}""")
        assertTrue(msg is AirMessage, "sealed 家族漏了它 ⇒ 序列化会失败 ⇒ 静默丢帧")
    }
}
