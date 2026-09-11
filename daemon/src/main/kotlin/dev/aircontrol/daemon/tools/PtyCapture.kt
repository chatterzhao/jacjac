package dev.aircontrol.daemon.tools

import dev.aircontrol.daemon.terminal.PtySession
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 开发工具：把一个 TUI 程序的 PTY 字节流抓下来，供终端模拟器渲染核对。
 *
 * 用途是人工验证终端底座是否正确（见 [docs/terminal-pipe-design.md]）：
 * 抓下来的字节喂给 `tools/xterm-render.mjs`，看渲染出的屏幕是不是该程序的样子。
 *
 * ```bash
 * ./gradlew :daemon:ptyCapture -Pcmd=vim -Pout=/tmp/vim.bin
 * node daemon/tools/xterm-render.mjs /tmp/vim.bin 80 24
 * ```
 */
fun main(args: Array<String>) {
    val cmd = args.getOption("--cmd") ?: "vim"
    val out = File(args.getOption("--out") ?: "/tmp/aircontrol-pty-capture.bin")
    val cols = args.getOption("--cols")?.toIntOrNull() ?: PtySession.DEFAULT_COLS
    val rows = args.getOption("--rows")?.toIntOrNull() ?: PtySession.DEFAULT_ROWS
    val settleMs = args.getOption("--settle-ms")?.toLongOrNull() ?: 2_000L

    // 用裸 Shell 起，再把命令敲进去——这样抓到的就是「用户敲命令」的完整过程
    val pty = PtySession(
        sessionName = "aircontrol-capture",
        initialCols = cols,
        initialRows = rows,
        command = PtySession.bareShellCommand(),
    )

    // PTY 的流会阻塞，且 available() 不可靠——必须后台持续抽干
    val captured = ByteArrayOutputStream()
    val reader = Thread {
        val chunk = ByteArray(8192)
        while (!Thread.currentThread().isInterrupted) {
            val n = runCatching { pty.output.read(chunk) }.getOrDefault(-1)
            if (n <= 0) return@Thread
            synchronized(captured) { captured.write(chunk, 0, n) }
        }
    }.apply {
        isDaemon = true
        start()
    }

    try {
        Thread.sleep(800) // 等 shell 起来
        pty.write("$cmd\r")
        Thread.sleep(settleMs)

        val bytes = synchronized(captured) { captured.toByteArray() }
        out.writeBytes(bytes)
        println("[pty-capture] 命令 '$cmd' → ${out.absolutePath}（${bytes.size} 字节，${cols}x$rows）")
        println("[pty-capture] 渲染：node daemon/tools/xterm-render.mjs ${out.absolutePath} $cols $rows")

        // 收尾：Ctrl-C 退出程序，别把会话留在运行态
        pty.write(byteArrayOf(0x03))
        Thread.sleep(300)
    } finally {
        pty.close()
        reader.interrupt()
    }
}

private fun Array<String>.getOption(name: String): String? {
    val idx = indexOf(name)
    return if (idx >= 0 && idx + 1 < size) this[idx + 1] else null
}
