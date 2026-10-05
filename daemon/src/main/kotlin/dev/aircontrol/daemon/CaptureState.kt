package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 搬出来的**（2026-10-05，Step C）。
//
// 屏幕采集的状态：失败过要说、好了也要能自己好；以及它对应的那一帧。
// 体是原样的（含注释）；只为跨文件补了可见性。

import kotlinx.serialization.json.JsonPrimitive
import dev.aircontrol.daemon.approval.ApprovalBroker
import dev.aircontrol.daemon.integration.AgentIntegration
import dev.aircontrol.daemon.integration.AgentProvider
import dev.aircontrol.daemon.integration.AgentSpec
import dev.aircontrol.daemon.agent.acp.AcpApproval
import dev.aircontrol.daemon.agent.acp.AcpClient
import dev.aircontrol.daemon.agent.acp.AcpClientState
import dev.aircontrol.daemon.agent.claude.ClaudeOnce
import dev.aircontrol.daemon.agent.codex.CodexEvent
import dev.aircontrol.daemon.agent.codex.CodexSession
import dev.aircontrol.daemon.agent.claude.ClaudeOneShotSession
import dev.aircontrol.daemon.agent.acp.AcpBusyException
import dev.aircontrol.daemon.agent.acp.AcpTranscriptEntry
import dev.aircontrol.daemon.integration.IntegrationSelector
import dev.aircontrol.daemon.pairing.PairingQr
import dev.aircontrol.daemon.setup.StopCli
import dev.aircontrol.daemon.setup.AiProfile
import dev.aircontrol.daemon.setup.AiSetupCli
import dev.aircontrol.daemon.setup.DepsCli
import dev.aircontrol.daemon.setup.ShellConfig
import dev.aircontrol.daemon.dist.ReleaseFeed
import dev.aircontrol.daemon.dist.UpdateProbeCache
import dev.aircontrol.daemon.desktop.AdminWindow
import dev.aircontrol.daemon.desktop.ConnectCardFile
import dev.aircontrol.daemon.desktop.ConnectCount
import dev.aircontrol.daemon.desktop.ConnectedDevices
import dev.aircontrol.daemon.desktop.DesktopAdmin
import dev.aircontrol.daemon.desktop.InputStateFile
import dev.aircontrol.daemon.desktop.SessionOwners
import dev.aircontrol.daemon.desktop.PermissionWatch
import dev.aircontrol.daemon.desktop.ServiceStatus
import dev.aircontrol.daemon.desktop.StatusFloater
import dev.aircontrol.daemon.protocol.AiProfileInfo
import dev.aircontrol.daemon.protocol.AiProfiles
import dev.aircontrol.daemon.protocol.AirMessage
import dev.aircontrol.daemon.protocol.DAEMON_VERSION
import dev.aircontrol.daemon.protocol.ApprovalDecision
import dev.aircontrol.daemon.protocol.AwaitingApproval
import dev.aircontrol.daemon.protocol.ApprovalRequest
import dev.aircontrol.daemon.protocol.AcpAuth
import dev.aircontrol.daemon.protocol.AcpCancel
import dev.aircontrol.daemon.protocol.AcpEvent
import dev.aircontrol.daemon.protocol.AcpHistory
import dev.aircontrol.daemon.protocol.AcpSync
import dev.aircontrol.daemon.protocol.AcpPlanEntryInfo
import dev.aircontrol.daemon.protocol.AcpPrompt
import dev.aircontrol.daemon.protocol.AcpAuthMethodInfo
import dev.aircontrol.daemon.protocol.AcpCommandInfo
import dev.aircontrol.daemon.protocol.AcpState
import dev.aircontrol.daemon.protocol.AcpTurnDone
import dev.aircontrol.daemon.protocol.AgentOption
import dev.aircontrol.daemon.protocol.AgentState
import dev.aircontrol.daemon.protocol.Agents
import dev.aircontrol.daemon.protocol.Error
import dev.aircontrol.daemon.files.FileReader
import dev.aircontrol.daemon.files.FileWriter
import dev.aircontrol.daemon.protocol.FileChunk
import dev.aircontrol.daemon.protocol.FileContent
import dev.aircontrol.daemon.protocol.FileDownload
import dev.aircontrol.daemon.protocol.FileEntry
import dev.aircontrol.daemon.protocol.FileList
import dev.aircontrol.daemon.protocol.FileListResult
import dev.aircontrol.daemon.protocol.FileRead
import dev.aircontrol.daemon.protocol.FileUploadBegin
import dev.aircontrol.daemon.protocol.FileUploadChunk
import dev.aircontrol.daemon.protocol.FileUploadResult
import dev.aircontrol.daemon.files.FileSearch as LocalFileSearch
import dev.aircontrol.daemon.protocol.FileSearch
import dev.aircontrol.daemon.protocol.FileWrite
import dev.aircontrol.daemon.protocol.FileWriteResult
import dev.aircontrol.daemon.protocol.FileSearchResult
import dev.aircontrol.daemon.protocol.ForgetSession
import dev.aircontrol.daemon.protocol.Hello
import dev.aircontrol.daemon.protocol.ListAiProfiles
import dev.aircontrol.daemon.protocol.ListTerminals
import dev.aircontrol.daemon.protocol.Paired
import dev.aircontrol.daemon.protocol.RevokeDevice
import dev.aircontrol.daemon.protocol.NewSession
import dev.aircontrol.daemon.protocol.ReopenSession
import dev.aircontrol.daemon.protocol.MIN_SUPPORTED_CLIENT_PROTOCOL
import dev.aircontrol.daemon.protocol.Output
import dev.aircontrol.daemon.protocol.Ping
import dev.aircontrol.daemon.protocol.Pong
import dev.aircontrol.daemon.protocol.Prompt
import dev.aircontrol.daemon.input.HostInput
import dev.aircontrol.daemon.protocol.Screenshot
import dev.aircontrol.daemon.protocol.ScreenshotReq
import dev.aircontrol.daemon.protocol.SessionInfo
import dev.aircontrol.daemon.protocol.Sessions
import dev.aircontrol.daemon.protocol.OpenAgent
import dev.aircontrol.daemon.protocol.SwitchSession
import dev.aircontrol.daemon.protocol.airMessageJson
import dev.aircontrol.daemon.protocol.decodeMessageOrNull
import dev.aircontrol.daemon.protocol.encodeMessage
import dev.aircontrol.daemon.screenshot.ScreenCapture
import dev.aircontrol.daemon.screen.Capturers
import dev.aircontrol.daemon.screen.FrameEncoders
import dev.aircontrol.daemon.screen.JpegEncoder
import dev.aircontrol.daemon.screen.ScreenPacing
import dev.aircontrol.daemon.screen.ScreenQuality
import dev.aircontrol.daemon.screen.ScreenStats
import dev.aircontrol.daemon.screen.ScreenSendDelay
import dev.aircontrol.daemon.screen.ScreenStreamer
import dev.aircontrol.daemon.terminal.PtySession
import dev.aircontrol.daemon.terminal.TakeoverRegistry
import dev.aircontrol.daemon.terminal.worthRemembering
import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.mergeSessionList
import dev.aircontrol.daemon.terminal.TmuxInstaller
import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.engine.ApplicationEngineEnvironment
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.engine.connector
import io.ktor.server.engine.applicationEngineEnvironment
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.origin
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.jsonPrimitive
import dev.aircontrol.daemon.protocol.TerminalInfo
import dev.aircontrol.daemon.protocol.Terminals
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference


