package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 屏幕按键的**跨层载荷格式**。
 *
 * 这份字符串从 Kuikly 走到原生、再到Server服务端；格式错了的表现只是"按键没反应" ✗ ——
 * 所以格式本身要钉住，而且**两种形态都必须保住**：
 * 只认新格式的话，旧调用方会静默失效 ✗（Android 侧两种都认 ✓）。
 */
class ScreenKeyPayloadTest {

    @Test
    fun `没有修饰键时还是裸名字`() {
        assertEquals("TAB", screenKeyPayload("TAB", emptyList()))
        assertEquals("ESC", screenKeyPayload("ESC", emptyList()))
    }

    @Test
    fun `有修饰键时是 JSON`() {
        assertEquals("""{"name":"TAB","mods":["shift"]}""", screenKeyPayload("TAB", listOf("shift")))
    }

    @Test
    fun `多个修饰键按顺序列出`() {
        val p = screenKeyPayload("TAB", listOf("shift", "cmd"))
        assertTrue(p.contains(""""mods":["shift","cmd"]"""), p)
    }

    /** 名字里的引号不能把 JSON 撑破（虽然现在的调用点都是常量，契约要守 ✓）。 */
    @Test
    fun `名字会被转义`() {
        val p = screenKeyPayload("""A"B""", listOf("ctrl"))
        assertEquals("""{"name":"A\"B","mods":["ctrl"]}""", p, "引号必须转义，否则整帧是坏 JSON ✗")
    }
}
