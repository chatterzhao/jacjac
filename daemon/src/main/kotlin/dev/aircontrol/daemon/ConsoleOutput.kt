package dev.aircontrol.daemon

import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets

/**
 * 把 stdout / stderr 的编码统一成 UTF-8 —— **但只在输出被重定向时**。
 *
 * ## 为什么需要这个
 *
 * Windows 上实测（中文系统，代码页 936）：执行端的输出被重定向到管道/文件时，
 * Java 按**系统 ANSI 代码页**编码，中文变成 GBK 字节：
 *
 *     [daemon] ������ʼ pty��̽�ⲻ�� pane ��ǰ���
 *
 * 而现代工具（VS Code、终端、`grep`、CI 日志）都按 **UTF-8** 读 —— 于是全是乱码。
 * 典型触发场景：`bin\daemon.bat > log.txt`、ssh 里跑、任务计划/服务方式启动。
 *
 * 修好之后同样一条命令抓下来是完整可读的中文（含配对卡片和二维码）。
 *
 * ## 为什么**不**无条件切 UTF-8
 *
 * 因为那会把**交互式**场景弄坏：用户在一个代码页 936 的控制台里跑，
 * 我们输出 UTF-8 字节，控制台按 936 渲染 —— 本来好好的中文会变乱，
 * 包括启动时那张**配对卡片**（上面有连接码，是用户唯一能拿到码的地方）。
 *
 * 所以判据是 `System.console()`：
 *
 * | 场景 | console() | 处理 |
 * |---|---|---|
 * | 人在真控制台里跑 | 非 null | **不动** —— Java 用系统 ANSI 代码页，与控制台一致 |
 * | `> log.txt` / 管道 / ssh / 服务 | null | **切 UTF-8** —— 日志该是 UTF-8 |
 *
 * ## 和「行业做法」的关系
 *
 * 查到的做法是两条：① 在程序里显式设编码；② 或者把**控制台代码页**规范化成 65001。
 * 公认**无效**的：写 shell profile、环境变量（没有任何环境变量能控制控制台代码页）、
 * 要求用户改系统区域设置。参考 [claude-code #81187]。
 *
 * 我们选了 ① 的一个更保守的形态：只在"没有控制台在渲染"时才改 ——
 * 既让日志可读，又**不需要去动用户控制台的状态**（② 会改掉那个窗口）。
 *
 * [claude-code #81187]: https://github.com/anthropics/claude-code/issues/81187
 */
object ConsoleOutput {

    /**
     * 在 `main()` 的**最前面**调用一次。
     *
     * 之所以要最靠前：`setup` / `deps` 这些子命令也会打印中文，
     * 排在它们后面就来不及了。
     *
     * @param consolePresent 有没有真终端在渲染输出。可注入是为了能测两个分支
     *   —— 进程级的事实（`System.console()`）在测试里造不出来。
     * @return 是否真的切换了编码。
     */
    fun normalize(consolePresent: Boolean = System.console() != null): Boolean {
        if (consolePresent) return false

        runCatching {
            System.setOut(utf8PrintStream(FileOutputStream(FileDescriptor.out)))
            System.setErr(utf8PrintStream(FileOutputStream(FileDescriptor.err)))
        }
        return true
    }

    /**
     * 用 UTF-8 包装一个输出流。
     *
     * 单独抽出来是为了**能验**："这个流写出来的中文确实是 UTF-8 字节"
     * —— 这是整个修复的核心主张，值得有个断言盯着。
     */
    internal fun utf8PrintStream(sink: OutputStream): PrintStream =
        PrintStream(sink, true, StandardCharsets.UTF_8)
}
