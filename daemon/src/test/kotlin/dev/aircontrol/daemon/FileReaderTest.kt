package dev.aircontrol.daemon

import dev.aircontrol.daemon.files.FileReader
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「看那台机器上的文件」的边界。
 *
 * 这些用例守的都是**会让用户得出错误结论**的错法：
 * · 目录 / 不存在的路径 → 必须**说清是哪种**（不能一句"读不了"）；
 * · 大文件 → 必须**如实说截断了**（"看到的是半截日志，却以为看的是全文" ✗ 最危险）；
 * · 二进制 → 必须**回绝**（渲染成乱码 = 白传一趟，还让人以为文件坏了 ✗）。
 */
class FileReaderTest {

    private val dir = Files.createTempDirectory("file-reader").toFile()

    // ── 正常路径 ────────────────────────────────────────────────────────────

    @Test
    fun `读得到普通文本文件`() {
        val f = dir.resolve("a.txt").apply { writeText("你好\nworld\n") }
        val r = FileReader.read(f.absolutePath, cwd = dir.absolutePath)
        assertTrue(r is FileReader.Result.Ok, "应当读成功：$r")
        assertEquals("你好\nworld\n", r.text)
        assertEquals(f.length(), r.sizeBytes)
        assertNull(r.truncatedNote, "没截断就不该有截断提示")
    }

    /** **相对路径按 cwd 解析** —— 手机上传过来的多半是相对的（AI 刚说的 `src/Main.kt`）。 */
    @Test
    fun `相对路径按 cwd 解析`() {
        dir.resolve("sub").mkdirs()
        dir.resolve("sub/b.txt").writeText("rel")
        val r = FileReader.read("sub/b.txt", cwd = dir.absolutePath)
        assertTrue(r is FileReader.Result.Ok && r.text == "rel", "相对路径要按 cwd 解析：$r")
    }

    @Test
    fun `空文件是合法的`() {
        val f = dir.resolve("empty.txt").apply { writeText("") }
        val r = FileReader.read(f.absolutePath, dir.absolutePath)
        assertTrue(r is FileReader.Result.Ok, "空文件应当算读成功（不是失败）：$r")
        assertEquals("", r.text)
    }

    // ── 三种必须说清的失败 ──────────────────────────────────────────────────

    @Test
    fun `目录要说清是目录`() {
        val r = FileReader.read(dir.absolutePath, dir.absolutePath)
        assertTrue(r is FileReader.Result.Failure)
        assertTrue(r.reason.contains("目录"), "要说清是目录，而不是笼统的读不了：${r.reason}")
    }

    @Test
    fun `不存在的文件要说清找不到`() {
        val r = FileReader.read(dir.resolve("nope.txt").absolutePath, dir.absolutePath)
        assertTrue(r is FileReader.Result.Failure)
        assertTrue(r.reason.contains("找不到"), "要说清找不到：${r.reason}")
    }

    /**
     * **大文件必须如实说截断了** —— 这条最值钱。
     *
     * 用户拿它看日志：看到"最后一行是 ERROR"，而其实后面还有内容被截掉了 ✗ ——
     * 那是**照着半截信息下结论**，比读不到还坏。
     */
    @Test
    fun `大文件截断并且说清楚`() {
        val big = dir.resolve("big.log")
        big.writeText("x".repeat(FileReader.MAX_BYTES + 5000))
        val r = FileReader.read(big.absolutePath, dir.absolutePath)
        assertTrue(r is FileReader.Result.Ok, "大文件应当截断后给出来，而不是失败：$r")
        assertEquals(FileReader.MAX_BYTES, r.text.length, "只读上限那么多")
        assertEquals(big.length(), r.sizeBytes, "真实大小要报出来")
        assertNotNull(r.truncatedNote, "截断了就必须有提示（否则用户以为看的是全文）")
        assertTrue(
            r.truncatedNote.contains(FileReader.humanSize(big.length())),
            "提示里要写出全文多大：${r.truncatedNote}",
        )
    }

