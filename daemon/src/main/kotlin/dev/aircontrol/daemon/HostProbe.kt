package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 搬出来的**（2026-10-05，Step B）。
//
// 探本机：屏幕采集能不能用、输入注入的状态快照、第二个实例的文案。 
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
 * 「这个实例目录已经有活实例了」那句话 —— 早期拦和写记录时拦**共用同一句** ✓。
 *
 * 为什么要共用：两处各写一份迟早会分叉 ✓，而这个场景最怕的就是**说得不一样** ✓
 *（用户看到两个版本的同一件事，就不知道该信哪个 ✓）。
 */
/** 把Server服务端当前的能力位翻成一个快照 ✓（服务写文件用 ✓；窗口只读不写 ✓）。 */
/**
 * **真抓一帧**（＋查"整屏同色"）—— 判据与 `Capturers.select` 内部那条**完全一致** ✓（不另立一套 ✗）。
 *
 * ⚠️ **它很贵** ✗✓（建/抓/关一个采集器 ✓）⇒ 调用方**必须**走 [macScreenProbeCached] 的缓存 ✓，
 *   别每轮直接调它 ✗（那样实测吃到 22% CPU ✓）。
 *
 * ⚠️ **为什么不干脆只信 preflight** ✗✓（那是更早修过的病 ✓）：
 *   ① preflight 的结果**被 macOS 按进程缓存** ✓ ⇒ 用户刚在系统设置里打开，问它**还是旧答案** ✗；
 *   ② 它答不了"**这个进程**到底拿不拿得到画面" ✗（授权可能算在启动它的那个 App 上 ✓）；
 *   ③ 没权限时采集**不抛异常** ✗ ⇒ 降级到 AWT Robot ⇒ **一张整屏同色的图** ✓
 *      ⇒ 只看"抓成功了吗"会把**黑屏报成 ✅** ✗（2026-09-25 在 Windows 上修过同一个病 ✓）。
 */
internal fun macScreenProbeNow(): Pair<Boolean, String> = runCatching {
        runCatching {
            val sel = dev.aircontrol.daemon.screen.Capturers.select(320)
            try {
                val pixels = sel.capturer.capture()
                if (dev.aircontrol.daemon.screen.Capturers.isUniform(pixels)) {
                    // ⚠️ 同色**不等于**一定没权限 ✓（也可能真是一张空桌面 ✓）—— 所以话要说得像人话 ✓，
                    //    不能一口咬定"你没授权" ✗（那正是用户抱怨过的"照着提示去开，发现早开好了"✓）。
                    false to (
                        "**抓得到画面，但整屏是一个颜色** —— 多半是**屏幕录制权限**没真的生效 ✓" +
                            "（也可能桌面本来就是空的 ✓）。macOS 把这条授权算在**启动Server服务端的那个 App** 上" +
                            "（比如「终端」或 VS Code ✓）—— 去 系统设置 → 隐私与安全性 → **屏幕录制** 里" +
                            "**给那个 App 打勾** ✓；给完要**退出再启动**（已经跑着的进程拿不到新给的权限 ✓）。"
                        )
                } else {
                    true to (
                        "**画面真的能看到** ✓（已试抓一帧 ✓）。" +
                            "⚠️ 系统设置里「AirControl」那条**可能是关的** ✓ —— 这**不代表**用不了 ✓：" +
                            "macOS 把这条授权算在**启动Server服务端的那个 App** 上（终端 / VS Code ✓）。"
                        )
                }
            } finally {
                runCatching { sel.capturer.close() }
            }
        }.getOrElse { e ->
            false to (
                "**抓不到画面**：${e.message ?: e::class.simpleName}。" +
                    "macOS 上两种采集后端都要「屏幕录制」权限 —— 去 系统设置 → 隐私与安全性 → 屏幕录制 里放行 ✓" +
                    "（授权算在**启动Server服务端的那个 App** 上 ✓，给完要**退出再启动** ✓）。"
                )
        }
}.getOrElse { e ->
    false to (
        "**抓不到画面**：${e.message ?: e::class.simpleName}。" +
            "macOS 上两种采集后端都要「屏幕录制」权限 —— 去 系统设置 → 隐私与安全性 → 屏幕录制 里放行 ✓" +
            "（授权算在**启动Server服务端的那个 App** 上 ✓，给完要**退出再启动** ✓）。"
    )
}

