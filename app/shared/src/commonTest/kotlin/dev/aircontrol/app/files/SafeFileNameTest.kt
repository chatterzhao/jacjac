package dev.aircontrol.app.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 文件名清洗 —— 这条守的是**安全**，不是好看。
 *
 * [safeFileName] 的输入来自**对端**（那台机器上的文件名）。直接拿去拼路径的话，
 * `../../` 这种名字就能写到我们没打算写的地方去 ✗（路径穿越）。
 * 所以：只取最后一段、去掉分隔符与控制字符。
 */
class SafeFileNameTest {

    @Test
    fun `普通文件名原样保留`() {
        assertEquals("Main.kt", safeFileName("Main.kt"))
        assertEquals("a-b_c.1.txt", safeFileName("a-b_c.1.txt"))
    }

    @Test
    fun `只取最后一段`() {
        assertEquals("Main.kt", safeFileName("/Users/me/project/src/Main.kt"))
        assertEquals("Main.kt", safeFileName("C:\\proj\\src\\Main.kt"))
    }

    /** ⚠️ 路径穿越：`..` 与分隔符都不许留下。 */
    @Test
    fun `路径穿越被挡住`() {
        val name = safeFileName("../../../../etc/passwd")
        assertFalse(name.contains(".."), "不能留下 ..：$name")
        assertFalse(name.contains("/"), "不能留下分隔符：$name")
        assertEquals("passwd", name, "取到的应当只是最后那一段名字")
    }

    @Test
    fun `控制字符被去掉`() {
        assertEquals("abc.txt", safeFileName("a\u0000b\u0007c.txt"))
    }

    @Test
    fun `空名字有兜底`() {
        assertTrue(safeFileName("").isNotBlank(), "空名字也要有个能写的兜底")
        assertTrue(safeFileName("/").isNotBlank())
    }

    @Test
    fun `超长名字被截断`() {
        assertTrue(safeFileName("x".repeat(500) + ".bin").length <= 120, "名字不能无限长")
    }
}
