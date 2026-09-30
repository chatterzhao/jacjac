package dev.aircontrol.daemon

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * **假的 agent**：一个只会说 NDJSON 的子进程，用来做确定性验证。
 *
 * 为什么要有它：真实 CLI（gemini / codex）能证明"协议能通"，但**不能**可靠地
 * 覆盖边界情况 —— 它们是否登录、版本是否变、会不会真的触发审批，都不由我们控制。
 * 所以核心逻辑的断言全部打在这个假 agent 上，真实 CLI 只做"冒烟确认能连上"。
 *
 * 它故意把**四种形状**都演一遍：
 *
 * | 形状 | 触发 |
 * |---|---|
 * | 正常响应 | `initialize` / `echo` |
 * | JSON-RPC 错误 | `boom` |
 * | **通知**（有 method 没 id） | 收到 initialize 后主动推一条 |
 * | **Server服务端发起的请求**（审批） | 收到 initialize 后主动问一条 |
 *
 * 跑法（由测试起子进程）：
 * `java -cp <classpath> dev.aircontrol.daemon.FakeAgentKt`
 */
object FakeAgent {

    /** 假 agent 问出来的那条审批请求的方法名。 */
    const val APPROVAL_METHOD = "approval/ask"

    /** 假 agent 推出来的那条通知的方法名。 */
    const val NOTICE_METHOD = "notice/ping"

    fun run() {
        val json = Json { ignoreUnknownKeys = true }
        val reader = System.`in`.bufferedReader()
        val out = System.out

        fun emit(element: JsonElement) {
            out.println(json.encodeToString(JsonElement.serializer(), element))
            out.flush()
        }

        while (true) {
            val line = reader.readLine() ?: break
            if (line.isBlank()) continue
            val obj = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: continue
            val id = obj["id"]

            when (obj["method"]?.jsonPrimitive?.contentOrNull) {
                "initialize" -> {
                    if (id != null) {
                        emit(
                            buildJsonObject {
                                put("jsonrpc", "2.0")
                                put("id", id)
                                putJsonObject("result") {
                                    put("agent", "fake")
                                    put("protocolVersion", 1)
                                }
                            },
                        )
                    }
                    // ① 通知：有 method、没 id
                    emit(
                        buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("method", NOTICE_METHOD)
                            putJsonObject("params") { put("hello", "world") }
                        },
                    )
                    // ② **Server服务端发起的请求**（审批）：有 id、有 method
                    emit(
                        buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", 9001)
                            put("method", APPROVAL_METHOD)
                            putJsonObject("params") {
                                put("command", "rm -rf /tmp/whatever")
                                put("reason", "这个目录我能不能删？")
                            }
                        },
                    )
                }

                "echo" -> if (id != null) {
                    emit(
                        buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", id)
                            put("result", obj["params"] ?: JsonPrimitive(""))
                        },
                    )
                }

                // 故意回一个 JSON-RPC 错误，验证错误路径
                "boom" -> if (id != null) {
                    emit(
                        buildJsonObject {
                            put("jsonrpc", "2.0")
                            put("id", id)
                            putJsonObject("error") {
                                put("code", -32602)
                                put("message", "Invalid params")
                                putJsonObject("data") { put("details", "假的，专门用来验错误路径") }
                            }
                        },
                    )
                }

                // Client客户端对我们的审批请求的回复 —— 记下来，供测试断言
                null -> if (id != null) {
                    val answer = obj["result"]?.toString() ?: obj["error"]?.toString().orEmpty()
                    System.getenv("FAKE_AGENT_ANSWER_FILE")
                        ?.takeIf { it.isNotBlank() }
                        ?.let { runCatching { java.io.File(it).writeText(answer) } }
                }
            }
        }
    }
}


/**
 * 顶层入口 —— 让 `java -cp <classpath> dev.aircontrol.daemon.FakeAgentKt`
 * 能直接把它当子进程起起来（`object` 里的 main 不能这么直接调）。
 */
fun main() = FakeAgent.run()
