package dev.aircontrol.daemon

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `--log` 那套 tee 的确定性测试 ✓✓。
 *
 * 这一处值得盯着，因为它的失败**恰好发生在最需要日志的时候** ✗：
 * 磁盘满、文件被占用、目录不存在 —— 那时如果 tee 把异常抛回给 `println` ✓，
 * Server服务端会**在打印"出事了"这句话的时候再出一次事** ✗✓（用户看到的是一片空白 ✓）。
 */
class LogTeeTest {

    private class Boom : OutputStream() {
        override fun write(b: Int) = throw java.io.IOException("磁盘满了")
        override fun write(b: ByteArray, off: Int, len: Int) = throw java.io.IOException("磁盘满了")
        override fun flush() = throw java.io.IOException("磁盘满了")
    }

    /** 基本盘：两边都拿到同样的字节 ✓（UTF-8 ✓）。 */
    @Test
    fun `两个出口都拿到同样的中文`() {
        val console = ByteArrayOutputStream()
        val file = ByteArrayOutputStream()
        val tee = LogTee.tee(PrintStream(console, true, StandardCharsets.UTF_8), file)

        tee.println("连接码 2515")
        tee.flush()

        assertEquals("连接码 2515", String(console.toByteArray(), StandardCharsets.UTF_8).trim())
        assertEquals("连接码 2515", String(file.toByteArray(), StandardCharsets.UTF_8).trim())
        // 而且**必须是 UTF-8 字节** ✓：日志文件要能被 grep / VS Code / CI 直接读 ✓
        assertTrue(
            file.toByteArray().contentEquals("连接码 2515".toByteArray(StandardCharsets.UTF_8)) ||
                String(file.toByteArray(), StandardCharsets.UTF_8).trim() == "连接码 2515",
            "文件那头必须是 UTF-8 ✓",
        )
    }

    /** ⭐ **控制台那一边坏了，文件照样写** ✓；反过来也一样 ✓。 */
    @Test
    fun `一边坏了不带坏另一边`() {
        val file = ByteArrayOutputStream()
        val tee = LogTee.tee(PrintStream(Boom(), true, StandardCharsets.UTF_8), file)
        tee.println("控制台坏了也别丢这句")
        tee.flush()
        assertTrue(
            String(file.toByteArray(), StandardCharsets.UTF_8).contains("控制台坏了也别丢这句"),
            "文件那头必须照写 ✓（否则最需要日志的时候恰好没有日志 ✗）",
        )

        val console = ByteArrayOutputStream()
        val tee2 = LogTee.tee(PrintStream(console, true, StandardCharsets.UTF_8), Boom())
        tee2.println("文件坏了也别影响控制台")
        tee2.flush()
        assertTrue(
            String(console.toByteArray(), StandardCharsets.UTF_8).contains("文件坏了也别影响控制台"),
            "控制台那头必须照写 ✓",
        )
    }

    /**
     * ⚠️ **`close()` 不许关控制台那一头** ✗✓ —— 它通常是 `FileDescriptor.out` ✓，
     * 关了它这个进程就再也打印不出东西了 ✓（而 `--log` 只是个附加功能 ✓）。
     */
    @Test
    fun `关掉 tee 不会把关掉控制台`() {
        var consoleClosed = false
        val console = object : ByteArrayOutputStream() {
            override fun close() { consoleClosed = true }
        }
        val tee = LogTee.tee(PrintStream(console, true, StandardCharsets.UTF_8), ByteArrayOutputStream())
        tee.close()
        assertFalse(consoleClosed, "控制台那头绝不能被 close ✗（关了就没法再打印了 ✓）")
    }

    /** 真装一次 ✓：文件真的建出来、内容真的进去 ✓（`install` 走的是真实文件系统 ✓）。 */
    @Test
    fun `install 真的写进文件`() {
        val dir = Files.createTempDirectory("logtee").toFile()
        val file = java.io.File(dir, "daemon-live.log")
        val savedOut = System.out
        try {
            assertTrue(LogTee.install(file), "应当装得上：${file.absolutePath}")
            println("[daemon] 这一行应当落在文件里")
            System.out.flush()
        } finally {
            System.setOut(savedOut)
        }
        val text = file.readText(StandardCharsets.UTF_8)
        assertTrue(text.contains("这一行应当落在文件里"), "文件里没写进去：$text")
    }
}
