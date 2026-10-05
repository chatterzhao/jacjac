package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 搬出来的**（2026-10-05，Step B）。
//
// 打印启动横幅：连接卡、二维码、怎么用、分节标题。 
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
 * 一张**能照抄的连接卡**：所有可用地址 + 两种连接码。
 *
 * 顺序是**从最可能可用到最不可能**：
 * Tailscale → 局域网 → 公网。
 * 用户不需要理解为什么，照着从上往下试就行。
 */
internal fun printConnectCard(
    port: Int,
    pin: PinCode,
    server: DaemonServer,
): List<dev.aircontrol.daemon.desktop.ConnectCardFile.CardRow> {
    val pre = Preflight.inspect()
    val perm = server.permDisplay()

    // 顺序 = **能用范围从大到小**：
    //   Tailscale（任何网络、无需配置）
    //   → 公网（任何网络、但端口要放行）
    //   → 局域网（只有同一个网络时能用）
    //
    // ⚠️ 局域网**不能排前面**：云服务器的内网地址（10.x）对手机是**不可达**的，
    // 而它偏偏是唯一"看起来像本机地址"的那条，用户会先试它然后以为坏了
    // （实测：一台腾讯云机器上，卡片第一行给的是 10.0.0.12，纯粹浪费时间）。
    /**
     * 一行地址 ✓（**主机与端口分开** ✓ —— 2026-09-25 按用户要求③ ✓：
     * "既然Client客户端是分开填的 ✓ 那么Server服务端也要分开显示 ✓"）。
     */
    data class Addr(val label: String, val host: String, val port: Int, val note: String) {
        fun toCardRow() = dev.aircontrol.daemon.desktop.ConnectCardFile.CardRow(label, host, port, note)
    }
    val rows = mutableListOf<Addr>()
    pre.tailscaleIps.firstOrNull()?.let {
        rows += Addr("Tailscale", it, port, "任何网络可用，无需配置")
    }
    pre.publicIps.firstOrNull()?.let {
        rows += Addr("公网", it, port, "任何网络可用，端口要放行")
    }
    if (rows.isEmpty()) {
        // 没有 Tailscale 也没有公网 → 只剩局域网可试，那就排第一
        pre.lanIps.firstOrNull()?.let {
            rows += Addr("局域网", it, port, "手机需与它同一个网络")
        }
    } else {
        pre.lanIps.firstOrNull()?.let {
            rows += Addr("局域网", it, port, "同一个 Wi-Fi 时最快")
        }
    }

    // ⚠️ **不能用 padEnd 对齐**：中文是双宽字符，按"字符个数"补空格
    // 出来的框线是歪的（实测第一版就是歪的）。要按**显示宽度**算。
    // 宽度按**最长那行**定：地址行 = 2 + 10 + 24 + 备注(最多 13 字 = 26 显示宽)
    val W = 66
    fun pad(text: String, width: Int): String {
        // 显式 Int：sumOf 的 Int/Long 两个重载会歧义（编译报错过）
        val shown: Int = text.fold(0) { acc, c -> acc + if (c.code > 0x2E7F) 2 else 1 }
        return text + " ".repeat(maxOf(0, width - shown))
    }
    fun row(text: String) = println("  ║ " + pad(text, W - 2) + " ║")

    println()
    println("  ╔" + "═".repeat(W) + "╗")
    row("用手机连这个")
    println("  ╠" + "═".repeat(W) + "╣")
    row("地址（从上往下试，上面那条最可能通）")
    if (rows.isEmpty()) {
        row("  （没检测到任何可用地址）")
    } else {
        rows.forEach { a ->
            row("  " + pad(a.label, 10) + pad("${a.host}:${a.port}", 24) + a.note)
        }
    }
    println("  ╠" + "═".repeat(W) + "╣")
    // ⚠️ **两栏必须能分清** ✓✓（2026-09-26 改 ✓）：
    // 这两行是【两个不同的对象】—— 一行是 `--pin` 给的固定码 ✓、
    // 一行是界面自己生成的永久码（`PermCode` 存储 ✓）。原来两行都叫"永久"✗，
    // 读者会以为是同一个东西 ✓ ⇒ 现在分别标「永久(参数)」「永久(界面)」✓。
    row("连接码")
    // ⚠️⚠️ **这一栏也要看 ** ✓✓（2026-09-26 修 ✓）：
    // 原来它【无条件】把 `pin.code` 贴成"临时"✗ ⇒ 用 `--pin` 启动时，
    // 同一个码在上一条日志里写着"固定，不过期"✓、在这里却写着"3 分钟，连一次就换"✗
    // ⇒ 一份横幅自相矛盾 ✓（与 `/local/code` 那处是同一个 bug 的两个副本 ✓）。
    if (pin.isFixed) {
        row("  永久(参数)  " + pad(pin.code, 10) + "固定，不过期（--pin 指定的）")
    } else {
        row("  临时  " + pad(pin.code, 10) + "3 分钟，连一次就换")
    }
    if (perm.isNotEmpty()) {
        row("  永久(界面)  " + pad(perm, 10) + "按 d 可删掉重生成")
    } else {
        row("  永久(界面)  " + pad("（已生成过）", 10) + "只存哈希读不回来，按 d 换一个")
    }
    println("  ╚" + "═".repeat(W) + "╝")
    println()
    println("  新设备首次连接时，需要在这个终端按 y 同意（无终端就 echo y > ${defaultHome().resolve("approve")}）。")

    // ── 从访达双击启动时，把上面这些**变成看得见的窗口** ✓ ────────────────────
    //
    // 背景（用户实测反馈 ✗）：打包成 .app 之后它是隐形的 ✓，提示只进 stdout ✓
    //（从访达启动时那些字进了系统日志 ✗，用户一个字看不到 ✓）→ 体验是
    // "双击 → 弹授权 → 授权完什么都不发生 → 再点还是没界面" ✗✓。
    // 而且 TCC 权限**授了必须重启才生效** ✓ —— 窗口里会实时显示状态并**自动重启** ✓。
    // ── 卡片落档：给**Server服务端窗口**读 ✓ ──────────────────────────────────────
    //
    // 窗口以前是"服务进程自己弹"的 ✓，所以码直接在手里 ✓；现在窗口可能是个**独立的Server服务端窗口进程** ✗，
    // 它没有码 ✓ —— 而码恰恰是用户开这个窗口的唯一目的 ✓。所以在这里写一份 ✓。
    //
    // 写在这里而不是启动处：**只有这一个函数同时握着"码"和"地址行"** ✓ ——
    // 换个地方写就得再算一遍地址 ✗，而"窗口里显示的码连不上"是最难查的那种 ✗。
    // 顺手把地址行交给 server 存着 ✓ —— 换码时要用它重写卡片 ✓（见 refreshConnectCardForCurrentMode ✓）。
    // ⚠️ **主机与端口分开传** ✓✓（`Addr.host` 现在是纯主机 ✓、端口单独一个字段 ✓）——
    // 见 `ConnectCardFile.CardRow` 的注释（用户要求③ ✓）。
    server.connectCardRows = rows.map { it.toCardRow() }
    // ⚠️ **连接串** ✓✓（用户要求"Server服务端要实现二维码" ✓）—— 和命令行横幅里那条**同一个函数**拼 ✓
    // （`PairingQr.connectUri` ✓），这样"横幅上能扫、窗口里也能扫" ✓ 不会两套说法 ✓。
    val cardUri = PairingQr.connectUri(PairingQr.advertiseHost(), port, pin.code, "")
    ConnectCardFile.write(
        InstanceHome.file(ConnectCardFile.FILE_NAME),
        pin.code,
        rows.map { it.toCardRow() },
        null,
        cardUri,
    )
    println()

    return rows.map { it.toCardRow() }
}

