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
import dev.aircontrol.daemon.protocol.decodeMessageOrNull
import dev.aircontrol.daemon.protocol.encodeMessage
import dev.aircontrol.daemon.screenshot.ScreenCapture
import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.server.application.install
import io.ktor.server.engine.ApplicationEngine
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

/** 单次截图的上限；超时按 E_SCREENSHOT 降级（见 incomingLoop）。 */
private const val CAPTURE_TIMEOUT_MS = 5_000L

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

    /** [wait] = true 阻塞到进程退出（main 用）；测试传 false 并自行 stop。 */
    fun start(wait: Boolean = true): ApplicationEngine {
        val engine = embeddedServer(Netty, port = port) {
            // 截图帧是几百 KB 的 base64，必须放开默认帧上限（默认 64KB）
            install(WebSockets) { maxFrameSize = Long.MAX_VALUE }
            routing {
                webSocket("/ws") { handleClient() }
            }
        }
        engine.start(wait = wait)
        return engine
    }

    private suspend fun WebSocketSession.handleClient() {
        if (!client.compareAndSet(null, this)) {
            close(CloseReason(CloseReason.Codes.NORMAL, "another client is connected"))
            return
        }
        try {
            if (!authenticate()) return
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

    /**
     * 首条消息必须是 Hello 且 pin 正确，否则断开。
     *
     * 失败时先发错误帧再**显式正常关闭**（而不是抛异常让 Ktor 带着缓冲帧硬关），
     * 否则客户端可能先看到断开、拿不到 E_AUTH。
     */
    private suspend fun WebSocketSession.authenticate(): Boolean {
        val first = withTimeoutOrNull(10_000) {
            val frame = incoming.receive()
            frame as? Frame.Text ?: throw IllegalArgumentException("binary frame")
        } ?: throw IllegalArgumentException("auth timeout")

        when (val msg = decodeMessageOrNull(first.readText())) {
            is Hello ->
                if (msg.pin != pin) {
                    sendJson(Error("E_AUTH", "pin mismatch"))
                    close(CloseReason(CloseReason.Codes.NORMAL, "pin mismatch"))
                    return false
                }
            null -> {
                sendJson(Error("E_BAD_FRAME", "malformed hello"))
                close(CloseReason(CloseReason.Codes.NORMAL, "malformed hello"))
                return false
            }
            else -> throw IllegalArgumentException("expected hello, got ${msg::class.simpleName}")
        }
        return true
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
            if (frame !is Frame.Text) continue
            val text = frame.readText()
            // 容错：坏帧 / 未知 type 记日志跳过，绝不中断整条事件流（protocol.md 第 1 节）
            val msg = decodeMessageOrNull(text)
            if (msg == null) {
                println("[daemon] dropping undecodable frame: ${text.take(80)}")
                continue
            }
            // Output 帧很频繁，只记非输出帧便于排障
            if (msg !is Output) println("[daemon] <- ${msg::class.simpleName}")
            when (msg) {
                is Prompt -> tmux.sendLine(msg.text)
                is ScreenshotReq -> {
                    // 截图含 AWT/权限副作用：放 IO 线程 + 超时兜底。
                    // Robot 在无 WindowServer 访问的进程里会永久阻塞，超时后降级为
                    // E_SCREENSHOT，绝不让接收循环被拖死。
                    val shot = withTimeoutOrNull(CAPTURE_TIMEOUT_MS) {
                        withContext(Dispatchers.IO) { runCatching { ScreenCapture.capturePngBase64() } }
                    }
                    when {
                        shot == null -> {
                            println("[daemon] screenshot timed out after ${CAPTURE_TIMEOUT_MS}ms")
                            sendJson(Error("E_SCREENSHOT", "capture timed out"))
                        }
                        shot.isSuccess -> sendJson(Screenshot(shot.getOrThrow()))
                        else -> {
                            println("[daemon] screenshot failed: ${shot.exceptionOrNull()}")
                            sendJson(Error("E_SCREENSHOT", shot.exceptionOrNull()?.message ?: "capture failed"))
                        }
                    }
                }
                is Ping -> sendJson(Pong(msg.ts))
                else -> sendJson(Error("E_UNSUPPORTED", "unexpected message"))
            }
        }
    }

    private suspend fun WebSocketSession.sendJson(message: AirMessage) =
        send(Frame.Text(encodeMessage(message)))
}

fun main(args: Array<String>) {
    val port = args.getOption("--ws-port")?.toIntOrNull() ?: 8080
    val pin = args.getOption("--pin") ?: error("missing --pin")
    // 会话名可覆盖，避免撞上开发机已有的 tmux 会话
    val session = args.getOption("--session") ?: "aircontrol"
    // 必须在 Netty 协程启动前，用普通线程把 AWT Toolkit 初始化好
    ScreenCapture.warmUp()
    DaemonServer(port = port, pin = pin, tmux = TmuxSession(session)).start()
}

private fun Array<String>.getOption(name: String): String? {
    val idx = indexOf(name)
    return if (idx >= 0 && idx + 1 < size) this[idx + 1] else null
}
