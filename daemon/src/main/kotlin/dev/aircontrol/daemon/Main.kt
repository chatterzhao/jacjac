package dev.aircontrol.daemon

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
 * **静止多久之后开始降频** ✓（2026-10-03 加 ✓✓ —— 见 `handleScreen` 里那段注释 ✓）。
 * 5 秒 = 够短（用户一停手很快就省电 ✓）也够长（不是每次眨眼都降 ✓）。
 */
private const val IDLE_BACKOFF_AFTER_MS = 5_000L

/** **降频倍数** ✓ —— 4 ⇒ 5fps 变 1.25fps ✓（抓帧是那 ~100ms 的大头 ✓，所以省得实在 ✓）。 */
private const val IDLE_BACKOFF_FACTOR = 4L

/**
 * **静止时的采集间隔** ✓（2026-10-03 加 ✓✓ —— 抽出来是为了**能单测** ✓）。
 *
 * 实测依据（`ScreenSmoke` ✓）：每帧 ~100ms 而载荷只有几 KB ⇒
 * ★【代价在"抓那一帧"】✗ ⇒ 屏幕不动时按原速抓就是白烧 ✓（5fps ≈ 半个核 ✓）。
 *
 * @param baseIntervalMs 正常间隔（`1000 / maxFps` ✓，可能已被自适应节奏调过 ✓）
 * @param idleMs **画面连续多久没变了** ✓（`now - lastChangedAt` ✓）
 * @return 该等多久 ✓ —— 静止超过 [IDLE_BACKOFF_AFTER_MS] ⇒ 乘 [IDLE_BACKOFF_FACTOR] ✓
 *
 * ⚠️ **一变就回原速** ✓：调用方那边一有真帧发出去，`lastChangedAt` 就刷新 ✓
 *   ⇒ `idleMs` 归零 ⇒ 这里立刻返回原间隔 ✓ ⇒ "有变化时不迟钝"这条体验【不受影响】✓。
 */
internal fun idleBackoffInterval(baseIntervalMs: Long, idleMs: Long): Long =
    if (idleMs > IDLE_BACKOFF_AFTER_MS) baseIntervalMs * IDLE_BACKOFF_FACTOR else baseIntervalMs

/**
 * 我们认识其启动命令的 AI CLI。
 * 只用于「本机装了哪些」的探测与展示——**不认识 CLI 也能用**（终端是通用的），
 * 这只是切换智能体的便利清单。
 */
/** 单次截图的上限；超时按 E_SCREENSHOT 降级（见 incomingLoop）。 */
internal const val CAPTURE_TIMEOUT_MS = 5_000L

/**
 * **文字版画面**（`capture-pane` 全量快照）的推送间隔 ✓（2026-09-26 从 300ms 放到 1s ✓）。
 *
 * 为什么敢放 ✗✓：调一次就是**起一个子进程** ✓ —— macOS / Linux 上是廉价 socket 调用 ✓，
 * 而 **Windows 上每次都要起一个 psmux Client客户端** ✓（50~150ms + 一个 conhost ✓）。
 * 300ms 一期 = 每秒 3.3 个进程 ✗，一开一整天就把机器拖垮 ✓（用户报的就是这个 ✓）。
 *
 * 1 秒对"看着命令行在动"够用 ✓ —— 要流畅有 `/screen`（像素流 ✓），
 * 要原样终端有 `/term`（原始字节 ✓），两条都不走这里 ✓。
 */
internal const val TEXT_SCREEN_INTERVAL_MS = 1_000L

/**
 * 像素通道默认最大宽度。手机屏不需要全分辨率——这是最省事的一档降质，
 * 且不引入任何编码依赖（ADR-10 §4.2）。
 */
internal const val DEFAULT_SCREEN_MAX_WIDTH = 1280

/** 连续采集失败到这个次数就收摊，避免对着坏掉的采集器空转。 */
internal const val SCREEN_CAPTURE_FAILURE_LIMIT = 3

/** 软超时（rc=5：这一下画面没来）连续这么多次才收摊 ✓ —— 比硬失败宽很多 ✓。
 *  5fps 下一次超时约 1~5 秒 ✓，30 次 ≈ 半分钟到两分钟 ✓：够它自己缓过来 ✓，也不至于永远黑屏 ✓。 */
internal const val SOFT_FAILURE_LIMIT = 30

/** 软超时每攒够这么多次，就**重建一次采集器** ✓（实测：同一个采集器重试不会自愈 ✗）。 */
internal const val SOFT_RECREATE_EVERY = 5

/**
 * **一次采集最多等多久** ✓✓（2026-09-25 加）。
 *
 * 原生那条自己有 5 秒超时 ✓（`rc=5` ✓）；这条是防**外层**挂住 ✓ ——
 * 实测：AWT 兜底那条会**无限期挂住** ✗（不报错也不返回 ✓）→ 没有这层超时的话，
 * 采集循环会**永远停在那儿** ✓，界面上就是"没有画面、也没有任何错误" ✓。
 * 给 20 秒 ✓：比原生那 5 秒宽（别误判正常的慢 ✓），又不至于让用户干等 ✓。
 */
/**
 * **采集专用单线程** ✓✓（2026-09-25 加 ✓）。
 *
 * 为什么不用 `Dispatchers.IO` ✗：`capture()` 是阻塞的 JNA 调用 ✓，超时**取消不了**它 ✗ →
 * 挂住的线程不还 ✓ → IO 池被耗光 ✗ → 之后每次采集都超时 ✓（实测：先出 13 秒的帧、然后 240 次全挂 ✓）。
 * 单线程的话，一次挂只影响这一条路 ✓，而且**下一帧立刻能发现**（不用等池子空 ✓）。
 */
/**
 * **有没有一帧还在飞** ✓✓（2026-09-25 加，有实测依据 ✓）。
 *
 * 为什么要它 ✗：GDI 抓一帧约 **400ms** ✓，而流按 **5fps** 请求 ✓ → 请求会在单线程队列里
 * **越堆越多** ✗ → 每一拍都在等前面所有拍 ✗ → 20 秒后**集体超时** ✓
 *（实测形状：失败 **2.7 次/秒** ✗，而不是"每 20 秒一次" ✓ —— 这个区别就是它暴露的 ✓）。
 *
 * 实时画面**不需要旧帧** ✓ —— 排队毫无价值 ✓，跳过才是对的 ✓。
 */
internal val captureInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

/**
 * **采集专用单线程的 ExecutorService** ✓✓（2026-09-26 加 ✓）。
 *
 * 为什么要有它（而不是只用协程的 dispatcher ✓）：**超时必须量"任务"，不能量"协程"** ✗✓。
 * 实测铁证 ✓：50 秒里 `next` 进 49 次、`GDI` 进 49 次、**出 49 次** ✓（78~557ms ✓ 全毫秒级完成 ✓），
 * 而 `withTimeoutOrNull(20s)` 照样报了一大堆"采集调用挂住了" ✗ ——
 * 因为它包的是**跨线程调度** ✓：协程被取消 ≠ 别的线程上的阻塞任务停下 ✓；
 * 反过来，任务早就干完、协程没被及时唤醒，也会被算成超时 ✗。
 * 所以改成 `ExecutorService.submit` + `Future.get(超时)` ✓ —— 量的是**任务本身** ✓。
 */
