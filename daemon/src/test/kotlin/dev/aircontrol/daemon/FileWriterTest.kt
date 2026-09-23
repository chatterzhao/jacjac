package dev.aircontrol.daemon

import dev.aircontrol.daemon.files.FileReader
import dev.aircontrol.daemon.files.FileWriter
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 写回那台机器上的文件 —— **每条规矩都对应一种"用户回不去了"的错法**。
 *
 * 读那一半错了顶多是"没看到"，写这一半错了是**用户的文件被改坏** ✗。
 * 所以这里断言的重点不是"写成功了"，而是**出事的路径下原文件安不安全**。
 */
class FileWriterTest {

    private val dir = Files.createTempDirectory("file-writer").toFile()

    @Test
    fun `能改已存在的文本文件`() {
        val f = dir.resolve("a.txt").apply { writeText("旧内容\n") }
        val r = FileWriter.write(f.absolutePath, "新内容\n", cwd = dir.absolutePath)
        assertTrue(r is FileWriter.Result.Ok, "应当写成功：$r")
        assertEquals("新内容\n", f.readText(), "文件内容要真的变了")
        assertEquals("新内容\n".toByteArray().size.toLong(), r.bytesWritten)
    }

    /** ★ **备份必须有**，而且里面是**改动之前**的内容。 */
    @Test
    fun `改动之前会留一份备份`() {
        val f = dir.resolve("a.txt").apply { writeText("原始内容") }
        val r = FileWriter.write(f.absolutePath, "改过的", cwd = dir.absolutePath)
        assertTrue(r is FileWriter.Result.Ok)
        val backup = java.io.File(r.backupPath)
        assertTrue(backup.exists(), "备份文件必须存在：${r.backupPath}")
        assertEquals("原始内容", backup.readText(), "备份里必须是**改动之前**的内容")
        assertTrue(r.backupPath.endsWith(FileWriter.BACKUP_SUFFIX), "备份名字要一眼认得出：${r.backupPath}")
    }

    /** ⚠️ **不存在就拒绝，绝不顺手新建** —— "改"不是"建"。 */
    @Test
    fun `不新建文件`() {
        val missing = dir.resolve("nope.txt")
        val r = FileWriter.write(missing.absolutePath, "x", cwd = dir.absolutePath)
        assertTrue(r is FileWriter.Result.Failure, "不该新建：$r")
        assertTrue(r.reason.contains("找不到"), "要说清找不到：${r.reason}")
        assertTrue(!missing.exists(), "**确实没有**被创建出来")
    }

    /** ⚠️ 二进制不许当文本写回去（那等于直接毁掉它）。 */
    @Test
    fun `二进制文件被拒绝且原文件不动`() {
        val f = dir.resolve("a.bin")
        val original = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x11)
        f.writeBytes(original)
        val r = FileWriter.write(f.absolutePath, "改成文本", cwd = dir.absolutePath)
        assertTrue(r is FileWriter.Result.Failure, "二进制应当拒绝：$r")
        assertTrue(r.reason.contains("二进制"), "要说清原因：${r.reason}")
        assertTrue(f.readBytes().contentEquals(original), "**原文件必须一个字节都没动**")
    }

    @Test
    fun `目录被拒绝`() {
        val r = FileWriter.write(dir.absolutePath, "x", cwd = dir.absolutePath)
        assertTrue(r is FileWriter.Result.Failure && r.reason.contains("目录"), "$r")
    }

    @Test
    fun `超过上限时拒绝且原文件不动`() {
        val f = dir.resolve("big.txt").apply { writeText("原始") }
        val huge = "x".repeat(FileWriter.MAX_BYTES + 1)
        val r = FileWriter.write(f.absolutePath, huge, cwd = dir.absolutePath)
        assertTrue(r is FileWriter.Result.Failure, "超限应当拒绝：$r")
        assertEquals("原始", f.readText(), "原文件不该被动")
    }

    /** 相对路径按 cwd 解析（与读那一半同一套规矩）。 */
    @Test
    fun `相对路径按 cwd 解析`() {
        dir.resolve("sub").mkdirs()
        val f = dir.resolve("sub/b.txt").apply { writeText("old") }
        val r = FileWriter.write("sub/b.txt", "new", cwd = dir.absolutePath)
        assertTrue(r is FileWriter.Result.Ok, "$r")
        assertEquals("new", f.readText())
    }

    /**
     * **原子替换**：写完之后不该留下临时文件。
     *
     * （"中途崩了不会留半个文件"没法在单测里制造崩溃，但"成功路径不留垃圾"能测 ✓；
     * 实现用的是"临时文件 + rename"，这条能挡住"忘了清理"那类错 ✗。）
     */
    @Test
    fun `写完之后没有临时文件残留`() {
        val f = dir.resolve("a.txt").apply { writeText("x") }
        FileWriter.write(f.absolutePath, "y", cwd = dir.absolutePath)
        val leftovers = dir.listFiles()?.filter { it.name.contains("aircontrol-tmp") }.orEmpty()
        assertTrue(leftovers.isEmpty(), "不该留下临时文件：${leftovers.map { it.name }}")
        val backups = dir.listFiles()?.filter { it.name.endsWith(FileWriter.BACKUP_SUFFIX) }.orEmpty()
        assertEquals(1, backups.size, "应当恰好留一份备份：${backups.map { it.name }}")
    }

    /** 写回之后**再读一遍**能读到新的内容（读写两半口径一致）。 */
    @Test
    fun `写完之后读得到新内容`() {
        val f = dir.resolve("a.txt").apply { writeText("一") }
        FileWriter.write(f.absolutePath, "二\n三\n", cwd = dir.absolutePath)
        val read = FileReader.read(f.absolutePath, dir.absolutePath)
        assertTrue(read is FileReader.Result.Ok && read.text == "二\n三\n", "读回来要是新内容：$read")
    }
}