/**
 * 打印**当前**的连接码与二维码。
 *
 * 码会变（3 分钟过期、或连接一次即废），所以这不是"启动时说一次就完了"，
 * 每次换码都要重新打一遍——用户是照着终端输的，屏幕上那份必须是最新的。
 */
internal fun printPairing(
    port: Int,
    pin: PinCode,
    sessionForHint: String = "aircontrol",
    tls: TlsIdentity.Material? = null,
    wssPort: Int? = null,
) {
    val host = PairingQr.advertiseHost()
    // 开了加密就**把加密端口与指纹写进连接串** —— 手机照着它连，才知道该走 wss、
    // 该固定哪个证书。不写的话手机只能连明文端口，加密就白开了。
    val tlsOn = tls != null && wssPort != null
    val uriPort = if (tlsOn) wssPort!! else port
    val uri = PairingQr.connectUri(host, uriPort, pin.code, if (tlsOn) tls!!.fingerprintSha256 else "")
    println()
    if (pin.isFixed) {
        println("[daemon] 连接码 ${pin.code}（固定，不过期——仅开发用）")
    } else {
        val secs = pin.remainingMs() / 1000
        println("[daemon] 连接码 ${pin.code}（${secs / 60} 分 ${secs % 60} 秒内有效，连接一次即失效）")
    }
    println("[daemon] 手机扫码即连：")
    println(PairingQr.renderAscii(uri))
    println("[daemon] $uri")
    println("[daemon] 换一个码：直接按回车。")
}

/**
 * 分节标题 ✓ —— 终端输出**按用途分三层**：连接信息 → 本机状态 → 怎么用 ✓
 *（2026-09-26 用户提的："打印的信息有些重复的，应该整理分层" ✓）。
 *
 * 为什么值得统一：分节标题以前各处手写 `── xxx ───` ✓，横线长度不一、有的还有的前后空行不对 ✓，
 * 于是屏幕上看起来像"一堆并列的段落" ✗，而不是"三节" ✓。
 */
internal fun section(title: String) {
    println()
    println("[daemon] ── $title " + "─".repeat(maxOf(2, 44 - title.length)))
}

/**
 * 「怎么用」那一节 ✓ —— 版本、这个窗口的规矩、以及**下次怎么起**。
 *
 * ⚠️ 从 [printPairing] 里搬出来的 ✗✓（2026-09-26 用户提的"打印信息该分层" ✓）：
 * 原来这段跟在二维码后面 ✓ —— 于是"连接信息"和"怎么操作这个程序"混在一块 ✓，
 * 而它其实**每次换码都会被重打一遍** ✗（换码重打的是整张卡 ✓）——
 * 那些话（版本、关窗口=停止）说一次就够 ✓。
 */
internal fun printHowTo(port: Int, sessionForHint: String) {
    println("[daemon] AirControl Server服务端 v$DAEMON_VERSION")
    println("[daemon] Server服务端是个命令行程序：它就跑在这个终端窗口里。")
    println("[daemon] 连接码显示在上面，Client客户端连的时候抄那串（或直接扫二维码）。")
    println("[daemon] 关掉这个窗口 = 停止 Server服务端。")
    // ★ 主面板的入口 ✓（2026-09-26 加，用户提的"实现主面板"✓）：
    // 这个窗口里**只提一句**就够 ✓ —— 上面那行帮助 `h` 里也有 ✓，两处都看得见 ✓。
    println("[daemon] 想要桌面窗口（看状态 / 启停服务 / 看日志）：按 a")
    println("[daemon] 下次启动（复制这条粘进终端）：")
    println("[daemon]     aircontrol-daemon --ws-port $port --session $sessionForHint")
}
