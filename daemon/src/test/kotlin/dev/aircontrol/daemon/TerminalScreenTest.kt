package dev.aircontrol.daemon

import dev.aircontrol.daemon.terminal.PtySession
import dev.aircontrol.term.TerminalScreen
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 端到端的「终端管道」证明：**PTY 的字节 → 终端模拟器 → 字符网格**。
 *
 * 这正是手机侧要做的全部事情，而这里用的是**同一份模拟器核心**
 * （[TerminalScreen]，底层是 vendored 的 Termux 实现）。
 * 见 docs/terminal-pipe-design.md §6.6「一份核心两边跑」。
 */
class TerminalScreenTest {

    private companion object {
        const val COLS = 80
        const val ROWS = 24
    }

    /**
     * 起一个真 PTY，跑 vim，把字节喂进模拟器，断言屏幕上是 vim 的界面。
     *
     * 关键点：**没有任何按 CLI 定制的代码**。换成 top / less / python REPL，
     * 这条链路原样成立。
     */
    @Test
    fun `pty bytes render into vim's screen through the emulator`() {
        TestTools.assumePosixShell("vim 的备用屏字节要在 POSIX Shell 里验")
        TestTools.assume("vim", "这条把 vim 的字节流渲染成屏幕 —— 机器上没装 vim 就没有字节流可渲染")
        val screen = TerminalScreen(COLS, ROWS)
        val pty = PtySession(
            sessionName = "aircontrol-screen-${ProcessHandle.current().pid()}-${System.nanoTime()}",
            initialCols = COLS,
            initialRows = ROWS,
            command = PtySession.bareShellCommand(),
        )

        // 模拟器可能生成要回灌给 PTY 的字节（例如对光标位置查询的应答），接回去
        screen.onWriteToPty = { pty.write(it) }

        val reader = Thread {
            val chunk = ByteArray(8192)
            while (!Thread.currentThread().isInterrupted) {
                val n = runCatching { pty.output.read(chunk) }.getOrDefault(-1)
                if (n <= 0) return@Thread
                synchronized(screen) { screen.feed(chunk, n) }
            }
        }.apply {
            isDaemon = true
            start()
        }

        try {
            Thread.sleep(1_000) // 等 shell 起来
            pty.write("vim\r")

            assertTrue(
                awaitCondition { screen.isAlternateBuffer },
                "vim 应让模拟器进入备用屏；当前屏幕：\n${render(screen)}",
            )
            Thread.sleep(1_200) // 等 vim 画完首屏

            val text = render(screen)
            assertTrue(
                text.contains('~'),
                "渲染出的屏幕应能看到 vim 的空行标记 '~'；实际：\n$text",
            )
            println("[terminal-screen] vim 的首屏：\n$text")

            // 退出 vim：备用屏应恢复
            pty.write(":q!\r")
            assertTrue(
                awaitCondition { !screen.isAlternateBuffer },
                "vim 退出后应回到主屏；当前屏幕：\n${render(screen)}",
            )
        } finally {
            runCatching { pty.write(byteArrayOf(0x03)) }
            Thread.sleep(200)
            pty.close()
            reader.interrupt()
            runCatching {
                ProcessBuilder(TestTmux.args("kill-session", "-t", screen.toString())).start()
            }
        }
    }

    /** 把当前屏幕渲染成文本，供断言与打印。 */
    private fun render(screen: TerminalScreen): String =
        synchronized(screen) { screen.lines().joinToString("\n") }

    private fun awaitCondition(timeoutMs: Long = 15_000, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return true
            Thread.sleep(100)
        }
        return cond()
    }
}
