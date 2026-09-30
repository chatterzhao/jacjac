package dev.aircontrol.daemon

import dev.aircontrol.daemon.desktop.LocalCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * **窗口调Server服务端那两个小组件** ✓✓（2026-09-25 加）。
 *
 * 它们看着简单 ✓，但都是"错了很难查"的那种 ✓：
 * URL 拼错 → 403/404 ✓（看起来像"权限不对" ✗）；解析错 → 显示空白或旧值 ✓（看起来像"没反应" ✗）。
 * 拆成纯函数就是为了在这儿钉住 ✓。
 */
class LocalCodeTest {

    @Test
    fun `拼 URL——status 不带 mode，switch 要带`() {
        assertEquals(
            "http://127.0.0.1:8080/local/code?action=status",
            LocalCode.url(8080, "status"),
        )
        assertEquals(
            "http://127.0.0.1:8080/local/code?action=switch&mode=perm",
            LocalCode.url(8080, "switch", "perm"),
        )
        assertEquals(
            "http://127.0.0.1:8080/local/code?action=refresh",
            LocalCode.url(8080, "refresh"),
        )
    }

    @Test
    fun `解析Server服务端回的 JSON`() {
        val s = LocalCode.parseState(
            """{"mode":"perm","code":"-xdpEc","hint":"永久码：长期有效"}""",
        )
        assertEquals("perm", s?.mode)
        assertEquals("-xdpEc", s?.code)
        assertEquals(true, s?.isPerm, "perm 模式的标记要认出来 ✓（界面靠它选哪个单选 ✓）")
    }

    @Test
    fun `认不出来就返回 null，不许猜`() {
        assertNull(LocalCode.parseState("""{"mode":"perm"}"""), "缺 code 就不能当成功 ✗")
        assertNull(LocalCode.parseState("not json at all"))
        assertNull(LocalCode.parseState(""))
    }

    @Test
    fun `错误信息能读出来`() {
        assertEquals(
            "这个入口只给本机用",
            LocalCode.parseError("""{"error":"这个入口只给本机用"}"""),
        )
        assertNull(LocalCode.parseError("""{"mode":"temp","code":"1234"}"""), "正常响应里没有 error ✓")
    }
}
