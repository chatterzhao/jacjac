package dev.aircontrol.daemon

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File

/**
 * **假的 codex `app-server`**：报文形状全部照**真跑一次抓到的**写（见 `CodexLiveTest`），
 * 包括几处最容易写错的地方：
 *
 * 1. **它不发 `jsonrpc` 字段** —— 真 codex 就是这样（`structured-agents.md` §8.4 第 1 条）。
 *    假 agent 要是"太规矩"地补上，就测不出核心的宽容度了 ✗。
 * 2. `thread/start` 的 threadId 在 **`result.thread.id`**（不是 `result.threadId`）。
 * 3. `sandbox` 是**字符串**，写成对象会被真 codex 顶回来。
 * 4. 审批是**Server服务端发起的请求**（有 `id`，要回同 id 的响应），
 *    method 是 `item/commandExecution/requestApproval`。
 *
 * ## 它把"收到的决定"落盘
 *
 * 只验"我们这边走完了"是不够的 —— 那可能只是没抛异常 ✗。所以它拿到答复后
 * 把 `decision` 原样写进 `FAKE_CODEX_DECISION_FILE`，测试再去读文件：
 * **断言的是"我们的决定真的回到了Client客户端"**。
 *
 * 环境变量：
 * | 变量 | 作用 |
 * |---|---|
 * | `-Dfake.codex.decisionFile=<路径>` | 把收到的 `decision` 写到这里 |
 * | `FAKE_CODEX_ASK` | `0` = 不问审批（用来测"没有审批时也能正常收尾"） |
 */
object FakeCodexAgent {

