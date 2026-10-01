package dev.aircontrol.daemon.agent.claude

import java.io.BufferedReader
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * 用 claude 的**官方一次性接口**问一句、拿结构化结果。
 *
 * ## 为什么是"一次性"（L3 只读那半）
 *
 * `claude -p` 是一问一答：没有工具审批通道，也不需要维护会话进程。
 * Client客户端要"问一句、看回答、知道花了多少"，这就够了；
 * 需要多轮与审批的场景，走 ACP（那是另一条路）。
 *
 * ## 三个必须做对的地方
 *
 * 1. **stderr 必须并发抽干**。只读 stdout、等进程结束再读 stderr 会**死锁** ——
 *    子进程写满 stderr 的管道缓冲区就停住，而我们还在等它结束。这是最经典的那个坑。
 * 2. **必须有超时**：模型卡住时不能把 daemon 也拖住。超时后**杀掉进程**。
 * 3. **退出码不是唯一判据**：实测没登录时进程退出码非 0，而 `result` 事件里
 *    带着给**人看**的原因（`Not logged in · Please run /login`）——
 *    后者比退出码有用得多，所以两个都要带回来。
 */
object ClaudeOnce {

    /** 默认超时：一次问答给 2 分钟（模型慢，但不该无限等）。 */
    const val DEFAULT_TIMEOUT_MS: Long = 120_000L

    /**
     * 一次问答的结果。
     *
     * @param text 模型回答的文本（出错时为空）
     * @param result 那一轮的结论事件；**没拿到就是 null**（进程被杀、输出被截断等）
     * @param stderr 子进程的 stderr（排障用；失败时往往有线索）
     * @param exitCode 退出码；[timedOut] 时为 -1
     * @param timedOut 是不是超时被杀
     */
    data class Outcome(
        val text: String,
        val result: ClaudeEvent.Result?,
        val stderr: String,
        val exitCode: Int,
        val timedOut: Boolean,
    ) {
        /** 给人看的一句话：成功说结果，失败说原因。 */
        fun summary(): String = when {
            timedOut -> "超时（${DEFAULT_TIMEOUT_MS / 1000} 秒没结束）"
            result == null -> "没拿到结论事件（退出码 $exitCode）" +
                if (stderr.isNotBlank()) "；stderr：${stderr.take(200)}" else ""
            result.isError -> result.text.ifBlank { "失败（退出码 $exitCode）" }
            else -> "成功"
        }
    }

    /**
     * 跑一次。
     *
     * @param executable 可执行文件名或路径（测试里传假脚本）
     */
    fun run(
        prompt: String,
        executable: String = "claude",
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): Outcome {
        val process = try {
            ProcessBuilder(
                executable,
                "-p", prompt,
                "--output-format", "stream-json",
                "--verbose",
            ).start()
        } catch (e: Exception) {
            return Outcome("", null, "起不来：${e.message}", -1, false)
        }

        // ① stderr 并发抽干（不这么做会死锁，见类注释）
        val errBuf = StringBuilder()
        val errThread = thread(isDaemon = true, name = "claude-stderr") {
            runCatching {
                process.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { if (errBuf.length < 8_192) errBuf.appendLine(it) }
                }
            }
        }

        // ② stdout 也**并发**读。⚠️ 踩过：原来是在主线程上先把 stdout 读到 EOF，
        //    再去 waitFor 判超时 —— 而"卡住的模型"stdout 一直开着，**读就永远不返回**，
        //    于是超时形同虚设（`sleep 30` 的用例就是这么抓出来的）。
        //    正确形状：读在别的线程上，主线程只负责等超时。
        val assistant = StringBuilder()
        val resultRef = java.util.concurrent.atomic.AtomicReference<ClaudeEvent.Result?>(null)
        val outThread = thread(isDaemon = true, name = "claude-stdout") {
            runCatching {
                process.inputStream.bufferedReader(Charsets.UTF_8).use { r: BufferedReader ->
                    r.lineSequence().forEach { line ->
                        when (val e = parseClaudeEvent(line)) {
                            is ClaudeEvent.Assistant -> assistant.append(e.text)
                            is ClaudeEvent.Result -> resultRef.set(e)
                            ClaudeEvent.Ignored -> Unit
                        }
                    }
                }
            }
        }

        // ③ 超时保护（在**主线程**上等，所以它真的能生效）
        val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) {
            // 杀掉之后读线程会因流关闭而返回；再 join 一下把缓冲区里已经读到的收干净
            process.destroyForcibly()
            process.waitFor(5, TimeUnit.SECONDS)
        }
        outThread.join(1_000)
        errThread.join(1_000)

        return Outcome(
            text = assistant.toString(),
            result = resultRef.get(),
            stderr = errBuf.toString().trim(),
            exitCode = if (finished) process.exitValue() else -1,
            timedOut = !finished,
        )
    }
}