internal val captureExecutor: java.util.concurrent.ExecutorService =
    java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "aircontrol-capture").apply { isDaemon = true }
    }

private val captureDispatcher: kotlinx.coroutines.CoroutineDispatcher = captureExecutor.asCoroutineDispatcher()

internal const val SCREEN_CAPTURE_TIMEOUT_MS = 20_000L

/** 钩子桥：没有手机在线/迟迟不答复时交还给 CLI 自己的确认流程。 */
internal const val HOOK_DEFER = "{}"

/** 接入层重估周期。切换智能体是低频事件，2s 足够，不必跟着 300ms 的推送节奏跑。 */
internal const val WATCH_INTERVAL_MS = 2_000L

/**
 * 入站 WebSocket 帧的大小上限。
 *
 * 入站消息都是小东西：控制帧是几 KB 的 JSON，终端按键是几十字节。
 * 16MB 已经远超实际需要，同时把"未认证Client客户端用一帧决定堆分配"这条路堵死。
 * 截图那几百 KB 是**出站**帧，不受这个值约束。
 */
internal const val MAX_INBOUND_FRAME_BYTES = 16L * 1024 * 1024

/**
 * 同时在线Client客户端的上限。
 *
 * 正常用法是「一台手机 + 偶尔多开一个页面」，8 条已经远超需要。
 * 每个连接都要跑两条 tmux 子进程循环，所以这个数字直接决定后台开销的量级。
 */
internal const val MAX_CLIENTS = 8

/**
 * 视为「没有智能体」的交互式 shell。pane 里跑这些就说明智能体没起来或已退出。
 * 进程名不在此列的（claude / codex / aider / node / python …）一律当作智能体在跑。
 */
internal val SHELL_COMMANDS = setOf(
    "zsh", "bash", "sh", "dash", "ksh", "fish", "nu", "pwsh", "powershell", "cmd", "cmd.exe", "login",
)

/**
 * Phase 0/1 daemon：单Client客户端 WS 服务 + AI CLI 接入阶梯（ADR-8）。
 *
 * - WS：终端推送与命令接收
 * - HTTP `/hook/permission`：Claude Code PreToolUse hook 的落点，把批准请求**递到人面前**
 *
 * 裁决权始终在 CLI：超时、无Client客户端、断线都返回「没意见」，由 CLI 自身策略接管。
 */

/**
 * 配置目录：`~/.aircontrol`。
 *
 * 抽成函数是因为**测试要能换掉它**——用例不该往真实的
 * `~/.aircontrol` 里写东西（踩过：跑完测试留下一堆垃圾记录）。
 */
fun defaultHome(): java.nio.file.Path = InstanceHome.path()

