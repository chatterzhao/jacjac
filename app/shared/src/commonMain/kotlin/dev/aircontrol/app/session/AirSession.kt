package dev.aircontrol.app.session

import dev.aircontrol.app.protocol.AirMessage
import dev.aircontrol.app.protocol.Error as ProtocolError
import dev.aircontrol.app.protocol.Hello
import dev.aircontrol.app.protocol.Ping
import dev.aircontrol.app.protocol.Prompt
import dev.aircontrol.app.protocol.Screenshot
import dev.aircontrol.app.protocol.ScreenshotReq
import dev.aircontrol.app.protocol.decodeMessageOrNull
import dev.aircontrol.app.protocol.encodeMessage
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** 会话状态；Phase 0 不做自动重连（Phase 2 落地，见 protocol.md 第 4 节）。 */
enum class SessionState { CONNECTING, READY, CLOSED }

/**
 * Phase 0 控制端会话：WS 建连 + pin 握手 + 终端帧 / 截图。
 *
 * 走 Ktor client（参考项目 DshSseModule 的做法：共享层用 Ktor，平台侧只换 engine），
 * 而不是自定义 Module + 原生实现——Phase 0 只需要一条 WS，先不引原生桥。
 *
 * 回调一律切回 [Dispatchers.Main]，UI 层可直接改 observable。
 */
class AirSession(
    private val clientName: String = "aircontrol-app",
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var client: HttpClient? = null
    private var ws: DefaultClientWebSocketSession? = null

    var onState: ((SessionState, String) -> Unit)? = null
    var onOutput: ((String) -> Unit)? = null
    var onScreenshot: ((String) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    private var pendingScreenshot: CompletableDeferred<String?>? = null

    /** 连接参数由调用方传入：模拟器用 `10.0.2.2`，真机用 daemon 机器的 Tailscale IP。 */
    fun connect(host: String, port: Int, pin: String) {
        scope.launch {
            notifyState(SessionState.CONNECTING, "连接中 $host:$port …")
            try {
                // 截图帧是几百 KB 的 base64，必须放开默认帧上限（默认 64KB）
                val http = HttpClient {
                    install(WebSockets) { maxFrameSize = Long.MAX_VALUE }
                }
                client = http
                val s = http.webSocketSession("ws://$host:$port/ws")
                ws = s
                scope.launch { readLoop(s) }
                s.send(Frame.Text(encodeMessage(Hello(pin, clientName))))
                // daemon 对正确 pin 静默回帧；宽限期内没收到 E_AUTH 即视为握手通过
                delay(AUTH_GRACE_MS)
                notifyState(SessionState.READY, "已连接")
            } catch (e: Exception) {
                notifyState(SessionState.CLOSED, "连接失败：${e.message ?: e::class.simpleName}")
            }
        }
    }

    fun sendPrompt(text: String) {
        scope.launch {
            runCatching { send(encodeMessage(Prompt(text))) }
                .onFailure { notifyError("发送失败：${it.message}") }
        }
    }

    fun requestScreenshot() {
        scope.launch {
            val reply = CompletableDeferred<String?>()
            pendingScreenshot = reply
            try {
                send(encodeMessage(ScreenshotReq))
                val b64 = withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) { reply.await() }
                if (b64 == null) {
                    notifyError("截图失败（无桌面环境时属预期降级）")
                } else {
                    notifyScreenshot(b64)
                }
            } catch (e: Exception) {
                notifyError("截图失败：${e.message}")
            } finally {
                pendingScreenshot = null
            }
        }
    }

    fun ping() {
        scope.launch { runCatching { send(encodeMessage(Ping(nowMillis()))) } }
    }

    fun close() {
        scope.launch {
            runCatching { ws?.close() }
            client?.close()
            notifyState(SessionState.CLOSED, "已断开")
        }
    }

    // ---- internals ----

    private suspend fun readLoop(s: DefaultClientWebSocketSession) {
        try {
            for (frame in s.incoming) {
                val text = (frame as? Frame.Text)?.readText() ?: continue
                dispatch(text)
            }
            notifyState(SessionState.CLOSED, "连接已被 daemon 关闭")
        } catch (e: Exception) {
            notifyState(SessionState.CLOSED, "读取中断：${e.message ?: e::class.simpleName}")
        }
    }

    private suspend fun dispatch(text: String) {
        when (val msg = decodeMessageOrNull(text)) {
            // 容错：未知 type / 坏帧直接忽略
            null -> Unit
            is ProtocolError -> {
                pendingScreenshot?.complete(null)
                notifyError("${msg.code}: ${msg.message}")
            }
            is Screenshot -> pendingScreenshot?.complete(msg.dataBase64)
            is dev.aircontrol.app.protocol.Output -> notifyOutput(msg.data)
            else -> Unit
        }
    }

    private suspend fun send(text: String) {
        val s = ws ?: error("not connected")
        s.send(Frame.Text(text))
    }

    // 回调在调用方线程直接触发；切回 Kuikly 线程由 UI 层负责
    // （Kuikly 的 UI 线程不是 Android 主线程，见 kuikly-coroutines-threading skill）
    private fun notifyState(state: SessionState, detail: String) = onState?.invoke(state, detail)

    private fun notifyOutput(data: String) = onOutput?.invoke(data)

    private fun notifyScreenshot(b64: String) = onScreenshot?.invoke(b64)

    private fun notifyError(message: String) = onError?.invoke(message)

    private companion object {
        const val AUTH_GRACE_MS = 1_000L
        const val SCREENSHOT_TIMEOUT_MS = 15_000L
    }
}

/** KMP 可用的当前毫秒（kotlin.time 不依赖 JVM）。 */
internal expect fun nowMillis(): Long
