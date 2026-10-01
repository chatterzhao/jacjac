package dev.aircontrol.app.terminal

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.Volatile

/**
 * `/term` 通道的**Client客户端**——**整个连接都在 commonMain** ✓✓。
 *
 * 与 [dev.aircontrol.app.screen.ScreenChannel] 同一个模式 ✓（连接用 Ktor ✓，
 * 与 `/ws` 会话同一套 ✓，原生侧一行 socket 都不写 ✓）。
 *
 * ## 与 `/screen` 的两处不同
 *
 * · **收发的都是【二进制】原始字节** ✓ —— 终端流本来就是字节 ✓（不是 JSON ✗）；
 * · **不做任何解析** ✓ —— 字节原样交给上层 ✓，转义/行缓冲/UTF-8 那些在
 *   [TerminalBuffer] 里 ✓（两边都是共有层 ✓，所以这里只管"把字节搬来搬去" ✓）。
 *
 * ⚠️ **不能在这里解 UTF-8** ✗✓ —— 一个汉字可能被**分帧劈开** ✓
 *（这条踩过 ✓：每帧各自解码 ⇒ 乱码 ✓）。字节一路原样传到 [TerminalBuffer] 再由它等齐 ✓。
 */
class TerminalChannel(
    private val host: String,
    private val port: Int,
    private val pin: String,
    private val deviceId: String,
    private val token: String,
    private val cols: Int = 80,
    private val rows: Int = 24,
    /** 收到一段**原始字节** ✓（原样喂给 [TerminalBuffer] ✓）。 */
    private val onBytes: (ByteArray) -> Unit,
    private val onStatus: (Status) -> Unit = {},
) {

    enum class Status { CONNECTING, CONNECTED, DISCONNECTED }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    @Volatile private var ws: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession? = null

    /** 幂等 ✓：重复调不会重开 ✓。 */
    fun connect() {
        if (job?.isActive == true) return
        job = scope.launch { runLoop() }
    }

    fun disconnect() {
        job?.cancel()
        job = null
        ws = null
        onStatus(Status.DISCONNECTED)
    }

    /** 发按键/输入 ✓ —— **原始字节** ✓（修饰键已经在 [TerminalKeys] 里落到字节上了 ✓）。 */
    fun send(bytes: ByteArray) {
        val s = ws ?: return
        if (bytes.isEmpty()) return
        scope.launch { runCatching { s.send(Frame.Binary(true, bytes)) } }
    }

    private suspend fun runLoop() {
        var attempt = 0
        while (scope.isActive) {
            onStatus(Status.CONNECTING)
            val http = HttpClient { install(WebSockets) }
            try {
                val url = buildString {
                    append("ws://").append(host).append(':').append(port)
                    append("/term?pin=").append(pin)
                    append("&cols=").append(cols).append("&rows=").append(rows)
                    append("&deviceId=").append(deviceId)
                    append("&token=").append(token)
                }
                val s = withTimeout(10_000) { http.webSocketSession(url) }
                ws = s
                attempt = 0
                onStatus(Status.CONNECTED)
                for (frame in s.incoming) {
                    // 终端流是二进制 ✓；文本帧（若有）也按 UTF-8 字节收下 ✓，不丢 ✓。
                    when (frame) {
                        is Frame.Binary -> onBytes(frame.readBytes())
                        is Frame.Text -> onBytes(frame.readText().encodeToByteArray())
                        else -> Unit
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                // 断了就退到重连 ✓（真因通过 onStatus 报出去 ✓，不在这里刷屏 ✗）
            } finally {
                runCatching { ws?.close() }
                ws = null
                runCatching { http.close() }
            }
            if (!scope.isActive) break
            onStatus(Status.DISCONNECTED)
            // 退避重连 ✓（与 `/screen` 同一套 ✓）—— 终端掉线后自己回来 ✓，
            // 不然用户得手动重连 ✓（"整体连接不稳定"那类反馈的一半就在这 ✓）。
            attempt = (attempt + 1).coerceAtMost(6)
            delay((300L * (1 shl (attempt - 1))).coerceAtMost(5_000L))
        }
    }
}
