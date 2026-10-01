package dev.aircontrol.daemon

import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.OutputStream
import com.sun.jna.Library
import com.sun.jna.Native
import java.io.PrintStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * 把 stdout / stderr 统一成 **UTF-8**（并把 Windows 控制台的代码页也拨到 UTF-8）。
 *
 * ## 为什么需要这个
 *
 * Windows 上（中文系统，代码页 936）Server服务端的中文会花掉，两种情形都踩过：
 *
 * 1. **输出被重定向**（`bin\daemon.bat > log.txt`、ssh、任务计划/服务）：Java 按系统 ANSI 代码页
 *    编码 → 日志是 GBK 字节，而现代工具都按 UTF-8 读 → 满屏乱码；
 * 2. **输出就在控制台窗口里，但 stdin 被重定向**（`Start-Process`、从别的程序里拉起来、
 *    服务方式启动……）：这时 `System.console()` **是 null** ✗ —— 于是按下一条老逻辑走"没控制台"
 *    那一支 ✓ → 我们把 **UTF-8 字节写进一个 GBK(936) 的窗口** ✗ → 窗口里还是乱码 ✓。
 *
 * 第 2 条是 **2026-09-26 实测**的 ✓：`daemon.bat` 的窗口标题是 `C:\WINDOWS\system32\cmd.exe` ✓，
 * 里面 ASCII 部分清楚 ✓（`aircontrol://connect?host=…&port=18080#pin=2430` ✓）、
 * 中文全是 `鎵ц绔?` 那一族 ✓ —— 正是"UTF-8 字节被按 GBK 解" ✓（可复算：
 * `Encoding.GetEncoding(936).GetString(UTF8.GetBytes("Server服务端"))` = `鎵ц绔?` ✓）。
 *
 * ## 结论：**只写一种编码，并且让窗口跟它一致** ✓
 *
 * 以前是"按控制台代码页写 GBK" ✗（`GetConsoleOutputCP()` ✓）—— 那条路要**猜对**读者是谁 ✓，
 * 而上面第 2 条恰好猜错 ✗。现在反过来 ✓：
 *
 * | 情形 | 做法 |
 * |---|---|
 * | 有控制台（问得到代码页，且不是 65001） | **把控制台拨到 65001** ✓ + 我们写 UTF-8 ✓（两边一致 ✓） |
 * | 本来就是 65001 | 不重复拨 ✓，写 UTF-8 ✓ |
 * | 输出被重定向 / 非 Windows（问不到代码页） | 拨不了就不拨 ✓（调用会失败但无害 ✓），仍然写 UTF-8 ✓ |
 *
 * 这样**任何**情形下"我们写的"与"读的人看到的"都是同一套字节 ✓，
 * 不再依赖 `System.console()` 这个"stdin 也必须是终端"的判据 ✗（它正是第 2 条的坑 ✓）。
 *
 * ## 和「行业做法」的关系
 *
 * 查到的做法是两条：① 在程序里显式设编码；② 把**控制台代码页**规范化成 65001。
 * 公认**无效**的：写 shell profile、环境变量（没有任何环境变量能控制控制台代码页）、
 * 要求用户改系统区域设置。参考 [claude-code #81187]。
 *
 * 早先只取了 ①（还刻意不动用户的控制台 ✗）—— 实测之后两条一起用 ✓：
 * 只做 ① 会在"窗口是 GBK、我们写 UTF-8"时照样花 ✗，而 ② 恰好把这一半补上 ✓。
 *
 * [claude-code #81187]: https://github.com/anthropics/claude-code/issues/81187
 */
object ConsoleOutput {

    /** UTF-8 的 Windows 代码页 ✓（`chcp 65001` 的那个 65001 ✓）。 */
    const val UTF8_CODE_PAGE: Int = 65001

    /**
     * 在 `main()` 的**最前面**调用一次。
     *
     * 之所以要最靠前：`setup` / `deps` 这些子命令也会打印中文，
     * 排在它们后面就来不及了。
     *
     * @param codePage 当前控制台代码页（Windows 才有 ✓；别的平台、或者问不到 → `null` ✓）。
     *   可注入是为了能测两个分支 —— 进程级的事实（`GetConsoleOutputCP`）在测试里造不出来。
     * @param setCodePage 拨控制台代码页 ✓。同样可注入 ✓（测试里不许真动跑测试的那个窗口 ✓）。
     * @return 是否真的动过（换了流、或者拨了控制台代码页）。
     */
    fun normalize(
        codePage: Int? = consoleCodePage(),
        setCodePage: (Int) -> Boolean = ::setConsoleCodePage,
    ): Boolean {
        // ① 控制台不是 UTF-8 就拨过去 ✓ —— 我们只写 UTF-8，两边一致才不会花 ✓
        val switchedConsole = codePage != null && codePage != UTF8_CODE_PAGE && setCodePage(UTF8_CODE_PAGE)

        // ② 自己的流一律 UTF-8 ✓（被重定向到文件/管道时这也是对的 ✓）
        val switchedStreams = runCatching {
            System.setOut(utf8PrintStream(FileOutputStream(FileDescriptor.out)))
            System.setErr(utf8PrintStream(FileDescriptor.err.let { FileOutputStream(it) }))
        }.isSuccess

        return switchedStreams || switchedConsole
    }

    /**
     * Windows 上读一下**控制台代码页** ✓；别的平台、或者问不到 → `null` ✓。
     *
     * 为什么走 JNA 而不是读 `chcp` 的输出：起子进程只为问一个数字太重 ✓，
     * 而且子进程自己也可能没有控制台 ✓（那就白问 ✓）。JNA 是**已经在用的依赖** ✓（输入注入那边 ✓）。
     */
    internal fun consoleCodePage(): Int? = runCatching {
        if (!System.getProperty("os.name").orEmpty().startsWith("Win")) return null
        Native.load("kernel32", Kernel32::class.java).GetConsoleOutputCP()
    }.getOrNull()

    /**
     * 把当前控制台拨到 [codePage] ✓（Windows ✓）。
     *
     * 没有控制台时这个调用会失败 ✓ —— **无害** ✓：那时输出是管道/文件 ✓，
     * 我们照样写 UTF-8 ✓（读的人按 UTF-8 读就对了 ✓）。
     */
    internal fun setConsoleCodePage(codePage: Int): Boolean = runCatching {
        if (!System.getProperty("os.name").orEmpty().startsWith("Win")) return false
        // JNA 把 Win32 的 `BOOL` 映射成 Kotlin 的 `Boolean` ✓ —— 所以这里不用再 `!= 0` ✗
        Native.load("kernel32", Kernel32::class.java).SetConsoleOutputCP(codePage)
    }.getOrDefault(false)

    /** 只为控制台代码页那两个函数存在 ✓。 */
    private interface Kernel32 : Library {
        fun GetConsoleOutputCP(): Int
        fun SetConsoleOutputCP(codePage: Int): Boolean
    }

    /**
     * 按指定字符集包装一个输出流 ✓（跟 [utf8PrintStream] 一样 ✓，单独抽出来是为了**能验** ✓）。
     *
     * 留着它是因为测试要**反证**另一件事 ✓：GBK 与 UTF-8 的「中文」字节确实不同 ✓ ——
     * 那是"乱码到底是什么样"的判据 ✓（见 `ConsoleOutputTest` 里那两条字节断言 ✓）。
     */
    internal fun printStream(sink: OutputStream, charset: Charset): PrintStream =
        PrintStream(sink, true, charset)

    /**
     * 用 UTF-8 包装一个输出流。
     *
     * 单独抽出来是为了**能验**："这个流写出来的中文确实是 UTF-8 字节"
     * —— 这是整个修复的核心主张，值得有个断言盯着。
     */
    internal fun utf8PrintStream(sink: OutputStream): PrintStream =
        PrintStream(sink, true, StandardCharsets.UTF_8)
}
