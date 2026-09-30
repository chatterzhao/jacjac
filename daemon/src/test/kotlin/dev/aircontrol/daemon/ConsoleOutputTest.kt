package dev.aircontrol.daemon

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Server服务端输出的编码：**重定向时切 UTF-8；交互式按控制台代码页显式设一次**。
 *
 * ## 这条守的是什么
 *
 * Windows 上实测（中文系统，代码页 936）：输出重定向到管道/文件时，Java 按系统
 * ANSI 代码页编码，中文变成 GBK 字节；而现代工具都按 UTF-8 读 → 满屏乱码。
 * 典型触发：`bin\daemon.bat > log.txt`、ssh 里跑、任务计划/服务方式启动。
 *
 * 交互式那条**也踩过一次** ✓（2026-09-25，用户实测"双击后几乎是乱码" ✓）：
 * **JDK 18 以后 stdout 默认是 UTF-8** ✗，而控制台是 GBK ✓ →
 * "有终端就什么都不做"**恰恰**会乱码 ✓。所以现在：有终端 → **按控制台代码页显式设** ✓；
 * 问不到代码页 → 维持现状 ✓（不硬编、不猜 ✓）。
 *
 * ## ⚠️ 这组测试**测不到**的部分（说清楚，免得以为是全覆盖）
 *
 * "Windows 上 Java 默认真的用 GBK" 这件事，在非 Windows 机器上**复现不出来**：
 * 试过 `-Dfile.encoding=GBK` 和 `-Dsun.stdout.encoding=GBK`，JVM 的 `System.out` 都还是 UTF-8。
 *
 * 所以那一点是靠**真机前后对比**验的（有 Windows 主机时做的）：
 * 修之前 ssh 抓下来是 `[daemon] ������ʼ`，修之后是完整可读的中文。
 * 这里锁住的是能在**任何**机器上确定性验证的两件事：**流真是 UTF-8 / GBK 字节**、
 * **两条分支各自的行为**（都用注入的参数 ✓，不依赖宿主的控制台 ✓）。
 */
class ConsoleOutputTest {

    /** 核心主张：这个流写出来的中文确实是 UTF-8 字节。 */
    @Test
    fun `包出来的流写中文是 UTF-8 字节`() {
        val sink = ByteArrayOutputStream()
        val stream = ConsoleOutput.utf8PrintStream(sink)

        stream.print("中文")
        stream.flush()

        val bytes = sink.toByteArray()
        assertEquals(
            "中文",
            String(bytes, StandardCharsets.UTF_8),
            "应当是 UTF-8 字节（E4B8AD E69687），实际：${bytes.joinToString(" ") { "%02X".format(it) }}",
        )
        // 反向确认：这批字节**不是** GBK（GBK 的「中文」是 D6D0 CEC4）
        assertTrue(
            !bytes.contentEquals(byteArrayOf(0xD6.toByte(), 0xD0.toByte(), 0xCE.toByte(), 0xC4.toByte())),
            "不该是 GBK 字节",
        )
    }

    /**
     * ⭐⭐ **控制台不是 UTF-8 → 把它拨到 65001，并且我们的流也是 UTF-8** ✓✓
     *（这条契约 2026-09-26 又改过一次 ✗✓ —— 见下面那段实测 ✓）。
     *
     * 实测（用户一眼看出来的 ✓）：`daemon.bat` 起来的窗口里，
     * ASCII 部分清清楚楚 ✓（`aircontrol://connect?host=…&port=18080#pin=2430` ✓），
     * 中文全是 `鎵ц绔?` 那一族 ✓ —— 把「Server服务端」的 UTF-8 字节按 GBK 解，正是 `鎵ц绔?` ✓，
     * 也就是说：**我们写的是 UTF-8，而窗口按 GBK 在解** ✗。
     *
     * 为什么老判据会走到这一步 ✗：那条判据是 `System.console() != null` ✓ ——
     * 而它要求 **stdin 与 stdout 都是终端** ✓；从别的程序里拉起来（`Start-Process` ✓、
     * 服务方式 ✓）时 stdin 往往是被重定向的 ✗ → `console()` 是 **null** ✓ →
     * 于是按"没控制台"那一支走 ✓ → UTF-8 字节写进 GBK 窗口 ✓ → 窗口里还是乱码 ✓。
     *
     * 所以现在不再靠那个判据 ✓：**只看控制台代码页** ✓ ——
     * 不是 65001 就拨过去（`SetConsoleOutputCP`）✓，同时我们的流一律 UTF-8 ✓，
     * **两边永远一致** ✓。
     */
    @Test
    fun `控制台不是 UTF-8 时拨到 65001 且我们的流是 UTF-8`() {
        val before = System.out
        val beforeErr = System.err
        val asked = mutableListOf<Int>()
        try {
            val changed = ConsoleOutput.normalize(codePage = 936, setCodePage = { asked.add(it); true })

            assertTrue(changed, "应当报告动过（拨了控制台 / 换了流）✓")
            assertEquals(listOf(ConsoleOutput.UTF8_CODE_PAGE), asked, "必须把控制台拨到 65001 ✓（935/936 那种 GBK 窗口才对得上）")
            assertTrue(System.out !== before, "System.out 应当换成 UTF-8 的流 ✓")
            assertTrue(System.err !== beforeErr, "System.err 也一样 ✓")
        } finally {
            System.setOut(before)
            System.setErr(beforeErr)
        }
    }

