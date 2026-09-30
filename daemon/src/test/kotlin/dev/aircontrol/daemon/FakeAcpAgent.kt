package dev.aircontrol.daemon

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File

/**
 * **假的 ACP agent**：一个只会说 ACP（协议版本 1）的子进程。
 *
 * ## 它替真 CLI 干什么
 *
 * 真 CLI（gemini / codex / 那几十个 ACP agent）能证明"协议能通"，
 * 但**不能**可靠地覆盖边界：它是否登录、版本会不会变、会不会真触发审批、
 * 会给出**哪几种**审批选项 —— 全不由我们控制。
 *
 * 而这些边界恰好是**我们这端最容易错**的地方。所以断言全打在这个假 agent 上，
 * 真 CLI 只做冒烟（见 `AgentProcessTest` 里那条 `AIRCONTROL_LIVE_AGENT=1` 的）。
 *
 * ## 它演的是**完整一轮**，不是单个方法
 *
 * `initialize` → `session/new` → `session/prompt` → 一串 `session/update`
 * → **`session/request_permission`（它反过来问我们）** → 拿到答复 → `stopReason`。
 *
 * 最后那步是关键：它把**收到的答复原样落盘**（[_PERMISSION_FILE]），
 * 于是测试能断言"我们的决定真的回到了Client客户端"，而不是只验了"我们这边走完了"。
 *
 * ## 环境变量
 *
 * | 变量 | 作用 |
 * |---|---|
 * | `FAKE_ACP_PERMISSION_FILE` | 收到的审批答复写这里（不设就不落盘） |
 * | `FAKE_ACP_OPTION_KINDS` | 它提供哪些审批选项，默认 `allow_once,reject_once` |
 * | `FAKE_ACP_ASK` | `0` = 这一轮不问审批（验"没有审批也该正常跑完"） |
 * | `FAKE_ACP_INIT_FILE` | 收到的 `initialize` 参数写这里（验我们的能力面） |
 * | `FAKE_ACP_BAD_UPDATE` | `1` = 先推一条**畸形** `session/update`（验脏数据打不垮管道） |
 * | `FAKE_ACP_CWD_FILE` | 自己的进程工作目录写这里 |
 * | `FAKE_ACP_AUTH_REQUIRED` | `1` = `session/new` 回 `-32000`（验"未登录"这条路） |
 * | `FAKE_ACP_PROMPT_FILE` | **每一轮收到的东西**写这里（正文长度 + 每个块的类型/mime/base64 长度）|
 * | `FAKE_ACP_NO_IMAGE` | `1` = 报 `promptCapabilities.image = false`（验"不支持图片时明确回绝"）|
 *
 * 跑法（由测试起子进程）：`java -cp <classpath> dev.aircontrol.daemon.FakeAcpAgentKt`
 */
object FakeAcpAgent {

    /** 假 agent 给的 session id，测试直接断言它。 */
    const val SESSION_ID = "sess-fake-1"

    /** 假 agent 问审批时用的请求 id —— 也是它用来认出"这是我的答复"的凭据。 */
    const val PERMISSION_REQUEST_ID = 7001

    /** 每个 `session/prompt` 推几条 `agent_message_chunk`。 */
    private const val CHUNKS_PER_TURN = 3

    /**
     * 一轮**正常**跑完会推出多少条 `session/update`。
     *
     * 3 条正文 + 1 条思考 + 1 条工具调用 + 1 条工具更新 + 1 条用量 + 1 条命令表
 * + 1 份计划 = 9。
     * 测试断言这个数字，形状变了就要显式改这里 —— 免得"少了一条"没人发现。
     */
    const val UPDATES_PER_TURN = 9

    /**
     * 一轮在**转录里**该留下几条。
     *
     * = [UPDATES_PER_TURN] **减 1**：`tool_call` 与它的 `tool_call_update`
     * 是**同一张卡片**，要就地更新而不是追加 ——
     * 所以"转录条数"本身就证明了合并发生了（而不是重复刷出两张卡）。
     *
     * ⚠️ **注意区分"缓冲区"和"渲染"**：`plan` / `usage_update` /
     * `available_commands_update` 都在**缓冲区**里（所以计数包含它们），
     * 只是**渲染时**按 kind 过滤掉（它们是会话级状态，由状态条与清单负责）。
     * 我第一版把这两件事搞混了，把常量写成 -2，于是断言等不到。
     */
    const val TRANSCRIPT_ENTRIES_PER_TURN = UPDATES_PER_TURN - 1

