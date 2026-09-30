package dev.aircontrol.daemon

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets

/**
 * 把Server服务端的输出**同时**写到控制台和一个日志文件 ✓✓（`--log <文件>`）。
 *
 * ## 为什么 Windows 上尤其需要它 ✗✓（2026-09-26 加 ✓）
 *
 * Windows 上Server服务端最常见的起法就是**双击一个 .bat** ✓ —— 于是：
 *
 * * 输出只活在**那个窗口的回滚缓冲**里 ✓，窗口一关就没了 ✗；
 * * 被**Server服务端窗口/服务**方式拉起来时**根本没有窗口** ✓（实测：那个进程只有隐藏的
 *   `theAwtToolkitWindow` ✓）→ 出问题时**一个字都留不下** ✗✓，
 *   连"有设备想连接、要你批准"这种**需要人回话**的东西也一起消失了 ✗（那次手机连不上就是它 ✓）。
 *
 * 一句 `--log` 之后：窗口照旧 ✓（人还能看见卡片与批准提示 ✓），
 * 同时**留一份能 grep 的存档** ✓ —— 事后排障不用再靠"当时那个窗口还开着吗" ✗。
 *
 * ## 两条纪律
 *
 * 1. **文件永远是 UTF-8** ✓（与 [ConsoleOutput] 给控制台的编码对得上 ✓，也与"日志该是什么"对得上 ✓）；
 * 2. **一边坏了不能带坏另一边** ✓ —— 磁盘满 / 文件被占用时，控制台必须照常可用 ✓
 *    （日志是辅助 ✓，为它让主输出挂掉是本末倒置 ✗）。
 */
object LogTee {

    /**
     * 装好 tee ✓：之后 `System.out` / `System.err` 会**同时**写控制台与 [file]（追加 ✓）。
     *
     * @return 装好了就 `true` ✓；文件打不开就 `false` ✓（**不静默** ✓：调用方会打一行说明 ✓）
     */
    fun install(file: File): Boolean {
        val sink = runCatching {
            file.parentFile?.mkdirs()
            FileOutputStream(file, /* append = */ true)
        }.getOrNull() ?: return false

        runCatching {
            System.setOut(tee(System.out, sink))
            System.setErr(tee(System.err, sink))
        }.onFailure { runCatching { sink.close() }; return false }
        return true
    }

    /** 把一个已有的流和文件**并起来** ✓（抽出来是为了能单测那条"一边坏了不带坏另一边" ✓）。 */
    internal fun tee(primary: PrintStream, sink: OutputStream): PrintStream =
        PrintStream(TeeOutputStream(primary, sink), true, StandardCharsets.UTF_8)

    /**
     * 两个出口，一个坏了另一个照写 ✓。
     *
     * 注意 **`close()` 不关 [primary]** ✗ —— 那通常是控制台（`FileDescriptor.out` ✓），
     * 关了它这个进程就再也打印不了了 ✓；日志文件那头才需要关 ✓。
     */
    internal class TeeOutputStream(
        private val primary: OutputStream,
        private val secondary: OutputStream,
    ) : OutputStream() {

        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            // 两边各自 try：**一边失败不影响另一边** ✓（磁盘满时控制台必须还好用 ✓）
            runCatching { primary.write(b, off, len) }
            runCatching { secondary.write(b, off, len) }
        }

        override fun flush() {
            runCatching { primary.flush() }
            runCatching { secondary.flush() }
        }

        override fun close() {
            runCatching { flush() }
            runCatching { secondary.close() }   // ⚠️ 不关 primary ✗（见 KDoc）
        }
    }
}