fun main(args: Array<String>) {
    // macOS 的**菜单栏应用名** ✓✓（2026-09-26 手工走查发现 ✓）：
    // 不设的话，菜单里显示的是 **JVM 类名 `MainKt`** ✗ —— 用户看到的是
    // "About MainKt / Hide MainKt / Quit MainKt" ✓，像个半成品 ✓。
    // 必须在**任何 AWT 初始化之前**设 ✓（所以放在 main 的第一行 ✓）。
    System.setProperty("apple.awt.application.name", "AirControl")

    // ⚠️ **必须最先做。**
    //
    // Windows 上输出被重定向（管道 / 文件 / ssh / 服务）时，Java 按系统 ANSI
    // 代码页（中文机器是 936）编码，中文日志就变成 GBK 字节 —— 而现代工具
    // 都按 UTF-8 读，于是满屏乱码。交互式控制台则保持原样，别把配对卡片弄坏。
    // 详见 [ConsoleOutput]。
    //
    // 放在子命令分发**之前**：`setup` / `deps` 也会打印中文，排在后面就晚了。
    ConsoleOutput.normalize()
    // 日志盖时间戳 ✓（只盖 `[daemon]` 那类 ✓，配对卡片不动 ✗）——
    // 见 [LogStamp] 的注释：没有时间戳时 `tail` 会把人骗到错误的方向 ✓。
    installLogTimestamps()

    // `--log <文件>`：**再留一份能 grep 的存档** ✓✓（2026-09-26 加 ✓，见 [LogTee]）。
    //
    // 为什么要 ✓：Windows 上Server服务端常是双击 .bat 起的 ✓ → 输出只活在窗口的回滚缓冲里 ✗
    //（窗口一关就没了 ✓）；被Server服务端窗口/服务方式拉起来时**连窗口都没有** ✗ →
    // 出问题时一个字都留不下 ✓ —— 那次手机连不上、连"有新设备要你批准"都没人看见 ✓，就是它 ✓。
    //
    // 位置：在 ConsoleOutput 之后（这样文件里也是 UTF-8 ✓）、在子命令分发之前（`setup` 也要留档 ✓）。
    //
    // ⚠️⚠️ **`--home` 要先认** ✗✓（2026-09-26 加 ✓）：下面默认那份日志按 home 落 ✓，
    // 而 `--home` 原来在**很后面**才处理 ✓ → 用 `--home` 起的时候会写到**默认目录**去 ✗
    //（"日志跑到别处去了"正是最难查的那一类 ✓）。
    args.getOption("--home")?.takeIf { it.isNotBlank() }?.let { h ->
        InstanceHome.set(java.nio.file.Path.of(h).toAbsolutePath())
    }
    args.getOption("--log")?.takeIf { it.isNotBlank() }?.let { path ->
        val file = java.io.File(path)
        if (LogTee.install(file)) {
            println("[daemon] 日志同时写入：${file.absolutePath}")
        } else {
            // **不静默** ✗：写不了就说清楚，别让人以为"日志在这儿"却找不到 ✓
            System.err.println("[daemon] --log 打不开，只有控制台输出：${file.absolutePath}")
        }
    }

    // ⚠️⚠️ **没显式给 `--log` 时，默认也留一份** ✓✓（2026-09-26 加，用户提的"主面板"✓）：
    // 桌面版主面板的"日志尾巴"读的是 `<home>/service.log` ✓ —— 而在此之前，
    // **只有面板自己起的服务**才写这个文件 ✗（面板把子进程的输出重定向到那儿 ✓）→
    // 于是"你在终端里跑服务、面板里永远显示还没有日志" ✗✓（真机实测 ✓）。
    // 服务自己写之后，两种起法**都**有日志可看 ✓ —— 主面板才谈得上"配合" ✓。
    // 显式 `--log` 就不重复装了 ✓（用户指定的位置优先 ✓）。
    // ⚠️ **只有"服务"才写这份** ✗✓（2026-09-26 ✓）：`admin` / `setup` / `deps` 也会走到这里 ✓，
    // 而它们写进去就是**往服务的日志里掺别人的话** ✗（实测：点一次「主面板」，
    // service.log 里就多几行Server服务端窗口的输出 ✓ —— 看日志的人会以为是服务说的 ✓）。
    if (args.getOption("--log").isNullOrBlank() && !args.contains("--no-default-log") &&
        args.firstOrNull() != "admin" && args.firstOrNull() != "setup" && args.firstOrNull() != "deps" &&
        // ⚠️ **只读子命令也要排除** ✗✓（2026-09-28 实测）：跑几次 `status` / `stop` 之后，
        // 服务自己那份 `service.log` 里混进了一堆自己的输出
        //（实测：「not running（…）」连着三行 ✓）—— 排障时"日志里是谁说的话"最要紧，
        // 掺进去就分不清了 ✓（和上面 admin/setup/deps 是同一条理由 ✓）。
        args.firstOrNull() != "status" && args.firstOrNull() != "stop"
    ) {
        val file = InstanceHome.file(dev.aircontrol.daemon.desktop.DesktopAdmin.SERVICE_LOG_NAME)
        if (LogTee.install(file)) {
            println("[daemon] 日志同时写入：${file.absolutePath}（主面板的日志区读它 ✓）")
        }
    }
    // ── 子命令：配置界面 ───────────────────────────────────────────────────
    //
    // **这是Server服务端本地才有的入口。** 写配置（生成 CLI 配置、改 .zshrc）权限太敏感，
    // 不能由远程设备触发——理由见 AiSetup 的类注释（一条 RCE 链）。
    // 所以它是一个**本地子命令**，不是 /ws 上的消息。
    //
    // Server服务端可能在无桌面的云主机上，所以界面做成终端交互式：
    // 有桌面没桌面都能用同一套。
    // `daemon service …` —— **显式地"这次是服务"** ✓。
    //
    // 为什么需要它：Server服务端窗口从 .app 里起服务时，用的是 **.app 自己的启动器** ✓
    //（jpackage 的运行时里没有 bin/java ✗，见 DesktopAdmin.serviceCommand 的注释 ✓）。
    // 而那个启动器一跑就会走"从 .app 启动 = Server服务端窗口"的分支 ✗ → 会开出无穷多个窗口 ✗✓。
    // 所以给服务一个明确的入口名 ✓，并且**最早**处理它 ✓。
    val isServiceRun = args.firstOrNull() == "service"

    // ⚠️ **服务一跑起来，就把浮窗拉起来** ✓（2026-10-03 加 ✓，按用户口径 ✓：
    //   「**一直显示浮窗** = AirControl 进程在运行」✓）。
    //   ⚠️ 只在**真·服务进程**里做 ✗ —— 测试是**同进程**起 `DaemonServer` 的 ✓
    //   （不走这条 CLI ✓）⇒ **测试里不会弹浮窗** ✓✓（不用给测试再加"别弹窗"的补丁 ✓）。
    //   ⚠️ 同时先落一个 0 ✓：免得浮窗在第一条连接之前显示 `● ?`（"不知道"）✗ ——
    //      用户要的是"**0 代表没有**" ✓，那得是**真的 0** ✓。
    if (isServiceRun) {
        runCatching { DesktopAdmin.startFloater(InstanceHome.path()) }
            .onFailure { println("[floater] 没拉起来（不影响服务 ✓）：${it.message}") }
        runCatching { ConnectCount.write(InstanceHome.path(), 0) }
    }    // ⚠️ **「退出」这条路必须单独接** ✓ —— 2026-09-24 真机实测：`osascript ... quit`（等价于点菜单里的
    // 「退出 AirControl」或按 Cmd+Q ✓）**根本不会**调用窗口的 windowClosing ✗ —— AWT 直接把 JVM 退掉 ✓，
    // 于是"关闭时问一句"被整条绕过 ✗✓（表现：用户以为选了「一起退服务」，服务其实还在跑 ✓）。
    // 试过 -Dapple.awt.quitStrategy=CLOSE_ALL_WINDOWS ✗ —— **这台机器上不生效** ✓（实测退出后Server服务端窗口进程
    // 直接没了、服务还在 ✓）。正道是 JDK 9+ 的 Desktop.setQuitHandler ✓（见 AdminWindow ✓，
    // 它能拿到 QuitResponse ✓ —— 取消退出还是继续退出，由我们说了算 ✓）。
    if (isServiceRun && System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true)) {
        // 服务要 `apple.awt.UIElement=true` ✓（它初始化 AWT 后不能抢前台，否则会抢用户的按键 ✗）——
        // 而 .app 的启动器**不带**这个 JVM 参数 ✓（那正是"Server服务端窗口能到前台"的原因 ✓）。
        // 唯一能在两条启动路径下都生效的位置就是这里 ✓：**在任何 AWT 类被加载之前**设好 ✓。
        System.setProperty("apple.awt.UIElement", "true")
    }

    if (args.firstOrNull() == "setup") {
        kotlin.system.exitProcess(AiSetupCli.run(args.drop(1)))
    }

    // 环境依赖：`daemon deps` 只看，`daemon deps install` 把能装的装上（tmux）。
    //
    // 和 `setup` 一样是**Server服务端本地入口**，不是 /ws 上的消息 ——
    // 它会往用户机器上装东西，不能由远程设备触发。
    // 也被 `install.sh` 调用：装完Server服务端直接跑它，让用户"装完就是配好的"。
    if (args.firstOrNull() == "deps") {
        kotlin.system.exitProcess(DepsCli.run(args.drop(1)))
    }

    // `daemon status` —— 「服务进程在不在跑」的**命令行入口** ✓。
    //
    // 桌面Server服务端窗口（Server服务端窗口）要靠同一个判断决定"只开窗口还是起服务" ✓（见 [ServiceStatus] ✓）；
    // 而这条能让人（和我）**不进 GUI 就核对**它 ✓ —— 判据必须能单独跑 ✓。
    // 退出码：0 = 在跑 ✓；1 = 没在跑 ✓；别人脚本里能直接用 ✓。
    // `daemon admin` —— **桌面Server服务端窗口**的命令行入口 ✓。
    //
    // 平时它是双击 .app 进来的（见下面 shouldShow 那条分支 ✓）；留这条是为了：
    // ① 从终端也能开Server服务端窗口 ✓（真机验证就是这么做的 ✓）；② 两条路**同一份逻辑** ✓，不各写一遍 ✗。
    if (args.firstOrNull() == "floater") {
        // ⚠️ **浮窗必须跑在【自己的进程】里** ✗✓（2026-10-03 加 ✓）：
        //   服务进程被**刻意**设成不持有窗口 ✓（`apple.awt.UIElement` ✓ —— 它一抢前台，
        //   用户的按键就打在它身上 ✗，表现成"按键没反应" ✓）。`PairingGate` 那儿的结论一样 ✓：
        //   在服务进程里弹自己的框那套**被删掉了** ✗，正解是"**换个进程弹**" ✓。
        //   ⇒ 本进程只干三件事：显示角标 ✓、点它开桌面 ✓、关它停服务 ✓（见 [StatusFloater] ✓）。
        args.getOption("--home")?.let { h ->
            InstanceHome.set(java.nio.file.Path.of(h).toAbsolutePath())
        }
        val floaterHome = InstanceHome.path()
        println("[floater] 起浮窗（home=$floaterHome ✓）—— 角标＝已连 Client客户端 数 ✓")
        StatusFloater.run(floaterHome)     // 不返回 ✓：服务没了 / 用户关了 ⇒ 它自己退出 ✓
    }

    if (args.firstOrNull() == "admin") {
        args.getOption("--home")?.let { h ->
            InstanceHome.set(java.nio.file.Path.of(h).toAbsolutePath())
        }
        val adminPort = args.getOption("--ws-port")?.toIntOrNull()
        val home = InstanceHome.path()
        val rec = ServiceStatus.read(InstanceHome.file(ServiceStatus.FILE_NAME))
        val alive = ServiceStatus.pidAlive(rec)
        // ⚠️⚠️ **端口那一问必须独立地问** ✗✓（2026-10-02 改 ✓）：
        //   原来写的是 `rec != null && alive && …` ✗ ⇒ **记录一陈旧就整条短路** ✓
        //   ⇒ 端口那一问**压根没问** ✓ ⇒ 叠上 decide 里 `!pidAlive ⇒ START_SERVICE` 在前 ✗
        //   ⇒ 判成"起一个" ⇒ 新起的绑不上端口、退出前却把记录覆盖掉 ✗ ⇒ 界面说"没在跑"
        //   ⇒ 用户再点 ⇒ 又起 ✗✗ ⇒ **「启动无数个 Server服务端」** ✓（用户点名的 ✓）。
        //   而且现在问的是「**是不是我们的**」✓（ourServiceAnswers ✓：要本地令牌 ✓，
        //   别人的程序答不出 ✓）⇒ 裸探测那个"把别人的程序当自己人"的坑也一起堵上了 ✓。
        val ours = ServiceStatus.ourServiceAnswers(rec?.port ?: adminPort ?: 8080, InstanceHome.path())
        when (DesktopAdmin.plan(rec, alive, ours)) {
            ServiceStatus.Launch.START_SERVICE -> {
                println("[admin] 没在跑 → 起一个服务进程（输出写进 ${DesktopAdmin.SERVICE_LOG_NAME} ✓）")
                val newPid = DesktopAdmin.startService(home, adminPort ?: rec?.port)
                if (newPid == null) {
                    System.err.println("[admin] 服务没起来 ✗（看 ${DesktopAdmin.SERVICE_LOG_NAME} ✓）")
                    kotlin.system.exitProcess(4)
                }
                val ok = DesktopAdmin.waitForService(adminPort ?: rec?.port ?: 8080)
                println(
                    if (ok) "[admin] 服务已应答（pid=$newPid）→ 开Server服务端窗口 ✓"
                    else "[admin] 90 秒内没应答 ✗ —— 窗口还是开（日志尾巴能看到原因 ✓）",
                )
            }
            ServiceStatus.Launch.ATTACH ->
                println("[admin] 已经在跑（pid=${rec!!.pid} 端口=${rec.port}）→ **只开窗口** ✓（绝不起第二个 ✓）")
            ServiceStatus.Launch.ATTACH_WAIT ->
                println("[admin] 进程活着但端口还没应答（pid=${rec!!.pid}）→ 开窗口等它 ✓")
        }
        // 开窗口前**把自己登记下来** ✓ —— 锁里必须是**Server服务端窗口自己的** pid ✓：
        // 服务进程也会调 `raiseExistingIfAny`（终端里按 `a` ✓），
        // 若让它顺手登记 ✓，锁里就变成服务的 pid ✓ → 窗口关掉后用户**再也打不开**面板 ✗（见 AdminWindow.register ✓）。
        AdminWindow.register(home)
        AdminWindow.show(home, adminPort ?: rec?.port)
        return
    }

    if (args.firstOrNull() == "status") {
        args.getOption("--home")?.let { h ->
            InstanceHome.set(java.nio.file.Path.of(h).toAbsolutePath())
        }
        val rec = ServiceStatus.read(InstanceHome.file(ServiceStatus.FILE_NAME))
        val alive = ServiceStatus.pidAlive(rec)
        // ⚠️⚠️ **端口那一问必须独立地问** ✗✓（2026-10-02 改 ✓）：
        //   原来写的是 `rec != null && alive && …` ✗ ⇒ **记录一陈旧就整条短路** ✓
        //   ⇒ 端口那一问**压根没问** ✓ ⇒ 叠上 decide 里 `!pidAlive ⇒ START_SERVICE` 在前 ✗
        //   ⇒ 判成"起一个" ⇒ 新起的绑不上端口、退出前却把记录覆盖掉 ✗ ⇒ 界面说"没在跑"
        //   ⇒ 用户再点 ⇒ 又起 ✗✗ ⇒ **「启动无数个 Server服务端」** ✓（用户点名的 ✓）。
        //   而且现在问的是「**是不是我们的**」✓（ourServiceAnswers ✓：要本地令牌 ✓，
        //   别人的程序答不出 ✓）⇒ 裸探测那个"把别人的程序当自己人"的坑也一起堵上了 ✓。
        val ours = ServiceStatus.ourServiceAnswers(rec?.port ?: 8080, InstanceHome.path())
        when (ServiceStatus.decide(rec, alive, ours)) {
            ServiceStatus.Launch.ATTACH -> {
                println("running pid=${rec!!.pid} port=${rec.port} version=${rec.version.ifBlank { "未知" }}（记录于 ${rec.startedAtMs}）")
                kotlin.system.exitProcess(0)
            }
            ServiceStatus.Launch.ATTACH_WAIT -> {
                println("starting pid=${rec!!.pid} port=${rec.port} —— 进程活着但端口还没应答（正在启动 / 卡住）")
                kotlin.system.exitProcess(0)
            }
            ServiceStatus.Launch.START_SERVICE -> {
                if (rec != null) {
                    println("stale pid=${rec.pid} port=${rec.port} —— 记录还在，但进程已经没了（陈旧记录，可以放心起新的）")
                } else {
                    println("not running（${InstanceHome.file(ServiceStatus.FILE_NAME)} 不存在）")
                }
                kotlin.system.exitProcess(1)
            }
        }
    }

    // ── `--dev`：调试/测试模式 ⇒ **父进程没了就自己退出**（不留进程）──────
    //
    // 用户 2026-09-28 的原话：「**后台默认，调试或测试模式，自动收进程等**……
    // **因为他要防止进程泄露**」✓
    // 设计写在 `docs/daemon-lifecycle.md` §1：后台（默认，关终端不停）／前台（关终端就停）／
    // **调试测试（父死即退 ＋ 可选 TTL）** ✓
    //
    // ⚠️ **必须显式开**（`--dev` 或 `AIRCONTROL_DEV=1`）✗ —— 不能默认开：
    //   用 `nohup daemon &` 起的时候，**父进程就是那个马上要退出的 shell** ✗
    //   ⇒ 默认开的话，正式那个Server服务端会**刚起来就自杀** ✓（那比泄露还糟 ✗）。
    if (args.contains("--dev") || System.getenv("AIRCONTROL_DEV") == "1") {
        val parentPid = ProcessHandle.current().parent().map { it.pid() }.orElse(-1L)
        if (parentPid > 0) {
            Thread {
                while (true) {
                    Thread.sleep(2_000)
                    val alive = ProcessHandle.of(parentPid).map { it.isAlive }.orElse(false)
                    if (!alive) {
                        System.err.println(
                            "[daemon] --dev：父进程 $parentPid 已经不在了 ⇒ 自己退出（不留进程）",
                        )
                        kotlin.system.exitProcess(0)
                    }
                }
            }.apply { isDaemon = true; name = "dev-parent-watch" }.start()
            println("[daemon] --dev：父进程 $parentPid 一退出，我也会退出（调试模式，不留进程）")
        }
        // 可选：到点自己退（给"跑一会儿就收"的测试用）
        args.getOption("--ttl")?.toLongOrNull()?.let { sec ->
            if (sec > 0) {
                Thread {
                    Thread.sleep(sec * 1000)
                    System.err.println("[daemon] --ttl ${sec}s 到点 ⇒ 自己退出")
                    kotlin.system.exitProcess(0)
                }.apply { isDaemon = true; name = "dev-ttl" }.start()
                println("[daemon] --ttl：${sec} 秒后自己退出")
            }
        }
    }

    // ── `stop`：把这个 home 里那个Server服务端停掉 ──────────────────────────
    //
    // 为什么必须有它（用户 2026-09-28：「**防止进程泄露**」）：
    // 之前"停服务"只有两条路 —— 桌面窗口里点一下 ✓，或者自己去 `ps` 找到 pid 再 `kill` ✗。
    // 而**发布脚本**要"每次打包后重启正式那个" ✓ ⇒ 没有一句能脚本化的停服命令，
    // 就只能靠 `lsof -tiTCP:8080 | xargs kill` 这种写法 ✗ —— 那会误杀**别的**占用该端口的进程 ✓。
    // 现在：读 `service.pid`（那是服务自己写的自述）⇒ **只停它自己** ✓。
    if (args.firstOrNull() == "stop") {
        kotlin.system.exitProcess(StopCli.run(args))
    }

    val port = args.getOption("--ws-port")?.toIntOrNull() ?: 8080
    // 不传 `--pin` 就是**安全默认值**：随机 4 位、3 分钟有效、连接一次即废。
    // 传了则是"固定不过期可重复"的开发模式——**必须显式选择**。
    // 默认值是绝大多数人实际用的那个，所以它必须是安全的那一个。
    val fixedPin = args.getOption("--pin")
    val pin = PinCode(
        ttlMs = args.getOption("--pin-ttl")?.toLongOrNull()?.times(1000) ?: PinCode.DEFAULT_TTL_MS,
        fixed = fixedPin,
    )
    // 会话名可覆盖，避免撞上开发机已有的 tmux 会话
    // 实例状态目录。**发布版不用传**（默认 ~/.aircontrol，行为一点没变）。
    // 开发版传一个别的目录，就能和发布版在同一台机器上并存、互不覆盖。
    args.getOption("--home")?.let { h ->
        InstanceHome.set(java.nio.file.Path.of(h).toAbsolutePath())
    }

    // 双击 .app 启动 = **桌面Server服务端窗口** ✓（用户的语义：先查有没有服务进程 ✓）。
    // ⚠️ 这段必须在下面"拒绝第二个实例"**之前** ✓：有服务在跑时Server服务端窗口要**粘上去** ✓，而不是被拦 ✗。
    // （`service` 那条已经在最上面 return 了 ✓ —— 所以走到这儿的都是"人双击启动" ✓）
    if (!isServiceRun && dev.aircontrol.daemon.desktop.StatusWindow.shouldShow()) {
        // ⚠️⚠️ **已经开着一个Server服务端窗口 → 直接把那个抬到前面** ✓✓（2026-09-25 加，用户实测反馈 ✓：
        // "Server服务端启动的时候应该会检查是否有应用已经启动，已经启动直接打开之前的 ✓ ——
        //   这是所有应用的逻辑吧 ✓，现在我看会打开多个Server服务端，并行运行着，这很迷惑" ✓）。
        // 以前这里**没有这道检查** ✗ → 每次启动都开一个新窗口 ✓（用户分不清哪个是哪个 ✓）。
        //
        // ⚠️ **抬窗口必须用 `/usr/bin/open -a`** ✓✓ —— **绝不能用 AppleScript/osascript** ✗：
        // 那会弹一个「某个程序想使用 AppleScript」的框 ✓（而且名字还显示成别的程序 ✓），
        // 点「不允许」就**静默失效** ✗ —— 这个坑项目在「打开实例目录」上踩过 ✓（见 AdminWindow ✓）。
        // `open -a` 对**已在运行**的 app 是"激活它" ✓（不会再起一个进程 ✓），正是我们要的 ✓✓。
        val existing = dev.aircontrol.daemon.desktop.AdminWindow.raiseExistingIfAny(InstanceHome.path())
        if (existing != dev.aircontrol.daemon.desktop.AdminWindow.Existing.NONE) {
            println(
                if (existing == dev.aircontrol.daemon.desktop.AdminWindow.Existing.RAISED) {
                    "[admin] 已经有一个Server服务端窗口在跑 ✓ —— 把它抬到前面了（不会再开一个 ✓）"
                } else {
                    // ⚠️ **抬不起来就如实说** ✗✓（2026-09-26 ✓）：以前这里无论如何都说"抬到前面了" ✓，
                    // 而 Windows 上那句话**是假的** ✗（那边当时没有抬窗口的实现 ✓）。
                    "[admin] 已经有一个Server服务端窗口在跑 ✓ —— 但没能把它抬到前台，请自己在任务栏里找一下 ✓"
                },
            )
            return
        }
        val rec = ServiceStatus.read(InstanceHome.file(ServiceStatus.FILE_NAME))
        val alive = ServiceStatus.pidAlive(rec)
        // ⚠️⚠️ **端口那一问必须独立地问** ✗✓（2026-10-02 改 ✓）：
        //   原来写的是 `rec != null && alive && …` ✗ ⇒ **记录一陈旧就整条短路** ✓
        //   ⇒ 端口那一问**压根没问** ✓ ⇒ 叠上 decide 里 `!pidAlive ⇒ START_SERVICE` 在前 ✗
        //   ⇒ 判成"起一个" ⇒ 新起的绑不上端口、退出前却把记录覆盖掉 ✗ ⇒ 界面说"没在跑"
        //   ⇒ 用户再点 ⇒ 又起 ✗✗ ⇒ **「启动无数个 Server服务端」** ✓（用户点名的 ✓）。
        //   而且现在问的是「**是不是我们的**」✓（ourServiceAnswers ✓：要本地令牌 ✓，
        //   别人的程序答不出 ✓）⇒ 裸探测那个"把别人的程序当自己人"的坑也一起堵上了 ✓。
        val ours = ServiceStatus.ourServiceAnswers(rec?.port ?: port, InstanceHome.path())
        if (DesktopAdmin.plan(rec, alive, ours) == ServiceStatus.Launch.START_SERVICE) {
            DesktopAdmin.startService(InstanceHome.path(), port)
        }
        AdminWindow.register(InstanceHome.path())
        AdminWindow.show(InstanceHome.path(), port)
        return
    }

    // 尽早拦一道：这个实例目录已经有**活实例**就立刻说清楚 ✓。
    // 晚一道在写记录时还有（`writeIfFree` ✓，那里才是防竞态的权威 ✓），但那时人已经等了
    // 一整个自检 + 连接卡（实测 ~35 秒 ✓）—— 报错来得太晚本身就是体验问题 ✓。
    run {
        val early = ServiceStatus.read(InstanceHome.file(ServiceStatus.FILE_NAME))
        if (early != null && early.pid != ProcessHandle.current().pid() &&
            ServiceStatus.shouldRefuseStart(early, ServiceStatus.pidAlive(early), ServiceStatus.portAnswers(early.port))
        ) {
            System.err.println(secondInstanceMessage(early))
            kotlin.system.exitProcess(3)
        }
    }

    // `daemon claude-once "<提示>"` —— 用 claude 的**官方一次性接口**问一句，拿结构化结果。
    //
    // 这是 L3（结构化输出·只读）的**真实入口**：今天就能在终端/脚本里用，
    // Client客户端接上时走的是同一个 [ClaudeOnce]。
    if (args.firstOrNull() == "claude-once") {
        val prompt = args.drop(1).joinToString(" ").trim()
        if (prompt.isEmpty()) {
            System.err.println("用法：daemon claude-once \"<提示>\"")
            kotlin.system.exitProcess(2)
        }
        val out = ClaudeOnce.run(prompt)
        if (out.text.isNotBlank()) println(out.text)
        println("[claude] ${out.summary()}")
        out.result?.takeIf { !it.isError }?.let { r ->
            // 成本与 token 只在这一行里拿得到 —— 这就是走结构化输出的全部理由
            println(
                "[claude] 成本 $%.4f；token 输入 %d / 输出 %d（缓存读 %d）；耗时 %d ms；%d 轮"
                    .format(r.costUsd, r.inputTokens, r.outputTokens, r.cacheReadTokens, r.durationMs, r.numTurns),
            )
        }
        if (out.stderr.isNotBlank() && out.result == null) println("[claude] stderr: ${out.stderr.take(400)}")
        kotlin.system.exitProcess(if (out.result?.isError == false) 0 else 1)
    }

    // `daemon perm` —— 非交互地管理永久配对码。
    //
    // ⚠️ **判断"参数里有没有 perm"，而不是"第一个参数是不是 perm"**。
    //
    // 原来看的是 `args.firstOrNull() == "perm"`，而 `--home` 在前面那一行就被消费掉了 ——
    // 于是 `daemon --home X perm --set Y` 里 firstOrNull 是 `--home`，
    // **整个分支被跳过、daemon 照常启动**（实测：在 Windows 上白等了十分钟，
    // 还以为是自己命令写错了）。而多实例（`--home`）是支持的功能，
    // 于是"给非默认实例设永久码"这件事**根本做不到**。
    //
    // 现在取 `perm` **之后**的参数；`--home` 已经在前面的分支里生效了，
    // 这里不用再自己剥（原来那个 `filter { !it.startsWith("--home") }` 只滤掉旗标、
    // 它的**值**还会漏进去当位置参数）。
    val permAt = args.indexOfFirst { it == "perm" }
    if (permAt >= 0) {
        kotlin.system.exitProcess(PermCli.run(args.drop(permAt + 1), InstanceHome.path()))
    }

    // 传输加密（可选）。**不传就还是明文** —— Client客户端还没做完"固定指纹"那一半，
    // 不能现在就把明文端口关掉。跨网络的正确用法是**只用加密端口**。
    val wssPort = args.getOption("--wss-port")?.toIntOrNull()

    val session = args.getOption("--session") ?: "aircontrol"
    val requested = args.getOption("--integration") ?: "auto"
    // 工作目录：Windows 上没有 tmux，这个是"我的项目在哪"的唯一来源（见 agentCwd 的注释）
    val cwd = args.getOption("--cwd")
    // 必须在 Netty 协程启动前，用普通线程把 AWT Toolkit 初始化好
    ScreenCapture.warmUp()
    val apkPath = args.getOption("--apk")
    // 自签身份**只在开了 --wss-port 时才生成/读取** —— 不让没用它的人也吃这份开销
    val tlsMaterial = wssPort?.let { TlsIdentity.ensure(InstanceHome.path().toFile()) }
    val server = DaemonServer(
        port = port,
        tls = tlsMaterial,
        wssPort = wssPort,
        pin = pin,
        perm = PermCode(defaultHome()),
        tmux = TmuxSession(session),
        requestedIntegration = requested,
        cwd = cwd,
        apkPath = apkPath,
    )
    if (tlsMaterial != null) {
        println("[daemon] 加密端口 wss://0.0.0.0:$wssPort（自签证书）")
        println("[daemon] 证书指纹 SHA-256：${tlsMaterial.fingerprintSha256}")
        println("[daemon] Client客户端应固定这个指纹 —— 换了证书就应当连不上。")
    }
    // 输入注入能力也启动时就说一次 —— 见 logInputCapability() 的注释。
    server.logInputCapability()

    // ══ 分三层打：**连接信息 → 本机状态 → 怎么用** ══════════════════════════════
    //
    // ⚠️⚠️ 为什么重排 ✗✓（2026-09-26 用户提的 ✓："打印的信息有些重复的，应该整理分层。
    // 比如连接信息就在开头一个部分，日志信息部分等一个区域，比如当前目录什么的" ✓）：
    // 原来地址散在**三处**（自检里念一遍 ✓、卡片里一遍 ✓、二维码上方再来一遍 ✓），
    // 而"这个程序是干什么的/怎么关"埋在最后 ✓，"当前目录"孤零零挂在最前面 ✓ ——
    // 用户打开窗口最想要的**地址和码**反而要自己拼 ✓。
    // 现在：**要抄的东西在最上面** ✓，**这台机器的状态在中间** ✓，**怎么操作在最后** ✓。
    val pre = Preflight.inspect()

    server.printConnectionInfo(apkPath, session, pre)

    server.printMachineStatus(session, requested, pre)

    watchStdinForRefresh(pin, { server.rotatePerm() }, server.pairingGate(), port)
    // ⭐ **一次性码失效 → 断开用它建的连接** ✓✓（用户原话："一次性的一旦提示失效就要断开" ✓）
    rotatePinOnExpiry(port, pin) {
        server.closeSessionsByCred(
            setOf(DaemonServer.CredKind.ONE_TIME),
            "一次性连接码已失效 ✓",
        )
    }
    server.watchApprovalFile()

    // ── ③ 怎么用（版本、这个窗口的规矩、下次怎么起）────────────────────────
    section("怎么用")
    printHowTo(port, session)
    println()

    // ── ④ 缺依赖就**自动装**（用户 2026-09-26 点名要的 ✓）──────────────────
    //
    // 用户原话 ✓："用户安装 aircontrol，是否自动安装，并在对应目录放好基础配置文件。
    // 这样就不存在缺 tmux 或 psmux 的情形了。不过也要考虑缺的情况，比如用户后面手工
    // 卸载了 tmux、psmux。" ✓
    //
    // 所以：
    // ① **启动时自动装一次**（缺了才装 ✓）—— 装的是官方 release ✓、放托管目录 ✓、
    //    不写 PATH ✓、不碰系统目录 ✓，并顺手把推荐配置写好 ✓（`TmuxConfig.apply` ✓）；
    // ② ⚠️ **放在后台线程**做 ✗✓：这条路可能要下几 MB（国内还常常很慢 ✓），
    //    绝不能把启动卡住 ✗ —— 连接卡、二维码、连接码都得先出来 ✓。
    //    装完**立刻刷新探测** ✓（`refreshAvailability` ✓），于是"会话管理"当场就可用 ✓，
    //    用户连上来时已经是好的 ✓；
    // ③ **缺的情况一直留着** ✓：没装上就照常降级 ✓，横幅里写清它是什么、主页在哪、
    //    以及"下次启动还会再试" ✓（手工卸载之后，下次启动会被自动装回来 ✓）。
    if (!pre.hasTmux) {
        val dep = dev.aircontrol.daemon.setup.Dependencies.tmux()
        if (dep.installable) {
            println("[daemon] 缺 ${dep.name} —— 不影响使用（会话管理会降级 ✓）")
            println("[daemon]    ${dep.oneLiner}")
            println("[daemon]    项目主页：${dep.url}")
            // ⚠️⚠️ **默认【不装】了** ✗✓（2026-10-03 按用户新要求改 ✓ —— 这是**两版要求的交锋点** ✓）：
            //   · 2026-09-26 用户点名要的是「**自动装**」✓（原话见上面 ④ 那段注释 ✓）；
            //   · 2026-10-03 用户的新要求：「检查用户设备有没有、版本落不落后，**提示**用户 ✓；
            //     **默认不装** ✗；**不阻塞** ✓」。
            //   ⇒ **后一条覆盖前一条** ✓（用户后来的话为准 ✓），但**旧能力不丢** ✓：
            //     它变成**显式**的两条路 ✓ —— ① `daemon deps install` ✓；
            //     ② 桌面窗口「应用管理」里那个安装按钮 ✓（见 `docs/app-management.md` ✓）。
            //   ⚠️ 想恢复"启动就自动装"：**显式**设 `AIRCONTROL_AUTO_INSTALL_DEPS=1` ✓
            //     —— 显式，而不是静默 ✗（本仓那条"默认不许有副作用" ✓）。
            if (shouldAutoInstallDeps(System.getenv("AIRCONTROL_AUTO_INSTALL_DEPS"))) {
                println("[daemon] ⚠️ 显式开了 AIRCONTROL_AUTO_INSTALL_DEPS=1 ⇒ 后台自动安装（旧行为 ✓）")
                Thread({
                    runCatching { dev.aircontrol.daemon.setup.DepsCli.install() }
                        .onFailure { System.err.println("[daemon] 自动安装出错（不影响使用）：${it.message}") }
                    // ★ 装完**必须重新探测** ✓ —— 不然 `available` 会一直停在"没有" ✓，
                    //   刚装好的那份白装 ✓（见 TmuxSession.refreshAvailability 的注释 ✓）。
                    server.refreshTmuxAvailability()
                }, "aircontrol-auto-deps").apply { isDaemon = true }.start()
            } else {
                println("[daemon]    ⇒ **只提示、不自动装** ✓ —— 要装就：`daemon deps install` ✓")
                println("[daemon]       （或在桌面窗口的「应用管理」里点安装 ✓）")
            }
        } else {
            println("[daemon] 缺 ${dep.name}，本机平台没有官方构建可自动装 —— 照常降级 ✓")
            println("[daemon]    ${dep.oneLiner}")
            println("[daemon]    项目主页：${dep.url}")
        }
    }

    // ── 服务进程的"存在证明" ───────────────────────────────────────────────
    //
    // 桌面Server服务端窗口靠这份记录判断"要不要起新服务" ✓（见 [ServiceStatus] 的注释 ✓）。
    // **必须在 `start()` 之前写** ✓：`start()` 是阻塞的 ✓，写晚了窗口那头会以为"没在跑" ✗。
    // 退出时**只清自己的** ✓（`clearIfOurs` ✓）—— 否则先退的那个会把后起那个的记录删掉 ✗。
    val pidFile = InstanceHome.file(ServiceStatus.FILE_NAME)
    val selfRecord = ServiceStatus.PidRecord(
        pid = ProcessHandle.current().pid(),
        port = port,
        startedAtMs = System.currentTimeMillis(),
        version = DAEMON_VERSION,
    )
    // ⚠️ **绝不覆盖活实例的记录** ✓（`writeIfFree` ✓）—— 这条是真机踩出来的：
    // 第二个实例同 home 同端口起时，它先覆盖第一个的记录 ✗、再因绑定失败退出并把文件清掉 ✓
    // → 第一个明明还在监听，`daemon status` 却说"没在跑" ✗，而Server服务端窗口正是拿这句话决定要不要起服务的 ✓。
    if (!ServiceStatus.writeIfFree(pidFile, selfRecord)) {
        val other = ServiceStatus.read(pidFile)
        System.err.println(secondInstanceMessage(other))
        kotlin.system.exitProcess(3)
    }
    Runtime.getRuntime().addShutdownHook(
        Thread { ServiceStatus.clearIfOurs(pidFile, selfRecord.pid) },
    )

    // ── 能力位落档 + 「权限给齐就自动重启」────────────────────────────────────
    //
    // ⚠️ **这两件事必须在服务里做，不能只放在窗口里** ✓ —— 窗口可能压根没开 ✗
    //（双击就退、或用户从不打开Server服务端窗口 ✓），那样"我授权了它还是不干活"就会复现 ✗✓
    //（那正是用户当初实测反馈的那句 ✓，见 StatusWindow 的注释 ✓）。
    // 窗口现在只负责**显示**（读 input.txt ✓）。
    run {
        val inputFile = InstanceHome.file(InputStateFile.FILE_NAME)
        val initial = inputStateSnapshot(server)
        InputStateFile.write(inputFile, initial)
        val initialAllOk = initial.allOk
        var restarted = false
        // ⚠️ 这一轮用户点过「重新检测」吗 ✓（点了就该绕过缓存真抓一次 ✓）
        var didRecheck = false
        Thread {
            while (true) {
                didRecheck = false
                Thread.sleep(2_000)
                // ⚠️ **「重新检测」的信令** ✓✓（2026-09-26 加）：窗口点按钮 = 在这里放一个
                // `recheck` 文件 ✓ —— 服务每一轮（2 秒 ✓）看一眼，看到就**当场重跑注入自检** ✓
                // 然后删掉它 ✓。用文件而不是 IPC ✗：这个项目本来就用"放文件"当信令 ✓（`approve` ✓）。
                runCatching {
                    val f = InstanceHome.file("recheck")
                    if (f.exists()) {
                        f.delete()
                        server.recheckInput()
                        // ⚠️ 用户点了「重新检测」⇒ 【必须真抓一帧】✗✓（他就是在问"现在到底行不行"✓）
                        //   —— 这正是缓存唯一该被绕过的时刻 ✓（2026-10-03 ✓）
                        didRecheck = true
                        println("[daemon] 收到「重新检测」✓ —— 已重跑注入自检并重写能力位 ✓")
                    }
                }
                val now = inputStateSnapshot(server, forceProbe = didRecheck)
                InputStateFile.write(inputFile, now)
                if (PermissionWatch.shouldRestart(initialAllOk, restarted, now.allOk)) {
                    restarted = true
                    println("[daemon] 权限已给齐 ✓ 正在重启Server服务端（权限要重启才生效 ✓）")
                    // 先让出端口再拉新的 ✓ —— 立刻起的话新进程会撞"端口被占" ✗（这条实测撞过 ✓）。
                    Thread {
                        Thread.sleep(1_500)
                        DesktopAdmin.startService(InstanceHome.path(), port, session)
                    }.start()
                    Thread.sleep(300)
                    kotlin.system.exitProcess(0)
                }
            }
        }.apply { isDaemon = true; name = "permission-watch" }.start()
    }

    try {
        server.start()
    } catch (e: Exception) {
        // 端口被占是最常见的启动失败 ✓ —— 而 Ktor 抛出来的栈里**看不出**"其实是已经在跑了" ✓。
        // 这里把它翻成人话 ✓，并顺手指出是不是我们自己那个服务 ✓（Server服务端窗口要的就是这个信息 ✓）。
        val other = ServiceStatus.read(pidFile)
        if (other != null && other.pid != selfRecord.pid && ServiceStatus.portAnswers(other.port)) {
            System.err.println(
                "[daemon] 端口 $port 上已经有一个Server服务端在跑了（pid=${other.pid}，版本 ${other.version.ifBlank { "未知" }}）—— " +
                    "别起第二个：两个进程会抢同一个状态目录 ✓。要看状态用 `daemon status` ✓。",
            )
            ServiceStatus.clearIfOurs(pidFile, selfRecord.pid)   // 别把自己那份写坏的记录留下 ✓
            kotlin.system.exitProcess(3)
        }
        throw e
    }
}