/**
 * "屏幕上能做什么"那一帧的**构造** ✓✓ —— 抽成**纯函数**，所以能单测 ✓（2026-09-25 ✓）。
 *
 * 为什么值得抽 ✓：这东西原来是内联在 `sendScreenState()` 里的 ✓ —— 于是"采集失败时界面能不能
 * 拿到原因、能不能显示「去开权限」"这件事**只能靠真机赌时序**来验 ✗（我这轮就这么赌输了一次 ✓：
 * 状态帧是 attach 时推的，探针**订阅晚了一步**就永远看不到 ✓—— SharedFlow 没有 replay ✓，
 * 这是项目里记过好几次的坑 ✓）。抽出来之后，字段齐不齐、语义对不对，**一条单测就钉住了** ✓✓。
 */
internal fun screenStateFrame(
    clickAvailable: Boolean,
    clickReason: String,
    clickOpenSettings: Boolean,
    textAvailable: Boolean,
    textReason: String,
    captureFailure: String?,
    captureOpenSettings: Boolean,
    /**
     * 本机的连接码是不是【永久码】。Client客户端据此换措辞。
     *
     * 为什么要推给Client客户端：永久码不过期、不轮换；临时码才是
     * "3 分钟过期、用一次作废、按回车能换一个"。以前两边各自假设，
     * 同一件事有四处说法，其中三处会说错。推这一个字段就不必猜了。
     */
    codePermanent: Boolean = false,
    /**
     * **此刻宿主的前台窗口是谁**（`hostInput.foregroundInfo()` 的结果 ✓）。
     *
     * 为什么要推给Client客户端 ✗：`text` / `key` 的落点**由系统前台决定** ✗ ——
     * 实测（`docs/testing.md` §27）：前台是终端 ⇒ 字真的进了终端 ✓；
     * 前台是浏览器 ⇒ **同一段代码把那串命令打进了浏览器** ✗。
     * 而用户的心智模型是"字会进我在 AirControl 里看到的那个终端" ✓ ——
     * **两边各自假设，就会说错话** ✗（与 `codePermanent` 那条注释同一个道理 ✓）。
     *
     * 空串 = 这个平台拿不到（Wayland / 没装 x11-utils / 无图形会话 ✓）⇒
     * **界面就不显示这一句** ✓（不冒充 ✓）。
     */
    foreground: String = "",
): String = buildJsonObject {
    put("type", "input")
    put("codePermanent", codePermanent)
    put("foreground", foreground)
    putJsonObject("click") {
        put("available", clickAvailable)
        put("reason", clickReason)
        // 「去开权限」这个按钮**只在那一页真能解决问题时**才让界面显示 ✓。
        put("openSettings", clickOpenSettings)
    }
    putJsonObject("text") {
        put("available", textAvailable)
        put("reason", textReason)
    }
    putJsonObject("screen") {
        put("available", captureFailure == null)
        put("reason", captureFailure ?: "")
        // 只有"有那一页、而且确实是因为它失败"时才让界面给按钮 ✓（别的失败给按钮=让用户白跑 ✓）。
        put("openSettings", captureFailure != null && captureOpenSettings)
    }
}.toString()

