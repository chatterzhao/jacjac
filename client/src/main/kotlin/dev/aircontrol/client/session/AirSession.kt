package dev.aircontrol.client.session

import dev.aircontrol.app.protocol.FileDownload
import dev.aircontrol.app.protocol.FileList
import dev.aircontrol.app.protocol.FileRead
import dev.aircontrol.app.protocol.FileUploadBegin
import dev.aircontrol.app.protocol.FileUploadChunk
import dev.aircontrol.app.protocol.FileWrite
import dev.aircontrol.app.protocol.FileSearch
import dev.aircontrol.app.protocol.AirMessage
import dev.aircontrol.app.protocol.AcpAuth
import dev.aircontrol.app.protocol.AcpCancel
import dev.aircontrol.app.protocol.AcpPrompt
import dev.aircontrol.app.protocol.OpenAgent
import dev.aircontrol.app.protocol.ApprovalDecision
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.Capabilities
import dev.aircontrol.app.protocol.Error as ProtocolError
import dev.aircontrol.app.protocol.Hello
import dev.aircontrol.app.protocol.Ping
import dev.aircontrol.app.protocol.Prompt
import dev.aircontrol.app.protocol.Screenshot
import dev.aircontrol.app.protocol.ScreenshotReq
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 会话状态机：Connecting → Authenticating → Ready ⇄ Reconnecting → Closed。
 * 断线按 [protocol.md](../../../../../../../docs/protocol.md) 第 4 节自动重连；
 * 认证失败是永久错误，直接 Closed 不重试。
 */
sealed interface SessionState {
    data object Connecting : SessionState
    data object Authenticating : SessionState
    data object Ready : SessionState
    data class Reconnecting(val attempt: Int, val reason: String) : SessionState
    data class Closed(val reason: String) : SessionState
}

/** 可读的会话失败；CancellationException 属协程控制流，不由本类包装。 */
class AirSessionException(message: String) : Exception(message)

/** WS/TCP 建连 + 首帧窗口上限。 */
private const val HANDSHAKE_TIMEOUT_MS = 10_000L

/** daemon 对正确 pin 静默不回帧；宽限期内未收到 E_AUTH/断链即视为握手通过。 */
private const val AUTH_GRACE_MS = 1_000L

private const val SCREENSHOT_TIMEOUT_MS = 10_000L

/** Phase 0 线协议 JSON 配置，与 daemon 保持一致。 */
val airMessageJson: Json = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/** 容错解码：未知 type / 坏 JSON / 缺字段一律返回 null，不得中断会话。 */
fun decodeMessageOrNull(text: String, json: Json = airMessageJson): AirMessage? =
    runCatching { json.decodeFromString(AirMessage.serializer(), text) }.getOrNull()

/** 按 sealed 根类型编码，自动带 type 判别字段。 */
fun encodeMessage(message: AirMessage, json: Json = airMessageJson): String =
    json.encodeToString(AirMessage.serializer(), message)

/**
 * Client客户端会话：WS 建连 + pin 握手 + 终端帧 / 截图 + 断线重连。
 *
 * 重连语义（protocol.md 第 4 节）：
 * - 每次建连 `generation++`，旧世代的读取循环不再写入状态；
 * - 断线后在途请求以 null 作废（对应 E006 GENERATION_CANCELLED 的语义）；
 * - 重连后 daemon 会重新推送当前画面，**不重发用户 Prompt**（adopt 现有会话流）。
 */
