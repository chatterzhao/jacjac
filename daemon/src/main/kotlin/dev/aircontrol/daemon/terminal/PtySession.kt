package dev.aircontrol.daemon.terminal

import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import com.pty4j.WinSize
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/**
 * 真伪终端（PTY）会话。终端管道的正确底座，见 [docs/terminal-pipe-design.md]。
 *
 * 与 [TmuxSession] 的区别是根本性的：
 * - [TmuxSession] 用 `capture-pane` 拉**渲染后的可见区**（等于截屏，有损）
 * - 本类把 CLI 挂在一个真 PTY 上，暴露**原始字节流**（等于投屏，无损）
 *
 * 有了它，vim / htop / REPL / 彩色 TUI 才真的「能用」——它们依赖备用屏、
 * 光标定位、SIGWINCH 重排、行规程的 Ctrl-C→SIGINT，这些在快照模型里全都表达不了。
 *
 * tmux 仍然留着，但角色变了：从「画面来源」变成「**会话持久化 + 重连重绘**」。
 * 它是现成的终端模拟器，重连时能重绘整屏——正是 protocol.md §4.3 要的挂接语义。
 */
class PtySession(
    private val sessionName: String = "aircontrol",
    initialCols: Int = DEFAULT_COLS,
    initialRows: Int = DEFAULT_ROWS,
    command: List<String> = tmuxAttachCommand(sessionName),
) : Closeable {

    private val process: PtyProcess

    init {
        val env = HashMap(System.getenv()).apply {
            // 不设 TERM，CLI 会退化成一堆不带颜色的纯文本
            put("TERM", "xterm-256color")
            put("COLORTERM", "truecolor")
        }
        process = PtyProcessBuilder()
            .setCommand(command.toTypedArray())
            .setEnvironment(env)
            .setConsole(false)
            .setInitialColumns(initialCols)
            .setInitialRows(initialRows)
            .start()
    }

    /** PTY 主端的读出流 = CLI 吐出的原始字节（含全部转义序列）。 */
    val output: InputStream get() = process.inputStream

    /** PTY 主端的写入流 = 送进 CLI 的原始字节（手机翻译好的按键）。 */
    val input: OutputStream get() = process.outputStream

    fun write(bytes: ByteArray) {
        input.write(bytes)
        input.flush()
    }

    fun write(text: String) = write(text.toByteArray())

    /**
     * 手机把屏幕网格尺寸告诉 daemon；内核据此发 `SIGWINCH`，CLI 重排布局。
     * **这是「尺寸由手机决定」那一步**——capture-pane 方案做不到。
     */
    fun resize(cols: Int, rows: Int) {
        process.winSize = WinSize(cols, rows)
    }

    val isAlive: Boolean get() = process.isAlive

    fun exitCode(): Int = process.waitFor()

    override fun close() {
        runCatching { process.destroy() }
    }

    companion object {
        const val DEFAULT_COLS = 80
        const val DEFAULT_ROWS = 24

        /** 默认：挂到 tmux 会话上（`-A` = 有则 attach、无则新建）。 */
        fun tmuxAttachCommand(sessionName: String): List<String> =
            listOf("tmux", "-u", "new-session", "-A", "-s", sessionName)

        /**
         * 无 tmux 时的降级：裸登录 Shell（对应错误码 E004 TMUX_NOT_FOUND）。
         * 代价是没有断线保持——会话随 daemon 起落。
         */
        fun bareShellCommand(): List<String> = listOf(defaultShell(), "-l")

        private fun defaultShell(): String =
            System.getenv("SHELL")?.takeIf { it.isNotBlank() } ?: "/bin/sh"
    }
}