    private val _PERMISSION_FILE = "FAKE_ACP_PERMISSION_FILE"
    private val _OPTION_KINDS = "FAKE_ACP_OPTION_KINDS"
    private val _ASK = "FAKE_ACP_ASK"

    /** 收到的 `initialize` 参数写这里 —— 用来验**我们声明了多小的能力面**。 */
    private val _INIT_FILE = "FAKE_ACP_INIT_FILE"

    /** 自己的进程工作目录写这里 —— 验"agent 真的在被指定的目录里干活"。 */
    private val _CWD_FILE = "FAKE_ACP_CWD_FILE"

    /**
     * **它自己收到了什么**写这里 ✓✓。
     *
     * 为什么值得有：`handleAcpPrompt` 那条路要验的是"图**真的到了 agent 手里**" ✓ ——
     * 只看我们这边"发出去了"是不够的 ✗（那正是这个项目反复吃亏的地方 ✓）。
     * 所以让它**自己**把收到的块写下来 ✓，测试去读它的账 ✓（"让Client客户端自己报告" ✓）。
     *
     * 格式：一行一个块 ✓ —— `text:<正文长度>` / `image:<mimeType>:<base64 长度>` ✓
     *（长度而不是内容 ✓：断言看得懂 ✓，日志也不会被几 MB 的 base64 淹掉 ✗）。
     */
    private val _PROMPT_FILE = "FAKE_ACP_PROMPT_FILE"

    fun run() {
        val json = Json { ignoreUnknownKeys = true }
        val reader = System.`in`.bufferedReader()
        // ⚠️ **显式 UTF-8** ✓✓（2026-09-25）：默认跟 `stdout.encoding`（= locale ✓）走 ✗ ——
        // 在 `LC_ALL=C` 或中文 Windows（GBK）这类环境下，中文会被写成 `?` ✗✓，
        // 于是测试红得莫名其妙 ✓（实测过 ✓：外面不设 LC_ALL 就绿 ✓）。
        val out = java.io.PrintStream(System.out, true, "UTF-8")

        val optionKinds = System.getenv(_OPTION_KINDS)
            .orEmpty()
            .takeIf { it.isNotBlank() }
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?: listOf("allow_once", "reject_once")
        val ask = System.getenv(_ASK) != "0"
        val permissionFile = System.getenv(_PERMISSION_FILE)?.takeIf { it.isNotBlank() }
        val initFile = System.getenv(_INIT_FILE)?.takeIf { it.isNotBlank() }
        val badUpdate = System.getenv("FAKE_ACP_BAD_UPDATE") == "1"
        val cwdFile = System.getenv(_CWD_FILE)?.takeIf { it.isNotBlank() }
        val authRequired = System.getenv("FAKE_ACP_AUTH_REQUIRED") == "1"
        val promptFile = System.getenv(_PROMPT_FILE)?.takeIf { it.isNotBlank() }
        val noImage = System.getenv("FAKE_ACP_NO_IMAGE") == "1"
        // 进程**真的**在哪个目录里跑 —— 只把 cwd 报给 `session/new` 是不够的
        cwdFile?.let {
            runCatching { File(it).writeText(File(".").absoluteFile.canonicalPath) }
        }

        /** 正在跑的那一轮 `session/prompt` 的 id；等审批答复回来后才回它。 */
        var pendingPromptId: JsonElement? = null

        fun emit(element: JsonElement) {
            out.println(json.encodeToString(JsonElement.serializer(), element))
            out.flush()
        }

        fun reply(id: JsonElement, result: JsonElement) {
            emit(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("result", result)
                },
            )
        }

