package dev.aircontrol.app.files

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 路径输入的全角→半角归一 ✓（2026-10-26 加 ✓，由 iOS 中文键盘的实测 bug 逼出来 ✓）。
 *
 * 实测现场：在文件面板里敲 `README.md`，服务端收到的是 `README。md` ⇒ 「找不到」✗。
 * 同一件事也解释了"敲 `.` 列目录却报没有这个目录" ✓。
 */
class FilePathInputTest {

    @Test
    fun `中文句号折回英文点`() {
        assertEquals("README.md", normalizeFilePathInput("README。md"))
    }

    @Test
    fun `全角斜杠折回半角`() {
        assertEquals("/tmp/a.txt", normalizeFilePathInput("／tmp／a。txt"))
    }

    @Test
    fun `全角冒号逗号括号都要折`() {
        assertEquals("a:b,c(d)", normalizeFilePathInput("a：b，c（d）"))
        assertEquals("a,b,c", normalizeFilePathInput("a、b、c"))
    }

    @Test
    fun `半角原样保留`() {
        assertEquals("src/main/kotlin/App.kt", normalizeFilePathInput("src/main/kotlin/App.kt"))
    }

    @Test
    fun `只折标点不动全角字母`() {
        // 真的叫「ＡＢ。txt」的文件不该被改名 ✓ —— 只折标点 ✓
        assertEquals("ＡＢ.txt", normalizeFilePathInput("ＡＢ。txt"))
    }

    @Test
    fun `首尾空白去掉`() {
        assertEquals("a.txt", normalizeFilePathInput("  a.txt \n"))
        assertEquals("", normalizeFilePathInput("   "))
    }
}
