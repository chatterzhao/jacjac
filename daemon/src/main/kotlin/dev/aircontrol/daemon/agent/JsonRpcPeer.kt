package dev.aircontrol.daemon.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Server服务端发过来的一个请求（审批就走这条）。 */
data class ServerRequest(val id: JsonElement, val method: String, val params: JsonElement)

/** Server服务端发过来的一条通知（单向，不用回）。 */
data class ServerNotification(val method: String, val params: JsonElement)

/** Client客户端用 JSON-RPC 错误回了我们。 */
class JsonRpcException(val code: Int, override val message: String, val data: JsonElement?) :
    RuntimeException("$message (code=$code)")

/** 请求在写线之前被取消；调用方不应把它当成 agent 执行失败。 */
internal class JsonRpcSendCancelledException : Exception("请求发送前已取消")

/**
 * **通用 JSON-RPC 管路** —— 也不认识任何具体协议。
 *
 * ## 三条设计要求（都是被实测逼出来的）
 *
 * 1. **不要求 `jsonrpc` 字段存在。**
 *    实测 codex `app-server` 的响应是 `{"id":1,"result":{…}}` —— **没有**
 *    `jsonrpc:"2.0"`。按严格 JSON-RPC 解析会直接失败。ACP 那边则是严格带的。
 *    所以判据只能是"有没有 `id` + 有没有 `result`/`error`"。
 * 2. **必须支持「Server服务端发起的请求」。**
 *    审批不是我们问它、它答 —— 而是它反过来问我们「这条命令能跑吗」。
 *    ACP 叫 `session/request_permission`，codex 叫 `CommandExecutionRequestApproval`，
 *    **形状完全一样**：有 `id`、有 `method`，我们要回一个同 `id` 的响应。
 *    这正是"结构化审批"能落地的那一环，所以核心必须原生支持。
 * 3. **通知要能区分"没 id"** —— 有 `method` 但没 `id` 就是通知，不用回。
 */
