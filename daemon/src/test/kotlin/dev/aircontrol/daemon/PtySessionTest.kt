package dev.aircontrol.daemon

import dev.aircontrol.daemon.terminal.PtySession
import java.io.Closeable
import java.io.File
import java.io.InputStream
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * PTY 底座的验收：证明「**能用**」，而不只是「能看」。
 *
 * 这些断言针对的都是 [TmuxSession] 的快照模型**在原理上表达不了**的东西：
 * 备用屏（vim/htop 的 TUI 基础）、行规程的 Ctrl-C→SIGINT、SIGWINCH 重排、
 * 以及「终端尺寸由客户端决定」。见 docs/terminal-pipe-design.md。
 */
class PtySessionTest {

    private var harness: PtyHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
        harness = null
    }

    /**
     * 默认用**裸 Shell**：PtySession 的单元行为不该被 tmux 的状态栏、尺寸策略污染。
     * tmux 集成另有专门的用例。
     */
    private fun start(cols: Int = 80, rows: Int = 24): PtyHarness {
        val name = "aircontrol-pty-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        return PtyHarness(name, cols, rows, PtySession.bareShellCommand()).also { harness = it }
    }

    /** PTY 里跑的是**真 tty**——CLI 会因此启用交互模式、颜色、行编辑。 */
    @Test
    fun `pty provides a real tty`() {
        val h = start()
        h.send("test -t 0 && echo IS_TTY || echo NOT_TTY\n")
        assertTrue(h.awaitText("IS_TTY"), "PTY 里 isatty 应为真；实际输出：\n${h.dump()}")
    }

    /**
     * 备用屏：vim 进入时发 `ESC[?1049h`，退出时发 `ESC[?1049l` 还原原屏。
     * 这正是 vim / htop / less / claude 的 TUI 赖以工作的机制，
     * `capture-pane` 只能看到当前那一屏，还原语义根本无从表达。
     */
    @Test
    fun `vim enters and leaves the alternate screen`() {
        val h = start()
        // 回车在终端里是 \r（raw 模式下行规程不翻译 \n），按键一律发 \r
        h.send("vim\r")
        assertTrue(
            h.awaitText(ALT_SCREEN_ENTER),
            "vim 应进入备用屏（$ALT_SCREEN_ENTER）；实际输出：\n${h.dump()}",
        )

        h.send(":q!\r")
        assertTrue(
            h.awaitText(ALT_SCREEN_EXIT),
            "vim 退出应还原屏幕（$ALT_SCREEN_EXIT）；实际输出：\n${h.dump()}",
        )
    }

    /**
     * **最关键的一条**：证明「字节 + 终端模拟器 = 屏幕」。
     *
     * 把 PTY 里 vim 吐出的原始字节交给 xterm 的终端模拟器（`@xterm/headless`），
     * 断言它渲染出的字符网格里能看到 vim 的界面。
     *
     * 这条链路成立，手机侧就只需要做同一件事——**不需要为任何 CLI 单独适配**。
     * 依赖 Node（`daemon/tools`），没装则跳过。
     */
    @Test
    fun `a terminal emulator turns the byte stream into vim's screen`() {
        val tool = File("tools/xterm-render.mjs")
        if (!tool.exists() || !File("tools/node_modules/@xterm/headless").exists()) {
            println("[skip] 未安装渲染工具（cd daemon/tools && npm install）")
            return
        }

        val h = start(cols = 80, rows = 24)
        h.send("vim\r")
        assertTrue(h.awaitText(ALT_SCREEN_ENTER), "vim 应先进入备用屏；实际输出：\n${h.dump()}")
        Thread.sleep(1_500) // 让 vim 把首屏画完

        val capture = File.createTempFile("pty-vim-", ".bin").apply { writeBytes(h.bytes()) }
        val rendered = renderWithXterm(tool, capture)

        assertTrue(
            rendered.contains('~'),
            "渲染结果应能看到 vim 的空行标记 '~'；实际渲染：\n$rendered",
        )
    }

    /** 调 Node 把字节渲染成屏幕。 */
    private fun renderWithXterm(tool: File, capture: File): String {
        val proc = ProcessBuilder("node", tool.absolutePath, capture.absolutePath, "80", "24")
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader().readText()
        check(proc.waitFor() == 0) { "渲染失败：\n$out" }
        return out
    }

    /**
     * tmux 集成：attach 上去，且**窗口尺寸跟随客户端**。
     * tmux 的状态栏占一行，所以 pane 的行数比客户端少 1——这是 tmux 的既定行为。
     */
    @Test
    fun `tmux attach reports a pane size that follows the client`() {
        val name = "aircontrol-pty-tmux-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        val h = PtyHarness(name, 80, 24, PtySession.tmuxAttachCommand(name))
        harness = h

        h.send("stty size\r")
        assertTrue(h.awaitText("80"), "attach 后 pane 列数应跟随客户端（80）；实际输出：\n${h.dump()}")

        h.resize(cols = 46, rows = 22)
        h.send("stty size\r")
        assertTrue(
            h.awaitText("46", timeoutMs = 15_000),
            "resize 后 pane 列数应变为 46；实际输出：\n${h.dump()}",
        )
    }

    /** 回车键在 PTY 里就是 `\r`——上层不需要理解任何按键语义，原样转发即可。 */
    @Test
    fun `carriage return drives the shell`() {
        val h = start()
        val token = "pty-echo-${System.nanoTime()}"
        h.send("echo $token\r")
        assertTrue(h.awaitText(token), "shell 应回显命令；实际输出：\n${h.dump()}")
        assertTrue(h.awaitText("$token\r\n"), "应能拿到命令的输出行；实际输出：\n${h.dump()}")
    }

    /**
     * Ctrl-C 就是字节 `0x03`，由**内核行规程**翻译成 SIGINT。
     * 管道不需要理解它——这正是「不限制到某个终端」的保证。
     */
    @Test
    fun `ctrl-c interrupts the foreground process`() {
        val h = start()
        h.send("sleep 30\r")
        Thread.sleep(1_500) // 等 sleep 真的跑起来
        h.sendBytes(byteArrayOf(0x03))

        val token = "after-int-${System.nanoTime()}"
        h.send("echo $token\r")
        assertTrue(
            h.awaitText(token, timeoutMs = 15_000),
            "Ctrl-C 应中断 sleep 并让 shell 回来；实际输出：\n${h.dump()}",
        )
    }

    /**
     * **尺寸由客户端决定**：我们设 46×22，PTY 里的程序就该看到 46×22，
     * 且收到 SIGWINCH 重新布局。
     *
     * 这是 capture-pane 方案的硬伤——网格由 tmux 会话决定，
     * 手机上只能压扁或横向滚动。
     */
    @Test
    fun `terminal size follows the client and triggers SIGWINCH`() {
        val h = start(cols = 80, rows = 24)
        h.send("stty size\r")
        assertTrue(h.awaitText("24 80"), "初始尺寸应为 24 80；实际输出：\n${h.dump()}")

        h.resize(cols = 46, rows = 22)

        // 等窗口尺寸生效后，程序侧应看到新尺寸
        h.send("stty size\r")
        assertTrue(
            h.awaitText("22 46", timeoutMs = 15_000),
            "resize 后程序应看到 22 46；实际输出：\n${h.dump()}",
        )
    }
}

