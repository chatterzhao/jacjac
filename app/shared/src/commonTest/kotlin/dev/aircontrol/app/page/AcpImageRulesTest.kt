package dev.aircontrol.app.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「传图」那两条**用户看得见的规则** ✓。
 *
 * 为什么单独测它们 ✓：这条链的其它环节（选图、缩图、发协议帧）都要平台能力才跑得到 ✓，
 * 而这两条是**纯的** ✓ —— 一条决定"选到第几张会被拦住、拦的时候说什么" ✓，
 * 另一条决定"发出去的消息长什么样" ✓。它们以前内联在 Kuikly 上下文里 ✗，等于没有测试 ✗。
 */
class AcpImageRulesTest {

    private fun img(n: Int) = PendingImage(
        dataBase64 = "AAAA$n",
        mimeType = "image/jpeg",
        label = "约 ${n}KB",
    )

    /** ★ 上限之内放行（null = 可以加 ✓），到上限就**给一句人话** ✓，不是静默拒绝 ✗。 */
    @Test
    fun `上限是 4 张，到顶了要说清是哪条规矩`() {
        assertNull(AcpImageRules.limitNote(0), "一张都没有 → 可以加 ✓")
        assertNull(AcpImageRules.limitNote(AcpImageRules.MAX - 1), "还没到顶 → 可以加 ✓")
        val note = AcpImageRules.limitNote(AcpImageRules.MAX)
        assertTrue(note != null, "到顶了必须有提示（静默拒绝最糟 ✗）")
        assertTrue(note!!.contains("${AcpImageRules.MAX}"), "提示里要说清上限是几：$note")
        assertTrue(note.contains("张"), "说清单位是「张」：$note")
    }

    /** ★ 映射要**逐字段**对：只带 base64 和 mime，别的字段不能串进去（协议里没有 ✓）。 */
    @Test
    fun `payload 按顺序逐字段映射`() {
        val pending = listOf(img(1), img(2))
        val payload = AcpImageRules.payload(pending)
        assertEquals(2, payload.size, "几张进就几张出 ✓")
        assertEquals("AAAA1", payload[0].dataBase64, "base64 要原样带过去 ✓（缩图是选图那端做的 ✓）")
        assertEquals("image/jpeg", payload[0].mimeType, "mime 要原样 ✓")
        assertEquals("AAAA2", payload[1].dataBase64, "顺序要保住 ✓")
    }

    @Test
    fun `一张都没有时 payload 是空表（不会凭空造一张）`() {
        assertTrue(AcpImageRules.payload(emptyList()).isEmpty())
    }

    /** 上限是产品决定 ✓：改了它就该有人注意到（这条测试是提醒，不是约束 ✓）。 */
    @Test
    fun `上限是 4 —— 改它要同时改注释和文档`() {
        assertEquals(4, AcpImageRules.MAX, "改上限的话：addAcpImage 的注释、CHANGELOG、文档都要跟上")
    }
}