    @JvmStatic
    fun main(args: Array<String>) {
        val json = Json { ignoreUnknownKeys = true }
        val reader = System.`in`.bufferedReader()
        val out = System.out

        // 用**系统属性**而不是环境变量：假 agent 是另一个 JVM，命令行里 `-D` 传最稳
        val decisionFile = (System.getProperty("fake.codex.decisionFile")
            ?: System.getenv("FAKE_CODEX_DECISION_FILE"))?.takeIf { it.isNotBlank() }
        val ask = System.getenv("FAKE_CODEX_ASK") != "0"

        var threadId = "thread-fake-1"
        var turnId = "turn-fake-1"
        var pendingApprovalId: JsonElement? = null

        fun emit(element: JsonElement) {
            out.println(json.encodeToString(JsonElement.serializer(), element))
            out.flush()
        }

        /** ⚠️ **不带 `jsonrpc`** —— 真 codex 就是这样发的。 */
        fun reply(id: JsonElement, result: JsonElement) {
            emit(buildJsonObject { put("id", id); put("result", result) })
        }

        fun notify(method: String, params: JsonElement) {
            emit(buildJsonObject { put("method", method); put("params", params) })
        }

        while (true) {
            val line = reader.readLine() ?: break
            if (line.isBlank()) continue
            val msg = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
            val id = msg["id"]
            val method = msg["method"]?.jsonPrimitive?.content

            // ⚠️ **响应要在这里先认出来**：审批答复就是"有 id、没有 method"的那种。
            // 原来我写成"先取 method，取不到就 continue" —— 于是**所有响应都被跳过了** ✗，
            // 表现是"审批答复石沉大海"（Client客户端一直等），而两边日志都干干净净。
            if (method == null) {
                if (id != null && id.toString() == pendingApprovalId.toString() && msg["result"] != null) {
                    val decision = msg["result"]!!.jsonObject["decision"]?.jsonPrimitive?.content.orEmpty()
                    decisionFile?.let { runCatching { File(it).writeText(decision) } }
                    notify(
                        "item/commandExecution/outputDelta",
                        buildJsonObject {
                            put("threadId", threadId)
                            put("delta", "decision=$decision")
                        },
                    )
                    notify(
                        "turn/completed",
                        buildJsonObject {
                            put("threadId", threadId)
                            putJsonObject("turn") { put("id", turnId); put("status", "completed") }
                        },
                    )
                    pendingApprovalId = null
                }
                continue
            }

            when (method) {
                "initialize" -> reply(
                    id!!,
                    buildJsonObject {
                        put("userAgent", "aircontrol/0.153.4 (fake) tmux/3.6a")
                        put("codexHome", "/tmp/fake-codex-home")
                        put("platformFamily", "unix")
                        put("platformOs", "macos")
                    },
                )
                "initialized" -> Unit
                // 文件搜索：形状照真机抓的（root + **相对** path + match_type + score）
                "fuzzyFileSearch" -> {
                    val q = msg["params"]?.jsonObject?.get("query")?.jsonPrimitive?.content.orEmpty()
                    val root = msg["params"]?.jsonObject?.get("roots")
                        ?.jsonArray?.firstOrNull()?.jsonPrimitive?.content.orEmpty()
                    reply(
                        id!!,
                        buildJsonObject {
                            putJsonArray("files") {
                                add(
                                    buildJsonObject {
                                        put("root", root)
                                        put("path", "src/CodexSession.kt")
                                        put("match_type", "file")
                                        put("file_name", "CodexSession.kt")
                                        put("score", 134)
                                    },
                                )
                                add(
                                    buildJsonObject {
                                        put("root", root)
                                        put("path", "src/Other$q.kt")
                                        put("match_type", "file")
                                        put("file_name", "Other$q.kt")
                                        put("score", 64)
                                    },
                                )
                            }
                        },
                    )
                }
                "thread/start" -> reply(
                    id!!,
                    buildJsonObject {
                        putJsonObject("thread") { put("id", threadId) }
                        put("model", "fake-model")
                        put("cwd", msg["params"]?.jsonObject?.get("cwd")?.jsonPrimitive?.content ?: "/tmp")
                        put("approvalPolicy", "untrusted")
                    },
                )
                "turn/start" -> {
                    reply(
                        id!!,
                        buildJsonObject {
                            putJsonObject("turn") { put("id", turnId); put("status", "inProgress") }
                        },
                    )
                    notify(
                        "item/agentMessage/delta",
                        buildJsonObject {
                            put("threadId", threadId)
                            put("delta", "我先看看要跑什么。")
                        },
                    )
                    // 真 codex 在跑命令前会推 `item/started`（type=commandExecution）——
                    // 界面上的"命令卡"就是它。假 agent 不推的话，
                    // "命令卡能不能显示"这条就永远测不到 ✗（实测踩到：事件只有文本那条）。
                    notify(
                        "item/started",
                        buildJsonObject {
                            put("threadId", threadId)
                            putJsonObject("item") {
                                put("type", "commandExecution")
                                put("id", "item-cmd-1")
                                put("command", "date +%s")
                                put("status", "in_progress")
                            }
                        },
                    )
                    // token 用量（形状照 schema：tokenUsage.last/total/modelContextWindow）
                    notify(
                        "thread/tokenUsage/updated",
                        buildJsonObject {
                            put("threadId", threadId)
                            put("turnId", turnId)
                            putJsonObject("tokenUsage") {
                                putJsonObject("last") {
                                    put("inputTokens", 1200)
                                    put("cachedInputTokens", 800)
                                    put("cacheWriteInputTokens", 0)
                                    put("outputTokens", 50)
                                    put("reasoningOutputTokens", 10)
                                    // last.totalTokens = 上下文占用（1250）
                                    put("totalTokens", 1250)
                                }
                                putJsonObject("total") {
                                    put("inputTokens", 9000)
                                    put("cachedInputTokens", 6000)
                                    put("cacheWriteInputTokens", 0)
                                    put("outputTokens", 400)
                                    put("reasoningOutputTokens", 90)
                                    // 会话累计 —— **不能**当上下文占用（9400 > 窗口就要露馅）
                                    put("totalTokens", 9400)
                                }
                                put("modelContextWindow", 200_000)
                            }
                        },
                    )
                    if (ask) {
                        // **Server服务端发起的请求**：它反过来问我们这条命令能不能跑
                        pendingApprovalId = kotlinx.serialization.json.JsonPrimitive(9001)
                        emit(
                            buildJsonObject {
                                put("id", 9001)
                                put("method", "item/commandExecution/requestApproval")
                                putJsonObject("params") {
                                    put("command", "date +%s")
                                    put("cwd", "/tmp")
                                    put("itemId", "item-cmd-1")
                                    put("threadId", threadId)
                                    put("turnId", turnId)
                                    put("startedAtMs", 1790149397000)
                                    put("reason", "需要跑一条命令")
                                }
                            },
                        )
                    } else {
                        notify(
                            "turn/completed",
                            buildJsonObject {
                                put("threadId", threadId)
                                putJsonObject("turn") { put("id", turnId); put("status", "completed") }
                            },
                        )
                    }
                }
                else -> Unit
            }
        }
    }
}
