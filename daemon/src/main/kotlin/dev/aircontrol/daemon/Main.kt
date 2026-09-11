package dev.aircontrol.daemon

import dev.aircontrol.daemon.approval.ApprovalBroker
import dev.aircontrol.daemon.integration.BrainIntegration
import dev.aircontrol.daemon.integration.IntegrationSelector
import dev.aircontrol.daemon.protocol.AirMessage
import dev.aircontrol.daemon.protocol.ApprovalDecision
import dev.aircontrol.daemon.protocol.ApprovalRequest
import dev.aircontrol.daemon.protocol.Error
import dev.aircontrol.daemon.protocol.Hello
import dev.aircontrol.daemon.protocol.Output
import dev.aircontrol.daemon.protocol.Ping
import dev.aircontrol.daemon.protocol.Pong
import dev.aircontrol.daemon.protocol.Prompt
import dev.aircontrol.daemon.protocol.Screenshot
import dev.aircontrol.daemon.protocol.ScreenshotReq
import dev.aircontrol.daemon.protocol.airMessageJson
import dev.aircontrol.daemon.protocol.decodeMessageOrNull
import dev.aircontrol.daemon.protocol.encodeMessage
import dev.aircontrol.daemon.screenshot.ScreenCapture
import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.http.ContentType
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.atomic.AtomicReference

/** 单次截图的上限；超时按 E_SCREENSHOT 降级（见 incomingLoop）。 */
private const val CAPTURE_TIMEOUT_MS = 5_000L

/** 钩子桥：没有手机在线/迟迟不答复时交还给 CLI 自己的确认流程。 */
private const val HOOK_DEFER = "{}"

/**
 * Phase 0/1 daemon：单客户端 WS 服务 + AI CLI 接入阶梯（ADR-8）。
 *
 * - WS：终端推送与命令接收
 * - HTTP `/hook/permission`：Claude Code PreToolUse hook 的落点，把批准请求**递到人面前**
 *
 * 裁决权始终在 CLI：超时、无客户端、断线都返回「没意见」，由 CLI 自身策略接管。
 */
class DaemonServer(
    private val port: Int,
    private val pin: String,
    private val tmux: TmuxSession = TmuxSession(),
    private val integration: BrainIntegration = BrainIntegration.PTY,
    private val broker: ApprovalBroker = ApprovalBroker(),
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
                post("/hook/permission") { call.handleHookRequest() }
            }
        }
        engine.start(wait = wait)
        return engine
    }

    // ---- WS ----

    private suspend fun WebSocketSession.handleClient() {
        if (!client.compareAndSet(null, this)) {
            close(CloseReason(CloseReason.Codes.NORMAL, "another client is connected"))
            return
        }
        try {
            if (!authenticate()) return
            tmux.ensureSession()
            // 先告诉手机「本机大脑能提供什么」，UI 据此适配（ADR-8）
            sendJson(integration.toCapabilities())
            // 推送与接收各占一个协程，WS 全双工
            val pushJob = launch { pushLoop() }
            incomingLoop()
            pushJob.cancel()
        } catch (_: ClosedReceiveChannelException) {
            // 客户端正常断开
        } finally {
            // 在途审批随连接作废：不当作「拒绝」，交还 CLI 自己处理
            broker.cancelAll()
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

    /** 接收循环：prompt / screenshot / approval / ping。 */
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
                is ScreenshotReq -> handleScreenshot()
                is ApprovalDecision -> {
                    if (!broker.decide(msg.id, msg.allow)) {
                        sendJson(Error("E_APPROVAL_STALE", "该审批已失效或已被处理"))
                    }
                }
                is Ping -> sendJson(Pong(msg.ts))
                else -> sendJson(Error("E_UNSUPPORTED", "unexpected message"))
            }
        }
    }

    private suspend fun WebSocketSession.handleScreenshot() {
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

    private suspend fun WebSocketSession.sendJson(message: AirMessage) =
        send(Frame.Text(encodeMessage(message)))

    /** 从路由协程推消息给手机；无连接返回 false。 */
    private suspend fun pushToClient(message: AirMessage): Boolean {
        val ws = client.get() ?: return false
        return runCatching { ws.send(Frame.Text(encodeMessage(message))) }.isSuccess
    }

    // ---- 钩子桥（L2：Claude Code hooks） ----

    /**
     * Claude Code `PreToolUse` hook 的落点。
     *
     * 把批准请求递给手机并**阻塞**等待；拿到决定就回灌 hook 响应，
     * 超时/无客户端则返回 `{}`（没意见），由 Claude Code 自己的确认流程接管。
     */
    private suspend fun ApplicationCall.handleHookRequest() {
        val body = runCatching { receiveText() }.getOrDefault("")
        if (client.get() == null) {
            // 没有手机在线：不拦，交还 CLI 自己的确认流程
            respondText(HOOK_DEFER, ContentType.Application.Json)
            return
        }
        val (tool, detail) = describeHookRequest(body)
        val id = "ap-${System.nanoTime()}"
        val decision = broker.awaitDecision(id) {
            pushToClient(
                ApprovalRequest(
                    id = id,
                    tool = tool,
                    detail = detail,
                    deadlineMs = ApprovalBroker.DEFAULT_TIMEOUT_MS,
                ),
            )
        }
        respondText(hookResponse(decision), ContentType.Application.Json)
    }

    /** 从 Claude Code 的 hook 报文里取出「工具名 + 完整请求内容」（不截断）。 */
    private fun describeHookRequest(body: String): Pair<String, String> {
        val obj = runCatching { airMessageJson.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return "unknown" to body
        val tool = obj["tool_name"]?.jsonPrimitive?.contentOrNull ?: "unknown"
        val input = obj["tool_input"]
        val detail = when (input) {
            null -> ""
            is JsonObject -> input["command"]?.jsonPrimitive?.contentOrNull
                ?: airMessageJson.encodeToString(JsonElement.serializer(), input)
            else -> input.toString()
        }
        return tool to detail
    }

    /**
     * 回灌给 Claude Code 的 hook 响应。
     * `null`（超时/无客户端/断线）返回 `{}`——即「没意见」，不替 CLI 裁决。
     */
    private fun hookResponse(decision: Boolean?): String = when (decision) {
        true -> """{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"allow","permissionDecisionReason":"AirControl: 手机已批准"}}"""
        false -> """{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"deny","permissionDecisionReason":"AirControl: 手机已拒绝"}}"""
        null -> HOOK_DEFER
    }
}

fun main(args: Array<String>) {
    val port = args.getOption("--ws-port")?.toIntOrNull() ?: 8080
    val pin = args.getOption("--pin") ?: error("missing --pin")
    // 会话名可覆盖，避免撞上开发机已有的 tmux 会话
    val session = args.getOption("--session") ?: "aircontrol"
    val requested = args.getOption("--integration") ?: "auto"
    // 必须在 Netty 协程启动前，用普通线程把 AWT Toolkit 初始化好
    ScreenCapture.warmUp()
    val tmux = TmuxSession(session)
    val selection = IntegrationSelector.select(requested, tmux)
    println("[daemon] 接入层 ${selection.integration.id}：${selection.reason}")
    DaemonServer(port = port, pin = pin, tmux = tmux, integration = selection.integration).start()
}

private fun Array<String>.getOption(name: String): String? {
    val idx = indexOf(name)
    return if (idx >= 0 && idx + 1 < size) this[idx + 1] else null
}