/** 真抓结果的缓存 ✓（见 [macScreenProbeNow] 的 KDoc：不缓存就 22% CPU ✓）。 */
internal var screenProbeCache: Pair<Boolean, String>? = null
internal var screenProbeAtMs: Long = 0L

/** 缓存多久算过期 ✓ —— 权限一天也不会变几次 ✓，而用户随时可以点「重新检测」✓。 */
private const val SCREEN_PROBE_TTL_MS = 60_000L

/** **常态走缓存** ✓；`forceProbe`（＝用户点了「重新检测」✓）或过期才真抓 ✓。 */
internal fun macScreenProbeCached(forceProbe: Boolean): Pair<Boolean, String> {
    val fresh = screenProbeCache != null &&
        System.currentTimeMillis() - screenProbeAtMs < SCREEN_PROBE_TTL_MS
    if (!forceProbe && fresh) return screenProbeCache!!
    val now = macScreenProbeNow()
    screenProbeCache = now
    screenProbeAtMs = System.currentTimeMillis()
    return now
}

internal fun inputStateSnapshot(
    server: DaemonServer,
    /**
     * **要不要【真抓一帧】** ✗✓（2026-10-03 加 ✓✓ —— 就是为省电 ✓）。
     *
     * ⚠️ 这个函数被 `permission-watch` **每 2 秒**调一次 ✓，而 macOS 那支【真抓一帧】很贵 ✓
     * ⇒ 不缓存的话实测**空闲平均 22.3% CPU** ✓✓（见 [macScreenProbeCached] 的 KDoc ✓）。
     * ⇒ 常态传 false（走缓存 ✓）；**用户点「重新检测」**（`recheck` ✓）时传 true ✓。
     */
    forceProbe: Boolean = false,
): InputStateFile.InputState {

    val (click, text) = server.inputCapabilities()
    // ⚠️ **「屏幕录制」和「辅助功能」不是同一个权限** ✗✓（2026-09-25 加，用户实测反馈 ✓）：
    // 窗口原来只显示"屏幕控制/文字输入" ✓ —— 那两个**都是辅助功能** ✓，而**屏幕录制从来没露过面** ✗ →
    // 用户在系统设置里看到"AirControl 亮着" ✓，就以为管画面 ✗ → 怎么对都对不上 ✓。
    // 现在把这条也写进状态文件 ✓，窗口里**两条并排显示** ✓。
    // ⚠️ 只有明确 false 才算缺 ✓ —— `null` 表示"这台机器根本不走这个权限"（Windows/Linux ✓ 或库没加载 ✓），
    //    拿它当"缺权限"会吓人 ✗（判据：`permissionGranted()` 的语义就是"不确定 = null" ✓）。
    val screenPerm = dev.aircontrol.daemon.screen.ScreenCaptureKitCapturer.permissionGranted()
    // ⚠️⚠️ **不许撒谎** ✓✓（2026-09-25 修，用户实测"Windows 上画面是黑的" ✗ 而状态文件却写着 `screen ok` ✗）：
    // 原来这里只问 macOS 那个权限 ✓ —— 在别的平台上它返回 **null** ✗，
    // 而 `null != false` 是 **true** ✓ → 于是 Windows 上**永远报 ok** ✓，而且理由栏是空的 ✓。
    // 现在：macOS 照旧问系统权限 ✓（只有它走 TCC ✓）；**别的平台真去试着建一个采集器** ✓ ——
    // 建不起来（比如服务会话里 `GetSystemMetrics` 返回 0x0 ✓）就**如实说不** ✓。
    // ⚠️⚠️ **macOS 也要"真抓一帧"，不许只信 preflight** ✗✓（2026-09-30 改 —— 有实测依据 ✓）
    //
    // ## 原来错在哪
    //
    // 原来 macOS 这一支写的是 `screenPerm == true` ✗ —— **只信 `CGPreflightScreenCaptureAccess()`** ✓。
    // 而那个接口有两个要命的地方 ✓：
    //   ① **结果被 macOS 按进程缓存** ✓ ⇒ 用户刚在系统设置里打开，进程内问它**还是旧答案** ✗
    //      ⇒ 界面只能让人"重启Server服务端" ✓（用户为这件事专门问过："每次要删除重新启动应用，
    //      这就是死局？"✓ —— 而这个"必须重启"里有相当一部分是**我们问错了对象** ✗✓）；
    //   ② **它答不了"这个进程到底拿不拿得到画面"** ✗✓ —— 本仓自己实测过两件事同时成立 ✓：
    //      系统设置里「AirControl」那条**是关的** ✓，而画面**真的采得到** ✓
    //      —— 因为 macOS 把录屏授权算在**启动Server服务端的那个 App** 上（终端 / VS Code ✓）。
    //      ⇒ **哪个 App 持有授权**，preflight 根本说不清 ✓，它只会照着"当前进程"去查 ✓。
    //
    // ## 为什么"抓成功"还不够，必须再查"整屏同色"
    //
    // 没权限时采集**不会抛异常** ✗✓ —— 它会降级到 AWT Robot ✓、**成功返回一张整屏同色的图** ✓
    //（2026-09-30 实测 ✓：日志里写着"试抓的那一帧是整屏同色 —— 多半是缺屏幕录制权限" ✓）。
    // ⇒ 只看"抓成功了吗"会把**一张黑屏报成 ✅** ✗✓ —— 而这正是 2026-09-25 在 Windows 上
    //   已经修过一次的**同一个病** ✓（"Windows 上画面是黑的，而状态文件却写着 `screen ok`"✓）。
    //
    // ## 判据（与 `Capturers.select` 内部那条完全一致 ✓ —— 不另立一套 ✗）
    //
    // `Capturers.select(320)` **自己就会真抓一帧** ✓（抓不动直接抛 ✓）；这里再抓一帧专门查同色 ✓。
    // 顺带把**理由**也一并带出来 ✓，界面上那一行就能说人话 ✓。
    val osName = System.getProperty("os.name").orEmpty()
    // ⚠️⚠️ **真抓一帧的结果【缓存】** ✗✓（2026-10-03 修 ✓✓ —— **实测 22% CPU** 就是没缓存 ✓）
    //
    // 这个函数被 `permission-watch` 线程**每 2 秒**调一次 ✓，而下面那个 `macScreenProbeNow()`
    // 会**真抓一帧**（建一个 ScreenCaptureKit 采集器 ✓）⇒ 每 2 秒建/抓/关一次 ✗ ⇒
    // **30 次/分 ⇒ 43 200 次/天** ⇒ 实测**空闲平均 22.3% CPU** ✓✓（17m47s ÷ 79m40s ✓，
    // 而且**一台设备都没连** ✓）。
    //
    // ⇒ 现在：**常态走缓存** ✓；只有【窗口点了「重新检测」】（`recheck` ✓ ⇒ `forceProbe=true`）
    //   或缓存过期才真抓 ✓✓。
    // ⚠️ 缓存【必须】留着 ✗✓：直接改成"永不真抓"会退回那个已经修过的病 ——
    //   preflight 被 macOS 按进程缓存 ✗ ⇒ 用户刚开的权限问不出来 ✓。
    val macScreenProbe: Pair<Boolean, String>? = if (osName.startsWith("Mac")) {
        macScreenProbeCached(forceProbe)
    } else {
        null
    }
    val screenOk = macScreenProbe?.first
        ?: runCatching { dev.aircontrol.daemon.screen.defaultNativeCapturer(320) }.isSuccess
    // ⚠️⚠️ **"不知道"不许算成"已授权"** ✗✓（2026-09-26 修，用户实测 ✓）：
    // 用户原话："录屏与系统录音、辅助功能都没授权，但是Server服务端显示录屏授权了 ✓"。
    // 病根就在这一行：原来写的是 `screenPerm != false` ✗ ——
    // 而**上面那段注释自己就写着**"`permissionGranted()` 的语义是**不确定 = null**" ✓ →
    // `null != false` 是 `true` ✓ → 于是**每次问不出结果，都显示成"已授权"** ✗✓。
    // 现在：**只有正面确认（== true）才 ✅** ✓；`null`（不确定）走 ⚠️ + 让人点「重新检测」✓ ——
    // 这是**安全的方向** ✓（宁可让人多确认一次，也不能让人以为权限好了 ✗）。
    // ⚠️ `screenOk` 已经在上面那一段里算好了 ✓（macOS 走"真抓一帧"✓，别的平台照旧试建采集器 ✓）——
    // 别再在这里写第二份 ✗：两份判断迟早分叉 ✓（这个仓在这类事上踩过不止一次 ✓）。
    return InputStateFile.InputState(
        clickOk = click.available,
        clickReason = click.reason,
        textOk = text.available,
        textReason = text.reason,
        settingsUrl = if (click.available && text.available) null else server.permissionSettingsUrl(),
        screenOk = screenOk,
        // ⚠️ **macOS 那一份理由由探针给** ✓✓（2026-09-30 改 ✓）—— 它是**真抓一帧**得出的 ✓，
        // 比下面那几支（靠被缓存的 preflight 推）都准 ✓，而且**抓不到 / 抓到同色 / 真看到**三种
        // 情况的措辞它自己都写好了 ✓（见上面那段长注释 ✓）。
        // 下面几支留给**其它平台** ✓（它们不走 TCC ✓，本来就没有"系统设置那一页"这回事 ✓）。
        screenReason = macScreenProbe?.second ?: when {
            screenOk -> "**画面真的能看到** ✓（已试建采集器并成功 ✓）。"
            else ->
                "**建不起采集器** —— 这台机器上采集后端不可用 ✓。" +
                    "（Windows / Linux 走的是各自的桌面会话权限，没有 macOS 那种「去系统设置里打勾」的步骤 ✓）"
        },
        // ⚠️ **非 macOS 上【不该给 macOS 那个设置页链接** ✗✓（2026-10-01 加 ✓）——
        // 那个 URL 打开的是 `x-apple.systempreferences:…` ✓，**在 Windows 上只会是个打不开的东西** ✗。
        screenSettingsUrl = if (screenOk || !osName.startsWith("Mac")) {
            null
        } else {
            dev.aircontrol.daemon.screen.SCREEN_RECORDING_SETTINGS_URL
        },
        // ⚠️⚠️ **把"这台机器是什么系统"一并写出去** ✓✓（2026-10-01 加，**用户点名** ✓）。
        //
        // 用户原话 ✓：「还有权限，没有根据操作系统变，比如 windows 好像没有辅助功能什么的，
        //              它的权限是什么型应该对应」。
        //
        // ⇒ **让服务说** ✓（**它才是真去采集、真去注入的那个** ✓），
        //   **界面照着画** ✓ —— 而不是**界面上再判断一次 os.name** ✗
        //   （**同一件事两份判断，迟早分叉** ✗ —— 本仓在这上面栽过不止一次 ✓）。
        platform = when {
            osName.startsWith("Mac") -> "macos"
            osName.startsWith("Windows") -> "windows"
            osName.startsWith("Linux") -> "linux"
            else -> osName.lowercase()
        },
    )
}

