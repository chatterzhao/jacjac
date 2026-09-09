package dev.aircontrol.daemon

import dev.aircontrol.daemon.protocol.AirMessage
import dev.aircontrol.daemon.protocol.Error
import dev.aircontrol.daemon.protocol.Hello
import dev.aircontrol.daemon.protocol.Output
import dev.aircontrol.daemon.protocol.Ping
import dev.aircontrol.daemon.protocol.Pong
import dev.aircontrol.daemon.protocol.Prompt
import dev.aircontrol.daemon.protocol.Screenshot
import dev.aircontrol.daemon.protocol.ScreenshotReq
import dev.aircontrol.daemon.screenshot.ScreenCapture
import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicReference

val json = Json {
    // sealed 多态：由 @Serializable 的判别符自动注册，无需手写 polymorphic 块
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * Phase 0 daemon：单客户端 WS 服务。
 * 状态机：AUTH(pin 校验) → READY(画面推送 + 命令接收) → CLOSED。
 */
class DaemonServer(
    private val port: Int,
    private val pin: String,
    private val tmux: TmuxSession = TmuxSession(),
) {
    /** PoC 只允许一个客户端；null 表示无连接。 */
    private val client = AtomicReference<WebSocketSession?>(null)

    fun start() = embeddedServer(Netty, port = port) {
        install(WebSockets)
        routing {
            webSocket("/ws") { handleClient() }
        }
    }.start(wait = true)

    private suspend fun WebSocketSession.handleClient() {
        if (!client.compareAndSet(null, this)) {
            close(CloseReason(CloseReason.Codes.NORMAL, "another client is connected"))
            return
        }
        try {
            authenticate()
            tmux.ensureSession()
            // 推送与接收各占一个协程，WS 全双工
            val pushJob = launch { pushLoop() }
            incomingLoop()
            pushJob.cancel()
        } catch (_: ClosedReceiveChannelException) {
            // 客户端正常断开
        } finally {
            client.compareAndSet(this, null)
        }
    }

    /** 首条消息必须是 Hello 且 pin 正确，否则断开。 */
    private suspend fun WebSocketSession.authenticate() {
        val first = withTimeoutOrNull(10_000) {
            val frame = incoming.receive()
            frame as? Frame.Text ?: throw IllegalArgumentException("binary frame")
        } ?: throw IllegalArgumentException("auth timeout")

        when (val msg = json.decodeFromString(AirMessage.serializer(), first.readText())) {
            is Hello ->
                if (msg.pin != pin) {
                    sendJson(Error("E_AUTH", "pin mismatch"))
                    throw IllegalArgumentException("pin mismatch")
                }
            else -> throw IllegalArgumentException("expected hello, got ${msg::class.simpleName}")
        }
    }

    /** 输出推送循环：全量画面 diff（内容变化才发）。 */
    private suspend fun WebSocketSession.pushLoop() {
        var lastScreen = ""
        while (true) {
            val screen = tmux.captureScreen()
            if (screen != lastScreen) {
                lastScreen = screen
                sendJson(Output(data = screen))
            }
            delay(300)
        }
    }

    /** 接收循环：prompt / screenshot / ping。 */
    private suspend fun WebSocketSession.incomingLoop() {
        for (frame in incoming) {
            println("[daemon] frame received: ${frame::class.simpleName}")
            if (frame !is Frame.Text) continue
            val text = frame.readText()
            println("[daemon] text: ${text.take(60)}")
            when (val msg = json.decodeFromString(AirMessage.serializer(), text)) {
                is Prompt -> tmux.sendLine(msg.text)
                is ScreenshotReq -> {
                    println("[daemon] screenshot requested, capturing on IO...")
                    // 截图含 AWT/权限副作用，放 Dispatchers.IO，失败降级为 error 消息而不是断链
                    val shot = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { ScreenCapture.capturePngBase64() }
                    }
                    println("[daemon] capture done, success=${shot.isSuccess} len=${shot.getOrNull()?.length}")
                    shot.fold(
                        onSuccess = { sendJson(Screenshot(it)) },
                        onFailure = { sendJson(Error("E_SCREENSHOT", it.message ?: "capture failed")) },
                    )
                    println("[daemon] screenshot sent")
                }
                is Ping -> sendJson(Pong(msg.ts))
                else -> sendJson(Error("E_UNSUPPORTED", "unexpected message"))
            }
        }
    }

    private suspend fun WebSocketSession.sendJson(message: AirMessage) =
        send(Frame.Text(json.encodeToString(AirMessage.serializer(), message)))
}

fun main(args: Array<String>) {
    val port = args.getOption("--ws-port")?.toIntOrNull() ?: 8080
    val pin = args.getOption("--pin") ?: error("missing --pin")
    // 必须在 Netty 协程启动前，用普通线程把 AWT Toolkit 初始化好
    ScreenCapture.warmUp()
    DaemonServer(port = port, pin = pin).start()
}

private fun Array<String>.getOption(name: String): String? {
    val idx = indexOf(name)
    return if (idx >= 0 && idx + 1 < size) this[idx + 1] else null
}