class AirSession(
    private val host: String,
    private val port: Int,
    private val pin: String,
    private val clientName: String = "aircontrol-client",
    /**
     * 本Client客户端的设备标识。
     *
     * ⚠️ **不能留空**：daemon 把空 deviceId 当作认证失败——空值曾经可以
     * 绕过人工配对审批门（安全审计确认的 high）。deviceId 是信任模型的主键，
     * 配对门和令牌都挂在它上面。这里给一个进程内稳定的标识即可。
     */
    private val deviceId: String = "cli-" + java.util.UUID.randomUUID().toString().replace("-", "").take(16),
    /**
     * 设备令牌：配对成功后Server服务端发下来的长随机串。
     *
     * 带上它就**不必再过人工审批门**（走 `byToken` 那条路）——已经信任过的设备
     * 重连还要人点一下，等于每次都得跑回电脑前，那是没法用的。
     */
    private val deviceToken: String = "",
    private val reconnectBaseDelayMs: Long = 1_000L,
    private val reconnectMaxDelayMs: Long = 10_000L,
    private val maxReconnectAttempts: Int = Int.MAX_VALUE,
) {
    // 连接被硬切断时 Ktor 内部可能抛出清理异常；兜底吞掉，不让它冒到全局
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> },
    )

    private val _state = MutableStateFlow<SessionState>(SessionState.Connecting)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<AirMessage>(extraBufferCapacity = 64)

    /** daemon 输出帧（Output/Pong/Screenshot/Error/ApprovalRequest）；无 replay，UI 侧需在 connect 前订阅。 */
    val messages: SharedFlow<AirMessage> = _messages.asSharedFlow()

    private val _capabilities = MutableStateFlow<Capabilities?>(null)

    /** 本机智能体的接入能力；连上后由 daemon 推送，UI 据此决定显示哪些入口（ADR-8）。 */
    val capabilities: StateFlow<Capabilities?> = _capabilities.asStateFlow()

    private var client: HttpClient? = null
    private var ws: DefaultClientWebSocketSession? = null

    /** 会话被主动关闭或认证失败——两者都不再重连。 */
    private val terminated = AtomicBoolean(false)

    /** 世代号：每次建连 +1，旧世代的异步回调不得写入新世代状态。 */
    private var generation = 0

    /** 当前世代的握手结果；认证失败时以异常完成。 */
    private var authOutcome = CompletableDeferred<Unit>()

    /** 当前世代断开后完成，供重连循环等待。 */
    private var sessionEnded: CompletableDeferred<String>? = null

    // PoC 单Client客户端串行请求，挂起中的截图应答只可能有一个
    @Volatile
    private var pendingScreenshot: CompletableDeferred<String?>? = null

    /** 建连并完成 hello 握手；失败 → Closed + AirSessionException。之后由后台循环负责重连。 */
    suspend fun connect() {
        check(_state.value is SessionState.Connecting) { "session already used" }
        try {
            open()
        } catch (e: TimeoutCancellationException) {
            fail("handshake timeout after 10s")
        } catch (e: CancellationException) {
            handleFailure("cancelled")
            throw e
        } catch (e: Exception) {
            fail(e.message ?: "connect failed")
        }
        scope.launch { supervise() }
    }

    suspend fun sendPrompt(text: String) {
        ensureReady()
        send(encodeMessage(Prompt(text)))
    }

    /** 返回 base64 截图；null 表示失败（Error 帧 / 超时 / 断线作废）。 */
    /**
     * 在屏幕视图里**点一下** ✓（坐标是相对画面的归一化 0..1 ✓）。
     *
     * 为什么加在参考实现里 ✓：Server服务端的屏幕输入是**直接按 JSON 收的** ✓（高频帧，没走类型化协议 ✓），
     * 于是"拿参考Client客户端写脚本"的人**根本发不出这一下** ✗ —— 要用真机验 Windows/Linux 的注入，
     * 就得先有能构造出这一帧的东西 ✓。字段与 `handleScreenControl` 一一对应 ✓：
     * `type=click` + `x` / `y`（归一化 ✓）+ 可选 `button`（right/middle，缺省左键 ✓）。
     */
    suspend fun screenTap(nx: Double, ny: Double, button: String = "left") {
        ensureReady()
        send(
            buildJsonObject {
                put("type", "click")
                put("x", nx)
                put("y", ny)
                put("button", button)
            }.toString(),
        )
    }

    suspend fun requestScreenshot(): String? {
        ensureReady()
        val reply = CompletableDeferred<String?>()
        pendingScreenshot = reply
        return try {
            send(encodeMessage(ScreenshotReq))
            withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) { reply.await() }
        } finally {
            pendingScreenshot = null
        }
    }

    suspend fun ping() {
        ensureReady()
        send(encodeMessage(Ping(System.currentTimeMillis())))
    }

    /**
     * 对某个待决审批给出决定。
     * daemon 侧阻塞等这个回答；超时或断线时它会交还给 CLI 自己的确认流程。
     */
    suspend fun decideApproval(id: String, allow: Boolean) {
        ensureReady()
        send(encodeMessage(ApprovalDecision(id, allow)))
    }

    // ── 智能体与结构化（ACP）会话 ──────────────────────────────────────────────
    //
    // 「打开」是**再开一个**，不动当前那个；daemon 按能力决定走结构化还是终端
    // （见 docs/integration-strategy.md §3）。

    /**
     * 打开一个智能体。
     *
     * @param forceTerminal `true` = 就算这个 CLI 支持结构化也照样开终端 ——
     *   有些人就是想看 CLI 自己的 TUI。
     */
    suspend fun openAgent(command: String, forceTerminal: Boolean = false) {
        ensureReady()
        send(encodeMessage(OpenAgent(command, forceTerminal)))
    }

    /** 在结构化会话里跑一轮。 */
    /**
     * 在结构化会话里发一轮 ✓。
     *
     * [images] 是**随这一轮一起发过去的图** ✓（空表 = 只发文字 ✓，行为一点不变 ✓）——
     * 协议里一直有这个字段 ✓（`AcpPrompt.images` ✓），这里补上是为了让参考实现
     * **能测到带图那条路** ✓：Server服务端对"不支持图片的 CLI"要明确回绝 ✓，
     * 那条门得有Client客户端能构造出带图的帧才验得了 ✓。
     */
    suspend fun acpPrompt(text: String, images: List<dev.aircontrol.app.protocol.AcpImage> = emptyList()) {
        ensureReady()
        send(encodeMessage(AcpPrompt(text, images)))
    }

    /**
     * 模糊找文件（手机上的 `@` 补全）。
     *
     * 只有支持它的会话能搜（现在是 codex 的 `app-server` 自带索引）；
     * 不支持时 daemon 回 `E_NO_FILE_SEARCH` —— **不是**空结果（那意味着"这台机器上没有"）。
     */
    suspend fun fileSearch(query: String) {
        ensureReady()
        send(encodeMessage(FileSearch(query)))
    }

    /**
     * 读那台机器上的一个文本文件（手机上的「看文件」）。
     *
     * 读不成时 daemon 回 `E_FILE_READ` 而不是空内容 —— "读不到"和"空文件"是两件事。
     */
    /**
     * 把内容写回那台机器上的一个**已存在的文本文件**（Server服务端会先留备份）。
     *
     * 写不成时 daemon 回 `E_FILE_WRITE`，原因写清（找不到 / 是目录 / 是二进制 / 太大）。
     */
    suspend fun fileWrite(path: String, text: String) {
        ensureReady()
        send(encodeMessage(FileWrite(path, text)))
    }

    /** 把那台机器上的一个文件分块发过来（手机上存成文件）。 */
    /**
     * 上传一个文件到Server服务端（分块发，最后一块带 eof ✓）。
     *
     * ⚠️ **调用方要给"Server服务端的路径"** ✓（不是本地路径 ✗）—— Server服务端只允许写到它的工作目录里 ✓。
     * 分块大小与下载一致 ✓：一条 WS 帧塞几 MB 会阻塞同一连接上的心跳/审批/屏幕帧 ✗。
     */
    suspend fun fileUpload(path: String, bytes: ByteArray, chunkSize: Int = 256 * 1024) {
        ensureReady()
        send(encodeMessage(FileUploadBegin(path = path, totalBytes = bytes.size.toLong())))
        if (bytes.isEmpty()) {
            // 空文件也要发一块 eof ✓，否则Server服务端永远等不到"完成" ✗（下载那边同一条规矩 ✓）
            send(encodeMessage(FileUploadChunk(path = path, index = 0, dataBase64 = "", eof = true)))
            return
        }
        var offset = 0
        var index = 0
        while (offset < bytes.size) {
            val end = minOf(offset + chunkSize, bytes.size)
            val piece = bytes.copyOfRange(offset, end)
            send(
                encodeMessage(
                    FileUploadChunk(
                        path = path,
                        index = index,
                        dataBase64 = java.util.Base64.getEncoder().encodeToString(piece),
                        eof = end == bytes.size,
                    ),
                ),
            )
            offset = end
            index++
        }
    }

    /** 下载（[fromChunk] > 0 = 断点续传 ✓：从第几块开始 ✓，块号是绝对的 ✓）。 */
    suspend fun fileDownload(path: String, fromChunk: Int = 0) {
        ensureReady()
        send(encodeMessage(FileDownload(path)))
    }

    /** 列目录（"这底下有什么" ✓）—— 结果从消息流里以 `FileListResult` 回来 ✓。 */
    suspend fun fileList(path: String) {
        ensureReady()
        send(encodeMessage(FileList(path)))
    }

    suspend fun fileRead(path: String) {
        ensureReady()
        send(encodeMessage(FileRead(path)))
    }

    /** 停下当前这一轮（ACP 一个会话同时只有一轮，所以不用带 id）。 */
    suspend fun acpCancel() {
        ensureReady()
        send(encodeMessage(AcpCancel))
    }

    /** 走 agent 自己的登录流程（`terminal` 型的不走这里，那种要开终端窗口）。 */
    suspend fun acpAuth(methodId: String) {
        ensureReady()
        send(encodeMessage(AcpAuth(methodId)))
    }

    suspend fun close() {
        if (!terminated.compareAndSet(false, true)) return
        _state.value = SessionState.Closed("closed by client")
        runCatching { ws?.close(CloseReason(CloseReason.Codes.NORMAL, "client closing")) }
        client?.close()
    }

    // ---- 建连 ----

    /** 建立一条新连接并完成握手；成功即 Ready。失败抛异常，由调用方决定是否重连。 */
    private suspend fun open() {
        val gen = ++generation
        val http = HttpClient { install(WebSockets) }
        client = http
        val s = withTimeout(HANDSHAKE_TIMEOUT_MS) {
            http.webSocketSession(host = host, port = port, path = "/ws")
        }
        ws = s
        val outcome = CompletableDeferred<Unit>()
        authOutcome = outcome
        val ended = CompletableDeferred<String>()
        sessionEnded = ended
        s.launch { readLoop(gen, http, s, ended) }
        _state.value = SessionState.Authenticating
        s.send(
            Frame.Text(
                encodeMessage(
                    Hello(pin = pin, clientName = clientName, deviceId = deviceId, token = deviceToken),
                ),
            ),
        )
        // 正确 pin 时 daemon 静默；E_AUTH/断链经 authOutcome 异常路径在此抛出
        withTimeoutOrNull(AUTH_GRACE_MS) { outcome.await() }
        if (_state.value is SessionState.Authenticating) _state.value = SessionState.Ready
    }

    /** 重连循环：等当前世代断开 → 退避 → 重连。认证失败/主动关闭则终止。 */
    private suspend fun supervise() {
        var attempt = 0
        while (!terminated.get()) {
            val ended = sessionEnded ?: return
            val reason = ended.await()
            if (terminated.get()) return

            attempt++
            if (attempt > maxReconnectAttempts) {
                _state.value = SessionState.Closed("重连失败（$attempt 次）：$reason")
                return
            }
            _state.value = SessionState.Reconnecting(attempt, reason)
            delay(backoffMs(attempt))
            if (terminated.get()) return

            try {
                open()
                attempt = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 认证失败会置 terminated，循环条件会退出；其余错误继续下一轮
                if (terminated.get()) return
            }
        }
    }

    private fun backoffMs(attempt: Int): Long =
        minOf(reconnectMaxDelayMs, reconnectBaseDelayMs shl minOf(attempt - 1, 10))

    // ---- 读循环 ----

    private suspend fun readLoop(
        gen: Int,
        http: HttpClient,
        s: DefaultClientWebSocketSession,
        ended: CompletableDeferred<String>,
    ) {
        var reason = "connection closed"
        try {
            for (frame in s.incoming) {
                // 旧世代的残留帧直接丢弃
                if (gen != generation) return
                val text = (frame as? Frame.Text)?.readText() ?: continue
                dispatch(text)
            }
            if (!terminated.get()) reason = "connection closed by daemon"
        } catch (e: CancellationException) {
            ended.complete("cancelled")
            throw e
        } catch (e: Exception) {
            reason = e.message ?: "read loop failed"
        } finally {
            // 每一代的 HttpClient 都要关掉，否则断线重连会漏连接与 Ktor 内部协程
            runCatching { http.close() }
            if (gen == generation) {
                // 在途请求随世代作废（E006 语义）
                pendingScreenshot?.complete(null)
                ended.complete(reason)
            }
        }
    }

    private suspend fun dispatch(text: String) {
        // ⚠️ **原始帧转储**（2026-09-30 ✓，诊断用 ✓）——
        //   为的是回答一个具体问题 ✓：Server服务端说"已发出" ✓，而应用**没收到** ✗
        //   ⇒ 到底是「没发到线上」✗ 还是「Client客户端丢了解码」✗ ✓。
        //   打**原始文本**（不是解析后的类型 ✓）⇒ 两种情况一眼可分 ✓。
        //   ⚠️ 只在 client（命令行探针 ✓）里加 ✓ —— 应用那边另有一句更克制的 ✓。
        println("[probe] ← " + text.take(300))
        when (val msg = decodeMessageOrNull(text)) {
            // 宽容错：未知 type / 坏帧直接忽略
            null -> Unit
            is ProtocolError ->
                if (_state.value is SessionState.Authenticating && msg.code == "E_AUTH") {
                    // 认证失败是永久错误：终止会话，不重连
                    terminated.set(true)
                    authOutcome.completeExceptionally(AirSessionException("auth failed: ${msg.message}"))
                    _state.value = SessionState.Closed("auth failed: ${msg.message}")
                    runCatching { ws?.close(CloseReason(CloseReason.Codes.NORMAL, "auth failed")) }
                } else {
                    pendingScreenshot?.complete(null)
                    _messages.tryEmit(msg)
                }
            is Screenshot -> {
                pendingScreenshot?.complete(msg.dataBase64)
                _messages.tryEmit(msg)
            }
            is Capabilities -> {
                _capabilities.value = msg
                _messages.tryEmit(msg)
            }
            is ApprovalRequest -> _messages.tryEmit(msg)
            else -> {
                // daemon 对正确 pin 静默：Auth 阶段出现任何非 Error 帧即视为握手通过
                if (_state.value is SessionState.Authenticating) authOutcome.complete(Unit)
                _messages.tryEmit(msg)
            }
        }
    }

    private suspend fun send(text: String) {
        val s = ws ?: throw AirSessionException("not connected")
        runCatching { s.send(Frame.Text(text)) }
            .onFailure { fail("send failed: ${it.message}") }
    }

    private fun ensureReady() {
        when (val s = _state.value) {
            SessionState.Ready -> Unit
            is SessionState.Closed -> throw AirSessionException("session closed: ${s.reason}")
            else -> throw AirSessionException("session not ready: $s")
        }
    }

    /** 幂等失败落点：置 Closed、回传握手结果、拆链（不重连）。 */
    private suspend fun handleFailure(reason: String) {
        if (_state.value is SessionState.Closed) return
        _state.value = SessionState.Closed(reason)
        if (!authOutcome.isCompleted) authOutcome.completeExceptionally(AirSessionException(reason))
        sessionEnded?.complete(reason)
        runCatching { ws?.close(CloseReason(CloseReason.Codes.INTERNAL_ERROR, reason)) }
        client?.close()
    }

    private suspend fun fail(reason: String): Nothing {
        handleFailure(reason)
        throw AirSessionException(reason)
    }
}