/**
 * 过期就自动换一个新码并打印。
 *
 * 不自动换的话，3 分钟后终端上那串就废了，用户得去重启服务——
 * 那还不如不做有效期。远程桌面软件也是自动轮换的：**屏幕上永远有一串能用的**。
 */
private fun rotatePinOnExpiry(port: Int, pin: PinCode, onRotated: () -> Unit = {}) {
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
private fun watchStdinForRefresh(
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

// ── 结构化会话的线协议映射 ───────────────────────────────────────────────────
//
// 刻意放在协议层之外：`AcpClientState` / `AcpTranscriptEntry` 是**会话内**的形状，
// wire 形状是**对手机**的形状。两者重合度很高，但不是一回事 ——
// 混在一起的话，改协议就得动会话逻辑。

internal fun AcpClientState.toWire(): AcpState = AcpState(
    agent = agent,
    label = label,
    sessionId = sessionId,
    agentSummary = agentSummary,
    promptImage = promptImage,
    promptAudio = promptAudio,
    // 拿不到就是 null —— 界面显示"未知"，不显示 0（显示 0 等于撒谎）
    usedTokens = usage?.used,
    contextSize = usage?.size,
    costAmount = usage?.costAmount,
    costCurrency = usage?.costCurrency,
    commands = commands.map { AcpCommandInfo(it.name, it.description) },
    plan = plan.map { AcpPlanEntryInfo(it.content, it.priority, it.status) },
    busy = busy,
    authMethods = authRequired.map { AcpAuthMethodInfo(it.id, it.name, it.isTerminal) },
)

internal fun AcpTranscriptEntry.toWire(): AcpEvent = AcpEvent(
    kind = kind,
    text = text,
    toolCallId = toolCallId,
    status = status,
    atMs = atMs,
)

/** ACP 事件日志最多打几条（排障要看"有没有在推"，但不必把日志刷爆）。 */
/** 关闭时等后台协程收尾的上限（见 ApplicationStopped 那段注释）。 */
internal const val SHUTDOWN_JOIN_MS = 3_000L

internal const val ACP_EVENT_LOG_LIMIT = 200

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


/**
 * **启动时该不该【自动装】缺的三方件？** —— 纯函数 ✓，能单测 ✓（2026-10-03 加 ✓）。
 *
 * ## 判据只有一条 ✓：环境变量**显式**等于 `1` ✓
 *
 * ```
 *   没设            ⇒ false（**只提示，不装** ✓ —— 用户 2026-10-03 的新要求 ✓）
 *   设成别的值      ⇒ false（**别拿"设了"当"开了"** ✗ —— 本仓踩过这类"看着像开了" ✓）
 *   "1"             ⇒ true （**显式**要旧行为 ✓，而且调用点会**打一行说明** ✓）
 * ```
 *
 * ## 为什么要单独拎出来 ✗✓
 *
 * 这条判断原本**埋在服务进程的启动路径里** ✓ —— 而现有测试跑的是同进程的 `DaemonServer` ✓，
 * **根本不走那条 CLI 路径** ✗ ⇒ 改动**一点覆盖都没有** ✓（我自己在提交里标了「待复核」✓）。
 * 拎成纯函数之后，至少"**默认不装**"这个**决定**被钉住了 ✓ ——
 * ⚠️ 但要如实说清它**钉的是判断** ✗，**不是"启动路径真的没去装"** ✓（那要另写端到端用例 ✓）。
 */
internal fun shouldAutoInstallDeps(env: String?): Boolean = env == "1"
