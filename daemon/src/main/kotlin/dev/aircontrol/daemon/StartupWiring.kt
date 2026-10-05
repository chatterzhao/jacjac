package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 搬出来的**（2026-10-05，Step C）。
//
// 启动期接线：换码定时、stdin 监听（判断这一行是不是在回答配对询问）、命令行选项解析。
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
 * 过期就自动换一个新码并打印。
 *
 * 不自动换的话，3 分钟后终端上那串就废了，用户得去重启服务——
 * 那还不如不做有效期。远程桌面软件也是自动轮换的：**屏幕上永远有一串能用的**。
 */
internal fun rotatePinOnExpiry(port: Int, pin: PinCode, onRotated: () -> Unit = {}) {
    if (pin.isFixed) return
    val t = Thread({
        while (true) {
            // 每 5 秒看一次，够及时，也几乎不耗电
            Thread.sleep(5_000)
            // 打印交给 onRotate 回调，这里只管轮换——两处都打会打两遍
            // ⭐ **一次性码一旦失效（过期/被换掉）→ 用它建的连接要断开** ✓✓（用户原话 ✓）
            val rotated = runCatching { pin.refreshIfExpired() }.getOrDefault(false)
            if (rotated) onRotated()   // ⭐ 一次性码失效 → 由调用点按策略断连 ✓
        }
    }, "aircontrol-pin-rotate")
    t.isDaemon = true
    t.start()
}

/**
 * 盯着标准输入：**按回车就换一个新码**。
 *
 * 「Server服务端可点击刷新」在这里就是"按一下回车"——它是个命令行程序，没有按钮。
 *
 * 用守护线程读，且**读不到就静静退出**（比如输出被重定向、或跑在
 * 没有 tty 的环境里）。刷新是便利功能，不能因为它在无终端环境下失败
 * 就把整个服务带崩。
 */
internal fun watchStdinForRefresh(
    pin: PinCode,
    onRotatePerm: (() -> String)? = null,
    gate: PairingGate? = null,
    /** 按 `a` 开主面板时要带上它 ✓（面板据此 attach 到同一个服务 ✓）。 */
    port: Int? = null,
) {
    val t = Thread({
        runCatching {
            val reader = System.`in`.bufferedReader()
            while (true) {
                val line = reader.readLine() ?: break
                val cmd = line.trim().lowercase()
                // 有设备在等着批准时，**这一行先当答复用**——
                // 否则用户敲 y 会被当成"换码"，然后那个设备就白白超时了。
                if (gate?.awaiting == true && (cmd == "y" || cmd == "n")) {
                    val ok = gate.decide(cmd == "y")
                    println(if (cmd == "y") "[daemon] 已允许该设备接入。" else "[daemon] 已拒绝该设备。")
                    if (!ok) println("[daemon] （那个请求已经不在了，可能刚超时。）")
                    continue
                }
                when {
                    // 回车（空行）或 r 都换**临时码**——两种直觉都能用
                    line.isBlank() || cmd == "r" -> if (!pin.isFixed) pin.refresh()
                    // d = 删掉永久码并换一个新的。这是用户说的"除非用户删除"。
                    cmd == "d" -> {
                        val fresh = onRotatePerm?.invoke()
                        println()
                        println("[daemon] ══════════════════════════════════════════════════")
                        if (fresh != null) {
                            println("[daemon] 永久连接码已换新：$fresh")
                            println("[daemon]   旧的那个立刻作废——已经配过的设备令牌不受影响，")
                            println("[daemon]   所以不用重新配对你的手机。")
                        } else {
                            println("[daemon] 没有永久码可换。")
                        }
                        println("[daemon] ══════════════════════════════════════════════════")
                        println()
                    }
                    // a = 打开**主面板**（桌面版Server服务端窗口）✓✓（2026-09-26 加，用户提的"实现主面板"✓）
                    //
                    // 为什么要有这个键 ✗✓：Windows 上主面板的入口只有 `daemon.bat admin` ✓ ——
                    // 而用户是**在终端里跑服务**的 ✓，他永远不会知道那个窗口存在 ✗
                    //（macOS 上双击 .app 就进来了 ✓，所以那边没这个问题 ✓）。
                    // 键选 a（admin）✓：回车/r 换码、d 换永久码、y/n 批准、h 帮助 ✓ —— 都不冲突 ✓。
                    cmd == "a" -> {
                        val existing = AdminWindow.raiseExistingIfAny(InstanceHome.path())
                        if (existing != AdminWindow.Existing.NONE) {
                            println(
                                if (existing == AdminWindow.Existing.RAISED) {
                                    "[daemon] 已经有一个主面板在跑 ✓ —— 把它抬到前面了（不会再开一个 ✓）"
                                } else {
                                    "[daemon] 已经有一个主面板在跑 ✓ —— 但没能把它抬到前台，请在任务栏里找一下 ✓"
                                },
                            )
                        } else {
                            println("[daemon] 正在打开主面板…（桌面版Server服务端窗口；关掉它不会停服务 ✓）")
                            val pid = DesktopAdmin.startAdmin(InstanceHome.path(), port)
                            if (pid == null) println("[daemon] ✗ 主面板没起来 —— 上面的报错是原因 ✓")
                        }
                    }
                    // h = 帮助：终端上没有任何提示的话，没人知道能敲什么
                    cmd == "h" || cmd == "?" -> {
                        println()
                        println("[daemon] 回车/r = 换一个临时连接码（3 分钟那个）")
                        println("[daemon] d      = 删掉永久连接码并换一个新的")
                        println("[daemon] a      = 打开主面板（桌面版Server服务端窗口：看状态、启停服务、看日志）")
                        println("[daemon] y / n  = 有设备等着批准时，允许 / 拒绝")
                        println("[daemon] h      = 显示这段帮助")
                        println()
                    }
                }
            }
        }
    }, "aircontrol-stdin")
    t.isDaemon = true
    t.start()
}

internal fun Array<String>.getOption(name: String): String? {
    val idx = indexOf(name)
    return if (idx >= 0 && idx + 1 < size) this[idx + 1] else null
}
