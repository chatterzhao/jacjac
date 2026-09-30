package dev.aircontrol.daemon

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * 给Server服务端的日志**打时间戳**。
 *
 * ## 为什么非做不可（2026-09-24 真吃过这个亏）
 *
 * 真机验证时我盯着 `tail -2 /tmp/aircontrol-daemon.log` 判断"这一步有没有发生" ✓ ——
 * 而日志**没有时间戳** ✗：`tail` 出来的可能是**几分钟前**那一次留下的 ✓✓。
 * 我就是这么被骗的 ✓：明明这一轮的选择器没开 ✓，日志里却有"下载发完" ✓ ——
 * 于是我以为"传完了、只是我没杀掉 App" ✗，往完全错误的方向查了一轮 ✓。
 *
 * ## 规矩：**只给 `[daemon]` 那类日志加** ✓
 *
 * 配对卡片是画给人抄的 ✓（有边框、有对齐 ✓）—— 每行前面插个时间会把框**画歪** ✗。
 * 所以：**日志加 ✓、卡片不动 ✓**（判据就是"这行是不是日志"✓）。
 *
 * 为什么不是"全部加"也不是"全部不加"：**判据要一眼能看见** ✓ ——
 * `12:03:41 [daemon] 下载：…` 和 `[daemon] 下载：…` 的区别，就是"能不能被骗"的区别 ✓。
 */
object LogStamp {

    private val FMT = DateTimeFormatter.ofPattern("HH:mm:ss")

    /**
     * 这一行要不要加、加成什么 ✓（**纯函数** ✓，能单测 ✓）。
     *
     * 返回 null = **原样输出** ✓（卡片、空行、别人家的输出 ✓）。
     */
    fun stamped(line: String, at: LocalTime): String? {
        if (!line.startsWith("[daemon]")) return null
        return "${at.format(FMT)} $line"
    }
}

/**
 * 把 stdout 包一层：**整行**判断要不要打时间戳 ✓。
 *
 * ⚠️ 必须按**行**处理 ✗：`println` 一次一行 ✓，但 `print` / 分片写也可能发生 ✓ ——
 * 所以这里攒着，遇到换行才决定 ✓（不然会给半行盖章 ✓）。
 */
class StampingStream(private val downstream: OutputStream) : OutputStream() {

    // ⚠️ **必须按字节攒** ✗✓（第一版是逐字节 `toChar` ✓，被自己的单测当场抓住 ✓）：
    // UTF-8 的一个汉字是**三个字节** ✓，按单字节转字符会把它打碎 ✓ ——
    // 日志里就变成 `￧ﾬﾬ￤ﾸﾀ￨ﾡﾌ` 这种乱码 ✓，比没有时间戳还糟 ✗。
    // 按 `\n`（0x0A）切是安全的 ✓：UTF-8 的多字节序列里**不会出现** 0x0A ✓。
    private val buf = ByteArrayOutputStream()
    private val lock = Any()

    override fun write(b: Int) {
        synchronized(lock) {
            if (b == '\n'.code) {
                flushLine()
                downstream.write('\n'.code)
            } else {
                buf.write(b)
                if (buf.size() > 64 * 1024) flushLine()   // 防御：没有换行的超长内容别撑爆内存 ✓
            }
            downstream.flush()
        }
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        synchronized(lock) {
            for (i in off until off + len) write(b[i].toInt())
        }
    }

    override fun flush() {
        synchronized(lock) {
            if (buf.size() > 0) flushLine()
            downstream.flush()
        }
    }

    private fun flushLine() {
        if (buf.size() == 0) return
        val line = buf.toString("UTF-8")
        buf.reset()
        val out = LogStamp.stamped(line, LocalTime.now()) ?: line
        downstream.write(out.toByteArray(Charsets.UTF_8))
    }
}

/** 装上去 ✓（`main` 里调一次 ✓；重复调用无害 ✓）。 */
fun installLogTimestamps() {
    System.setOut(PrintStream(StampingStream(System.out), true, "UTF-8"))
}
