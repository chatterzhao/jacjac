package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 「打进去」那条路的转义。
 *
 * 为什么值钱：转义错了的表现是**Server服务端收到半句话**（或者整条丢掉）✗ ——
 * 而用户看到的是"打了没反应"，跟网络问题长得一模一样。
 * 这条路的输入来自键盘：引号、反斜杠、换行、控制字符全都可能出现。
 */
class ScreenTypeTextTest {

    @Test
    fun `普通文字原样包进去`() {
        assertEquals("""{"text":"hello"}""", screenTypeParams("hello"))
    }

    /** 中文与 emoji 不需要转义（JSON 允许直接放，UTF-8 传出去就行）。 */
    @Test
    fun `中文与 emoji 不动`() {
        assertEquals("""{"text":"你好，世界"}""", screenTypeParams("你好，世界"))
        assertEquals("""{"text":"ok 👍"}""", screenTypeParams("ok 👍"))
    }

    @Test
    fun `引号与反斜杠要转义`() {
        assertEquals("\\\"", jsonEscape("\""))
        assertEquals("\\\\", jsonEscape("\\"))
        assertEquals("""{"text":"say \"hi\""}""", screenTypeParams("""say "hi""""))
    }

    @Test
    fun `换行与制表符要转义`() {
        assertEquals("a\\nb", jsonEscape("a\nb"))
        assertEquals("a\\tb", jsonEscape("a\tb"))
        assertEquals("a\\rb", jsonEscape("a\rb"))
    }

    /** 控制字符必须写成 `\u00xx`：JSON 规范不允许裸控制字符。 */
    @Test
    fun `控制字符写成 u 转义`() {
        assertEquals("\\u0007", jsonEscape("\u0007"))
        assertEquals("\\u0000", jsonEscape("\u0000"))
    }

    /** 反斜杠要先于引号处理 —— 先转引号会把 `\"` 里的反斜杠漏掉。 */
    @Test
    fun `反斜杠加引号不会互相吃掉`() {
        assertEquals("\\\\\\\"", jsonEscape("\\\""))
    }

    /** 空串是合法的（调用方自己决定要不要发；这里只保证形状对）。 */
    @Test
    fun `空串也能包成合法报文`() {
        assertEquals("""{"text":""}""", screenTypeParams(""))
    }

    /** 一整条现实里的句子：引号 + 换行 + 中文，一次全过。 */
    @Test
    fun `混合内容一次过`() {
        assertEquals(
            """{"text":"echo \"你好\"\n第二行"}""",
            screenTypeParams("echo \"你好\"\n第二行"),
        )
    }
}