    /** 二进制要**回绝**，不能渲染成乱码。 */
    @Test
    fun `二进制文件被回绝`() {
        val bin = dir.resolve("a.bin")
        bin.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x11, 0x22, 0x33))
        val r = FileReader.read(bin.absolutePath, dir.absolutePath)
        assertTrue(r is FileReader.Result.Failure, "二进制应当回绝：$r")
        assertTrue(r.reason.contains("二进制"), "要说清是二进制：${r.reason}")
    }

    // ── 二进制判定本身（纯函数） ────────────────────────────────────────────

    @Test
    fun `二进制判定两条都要`() {
        assertTrue(FileReader.looksBinary(byteArrayOf(1, 2, 0, 3)), "含 NUL 就是二进制")
        // 非法 UTF-8：0xC3 后面跟的不是续字节
        assertTrue(
            FileReader.looksBinary(byteArrayOf(0xC3.toByte(), 0x28)),
            "不是合法 UTF-8 也算二进制（GBK 文本会落到这里 —— 与其显示乱码不如说清）",
        )
        assertTrue(!FileReader.looksBinary("中文 UTF-8 文本\n".toByteArray()), "正常 UTF-8 不是二进制")
        assertTrue(!FileReader.looksBinary(ByteArray(0)), "空文件不是二进制（它只是空）")
    }

    // ── 下载（分块）────────────────────────────────────────────────────────

    /**
     * **拼回来的字节必须和原文件一模一样** —— 这是下载这条路的唯一判据。
     *
     * 分块最容易错的地方是**边界**：最后一块的长度、空文件、正好整数倍。
     * 三种都在这儿钉住（错了的表现是"文件坏了/打不开"，而界面上看不出原因 ✗）。
     */
    @Test
    fun `分块拼回来和原文件一模一样`() {
        val cases = listOf(
            "空文件" to 0,
            "比一块小" to 100,
            "正好一块" to FileReader.CHUNK_BYTES,
            "一块多一个字节" to FileReader.CHUNK_BYTES + 1,
            "三块多一点" to FileReader.CHUNK_BYTES * 3 + 7,
        )
        for ((label, size) in cases) {
            val f = dir.resolve("dl-$size.bin")
            val data = ByteArray(size) { (it * 31 % 251).toByte() }
            f.writeBytes(data)

            val d = FileReader.prepareDownload(f.absolutePath, dir.absolutePath)
            assertTrue(d is FileReader.Download.Ok, "$label 应当允许下载：$d")
            val chunks = FileReader.chunkCount(d.sizeBytes)
            val rebuilt = java.io.ByteArrayOutputStream()
            for (i in 0 until chunks) rebuilt.write(FileReader.readChunk(d.file, i))
            assertTrue(
                rebuilt.toByteArray().contentEquals(data),
                "$label：拼回来必须逐字节相同（实际 ${rebuilt.size()} vs ${data.size}）",
            )
        }
    }

    @Test
    fun `分块数是向上取整`() {
        assertEquals(0, FileReader.chunkCount(0))
        assertEquals(1, FileReader.chunkCount(1))
        assertEquals(1, FileReader.chunkCount(FileReader.CHUNK_BYTES.toLong()))
        assertEquals(2, FileReader.chunkCount(FileReader.CHUNK_BYTES.toLong() + 1))
    }

    /** 太大的文件**在发第一块之前**就要拒绝（否则手机上留一个半截文件 ✗）。 */
    @Test
    fun `超过下载上限时不开始发`() {
        val f = dir.resolve("huge.bin")
        // 造一个"看起来很大"的文件：用 RandomAccessFile 把它撑到上限之上（不真写那么多字节）
        java.io.RandomAccessFile(f, "rw").use { it.setLength(FileReader.MAX_DOWNLOAD_BYTES + 1) }
        val d = FileReader.prepareDownload(f.absolutePath, dir.absolutePath)
        assertTrue(d is FileReader.Download.Failure, "超限应当拒绝：$d")
        assertTrue(d.reason.contains("太大"), "要说清是太大：${d.reason}")
    }

    @Test
    fun `目录和不存在的路径在下载时也说清`() {
        val d1 = FileReader.prepareDownload(dir.absolutePath, dir.absolutePath)
        assertTrue(d1 is FileReader.Download.Failure && d1.reason.contains("目录"), "$d1")
        val d2 = FileReader.prepareDownload(dir.resolve("nope.bin").absolutePath, dir.absolutePath)
        assertTrue(d2 is FileReader.Download.Failure && d2.reason.contains("找不到"), "$d2")
    }

    /** 空路径直接回绝（界面上误点一下不该去读 cwd 自己）。 */
    @Test
    fun `空路径被回绝`() {
        val r = FileReader.read("   ", dir.absolutePath)
        assertTrue(r is FileReader.Result.Failure, "空路径应当回绝")
    }
}
