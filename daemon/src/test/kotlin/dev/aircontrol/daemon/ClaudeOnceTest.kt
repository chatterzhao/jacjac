package dev.aircontrol.daemon

import dev.aircontrol.daemon.agent.claude.ClaudeOnce
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 用**假的 claude** 端到端验证运行器。
 *
 * 为什么必须用假的：这台机器上 claude 没登录，真跑只能拿到失败路径。
 * 假脚本能**确定性地**造出成功路径（含成本/token），也能造出**大量 stderr**
 * ——后者是专门测那个"stderr 不抽干会死锁"的坑。
 */
class ClaudeOnceTest {

    /**
     * 造一个"像 claude 的命令行" ✓。
     *
     * ⚠️ **Windows 上不能写 `#!/bin/sh` 脚本** ✗✓（2026-09-26 真机实测 ✓：
     * `CreateProcess error=193, %1 不是有效的 Win32 应用程序` ✓）——
     * 但**能直接起 `.cmd`** ✓✓（实测过：Java 的 `ProcessBuilder` 认它 ✓，
     * 所以这条路**不需要** `cmd /c` 包一层 ✓）。
     *
     * 于是：能跑 `sh` 的机器走原来那套 ✓；跑不了的（Windows 默认环境）把**同一段 body**
     * 翻成 `cmd` 写法 ✓ —— 这样"起进程 / 解析 stream-json / 收 stderr / 超时杀掉"
     * 这几条链在**两个平台上都真的被验到了** ✓，而不是在 Windows 上静默降级成"跳过" ✗。
     *
     * 翻译只覆盖**本文件用到的那四种**写法 ✓（不做通用 shell 翻译 ✗ —— 那种东西一定会漂 ✓）。
     */
    private fun fakeClaude(body: String): String {
        val dir = Files.createTempDirectory("fake-claude").toFile()
        // ⚠️ 判据是"**能不能直接把 shebang 脚本当可执行文件起**" ✗✓（不是"PATH 上有没有 sh" ✗）：
        // 装了 Git for Windows 的机器上 `sh` 在 ✓，而 `ProcessBuilder("<脚本>")` 照样 193 ✗
        //（真机实测：换了判据之后这四条才真的转绿 ✓）。
        if (TestTools.canExecShebangScripts) {
            return File(dir, "claude").apply {
                writeText("#!/bin/sh\n$body\n")
                setExecutable(true)
            }.absolutePath
        }
        val lines = body.trimIndent().lines().map { it.trim() }.filter { it.isNotEmpty() }
        val script = if (lines.any { it.startsWith("while ") }) floodScript() else lines.joinToString("\r\n") { translateToCmd(it) }
        return File(dir, "claude.cmd").apply {
            writeText("@echo off\r\n$script\r\n")
        }.absolutePath
    }

    /** 「写 200KB stderr」那条夹具的 `cmd` 版 ✓（一样的量、一样的最后一行结论 ✓）。 */
    private fun floodScript(): String = """
        set i=0
        :_body
        echo stderr 第 %i% 行：这是一些足够长的噪音，用来把管道缓冲区写满 1>&2
        set /a i+=1
        if %i% lss 4000 goto _body
        echo {"type":"result","is_error":false,"result":"ok","total_cost_usd":0}
    """.trimIndent().replace("\n", "\r\n")

    /** 把夹具里那几种 shell 写法翻成 `cmd` ✓（逐条对应 ✓，见 [fakeClaude] 的注释 ✓）。 */
    private fun translateToCmd(line: String): String = when {
        // `exit 1` → `exit /b 1`（用 /b，不然会把整个 cmd 宿主一起结束 ✗）
        line == "exit 1" -> "exit /b 1"
        // `sleep 30` → 用 ping 当定时器（Windows 上没有 sleep 命令 ✓）
        line.startsWith("sleep ") ->
            "ping -n ${line.removePrefix("sleep ").trim().toInt() + 1} 127.0.0.1 >nul"
        // `echo '{json}'` → cmd 的 echo 会把单引号原样打出来 ✗ → 去掉外层单引号 ✓
        line.startsWith("echo ") -> "echo " + line.removePrefix("echo ").trim().removeSurrounding("'")
        else -> line
    }

    @Test
    fun `成功路径：回答文本与成本都拿得到`() {
        val exe = fakeClaude(
            """
            echo '{"type":"system","subtype":"init"}'
            echo '{"type":"assistant","message":{"content":[{"type":"text","text":"你好呀"}]}}'
            echo '{"type":"result","is_error":false,"result":"你好呀","total_cost_usd":0.0042,"usage":{"input_tokens":10,"output_tokens":3,"cache_read_input_tokens":99},"duration_ms":12,"num_turns":1}'
            """.trimIndent(),
        )
        val out = ClaudeOnce.run("随便问问", executable = exe, timeoutMs = 20_000)
        assertFalse(out.timedOut)
        assertEquals(0, out.exitCode)
        assertEquals("你好呀", out.text)
        assertEquals(0.0042, out.result!!.costUsd, 1e-9)
        assertEquals(3L, out.result!!.outputTokens)
        assertEquals("成功", out.summary())
    }

    @Test
    fun `失败路径：把给人看的原因带回来（退出码非 0 也算拿到结论）`() {
        val exe = fakeClaude(
            """
            echo '{"type":"result","is_error":true,"result":"Not logged in - Please run /login","total_cost_usd":0}'
            exit 1
            """.trimIndent(),
        )
        val out = ClaudeOnce.run("x", executable = exe, timeoutMs = 20_000)
        assertEquals(1, out.exitCode)
        assertTrue(out.result!!.isError)
        assertTrue(out.summary().contains("login"), "摘要该是那句给人看的原因：${out.summary()}")
    }

    @Test
    fun `stderr 写很多也不会死锁（不抽干就会卡在这里）`() {
        // 造 200KB stderr：远超管道缓冲区（64KB 量级）。
        // 如果实现里没有并发抽干，这个用例会挂到超时 —— 那才是它要抓的 bug。
        val exe = fakeClaude(
            """
            i=0
            while [ ${'$'}i -lt 4000 ]; do
              echo "stderr 第 ${'$'}i 行：这是一些足够长的噪音，用来把管道缓冲区写满" 1>&2
              i=${'$'}((i+1))
            done
            echo '{"type":"result","is_error":false,"result":"ok","total_cost_usd":0}'
            """.trimIndent(),
        )
        val out = ClaudeOnce.run("x", executable = exe, timeoutMs = 60_000)
        assertFalse(out.timedOut, "不该超时 —— 超时就说明 stderr 没被并发抽干")
        assertEquals("成功", out.summary())
        assertTrue(out.stderr.isNotBlank(), "stderr 应当被收下来了")
    }

    @Test
    fun `卡住的进程会被超时杀掉，而不是把调用方拖住`() {
        val exe = fakeClaude("sleep 30")
        val t0 = System.currentTimeMillis()
        val out = ClaudeOnce.run("x", executable = exe, timeoutMs = 2_000)
        val spent = System.currentTimeMillis() - t0
        assertTrue(out.timedOut, "应当被判超时")
        assertTrue(spent < 15_000, "不该真的等满 30 秒，实际 ${spent}ms")
        assertTrue(out.summary().contains("超时"))
    }

    @Test
    fun `可执行文件不存在时明确报错，而不是抛`() {
        val out = ClaudeOnce.run("x", executable = "/nonexistent/claude-xyz", timeoutMs = 3_000)
        assertTrue(out.summary().contains("起不来"), out.summary())
    }
}
