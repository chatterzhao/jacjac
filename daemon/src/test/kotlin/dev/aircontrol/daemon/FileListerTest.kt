package dev.aircontrol.daemon

import dev.aircontrol.daemon.files.FileLister
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 列目录。
 *
 * 判据分两类：**排得对不对** ✓（目录在前、再按名字 ✓）与**边界守不守** ✓
 *（上限 ✓、说清"还有更多" ✓、只列工作目录里面 ✓）。
 */
class FileListerTest {

    private val root: File = Files.createTempDirectory("lister-test").toFile().apply { deleteOnExit() }

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    private fun file(rel: String, bytes: Int = 1) {
        val f = File(root, rel)
        f.parentFile?.mkdirs()
        f.writeBytes(ByteArray(bytes))
    }

    @Test
    fun `目录排前面，再按名字`() {
        file("b.txt")
        file("a.txt")
        File(root, "zdir").mkdirs()
        File(root, "adir").mkdirs()
        val r = FileLister.list(root)
        assertEquals(
            listOf("adir", "zdir", "a.txt", "b.txt"),
            r.entries.map { it.name },
            "目录该排前面，各自按名字 ✓",
        )
        assertFalse(r.truncated)
    }

    @Test
    fun `文件带大小，目录不带`() {
        file("x.bin", bytes = 1234)
        File(root, "d").mkdirs()
        val byName = FileLister.list(root).entries.associateBy { it.name }
        assertEquals(1234L, byName["x.bin"]?.sizeBytes)
        assertEquals(0L, byName["d"]?.sizeBytes, "目录的大小没意义，给 0 ✓")
        assertTrue(byName["d"]!!.dir)
        assertFalse(byName["x.bin"]!!.dir)
    }

    @Test
    fun `超过上限就说还有更多，而且只给前 N 条`() {
        repeat(FileLister.MAX_ENTRIES + 5) { file("f%04d.txt".format(it)) }
        val r = FileLister.list(root)
        assertEquals(FileLister.MAX_ENTRIES, r.entries.size, "最多给 ${FileLister.MAX_ENTRIES} 条 ✓")
        assertTrue(r.truncated, "必须说清还有更多 —— 不然用户以为就这么多 ✗")
    }

    @Test
    fun `空目录是空列表，不是错误`() {
        val r = FileLister.list(root)
        assertEquals(emptyList(), r.entries)
        assertFalse(r.truncated)
    }

    @Test
    fun `只能列工作目录里 —— 外面的路径被拒`() {
        val (dir, why) = FileLister.resolveDir("../..", root.path)
        assertTrue(dir == null, "不该能列工作目录外面 ✗（实际 ${dir?.path}）")
        assertTrue(why.isNotBlank())
    }

    @Test
    fun `不是一个目录就明说（别拿空列表冒充"这目录是空的"）`() {
        file("a.txt")
        val (dir, why) = FileLister.resolveDir("a.txt", root.path)
        assertTrue(dir == null)
        assertTrue(why.contains("不是目录"), "要说清：$why")
    }

    @Test
    fun `不存在的目录也明说`() {
        val (dir, why) = FileLister.resolveDir("nope", root.path)
        assertTrue(dir == null)
        assertTrue(why.contains("没有这个目录"), "要说清：$why")
    }

    @Test
    fun `空路径 = 列工作目录本身`() {
        file("inside.txt")
        val (dir, why) = FileLister.resolveDir("", root.path)
        assertTrue(dir != null, "空路径该落到工作目录 ✓（$why）")
        assertTrue(FileLister.list(dir!!).entries.any { it.name == "inside.txt" })
    }

    @Test
    fun `子目录也能列`() {
        file("sub/inner.txt")
        val (dir, _) = FileLister.resolveDir("sub", root.path)
        assertTrue(dir != null)
        assertEquals(listOf("inner.txt"), FileLister.list(dir!!).entries.map { it.name })
    }
}
