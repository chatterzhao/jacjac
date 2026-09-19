package dev.aircontrol.daemon.terminal

import java.io.IOException

/**
 * tmux 会话封装：capture-pane 拉全量画面，send-keys 注入输入。
 * PoC 约束：单会话、单客户端，会话名固定。
 */
class TmuxSession(
    val sessionName: String = "aircontrol",
) {
    /** 首次接入时确保会话存在；已存在则挂接（重连语义）。 */
    fun ensureSession() {
        val exists = run("tmux", "has-session", "-t", sessionName).exitCode == 0
        if (!exists) {
            val code = run("tmux", "new-session", "-d", "-s", sessionName).exitCode
            check(code == 0) { "failed to create tmux session '$sessionName'" }
        }
        // 显式开会话级鼠标上报，**不依赖用户的 tmux 全局配置**。
        //
        // 为什么需要：tmux attach 会把终端切到备用屏，本地因此没有回滚缓冲；
        // 开了鼠标上报后，客户端的滚轮事件会命中 tmux 的 WheelUpPane 绑定，
        // 由 tmux 进 copy-mode 滚动——**屏幕归 tmux 管，滚动也就归它管**。
        run("tmux", "set-option", "-t", sessionName, "mouse", "on")

        // 关掉状态栏。它是 **tmux 的 UI**，而我们对用户暴露的概念是「会话」，
        // tmux 只是实现细节（docs/scope-and-differentiation.md §4.1「去 SSH 化」）。
        // 不关的话，手机终端底部会挂一条 "[aircontrol] 0:zsh" ——概念直接泄漏到界面上。
        //
        // 这是**配置 tmux**，不是解析内容，没有越过「管道只搬运」那条线。
        run("tmux", "set-option", "-t", sessionName, "status", "off")
    }

    /**
     * 列出一个窗口的信息：索引、名字、pane 里在跑什么、是不是当前窗口。
     * 用 `|` 当分隔符——窗口名里可能有空格。
     */
    data class WindowInfo(val index: Int, val name: String, val command: String, val active: Boolean)

    /**
     * 本会话下的全部窗口。
     *
     * 对用户的说法是「**会话**」（一个会话 = 一个在跑的大脑），
     * 「窗口」是实现细节——[docs/scope-and-differentiation.md] 要求去 SSH 化，
     * 界面不该暴露 tmux 的概念。
     */
    fun listWindows(): List<WindowInfo> {
        val result = run(
            "tmux", "list-windows", "-t", sessionName,
            "-F", "#{window_index}|#{window_name}|#{pane_current_command}|#{window_active}",
        )
        if (result.exitCode != 0) return emptyList()
        return result.stdout.lines().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size < 4) return@mapNotNull null
            val index = parts[0].toIntOrNull() ?: return@mapNotNull null
            WindowInfo(index = index, name = parts[1], command = parts[2], active = parts[3] == "1")
        }
    }

    /**
     * 给 pane 里正在跑的程序发 Ctrl-C（`0x03`）。
     *
     * 换脑的第一步：**先请当前大脑退位**。由内核行规程翻成 SIGINT，
     * 我们不需要知道跑的是什么。
     */
    fun interruptForeground(): Boolean =
        run("tmux", "send-keys", "-t", sessionName, "C-c").exitCode == 0

    /**
     * 在 pane 里敲一行命令（换脑的第二步：新大脑上朝）。
     * 与 [sendLine] 的区别是这里**不**默认补回车之外的语义，单纯注入一行。
     */
    fun typeLine(line: String): Boolean =
        run("tmux", "send-keys", "-t", sessionName, "-l", line).exitCode == 0 &&
            run("tmux", "send-keys", "-t", sessionName, "Enter").exitCode == 0

    /** 切到某个窗口——这就是「一机多脑」的切换动作。 */
    fun selectWindow(index: Int): Boolean =
        run("tmux", "select-window", "-t", "$sessionName:$index").exitCode == 0

    /** 「打开一个大脑」的结果。tmux 缺失要单独区分，好让上层报 E004 而不是「打开失败」。 */
    data class OpenResult(val ok: Boolean, val tmuxMissing: Boolean = false, val message: String = "")

    /**
     * **打开**一个大脑：新建一个窗口跑 [command]，成功后 tmux 会自动切到它。
     *
     * 与 [interruptForeground] + [typeLine] 那套「换脑」的区别是根本性的：
     * 换脑是**终止当前窗口里的东西再换成别的**（一次只能有一个大脑）；
     * 打开是**再开一个**，当前跑着的东西一点不碰——多个大脑可以同时活着。
     *
     * 工作目录取当前 pane 的，否则 CLI 会从 home 起，读不到工程。
     */
    fun openWindow(command: String): OpenResult {
        val probe = run("tmux", "-V")
        if (probe.exitCode != 0) {
            return OpenResult(
                ok = false,
                tmuxMissing = true,
                message = probe.stderr.ifBlank { "tmux 未安装" },
            )
        }
        val cwd = run("tmux", "display-message", "-p", "-t", sessionName, "#{pane_current_path}")
            .takeIf { it.exitCode == 0 }
            ?.stdout?.trim()?.ifBlank { null }
        // 窗口名取命令名，会话清单里一眼能认出跑的是什么
        val name = command.substringAfterLast('/').substringBefore(' ')
        val args = mutableListOf("tmux", "new-window", "-t", sessionName, "-n", name)
        cwd?.let { args.addAll(listOf("-c", it)) }
        args.add(command)
        val result = run(*args.toTypedArray())
        return if (result.exitCode == 0) {
            OpenResult(ok = true)
        } else {
            OpenResult(ok = false, message = result.stderr.ifBlank { "exit ${result.exitCode}" })
        }
    }

    /** 全量画面（含 ANSI 颜色转义），直接喂给 xterm.js。 */
    fun captureScreen(): String {
        val result = run("tmux", "capture-pane", "-p", "-e", "-t", sessionName)
        check(result.exitCode == 0) { "capture-pane failed: ${result.stderr}" }
        return result.stdout
    }

    /**
     * 当前 pane 里跑的是什么命令——用于接入层探测（ADR-8）。
     * 拿不到时返回 null，调用方按最保守的 L4 处理。
     */
    fun currentCommand(): String? {
        val result = run("tmux", "display-message", "-p", "-t", sessionName, "#{pane_current_command}")
        return if (result.exitCode == 0) result.stdout.trim().ifEmpty { null } else null
    }

    /** 注入一行命令并回车；shell 元数据由 tmux 侧负责转义。 */
    fun sendLine(line: String) {
        // send-keys 的 -l 表示 literal，避免 tmux 解释按键名；换行单独发
        val code = run("tmux", "send-keys", "-t", sessionName, "-l", line)
        check(code.exitCode == 0) { "send-keys failed: ${code.stderr}" }
        run("tmux", "send-keys", "-t", sessionName, "Enter")
    }

    private fun run(vararg cmd: String): ProcessResult {
        val proc = ProcessBuilder(*cmd).start()
        val stdout = proc.inputStream.bufferedReader().use { it.readText() }
        val stderr = proc.errorStream.bufferedReader().use { it.readText() }
        val exitCode = try {
            proc.waitFor()
        } catch (e: IOException) {
            -1
        }
        return ProcessResult(exitCode, stdout, stderr)
    }

    data class ProcessResult(val exitCode: Int, val stdout: String, val stderr: String)
}
