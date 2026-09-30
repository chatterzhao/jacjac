package dev.aircontrol.app.files

import dev.aircontrol.app.protocol.FileEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 列目录那句概括 + 路径拼接。
 *
 * 两条判据都对应"用户被界面骗了"的错法 ✗：
 * ① 截断了却不说 → 用户以为目录就这么多；
 * ② 子路径拼错 → 点进去报"没有这个目录"，而用户以为是自己的问题。
 */
class FileListTextTest {

    private fun d(name: String) = FileEntry(name = name, dir = true)
    private fun f(name: String, size: Long = 10) = FileEntry(name = name, dir = false, sizeBytes = size)

    @Test
    fun `空目录明说空的，而不是一片空白`() {
        assertEquals("这个目录是空的", FileListText.summary(emptyList(), truncated = false))
    }

    @Test
    fun `概括里目录和文件都数对`() {
        assertEquals("2 个目录 · 3 个文件", FileListText.summary(listOf(d("a"), d("b"), f("x"), f("y"), f("z")), false))
        assertEquals("1 个目录", FileListText.summary(listOf(d("a")), false))
        assertEquals("1 个文件", FileListText.summary(listOf(f("a")), false))
    }

    /** ★ 截断了必须说出来 —— 不说用户会以为"就这么多" ✗。 */
    @Test
    fun `截断时带一句还有更多`() {
        val s = FileListText.summary(listOf(f("a"), f("b")), truncated = true)
        assertTrue(s.contains("还有更多"), "必须说清：$s")
        assertTrue(s.startsWith("2 个文件"), "条数还是要说：$s")
    }

    @Test
    fun `子路径拼对 —— 根目录下不要拼出绝对路径`() {
        assertEquals("build", FileListText.childPath("", "build"), "根下不能拼成 /build ✗")
        assertEquals("build/app", FileListText.childPath("build", "app"))
        assertEquals("build/app", FileListText.childPath("build/", "app"), "多余斜杠要收掉 ✓")
        assertEquals("build/app", FileListText.childPath(" build/ ", "app"), "两边空格不算数 ✓")
    }

    @Test
    fun `往上一层：根还是根`() {
        assertEquals("build", FileListText.parentPath("build/app"))
        assertEquals("", FileListText.parentPath("build"), "根再往上还是根，不能拼出 .. ✗")
        assertEquals("", FileListText.parentPath(""))
    }

    @Test
    fun `大小标签：目录不给大小`() {
        assertEquals("目录", FileListText.sizeLabel(d("a")))
        assertEquals("2 KB", FileListText.sizeLabel(f("a", 2048)))
        assertEquals("512 B", FileListText.sizeLabel(f("a", 512)))
        assertEquals("3 MB", FileListText.sizeLabel(f("a", 3L * 1024 * 1024)))
    }
}
