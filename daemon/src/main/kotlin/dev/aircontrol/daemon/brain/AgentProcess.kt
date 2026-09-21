package dev.aircontrol.daemon.brain

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.BufferedWriter
import java.io.Closeable
import java.io.OutputStreamWriter
import kotlin.concurrent.thread

/**
 * **通用传输层**：起一个子进程，和它做「行分隔 JSON」的双向通信。
 *
 * ## 它不认识任何协议
 *
 * 这里是整条"通用"主张的地基 —— 它只知道三件事：
 *
 * 1. 起一个进程，拿它的 stdin / stdout / stderr；
 * 2. **每行一个 JSON 对象**（NDJSON）；
 * 3. 关掉它。
 *
 * ACP、codex `app-server`、claude `stream-json` —— 三者的**共同形状**就是这三件事
 * （实证见 `docs/structured-brain.md` §4）。差别只在信封字段和方法语义，
 * 那些是**适配器**的事，不该渗到这里来。
 *
 * ## 为什么读用阻塞线程 + Channel，而不是直接读流
 *
 * `Process.inputStream` 的读会阻塞。用 `Dispatchers.IO` 也行，但这里更简单：
 * 一条常驻线程抽干 stdout，扔进无界 Channel，上层用协程消费。
 * **无界**是有意的 —— 背压是上层的事（事件流可以丢旧留新），
 * 卡在读线程里会让整个子进程僵住。
 */
class AgentProcess private constructor(
    private val process: Process,
    private val writer: BufferedWriter,
    private val incoming: Channel<AgentOutput>,
    private val errorLines: Channel<String>,
) : Closeable {

    /** 子进程吐出来的 JSON 对象流（按行）。 */
    val messages: ReceiveChannel<AgentOutput> get() = incoming

    /** 子进程的 stderr（按行）。**不作为协议内容**，只用于排障与报错。 */
    val stderr: ReceiveChannel<String> get() = errorLines

    /** 发一个 JSON 对象（自动补换行并 flush）。 */
    @Synchronized
    fun send(message: JsonElement) {
        writer.write(json.encodeToString(JsonElement.serializer(), message))
        writer.write("\n")
        writer.flush()
    }

    /** 子进程还活着吗。 */
    val alive: Boolean get() = process.isAlive

    /**
     * 关掉。**先关 stdin 给它一个体面的机会**，再等一小会儿，最后才杀。
     *
     * 为什么不能直接杀：实测 `gemini --experimental-acp` 在 stdout 是管道时
     * **会缓冲输出**，直接 SIGTERM 会把最后那段丢掉（我第一次抓取就是这么
     * 抓了个空的）。关 stdin 让它自己收尾，才是对的顺序。
     */
    override fun close() {
        runCatching { writer.close() }
        runCatching {
            if (!process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) process.destroy()
        }
        runCatching {
            if (!process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
        }
        incoming.close()
        errorLines.close()
    }

    companion object {
        /**
         * **宽容**的 JSON 解析：不认识的字段忽略掉。
         *
         * 必须宽容 —— 实测 codex 的通知里带 `emittedAtMs` 这类私有字段，
         * 严格解析会在无关紧要的地方炸。
         */
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /**
         * 起一个进程并接上管道。
         *
         * @param command 可执行文件 + 参数（**逐参数给，不经过 shell** —— 这样
         *   路径里的空格、引号都不用我们操心，也不会被 shell 解释）
         * @param env 追加/覆盖的环境变量。**这是把配置注入子进程的正道** ——
         *   注意：走这条路时 CLI **不是通过交互式 shell 起的**，所以
         *   `.zshrc` 里的别名不生效，配置只能靠环境变量或命令行参数。
         */
        fun start(
            command: List<String>,
            workDir: java.io.File? = null,
            env: Map<String, String> = emptyMap(),
        ): AgentProcess {
            val builder = ProcessBuilder(command).redirectErrorStream(false)
            workDir?.let { builder.directory(it) }
            builder.environment().putAll(env)

            val process = builder.start()
            val out = process.outputStream.bufferedWriter()
            val incoming = Channel<AgentOutput>(Channel.UNLIMITED)
            val errors = Channel<String>(Channel.UNLIMITED)

            // stdout → JSON 流
            thread(isDaemon = true, name = "line-json-out") {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (line.isBlank()) return@forEach
                        val parsed = runCatching { json.parseToJsonElement(line) }.getOrNull()
                        // 解析不了的行**不丢也不炸** —— 有些 CLI 会往 stdout 混日志。
                        // 包装成一个可识别的对象，让上层自己决定怎么处理。
                        incoming.trySend(if (parsed != null) AgentOutput.Json(parsed) else AgentOutput.NonJson(line))
                    }
                }
                incoming.close()
            }

            // stderr → 文本流
            thread(isDaemon = true, name = "line-json-err") {
                process.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { if (it.isNotBlank()) errors.trySend(it) }
                }
                errors.close()
            }

            return AgentProcess(process, out, incoming, errors)
        }
    }
}

/**
 * 子进程 stdout 上的一行。
 *
 * ## 为什么是密封类型而不是 `JsonElement?`
 *
 * 因为**有些 CLI 会往 stdout 混进非协议内容**（横幅、警告、npm 的提示）。
 * 那些行既不能抛错（通道没坏）、也不能静默丢（排障时要看得到）。
 * 用 [NonJson] 显式表达"这行不是协议报文"，上层记日志即可。
 */
sealed interface AgentOutput {
    /** 一行合法 JSON。 */
    data class Json(val value: JsonElement) : AgentOutput

    /** 一行不是 JSON —— 不丢，留给排障。 */
    data class NonJson(val line: String) : AgentOutput
}
