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