    /**
     * **本来就是 65001** → 不重复拨 ✗（拨一次会清屏/影响同窗口的其他程序 ✓，没必要就别动 ✓）；
     * **问不到代码页**（非 Windows ✓ / 被重定向 ✓）→ 也拨不了 ✓，但**流仍然是 UTF-8** ✓
     * —— 这两条合起来就是"只写一种编码、能一致就让它一致" ✓。
     */
    @Test
    fun `已经是 UTF-8 或问不到代码页时不拨，但流仍是 UTF-8`() {
        val before = System.out
        val beforeErr = System.err
        try {
            val asked = mutableListOf<Int>()
            ConsoleOutput.normalize(codePage = ConsoleOutput.UTF8_CODE_PAGE, setCodePage = { asked.add(it); true })
            assertTrue(asked.isEmpty(), "本来就是 65001 就不该再拨 ✗：$asked")

            val asked2 = mutableListOf<Int>()
            val changed = ConsoleOutput.normalize(codePage = null, setCodePage = { asked2.add(it); true })
            assertTrue(asked2.isEmpty(), "问不到代码页就拨不了 ✗：$asked2")
            assertTrue(changed, "但流仍然要换成 UTF-8 ✓（重定向到文件/管道时这正是对的 ✓）")
            assertTrue(System.out !== before, "System.out 应当是新的 UTF-8 流 ✓")
        } finally {
            System.setOut(before)
            System.setErr(beforeErr)
        }
    }

    /** 没控制台时应当报告"切了"（并真的换成 UTF-8 的流）。 */
    @Test
    fun `没有控制台时报告已切换`() {
        val before = System.out
        val beforeErr = System.err
        try {
            val changed = ConsoleOutput.normalize(codePage = null, setCodePage = { true })
            assertTrue(changed, "重定向时应当切到 UTF-8")
            assertTrue(System.out !== before, "应当换掉了 System.out")
            assertTrue(System.err !== beforeErr, "应当换掉了 System.err")
        } finally {
            // 收尾：把测试 JVM 的流还原，别影响别的用例和 Gradle 的输出捕获
            System.setOut(before)
            System.setErr(beforeErr)
        }
    }

    /** 默认参数读的是**进程级事实**（测试 JVM 里 stdout 被 Gradle 接走 ⇒ 问得到/问不到都行，但流必须换 ✓）。 */
    @Test
    fun `默认参数读的是进程事实`() {
        val before = System.out
        val beforeErr = System.err
        try {
            val changed = ConsoleOutput.normalize()
            assertTrue(changed, "无论如何都该把流换成 UTF-8 ✓（测试环境的 stdout 是 Gradle 的管道 ✓）")
        } finally {
            System.setOut(before)
            System.setErr(beforeErr)
        }
    }

    /**
     * **字节判据**：UTF-8 与 GBK 的「中」不是同一串 ✓ ——
     * 这是"乱码长什么样"的可复算判据 ✓（用户看到的窗口里就是前者被当成了后者 ✓）。
     */
    @Test
    fun `两个编码的中文字节确实不同（乱码判据）`() {
        val sinkUtf8 = java.io.ByteArrayOutputStream()
        ConsoleOutput.utf8PrintStream(sinkUtf8).print("中")
        val utf8 = sinkUtf8.toByteArray()
        assertTrue(
            byteArrayOf(0xE4.toByte(), 0xB8.toByte(), 0xAD.toByte()).contentEquals(utf8),
            "「中」在 UTF-8 里必须是 E4 B8 AD ✓",
        )

        val sinkGbk = java.io.ByteArrayOutputStream()
        ConsoleOutput.printStream(sinkGbk, java.nio.charset.Charset.forName("gbk")).print("中")
        val gbk = sinkGbk.toByteArray()
        assertTrue(
            byteArrayOf(0xD6.toByte(), 0xD0.toByte()).contentEquals(gbk),
            "「中」在 GBK 里是 D6 D0 ✓ —— 两个不一样，所以「写错了编码」一定会花 ✓",
        )
        assertFalse(utf8.contentEquals(gbk), "两串必须不同 ✓")
    }
}