/**
 * 第二个实例的提示。**按版本分流**（2026-10-23）：
 * - 同版本：不是错误，只是“已经在跑”，返回 0，指路 status/admin；
 * - 异版本/未知：必须让人先停旧版再起，返回 3。
 *
 * 行业桌面应用基本都这样：同版本单实例附着；换版本先退旧的，
 * 不静默杀（旧进程里可能正跑着 agent/终端会话）。
 */
internal fun secondInstanceMessage(
    other: dev.aircontrol.daemon.desktop.ServiceStatus.PidRecord?,
    currentVersion: String = dev.aircontrol.daemon.protocol.DAEMON_VERSION,
): String {
    val where = InstanceHome.path()
    val running = other?.let { "（pid=${it.pid}，端口 ${it.port}，版本 ${it.version.ifBlank { "未知" }}）" } ?: ""
    if (other != null && other.version.isNotBlank() && other.version == currentVersion) {
        return "[daemon] 这个实例目录（$where）里已经跑着同版本 $currentVersion $running —— 不会再起第二个。" +
            "看状态用 `daemon status`；要桌面窗口用 `daemon admin`。"
    }
    if (other != null && other.version.isNotBlank()) {
        return "[daemon] 这个实例目录（$where）里跑的是旧版本 ${other.version} $running，" +
            "当前是 $currentVersion —— 先 `daemon stop --home $where` 停掉旧的，再启动新版。" +
            "（不要直接杀：里面可能还有正在跑的终端/agent 会话。）"
    }
    return "[daemon] 这个实例目录（$where）里已经有一个Server服务端在跑了$running" +
        " —— 别起第二个：两个进程会抢同一个状态目录。" +
        "想看状态用 `daemon status`；确实要另起一个，给它换个 --home。"
}

internal fun secondInstanceExitCode(
    other: dev.aircontrol.daemon.desktop.ServiceStatus.PidRecord?,
    currentVersion: String = dev.aircontrol.daemon.protocol.DAEMON_VERSION,
): Int = if (other != null && other.version.isNotBlank() && other.version == currentVersion) 0 else 3