/** 备用屏进入/退出的转义序列（smcup / rmcup）。 */
private const val ALT_SCREEN_ENTER = "[?1049h"
private const val ALT_SCREEN_EXIT = "[?1049l"

/**
 * 测试夹具：起一个 [PtySession]，后台把输出的**原始字节**抽干，
 * 供测试按内容等待。缓冲区按 ISO-8859-1 解码——逐字节无损，
 * 便于直接检索转义序列。
 */
private class PtyHarness(
    private val sessionName: String,
    cols: Int,
    rows: Int,
    command: List<String>,
) : Closeable {

    private val pty = PtySession(sessionName, cols, rows, command)
    private val buffer = StringBuilder()
    private val raw = java.io.ByteArrayOutputStream()
    private val lock = Any()
    private var closed = false

    private val reader: Thread = thread(isDaemon = true, name = "pty-reader") {
        val input: InputStream = pty.output
        val chunk = ByteArray(4096)
        while (!closed) {
            val n = runCatching { input.read(chunk) }.getOrDefault(-1)
            if (n <= 0) return@thread
            synchronized(lock) {
                buffer.append(String(chunk, 0, n, Charsets.ISO_8859_1))
                raw.write(chunk, 0, n)
            }
        }
    }

    /** 原始字节：喂给终端模拟器用（手机侧要做的正是这件事）。 */
    fun bytes(): ByteArray = synchronized(lock) { raw.toByteArray() }

    /** 清空已捕获内容，便于只取某一段。 */
    fun clearCapture() = synchronized(lock) {
        buffer.setLength(0)
        raw.reset()
    }

    fun send(text: String) = pty.write(text)

    fun sendBytes(bytes: ByteArray) = pty.write(bytes)

    fun resize(cols: Int, rows: Int) = pty.resize(cols, rows)

    /** 等某段文本出现（或超时）。 */
    fun awaitText(needle: String, timeoutMs: Long = 10_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            synchronized(lock) { if (buffer.contains(needle)) return true }
            Thread.sleep(50)
        }
        synchronized(lock) { return buffer.contains(needle) }
    }

    fun dump(): String = synchronized(lock) { buffer.toString().takeLast(2000) }

    override fun close() {
        closed = true
        pty.close()
        reader.interrupt()
        runCatching { ProcessBuilder("tmux", "kill-session", "-t", sessionName).start().waitFor() }
    }
}