        /** 推一条 `session/update` 通知（有 method、没 id）。 */
        fun update(kind: String, block: JsonObjectBuilder.() -> Unit) {
            emit(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", "session/update")
                    putJsonObject("params") {
                        put("sessionId", SESSION_ID)
                        putJsonObject("update") {
                            put("sessionUpdate", kind)
                            block()
                        }
                    }
                },
            )
        }

        /**
         * 这一轮跑完 —— 回 `session/prompt` 的响应。
         *
         * `usage` **不是官方 PromptResponse 的字段**（官方只有 `stopReason`），
         * 但实测 opencode 会额外带上它。这里照抄那个形状，于是"机会性解析"
         * 这条（有就显示、没有就不显示）是真的被覆盖到的。
         */
        fun finishTurn(stopReason: String) {
            pendingPromptId?.let { turnId ->
                reply(
                    turnId,
                    buildJsonObject {
                        put("stopReason", stopReason)
                        putJsonObject("usage") {
                            put("inputTokens", 15431)
                            put("outputTokens", 40)
                            put("totalTokens", 17263)
                            put("cachedReadTokens", 1792)
                        }
                    },
                )
            }
            pendingPromptId = null
        }

        while (true) {
            val line = reader.readLine() ?: break
            if (line.isBlank()) continue
            val obj = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
            val id = obj["id"]
            val method = obj["method"]?.jsonPrimitive?.contentOrNull

            when {
                // ── ① 它回我们的请求（响应：有 id、没 method）────────────────
                //
                // 这里只可能是**我们那条审批请求的答复**。落盘作证。
                method == null && id != null -> {
                    val answer = obj["result"]?.toString()
                        ?: obj["error"]?.toString().orEmpty()
                    permissionFile?.let { runCatching { File(it).writeText(answer) } }
                    // 答复到手，这一轮才算完
                    finishTurn("end_turn")
                }

                // ── ② 握手：能力协商 ────────────────────────────────────────
                method == "initialize" -> if (id != null) {
                    // 把我们**声明出去的能力面**落盘：给 false 才是我们想要的
                    // （接受了等于让 agent 通过我们读宿主文件）
                    initFile?.let {
                        runCatching {
                            File(it).writeText(obj["params"]?.toString().orEmpty())
                        }
                    }
                    reply(
                        id,
                        buildJsonObject {
                            put("protocolVersion", 1)
                            // 认证方式：显式声明有认证 —— UI 要按**它报的**来
                            put(
                                "authMethods",
                                buildJsonArray {
                                    // 缺 type ⇒ 官方规定按 `agent` 处理：走 authenticate
                                    add(
                                        buildJsonObject {
                                            put("id", "fake-login")
                                            put("name", "Sign in")
                                        },
                                    )
                                    // 显式 terminal ⇒ **禁止**传给 authenticate，
                                    // Client客户端要另起交互式进程（我们这边是开 tmux 窗口）
                                    add(
                                        buildJsonObject {
                                            put("id", "fake-terminal-login")
                                            put("name", "Sign in via terminal")
                                            put("type", "terminal")
                                            put("args", buildJsonArray { add("--login") })
                                        },
                                    )
                                },
                            )
                            putJsonObject("agentCapabilities") {
                                put("loadSession", false)
                                putJsonObject("promptCapabilities") {
                                    // image=true / audio=false —— 故意**不等于**全 true，
                                    // 这样测试能抓到"照协议支持来"而不是"照它报的来"的错
                                    put("image", !noImage)
                                    put("audio", false)
                                    put("embeddedContext", true)
                                }
                            }
                        },
                    )
                }

                // ── ③ 开会话：`mcpServers` 是必填 ───────────────────────────
                method == "session/new" -> if (id != null) {
                    if (authRequired) {
                        // 官方 ErrorCode -32000 = Authentication required。
                        // 实测 gemini 未登录时回的就是它。
                        emit(
                            buildJsonObject {
                                put("jsonrpc", "2.0")
                                put("id", id)
                                putJsonObject("error") {
                                    put("code", -32000)
                                    put("message", "Authentication required")
                                }
                            },
                        )
                    } else {
                        reply(id, buildJsonObject { put("sessionId", SESSION_ID) })
                    }
                }

                // ── ④ 跑一轮 ────────────────────────────────────────────────
                method == "session/prompt" -> if (id != null) {
                    pendingPromptId = id
                    // **把收到的记下来** ✓（见 _PROMPT_FILE 的注释 ✓）—— 一行一个块 ✓
                    promptFile?.let { file ->
                        runCatching {
                            val blocks = obj["params"]?.jsonObject?.get("prompt")?.jsonArray.orEmpty()
                            val lines = blocks.map { b ->
                                val o = b.jsonObject
                                if (o["type"]?.jsonPrimitive?.contentOrNull == "image") {
                                    "image:" + (o["mimeType"]?.jsonPrimitive?.contentOrNull ?: "?") +
                                        ":" + (o["data"]?.jsonPrimitive?.contentOrNull?.length ?: 0)
                                } else {
                                    "text:" + (o["text"]?.jsonPrimitive?.contentOrNull?.length ?: 0)
                                }
                            }
                            File(file).writeText(lines.joinToString("\n") + "\n")
                        }
                    }
                    if (badUpdate) {
                        // 一条**畸形**通知：`params` 不是对象（是个字符串）。
                        // 真 CLI 混进脏数据是现实；它不能把我们的 transcript 打死。
                        emit(
                            buildJsonObject {
                                put("jsonrpc", "2.0")
                                put("method", "session/update")
                                put("params", JsonPrimitive("这不是个对象"))
                            },
                        )
                    }
                    repeat(CHUNKS_PER_TURN) { i ->
                        update("agent_message_chunk") {
                            putJsonObject("content") {
                                put("type", "text")
                                put("text", "块 $i")
                            }
                        }
                    }
                    // 思考块：界面上要跟回答**分开**渲染，不能混成一段
                    update("agent_thought_chunk") {
                        putJsonObject("content") {
                            put("type", "text")
                            put("text", "我在想…")
                        }
                    }
                    // 工具调用：标题要能显示给人看。先"跑着呢"…
                    update("tool_call") {
                        put("toolCallId", "tc-1")
                        put("title", "rm -rf /tmp/whatever")
                        put("kind", "execute")
                        put("status", "in_progress")
                    }
                    // …再"跑完了"。同一张卡片**就地更新**，不能变成两张 ——
                    // 注意更新报文**故意不带 title**（真 agent 也常这样），
                    // 于是"覆盖掉标题"这个错会被抓出来。
                    update("tool_call_update") {
                        put("toolCallId", "tc-1")
                        put("status", "completed")
                    }
                    // 用量：官方 schema 里 used/size 必填、cost 可选。
                    // 形状照实测的 opencode 抄（含 cost），这样成本解析才被测到。
                    update("usage_update") {
                        put("used", 17223)
                        put("size", 200000)
                        putJsonObject("cost") {
                            put("amount", 0.0125)
                            put("currency", "USD")
                        }
                    }
                    // 计划：会话级状态，推的是**全量快照**，三种状态各一个条目
                    update("plan") {
                        put(
                            "entries",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("content", "读一下 README")
                                        put("priority", "high")
                                        put("status", "completed")
                                    },
                                )
                                add(
                                    buildJsonObject {
                                        put("content", "改代码")
                                        put("priority", "medium")
                                        put("status", "in_progress")
                                    },
                                )
                                add(
                                    buildJsonObject {
                                        put("content", "跑测试")
                                        put("priority", "low")
                                        put("status", "pending")
                                    },
                                )
                            },
                        )
                    }
                    // 斜杠命令表：Client客户端拿它做命令面板
                    update("available_commands_update") {
                        put(
                            "availableCommands",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("name", "review")
                                        put("description", "审查当前改动")
                                    },
                                )
                            },
                        )
                    }

                    if (!ask) {
                        finishTurn("end_turn")
                    } else {
                        // ── ⑤ **它反过来问我们**（审批的载体）───────────────
                        emit(
                            buildJsonObject {
                                put("jsonrpc", "2.0")
                                put("id", PERMISSION_REQUEST_ID)
                                put("method", "session/request_permission")
                                putJsonObject("params") {
                                    put("sessionId", SESSION_ID)
                                    putJsonObject("toolCall") {
                                        put("toolCallId", "tc-1")
                                        put("title", "删除临时目录")
                                        put("kind", "execute")
                                        put("rawInput", "rm -rf /tmp/whatever")
                                    }
                                    put(
                                        "options",
                                        buildJsonArray {
                                            optionKinds.forEachIndexed { i, kind ->
                                                add(
                                                    buildJsonObject {
                                                        put("optionId", "opt-$i-$kind")
                                                        put("name", nameOf(kind))
                                                        put("kind", kind)
                                                    },
                                                )
                                            }
                                        },
                                    )
                                }
                            },
                        )
                    }
                }

                // ── ⑥ 取消：通知，不用回 ────────────────────────────────────
                method == "session/cancel" -> {
                    finishTurn("cancelled")
                }
            }
        }
    }

    /**
     * 子进程入口。
     *
     * 刻意**不做成顶层 `fun main()`** —— 同包的 `FakeAgent.kt` 已经有一个，
     * 两个同名顶层函数在同一包里容易撞。挂在 object 上当静态方法，
     * `java -cp <cp> dev.aircontrol.daemon.FakeAcpAgent` 就能起。
     */
    @JvmStatic
    fun main(args: Array<String>) = run()

    /** 给选项一个像人话的名字 —— 界面上显示的是它，不是 kind。 */
    private fun nameOf(kind: String): String = when (kind) {
        "allow_once" -> "仅允许这一次"
        "allow_always" -> "以后都允许"
        "reject_once" -> "仅拒绝这一次"
        "reject_always" -> "以后都拒绝"
        else -> kind
    }
}