class JsonRpcPeer(
    private val transport: AgentProcess,
    private val scope: CoroutineScope,
    /**
     * Server服务端发起请求时的处理者。
     *
     * 返回 `null` 表示"这个方法我不认识"，会按 JSON-RPC 规范回 `-32601` ——
     * **不能静默不回**，那会让Client客户端一直等（审批就挂住了）。
     */
    private val onServerRequest: suspend (ServerRequest) -> JsonElement? = { null },
) : Closeable {

    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
    private val nextId = AtomicLong(1)
    /**
     * 写线串行锁：**只**用来保护 transport.writer 不被并发写（BufferedWriter 非线程安全）。
     * 与调用方的 turnGate 分开——turnGate 只管"这一轮能不能发"，绝不能跨 I/O 持有，
     * 否则管道满时 cancelTurn 拿不到 turnGate，"停止"就卡死。
     */
    private val writeGate = Any()

    private val _notifications = MutableSharedFlow<ServerNotification>(extraBufferCapacity = 512)

    /** Server服务端推来的通知流。UI 的事件就用它。 */
    val notifications: SharedFlow<ServerNotification> get() = _notifications

    /** 收到过多少个"Server服务端请求"（审批）—— 冒烟测试与验收用。 */
    @Volatile
    var serverRequestCount: Int = 0
        private set

    private var pump: kotlinx.coroutines.Job? = null

    /** 启动读循环。 */
    fun start(): JsonRpcPeer {
        pump = scope.launch {
            for (output in transport.messages) {
                when (output) {
                    // 不是协议报文（横幅/警告之类）——只记，不当成通道坏了
                    is AgentOutput.NonJson -> println("[agent] 非协议输出：${output.line.take(120)}")
                    is AgentOutput.Json -> dispatch(output.value)
                }
            }
            // 通道关了：把所有还在等的请求放掉，免得调用方挂死
            pending.values.forEach { it.cancel() }
            pending.clear()
        }
        return this
    }

    private suspend fun dispatch(message: JsonElement) {
        val obj = runCatching { message.jsonObject }.getOrNull() ?: return
        val id = obj["id"]
        val method = obj["method"]?.jsonPrimitive?.contentOrNull

        when {
            // ① 响应：有 id，且带 result 或 error
            id != null && (obj.containsKey("result") || obj.containsKey("error")) -> {
                pending.remove(idKey(id))?.let { waiting ->
                    val error = obj["error"]
                    if (error != null) {
                        val e = error.jsonObject
                        waiting.completeExceptionally(
                            JsonRpcException(
                                code = e["code"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: -1,
                                message = e["message"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                data = e["data"],
                            ),
                        )
                    } else {
                        waiting.complete(obj["result"] ?: JsonPrimitive(""))
                    }
                }
            }

            // ② **Server服务端发起的请求**：有 id 且有 method —— 审批走这条
            id != null && method != null -> {
                serverRequestCount++
                val request = ServerRequest(id, method, obj["params"] ?: JsonObject(emptyMap()))
                launchHandle(request)
            }

            // ③ 通知：有 method、没 id
            method != null -> {
                _notifications.tryEmit(ServerNotification(method, obj["params"] ?: JsonObject(emptyMap())))
            }
        }
    }

    private fun launchHandle(request: ServerRequest) {
        scope.launch {
            val result = runCatching { onServerRequest(request) }
            val response = result.fold(
                onSuccess = { value ->
                    if (value == null) errorResponse(request.id, -32601, "Method not found: ${request.method}")
                    else buildJsonObject { put("id", request.id); put("result", value) }
                },
                onFailure = { errorResponse(request.id, -32603, it.message ?: "handler failed") },
            )
            transport.send(response)
        }
    }

    private fun errorResponse(id: JsonElement, code: Int, message: String): JsonObject = buildJsonObject {
        put("id", id)
        put(
            "error",
            buildJsonObject {
                put("code", code)
                put("message", message)
            },
        )
    }

    /**
     * 发一个请求并等响应。
     *
     * 超时**必须有**：Client客户端卡住（或根本不认这个方法）时不能让调用方无限等 ——
     * Server服务端里那种"看起来在跑其实早挂了"的状态最难查。
     */
    suspend fun request(
        method: String,
        params: JsonElement,
        timeoutMs: Long = 30_000,
        sendGate: Any? = null,
        canSend: () -> Boolean = { true },
    ): JsonElement {
        val id = JsonPrimitive(nextId.getAndIncrement())
        val deferred = CompletableDeferred<JsonElement>()
        // 门闩内只做「校验 + 登记 pending」，**不 Holding 锁做 I/O**：
        // transport.send 可能阻塞（管道满），而 cancelTurn 与它共用 turnGate——
        // 把 send 放进锁里，用户点"停止"会一直拿不到锁，直到外层超时。
        val accepted = synchronized(sendGate ?: this) {
            if (!canSend()) return@synchronized false
            pending[idKey(id)] = deferred
            true
        }
        if (!accepted) throw JsonRpcSendCancelledException()

        // ⚠️ **收发各留一行** ✓✓（2026-09-27 加 ✓）：真机上出现过"进程活着、请求发出去了、
        // Client客户端就是不回" ✗ —— 没有这两行时，根本分不清是**没写出去** ✓、
        // **读循环没在跑** ✓、还是**Client客户端真没回** ✓（那就要靠它自己的 stderr 了 ✓）。
        println("[agent] -> $method (id=$id)")
        runCatching {
            synchronized(writeGate) {
                transport.send(
                    buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", id)
                        put("method", method)
                        put("params", params)
                    },
                )
            }
        }.onFailure {
            pending.remove(idKey(id))
            throw it
        }

        return try {
            val reply = withTimeout(timeoutMs) { deferred.await() }
            println("[agent] <- $method 有回应了 ✓")
            reply
        } catch (e: TimeoutCancellationException) {
            pending.remove(idKey(id))
            println("[agent] <- $method **没有回应**（等了 ${timeoutMs}ms）✗")
            throw JsonRpcException(-32000, "等待 $method 响应超时（${timeoutMs}ms）", null)
        }
    }

    /** 发一条通知（不需要响应）。 */
    fun notify(method: String, params: JsonElement) {
        synchronized(writeGate) {
            transport.send(
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", method)
                    put("params", params)
                },
            )
        }
    }

    override fun close() {
        pump?.cancel()
        transport.close()
    }

    /**
     * id 归一化成字符串当 map 键。
     *
     * JSON-RPC 允许 id 是数字**或字符串**（ACP 与 codex 目前都用数字，
     * 但规范允许字符串）。归一化之后两种都能关联上，不用分两套。
     */
    private fun idKey(id: JsonElement): String {
        val p = id as? JsonPrimitive
        return if (p?.isString == true) "s:${p.content}" else "n:${p?.content}"
    }
}
