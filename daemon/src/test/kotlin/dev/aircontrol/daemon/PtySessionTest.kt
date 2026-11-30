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
 * 以及「终端尺寸由Client客户端决定」。见 docs/terminal-pipe-design.md。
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
     *
     * ⚠️ **起来之后要等它先说话** ✓✓（2026-09-26 加 ✓）：POSIX 上 shell 秒起 ✓，
     * 而 **Windows 上 PowerShell 要加载用户的 profile** ✓（实测那台机器上会打出一行横幅 ✓）——
     * 在它之前就把命令塞进去，**命令会赶在提示符之前** ✓：dump 里只有 profile 的横幅、
     * 我们发的那条 `echo …` 根本没执行 ✗。
     * 这和验证手册里那条"刚启动/刚连上之后，第一下会被吞掉"是同一族 ✓。
     */
    private fun start(cols: Int = 80, rows: Int = 24): PtyHarness {
        val name = "aircontrol-pty-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        return PtyHarness(name, cols, rows, PtySession.bareShellCommand())
            .also { it.awaitAnyOutput() }
            .also { harness = it }
    }

    /** PTY 里跑的是**真 tty**——CLI 会因此启用交互模式、颜色、行编辑。 */
    @Test
    fun `pty provides a real tty`() {
        // `test -t 0` 是 POSIX 的写法 ✓ —— 这条在 Windows 上只能用 PowerShell 的等价物，
        // 而那句 `echo IS_TTY` 在**终端回显**里也会出现 ✓ → 断言本来就不够硬 ✗。
        // 所以：没 `sh` 就跳过 ✓，别让一条"回显也算过"的断言假装它在 Windows 上验过了 ✗。
        TestTools.assume("sh", "这条用 `test -t 0` 判 isatty（POSIX 写法）")
        val h = start()
        h.send("test -t 0 && echo IS_TTY || echo NOT_TTY\n")
        assertTrue(h.awaitText("IS_TTY"), "PTY 里 isatty 应为真；实际输出：\n${h.dump()}")
    }

    /**
     * ⭐ **两个 Shell 都认的那一条** ✓✓（2026-09-26 加 ✓）：回车驱动 shell、命令**真的被执行**。
     *
     * 为什么值得单开 ✗✓：上面那条用的是 POSIX 判据（`test -t 0` ✓、`$token\r\n` 行尾 ✓），
     * 在 Windows 的 PowerShell 上不成立 ✗ —— 于是 **Windows 上整个 PTY 层就没有直接覆盖了** ✗。
     * 而它恰恰是 Windows 上终端的**唯一**通路 ✓（没有 tmux ✓）：真机验过一次
     *（手机上打出 `PS D:\code\aircmd>` ✓），但真机验不能每次 CI 都跑 ✓。
     *
     * 判据挑的是**与 Shell 无关**的那个 ✓：token 在输出里出现**两次** ——
     * 第一次是终端的**回显**（我们打进去的字 ✓），第二次是命令**真的执行**的输出 ✓。
     * 只出现一次就说明"字打进去了、但没被执行" ✗（PTY 写坏了正是这个形状 ✓）。
     */
    @Test
    fun `回车驱动 shell 且命令真的被执行（POSIX 与 PowerShell 都成立）`() {
        val h = start()
        val token = "pty-echo-${System.nanoTime()}"
        h.send("echo $token\r")
        assertTrue(h.awaitText(token), "命令应当先被回显（PTY 至少收到了字节）—— 实际：\n${h.dump()}")

        // 等第二次出现：回显之外的**那一次执行结果** ✓
        val deadline = System.currentTimeMillis() + 20_000
        var twice = false
        while (System.currentTimeMillis() < deadline && !twice) {
            twice = Regex(Regex.escape(token)).findAll(h.dump()).count() >= 2
            if (!twice) Thread.sleep(100)
        }
        assertTrue(
            twice,
            "token 应当在输出里出现**两次**（回显 + 执行结果）—— 只出现一次就说明命令没被执行 ✗。实际：\n${h.dump()}",
        )
    }

    /**
     * 备用屏：vim 进入时发 `ESC[?1049h`，退出时发 `ESC[?1049l` 还原原屏。
     * 这正是 vim / htop / less / claude 的 TUI 赖以工作的机制，
     * `capture-pane` 只能看到当前那一屏，还原语义根本无从表达。
     */
    @Test
    fun `vim enters and leaves the alternate screen`() {
        TestTools.assumePosixShell("vim 的备用屏与行规程要在 POSIX Shell 里验")
        TestTools.assume("vim", "这条验的是 vim 的备用屏转义（ESC[?1049h/l）—— 机器上没装 vim 就无从验起")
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
        TestTools.assumePosixShell("vim 的字节流与备用屏要在 POSIX Shell 里验")
        TestTools.assume("vim", "这条把 vim 的字节流喂给 xterm 模拟器 —— 没装 vim 就没得喂")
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
     * tmux 集成：attach 上去，且**窗口尺寸跟随Client客户端**。
     * tmux 的状态栏占一行，所以 pane 的行数比Client客户端少 1——这是 tmux 的既定行为。
     */
    @Test
    fun `tmux attach reports a pane size that follows the client`() {
        // ⚠️⚠️ **判据必须是"真 tmux"，不能只是"有 tmux 这个名字"** ✗✓（2026-09-27 修 ✓）：
        // 原来这里写的是 `TestTools.assume("tmux", …)` ✗ —— 而 **Windows 上那个 `tmux` 就是 psmux** ✓✓
        // （psmux 的产物里有个 `tmux.exe` ✓，`-V` 退出码 0 ✓）⇒ 守卫**照样放行** ✗ →
        // 这条用例在 Windows 上一直跑、一直红 ✗，而它红在 `stty size` 的输出形态上 ✓ ——
        // 那是 **tmux 自己的实现细节** ✓，跟我们要验的东西没关系 ✗。
        // 现在按**行为**判（`-V` 自报 psmux 就不算 ✓，见 TestTools.hasRealTmux ✓）。
        TestTools.assumeRealTmux("这条验的是 tmux attach 的 pane 尺寸语义")
        val name = "aircontrol-pty-tmux-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        val h = PtyHarness(name, 80, 24, PtySession.tmuxAttachCommand(name))
        harness = h

        h.send("stty size\r")
        assertTrue(h.awaitText("80"), "attach 后 pane 列数应跟随Client客户端（80）；实际输出：\n${h.dump()}")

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
        // ⚠️ 断言里那条"输出行是 `$token\r\n`"**是 POSIX Shell 的行尾** ✓ ——
        // PowerShell 上回显与输出行的形态不同 ✗（真机实测：只有用户 profile 的横幅 ✓），
        // 所以只在 POSIX 登录 Shell 上验这一条 ✓。
        TestTools.assumePosixShell("这条验的是「回车 → shell 回显 + 一行输出」的 POSIX 形态")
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
        TestTools.assumePosixShell("这条验的是 POSIX 行规程：字节 0x03 被内核翻译成 SIGINT，再由 shell 交回提示符")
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
     * **尺寸由Client客户端决定**：我们设 46×22，PTY 里的程序就该看到 46×22，
     * 且收到 SIGWINCH 重新布局。
     *
     * 这是 capture-pane 方案的硬伤——网格由 tmux 会话决定，
     * 手机上只能压扁或横向滚动。
     */
    @Test
    fun `terminal size follows the client and triggers SIGWINCH`() {
        TestTools.assume("stty", "这条用 stty 读回尺寸、并验 SIGWINCH —— Windows 上两者都没有")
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

    /** 等 shell **开口说话**（有任意输出就算 ✓）—— 见 [PtySessionTest.start] 的注释 ✓。 */
    fun awaitAnyOutput(timeoutMs: Long = 15_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            synchronized(lock) { if (buffer.isNotEmpty()) return true }
            Thread.sleep(50)
        }
        return synchronized(lock) { buffer.isNotEmpty() }
    }

    fun dump(): String = synchronized(lock) { buffer.toString().takeLast(2000) }

    override fun close() {
        closed = true
        pty.close()
        reader.interrupt()
        runCatching { TestTmux.run("kill-session", "-t", sessionName) }
    }
}