/**
 * 采集状态的小状态机 ✓✓（2026-09-25 加，为一次真事故 ✓）。
 *
 * 事故经过 ✓：这里原来只是**一个只写不清零的字段** ✗ —— 失败时写原因 ✓，之后永远不清 ✓ →
 * 只要失败过一次（最常见：**当时还没给「屏幕录制」权限** ✓），**以后每次连接**都告诉手机
 * "画面出不来" ✗，哪怕权限早给了、画面早就好了 ✓。
 * 用户的原话就是：**"安装过开启过还是提醒"** ✓ —— 而系统设置里确实是开的 ✓。
 *
 * 三条规矩 ✓：新连接重新给机会 ✓ / 这一帧成了之前的毛病不算 ✓ / 状态没变就不推 ✓。
 * 抽成纯类 ✓：这三条**都能单测** ✓（原来那个字段的行为只能靠真机撞 ✓）。
 */
internal class CaptureState {
    var failure: String? = null
        private set

    /** 新连接：重新给一次机会 ✓（上次失败不该跟着这一次 ✓）。 */
    fun reset() {
        failure = null
    }

    /** 采集失败 ✓。@return 状态**是否变化**（变了才需要推给手机 ✓）。 */
    fun onFailure(message: String): Boolean {
        val changed = failure != message
        failure = message
        return changed
    }

    /** 这一帧采集成功了 ✓ → 之前的毛病一笔勾销 ✓。@return 是否从"有毛病"变成了"好了" ✓。 */
    fun onFrameOk(): Boolean {
        val healed = failure != null
        failure = null
        return healed
    }
}
