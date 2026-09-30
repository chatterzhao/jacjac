package dev.aircontrol.daemon.agent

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
 * （实证见 `docs/structured-agent.md` §4）。差别只在信封字段和方法语义，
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

    /**
     * 把 stderr 收下来 —— **不然它就是个黑洞** ✗✓。
     *
     * 为什么值得有（2026-09-24 真机踩到 ✓）：在手机上打开 Gemini 的结构化会话时，
     * Server服务端只打了"打开 -> gemini"就**再没有任何输出** ✗（既不报状态也不报错 ✓），
     * 我盯着日志看了半天也判断不出"是在慢慢启动、还是已经死了" ✗。
     * 而 gemini 真正想说的话（"要登录" / "NODE_OPTIONS 不对" / 段错误）全在 **stderr** 上 ✓ ——
     * 它早就被读成一个通道了 ✓，但**没有任何人消费** ✗。
     *
     * 现在：① 每行都带标签打进Server服务端日志 ✓（限流，见 [LOG_LIMIT] ✓）；
     * ② 留**最后几行**在 [tail] 里 ✓ → 握手失败时把它拼进错误信息 ✓✓，
     * 用户看到的就是"agent 自己说的原因" ✓，而不是干巴巴一句"启动失败" ✗。
     */
    class StderrTail(private val limit: Int = 20) {
        private val recent = ArrayDeque<String>()
        private var logged = 0

        /** 记一行。返回 true 表示**已经打过前若干行**、这行不再重复打日志 ✓（防刷屏 ✓）。 */
        fun add(line: String): Boolean {
            recent.addLast(line)
            while (recent.size > limit) recent.removeFirst()
            logged++
            return logged <= LOG_LIMIT
        }

        /** 最后几行（给错误信息用 ✓）。一行都没有就返回空串 ✓。 */
        fun tail(): String = recent.joinToString("\n")

        fun isEmpty(): Boolean = recent.isEmpty()

        companion object {
            /** 最多往日志里打多少行 ✓ —— 有些 CLI 在 stderr 上很吵 ✗。 */
            const val LOG_LIMIT: Int = 20
        }
    }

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
            // ⚠️⚠️ **Windows 上要先把"垫片"包进解释器** ✗✓（2026-09-26 修 ✓，真机踩到 ✓）：
            // Scoop / npm 装的 CLI 全是 `.cmd` + `.ps1` 垫片 ✓（`codex.cmd` ✓、`opencode.ps1` ✓ …）——
            // 而这两种 `ProcessBuilder` **都起不来** ✗（抛"不是有效的 Win32 应用程序" ✓）。
            // 真机表现：手机上点「Codex」→ Server服务端只打一句"打开 -> codex" ✓ → **然后什么都没有** ✗
            //（会话清单一直空着 ✓ —— 我就是追这个空清单追出来的 ✓）。
            // 见 [CommandLookup.toSpawnCommand] ✓。
            // ⚠️⚠️ **两步都要做，少一步都不行** ✗✓（2026-09-27 补齐 ✓，真机踩到 ✓）：
            //
            // ① **先把裸名字解析成真路径** ✓✓ —— 这一步原来**漏了** ✗：
            //    `AgentCatalog` 里写的是 `command = "codex"` ✓（裸名字 ✓），
            //    于是 `toSpawnCommand("codex", …)` 看到的**根本不是一个 `.cmd` 文件** ✓
            //    → 判定"不是垫片" ✓ → 原样交给 `ProcessBuilder` ✗ → 起不来 ✓。
            //    真机证据（诊断打出来的那一行 ✓）：`[agent] 起进程：codex app-server` ✗
            //    —— 还是裸名字 ✓，解释器那层**压根没生效** ✓。
            // ② 再**按后缀包解释器** ✓（`.cmd`/`.bat` → `cmd /c` ✓、`.ps1` → `powershell -File` ✓）。
            //
            // 顺序不能反 ✗：先包解释器的话，它拿到的是裸名字 ✓，永远判不出"这是垫片" ✓。
            val head = command.firstOrNull()
            // ⚠️⚠️ **必须扫【扩展后的】PATH** ✗✓（2026-09-27 修 ✓）—— 这是那个
            // "起了进程却不回话"的真根因 ✓：
            //
            // Server服务端被 launchd / ssh / 计划任务拉起时，`PATH` 里**没有用户级安装目录**
            // （`~/.opencode/bin` / `~/.local/bin` / `~/.bun/bin` / nvm 那些 ✓）。
            // 于是 `find("opencode")` **返回 null** ⇒ 兜底成**裸名字** ✗ ⇒
            // `ProcessBuilder(["opencode", "acp"])` ⇒ `start()` 抛
            // `IOException: Cannot run program "opencode": No such file or directory` ✗
            // ⇒ 而异常**冒到上层**，日志里只剩前一句"起进程" ✓，
            // **表现就是"点了没反应、进程表里也看不到"** ✗。
            //
            // 实测（复现Server服务端的环境 ✓）：
            //   env -i PATH=<窄 PATH> sh -c 'opencode acp'  ⇒  command not found，退出码 127
            // 而 `opencode` 是**原生二进制**（Mach-O arm64 ✓），装在 `~/.opencode/bin` ✓。
            //
            // 判据：`whichSucceeds`（§92 已修 ✓）和这里**必须用同一份 PATH** ✗✓ ——
            // 否则会出现"列表里列得出来、点下去起不来"这种自相矛盾 ✗。
            val lookupPath = dev.aircontrol.daemon.CommandLookup.augmentedPath()
            val resolved = head?.let { dev.aircontrol.daemon.CommandLookup.find(it, path = lookupPath) ?: it }
            val shaped = if (head == null || resolved == null) {
                command
            } else {
                dev.aircontrol.daemon.CommandLookup.toSpawnCommand(resolved, command.drop(1))
            }
            val builder = ProcessBuilder(shaped).redirectErrorStream(false)
            workDir?.let { builder.directory(it) }
            // ⚠️⚠️ **子进程也要看到用户级安装目录** ✗✓（2026-09-27 修 ✓）——
            // 这是 §103 那个 bug 的**另一半** ✗：
            //
            // §103 修的是"**我们**找不到 CLI"（用 `augmentedPath()` 去查 ✓）；
            // 而**子进程继承的 `PATH` 还是Server服务端自己那份（窄的）** ✗ ⇒
            // 我们**找得到** `qwen` ✓，**而 `qwen` 自己找不到 `node`** ✗。
            //
            // 实测（真机日志 ✓）：
            //   [agent] 起进程：/Users/zhaoyu/.nvm/versions/node/v22.19.0/bin/qwen --experimental-acp
            //   [agent] 进程已起：pid=92186 alive=true
            //   [agent qwen] env: node: No such file or directory      ← ⭐ 它找不到 node
            //
            // ⇒ **同一类问题，只修了一半** ✗✓。这里把那份扩展过的 `PATH`
            // **显式设给子进程** ✓ —— 不和用户自己的环境混（用户的 shell 里那份不受影响 ✓）。
            builder.environment()["PATH"] = dev.aircontrol.daemon.CommandLookup.augmentedPath()
            // ⚠️ 这一行要在【设 PATH 之后】✓ —— 调用方给的 `env` 优先级更高 ✓（显式覆盖 ✓）。
            builder.environment().putAll(env)

            // ⚠️ **把"最终起的到底是什么"打出来** ✓✓（2026-09-27 加 ✓）——
            // 就是为了这种局面：CLI 起得来 ✓（进程表里看得到 node ✓）却**不回话** ✗，
            // 而日志里没有任何线索 ✗。第一件要知道的事就是"我们到底起了谁" ✓
            //（`.cmd` 垫片？`.ps1` 垫片？路径对不对？✓）。
            println("[agent] 起进程：${shaped.joinToString(" ")}${workDir?.let { "（cwd=$it）" } ?: ""}")

            val process = builder.start()
            println("[agent] 进程已起：pid=${process.pid()} alive=${process.isAlive}")
            val out = process.outputStream.bufferedWriter(Charsets.UTF_8)
            val incoming = Channel<AgentOutput>(Channel.UNLIMITED)
            val errors = Channel<String>(Channel.UNLIMITED)

            // stdout → JSON 流
            thread(isDaemon = true, name = "line-json-out") {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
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
                process.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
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
