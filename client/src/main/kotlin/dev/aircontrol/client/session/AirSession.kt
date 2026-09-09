package dev.aircontrol.client.session

import dev.aircontrol.client.protocol.AirMessage
import dev.aircontrol.client.protocol.Error as ProtocolError
import dev.aircontrol.client.protocol.Hello
import dev.aircontrol.client.protocol.Ping
import dev.aircontrol.client.protocol.Prompt
import dev.aircontrol.client.protocol.Screenshot
import dev.aircontrol.client.protocol.ScreenshotReq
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
import kotlinx.coroutines.TimeoutCancellationException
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
import java.util.concurrent.atomic.AtomicBoolean

/** 会话状态机：Connecting → Authenticating → Ready → Closed(reason)。 */
sealed interface SessionState {
    data object Connecting : SessionState
    data object Authenticating : SessionState
    data object Ready : SessionState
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
 * Phase 0 client 共享逻辑层：WS 会话状态机。
 * PoC 不做自动重连；任何失败落到 Closed(reason)，Phase 2 再议恢复。
 */
class AirSession(
    private val host: String,
    private val port: Int,
    private val pin: String,
    private val clientName: String = "aircontrol-client",
) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Connecting)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<AirMessage>(extraBufferCapacity = 64)

    /** daemon 输出帧（Output/Pong/Screenshot/Error）；无 replay，UI 侧需在 connect 前订阅。 */
    val messages: SharedFlow<AirMessage> = _messages.asSharedFlow()

    private var client: HttpClient? = null
    private var ws: DefaultClientWebSocketSession? = null
    private val closedByUs = AtomicBoolean(false)
    private val authOutcome = CompletableDeferred<Unit>()

    // PoC 单客户端串行请求，挂起中的截图应答只可能有一个
    @Volatile
    private var pendingScreenshot: CompletableDeferred<String?>? = null

    /** 建连并完成 hello 握手；任何失败 → Closed(reason) + AirSessionException。 */
    suspend fun connect() {
        check(_state.value is SessionState.Connecting) { "session already used" }
        try {
            // 截图帧是几百 KB 的 base64，必须放开默认帧上限（默认 64KB）
            val http = HttpClient {
                install(WebSockets) { maxFrameSize = Long.MAX_VALUE }
            }
            client = http
            val s = withTimeout(HANDSHAKE_TIMEOUT_MS) {
                http.webSocketSession(host = host, port = port, path = "/ws")
            }
            ws = s
            s.launch { readLoop(s) }
            _state.value = SessionState.Authenticating
            s.send(Frame.Text(encodeMessage(Hello(pin, clientName))))
            // 正确 pin 时 daemon 静默；E_AUTH/断链经 authOutcome 异常路径在此抛出
            withTimeoutOrNull(AUTH_GRACE_MS) { authOutcome.await() }
            if (_state.value is SessionState.Authenticating) _state.value = SessionState.Ready
        } catch (e: TimeoutCancellationException) {
            fail("handshake timeout after 10s")
        } catch (e: CancellationException) {
            handleFailure("cancelled")
            throw e
        } catch (e: Exception) {
            fail(e.message ?: "connect failed")
        }
    }

    suspend fun sendPrompt(text: String) {
        ensureReady()
        send(encodeMessage(Prompt(text)))
    }

    /** 返回 base64 截图；null 表示失败（Error 帧或超时）。 */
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

    suspend fun close() {
        if (!closedByUs.compareAndSet(false, true)) return
        _state.value = SessionState.Closed("closed by client")
        runCatching { ws?.close(CloseReason(CloseReason.Codes.NORMAL, "client closing")) }
        client?.close()
    }

    // ---- internals ----

    private suspend fun readLoop(s: DefaultClientWebSocketSession) {
        try {
            for (frame in s.incoming) {
                val text = (frame as? Frame.Text)?.readText()
                if (text != null) dispatch(text)
            }
            if (!closedByUs.get()) handleFailure("connection closed by daemon")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!closedByUs.get()) handleFailure(e.message ?: "read loop failed")
        }
    }

    private suspend fun dispatch(text: String) {
        when (val msg = decodeMessageOrNull(text)) {
            // 宽容错：未知 type / 坏帧直接忽略
            null -> Unit
            is ProtocolError ->
                if (_state.value is SessionState.Authenticating && msg.code == "E_AUTH") {
                    handleFailure("auth failed: ${msg.message}")
                } else {
                    pendingScreenshot?.complete(null)
                    _messages.tryEmit(msg)
                }
            is Screenshot -> {
                pendingScreenshot?.complete(msg.dataBase64)
                _messages.tryEmit(msg)
            }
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

    /** 幂等失败落点：置 Closed、回传握手结果、拆链。 */
    private suspend fun handleFailure(reason: String) {
        if (_state.value is SessionState.Closed) return
        _state.value = SessionState.Closed(reason)
        if (!authOutcome.isCompleted) authOutcome.completeExceptionally(AirSessionException(reason))
        runCatching { ws?.close(CloseReason(CloseReason.Codes.INTERNAL_ERROR, reason)) }
        client?.close()
    }

    private suspend fun fail(reason: String): Nothing {
        handleFailure(reason)
        throw AirSessionException(reason)
    }
}
