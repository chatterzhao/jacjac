package dev.aircontrol.daemon

import dev.aircontrol.daemon.files.FileUploader
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 上传落盘（手机 → 这台机器）。
 *
 * 下载那边已经验到**逐字节相同** ✓，这是**另一个方向** ✓ —— 判据同样盯着字节 ✓，
 * 另外每条安全规矩各有一条用例 ✓（它们对应的是"传错地方了 / 留了个坏文件" ✗）。
 */
class FileUploaderTest {

    private val root: File = Files.createTempDirectory("upload-test").toFile().apply { deleteOnExit() }
    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    private fun session(name: String = "got.bin"): FileUploader.Session {
        val (f, why) = FileUploader.resolveTarget(name, root.path)
        assertTrue(f != null, "路径该能解析（$why）")
        return FileUploader.Session(f!!)
    }

    @Test
    fun `分多块传上来，字节完全相同`() {
        val content = ByteArray(5000) { (it % 251).toByte() }
        val s = session()
        assertEquals(null, s.begin(content.size.toLong()))
        var i = 0
        while (i < content.size) {
            val end = minOf(i + 1024, content.size)
            val piece = content.copyOfRange(i, end)
            assertEquals(null, s.append(Base64.getEncoder().encodeToString(piece)))
            i = end
        }
        val r = s.finish()
        assertTrue(r.ok, "该成功：${r.reason}")
        assertEquals(content.size.toLong(), r.bytesWritten)
        val onDisk = File(root, "got.bin").readBytes()
        assertTrue(content.contentEquals(onDisk), "落盘内容必须与源逐字节相同 ✓")
    }

    /** ★ 传一半断了：**绝不能留下一个看起来完整的文件** ✗。 */
    @Test
    fun `字节数对不上就不落盘，只留下错误说明`() {
        val s = session("half.bin")
        s.begin(100)
        s.append(b64("只有二十来个字节"))
        val r = s.finish()
        assertFalse(r.ok, "字节数不符必须失败 ✗")
        assertTrue(r.reason.contains("不符"), "话要说清楚：${r.reason}")
        assertFalse(File(root, "half.bin").exists(), "半截文件不许出现在目标名字上 ✗")
        assertFalse(File(root, "half.bin.part").exists(), "失败后 .part 也要清掉 ✓")
    }

    @Test
    fun `空文件是合法的（0 字节也要能传）`() {
        val s = session("empty.bin")
        assertEquals(null, s.begin(0))
        val r = s.finish()
        assertTrue(r.ok, "空文件该成功：${r.reason}")
        assertEquals(0L, r.bytesWritten)
        assertTrue(File(root, "empty.bin").exists())
    }

    /** ★ 路径不许逃出工作目录 —— 名字是手机给的 ✗。 */
    @Test
    fun `路径穿越被拒`() {
        val (f, why) = FileUploader.resolveTarget("../../etc/evil.txt", root.path)
        assertTrue(f == null, "不该允许写到工作目录外 ✗（实际 ${f?.path}）")
        assertTrue(why.contains("工作目录"), "原因要说人话：$why")
    }

    @Test
    fun `绝对路径也被拒（只能在给你划的目录里写）`() {
        val (f, why) = FileUploader.resolveTarget("/tmp/evil-upload.txt", root.path)
        assertTrue(f == null, "绝对路径不该放行 ✗")
        assertTrue(why.isNotBlank())
    }

    @Test
    fun `超过上限直接拒，且一块都不写`() {
        val s = session("big.bin")
        val why = s.begin(FileUploader.MAX_BYTES + 1)
        assertTrue(why != null && why.contains("太大"), "该报太大：$why")
        assertFalse(File(root, "big.bin.part").exists(), "被拒了就不该建文件 ✓")
    }

    @Test
    fun `目标目录不存在就报错，不偷偷造目录`() {
        val (f, why) = FileUploader.resolveTarget("no-such-dir/x.txt", root.path)
        assertTrue(f == null, "目录不存在该拒 ✗")
        assertTrue(why.contains("目录不存在"), "原因要指出来：$why")
    }

    @Test
    fun `非法 base64 被拒`() {
        val s = session("bad.bin")
        s.begin(10)
        val why = s.append("这!不是!base64")
        assertTrue(why != null, "非法 base64 必须拒 ✗")
    }

    /** 同名重传：第二次应当**从头开始**，不该把新内容接在旧的后面 ✗。 */
    @Test
    fun `同名重传会截断重来`() {
        val first = session("again.bin")
        first.begin(3); first.append(b64("AAA")); assertTrue(first.finish().ok)
        val second = session("again.bin")
        second.begin(3); second.append(b64("BBB")); assertTrue(second.finish().ok)
        assertEquals("BBB", File(root, "again.bin").readText(), "不该变成 AAABBB ✗")
    }
}
