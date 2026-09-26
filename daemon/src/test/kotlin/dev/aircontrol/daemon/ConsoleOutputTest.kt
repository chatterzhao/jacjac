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
 * 执行端输出的编码：**重定向时切 UTF-8；交互式按控制台代码页显式设一次**。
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
     * **有真终端、而且问得到控制台代码页** → 必须显式设一次 ✓；
     * **问不到代码页** → 一个字都不动 ✓（不硬编、不猜 ✓）。
     *
     * ⚠️ **这条的契约在 2026-09-25 改过** ✗✓（真机实测：双击 bat 满屏乱码 ✓）：
     * 原来是"有终端就 `return false`"（不动 ✓），而 **JDK 18+ 的 stdout 默认是 UTF-8** ✗、
     * 控制台却是 GBK(936) ✓ → 什么都不做**才是**乱码的来源 ✗。
     * 所以现在"有终端"**不再是**"不动"的理由 ✗ —— "**问不到代码页**"才是 ✓
     *（那时维持现状是对的 ✓：硬编一个 UTF-8 会把本来正常的控制台弄乱 ✓）。
     *
     * 本用例在 macOS 上之所以一直是绿的 ✓，是因为那边 `consoleCodePage()` 本来就是 `null` ✓
     * —— 换了平台才暴露出来 ✓（所以这里改成**显式传 `codePage = null`** ✓，
     * 测的是"那条分支"本身 ✓，而不是"碰巧这台机器没有代码页" ✗）。
     */
    @Test
    fun `问不到控制台代码页时不动 System_out`() {
        val before = System.out
        val changed = ConsoleOutput.normalize(consolePresent = true, codePage = null)

        assertFalse(changed, "问不到控制台代码页时不该报告切了编码 ✓（维持现状 ✓）")
        assertSame(before, System.out, "那种情况下 System.out 必须原样不动 ✓")
    }

    /** 没控制台时应当报告"切了"（并真的换成 UTF-8 的流）。 */
    @Test
    fun `没有控制台时报告已切换`() {
        val before = System.out
        val beforeErr = System.err
        try {
            val changed = ConsoleOutput.normalize(consolePresent = false)
            assertTrue(changed, "重定向时应当切到 UTF-8")
            assertTrue(System.out !== before, "应当换掉了 System.out")
            assertTrue(System.err !== beforeErr, "应当换掉了 System.err")
        } finally {
            // 收尾：把测试 JVM 的流还原，别影响别的用例和 Gradle 的输出捕获
            System.setOut(before)
            System.setErr(beforeErr)
        }
    }

    /** 默认参数走的是进程级事实（测试 JVM 里 stdout 被 Gradle 接走 ⇒ 无控制台）。 */
    @Test
    fun `默认参数读的是进程事实`() {
        val before = System.out
        val beforeErr = System.err
        try {
            // 测试 JVM 的 stdout 是 Gradle 的管道，所以这里必然"没控制台"
            val changed = ConsoleOutput.normalize()
            assertTrue(changed, "测试环境的 stdout 是管道，应当被判为无控制台")
        } finally {
            System.setOut(before)
            System.setErr(beforeErr)
        }
    }

    /**
     * ★★ **有真终端时也必须显式设一次** ✓✓（2026-09-25 加，用户实测"执行 bat 后几乎是乱码" ✓）。
     *
     * 为什么值得单测 ✓：原来那条路是 `if (consolePresent) return false` ✗ ——
     * 等于假设"有终端时 JVM 会按控制台代码页来" ✓，而 **JDK 18 以后默认 stdout 是 UTF-8** ✗，
     * 控制台却是 **GBK(936)** ✓ → 双击运行时满屏乱码 ✓。
     *
     * 判据用**字节** ✓，不用肉眼看控制台：「中」在 GBK 里是 `D6 D0` ✓，
     * 在 UTF-8 里是 `E4 B8 AD` ✗ —— 这两个字节就是"乱码与否"的分界 ✓。
     */
    @Test
    fun `有真终端时按控制台代码页设输出`() {
        val savedOut = System.out
        val savedErr = System.err
        try {
            assertTrue(
                ConsoleOutput.normalize(consolePresent = true, codePage = 936),
                "有真终端也必须显式设一次 ✓（否则 JDK18+ 的 UTF-8 默认值会和控制台的 GBK 打架 ✗）",
            )
            // 问不到代码页时**不硬编、不猜** ✓，维持现状 ✓
            assertFalse(
                ConsoleOutput.normalize(consolePresent = true, codePage = null),
                "问不到控制台代码页就维持现状 ✓",
            )
            // 核心主张：按这个字符集写出来的中文，确实是 **GBK 字节** ✓
            val sink = java.io.ByteArrayOutputStream()
            ConsoleOutput.printStream(sink, java.nio.charset.Charset.forName("cp936")).print("中")
            assertTrue(
                byteArrayOf(0xD6.toByte(), 0xD0.toByte()).contentEquals(sink.toByteArray()),
                "「中」在 GBK 里必须是 D6 D0 ✓（UTF-8 是 E4 B8 AD ✗ —— 那在 GBK 控制台上就是乱码 ✓）",
            )
        } finally {
            System.setOut(savedOut)
            System.setErr(savedErr)
        }
    }

}
