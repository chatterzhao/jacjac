package dev.aircontrol.daemon

import dev.aircontrol.daemon.discovery.DiscoveryBeacon

// ⚠️ **这个文件是从 `Main.kt` 搬出来的**（2026-10-05）。
//
// 为什么搬：`Main.kt` 4804 行里这个类占 3234 行。搬出来之后 Main.kt 只剩
// imports ＋ `main()` ＋ 顶层辅助函数。
//
// ⚠️⚠️ **这个类【仍然】是 3234 行，而且搬不动** —— 见 docs/refactor-main-plan.md 第二节：
//   它 60% 的代码（33 个方法、1927 行）是【成员扩展函数】，形如
//       private suspend fun DefaultWebSocketServerSession.handleScreen()
//   —— `this` 有两个。搬它们出去必须把第二个接收者变成参数，那是重写不是搬家。
//   ⇒ 这里的体积是【结构性的】，不是没整理。要消它得做一次真设计变更。

// 它用到的 18 个文件私有顶层声明已放开成 internal（跨文件要可见）：
//   CAPTURE_TIMEOUT_MS, TEXT_SCREEN_INTERVAL_MS, DEFAULT_SCREEN_MAX_WIDTH, SCREEN_CAPTURE_FAILURE_LIMIT, SOFT_FAILURE_LIMIT, SOFT_RECREATE_EVERY, captureInFlight, captureExecutor, SCREEN_CAPTURE_TIMEOUT_MS, HOOK_DEFER, WATCH_INTERVAL_MS, MAX_INBOUND_FRAME_BYTES, MAX_CLIENTS, SHELL_COMMANDS, printConnectCard, printPairing, section, SHUTDOWN_JOIN_MS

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
import dev.aircontrol.daemon.agent.RuntimeCatalog
import dev.aircontrol.daemon.agent.TaskExecutionService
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
import dev.aircontrol.daemon.protocol.HostRuntimesRefresh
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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import dev.aircontrol.daemon.protocol.TaskApprove
import dev.aircontrol.daemon.protocol.TaskAttach
import dev.aircontrol.daemon.protocol.TaskCancel
import dev.aircontrol.daemon.protocol.TaskNew
import dev.aircontrol.daemon.protocol.TaskPrompt
import dev.aircontrol.daemon.protocol.Terminals
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference


/**
 * ⚠️⚠️ **为什么这个文件【没有被拆】成几个文件** ✗✓（2026-10-05 记，别再把这个问题问一遍）
 *
 * 它 3420 行，是全仓最大的文件；按 docs/coding-standards.md §2 的「文件 ≤ 1500」它是超标的。
 * 而**拆不动**，理由有两条，都是查出来的：
 *
 * ## ① 结构上拆不动（60% 的代码）
 *
 * 33 个方法（1927 行）是【成员扩展函数】，形如
 *     `private suspend fun DefaultWebSocketServerSession.handleScreen()`
 * —— **`this` 有两个**（DaemonServer 读字段 ＋ 会话对象收发帧）。
 * 搬到类外面必须把第二个接收者变成参数 ⇒ 函数体里每一处引用都要加前缀
 * ⇒ **那是重写，不是搬家**（见 docs/refactor-main-plan.md 第二节）。
 *
 * ## ② 判据上也不划算
 *
 * 剩下能动的只有那 61 个【单接收者】的普通成员，合计 **373 行** ——
 * 搬完只减 11%，而它们每个都很小（最大 131 行，已经抽走了）。
 * 而每动一次要跑 `:daemon:test`：**6 分 28 秒起步**，
 * 它自己还有一条【已知偶发】（E2EHelpers.kt:75 的启动超时），
 * 实测还**卡死过一次**（25 分钟无进展、0 个结果文件）。
 *
 * ⇒ **结论：这个文件的体积是结构性的，不是没整理。**
 *   要真消它，得做一次设计变更（把第二接收者收进一个会话对象）——
 *   那需要先有一条比现在这个套件更稳的行为判据。
 *
 * ⇒ 在那之前：**别动它**。要动也只在原地切纯日志那种块（零行为风险）。
 */

class DaemonServer(
    private val port: Int,
    /**
     * 传输加密身份（自签）。null = 只开明文端口。
     *
     * ⚠️ 明文 `ws://` 只该出现在回环或**受信任**局域网里；跨网络必须走 [wssPort]。
     * 这条目前是**约定**，还没在代码里强制 —— 见 docs/security.md 的欠账清单。
     */
    private val tls: TlsIdentity.Material? = null,
    /** 加密端口（`--wss-port`）。null = 不开加密。 */
    private val wssPort: Int? = null,
    private val pin: PinCode,
    /** 已授权设备的令牌。首次连接码配对后发一个，之后重连免连接码。 */
    private val devices: DeviceTokens = DeviceTokens(),
    /**
     * 永久连接码（6 位、SHA-256 存储、可删除）。
     *
     * ⚠️ 它**必须**跟 [throttle] 一起用：6 位只有 100 万种组合，
     * 不限速的永久码等于没锁。见 [PermCode] 与 [AuthThrottle] 的注释。
     */
    private val perm: PermCode = PermCode(defaultHome()),
    /**
     * AHP 任务层（2026-10-29 加 ✓）。默认实例够用 ✓：探测返回 null ⇒ 全部显示"没装" ✓，
     * 真实探测在 [dev.aircontrol.daemon.agent.RuntimeCatalog] 的调用方接（见 docs 的 P1）。
     */
    private val hostTasks: dev.aircontrol.daemon.agent.HostTaskService =
        dev.aircontrol.daemon.agent.HostTaskService(),
    /**
     * **连接码二选一的状态机** ✓✓（2026-09-25 加，用户要求② ✓）。
     *
     * 为什么在这儿 ✓：Server服务端窗口是**另一个进程** ✓（见 `DesktopAdmin` 的注释 ✓），
     * 它碰不到这里的 `pin`/`perm` ✗ —— 所以由本进程持有状态 ✓，窗口通过
     * `/local/code` 那个**只认本机**的入口来切 ✓（见 [handleLocalCode] ✓）。
     */
    internal val connectCode: ConnectCode = ConnectCode(
        DaemonCodeSource(pin, perm),
        // ⭐ 给了 `--pin` ⇒ 那就是**永久码** ⇒ 界面也该这么说 ✓（2026-09-26 修 ✓）
        if (pin.isFixed) CodeMode.PERM else CodeMode.TEMP,
    ),

    /**
     * 连接卡的**地址行** ✓（`printConnectCard` 在启动时顺手存进来 ✓）。
     *
     * 为什么要存 ✓：换码之后要把卡片**重写一份** ✓（不然窗口读到的还是旧码 ✗ ——
     * "明明换了码，界面上还是旧的" ✓ 正是本项目最难查的那类 ✗）。而重写需要地址 ✓，
     * 地址是那个函数算出来的 ✓（见它上面的注释：只有它同时握着"码"和"地址" ✓）。
     */
    @Volatile
    var connectCardRows: List<dev.aircontrol.daemon.desktop.ConnectCardFile.CardRow> = emptyList(),
    /**
     * 本地控制令牌 ✓。见 [LocalToken] ✓。
     *
     * ⚠️ 这里**不能写 ** ✗ —— 它是**构造参数** ✓，而属性委托只能用在类体属性上 ✓
     *（第一次写的时候就是这么报的："Expecting comma or ')'" ✓）。直接求值挺好 ✓：
     * 它本来就该在启动时就把文件写好 ✓（窗口随时可能来读 ✓）。
     */
    private val localToken: String = LocalToken.ensure(defaultHome()),
    /** 认证失败限速。永久码的安全完全押在它身上。 */
    private val throttle: AuthThrottle = AuthThrottle(),
    /** 配对审批：新设备持对码也要Server服务端点一下同意。 */
    private val gate: PairingGate = PairingGate(),
    internal val tmux: TmuxSession = TmuxSession(),
    /**
     * **工作目录**（`--cwd`）✓✓（2026-09-26 加 —— Windows 上逼出来的 ✓）。
     *
     * ## 为什么需要它 ✗✓
     *
     * 「agent 的工作目录」（[agentCwd]）原来只有两个来源：**tmux 会话的目录** ✓、
     * 拿不到就**家目录** ✓。这在 macOS / Linux 上够用 ✓（用户总会开个 tmux ✓），
     * 而 **Windows 上根本没有 tmux** ✗ → 于是"搜文件 / 读文件 / 传文件 / agent 的 cwd"
     * **全都落在家目录上** ✗✓：手机上打 `@` 会去翻 `C:\Users\<你>\AppData\…` ✗，
     * 传文件也只能传到家目录里 ✗ —— 用户看到的是一堆跟自己项目无关的路径 ✓。
     *
     * 给了这个参数，用户（或启动脚本）就能**明确告诉Server服务端"我的项目在这儿"** ✓，
     * 这也是 Windows 上唯一说得清的做法 ✓（没有 tmux 就没有"当前目录"这个概念 ✓）。
     *
     * 优先级：`--cwd` ✓ → tmux 会话目录 ✓ → 家目录 ✓（见 [agentCwd] ✓）。
     * 传了一个**不存在**的目录时**不静默忽略** ✓：会打一行说明并继续用后面的来源 ✓
     *（启动时写错一个字母就静静换目录，是"看起来成功了"那一类 ✗）。
     */
    internal val cwd: String? = null,
    /** `auto` 或具体接入层 id（`--integration`），见 [IntegrationSelector]。 */
    internal val requestedIntegration: String = "auto",
    internal val broker: ApprovalBroker = ApprovalBroker(),
    /**
     * 要对外分发的 APK 路径（`--apk`）。null 表示这台机器没有安装包可发。
     *
     * 为什么要由Server服务端发：国内手机网络常连不上 GitHub 的下载域名
     * （release-assets.githubusercontent.com），而Server服务端所在机器通常网络更好。
     * 手机从Server服务端下，快且稳，也不经过外网。
     */
    internal val apkPath: String? = null,
    /**
     * 会话档案：记住每个会话「跑什么命令、在哪个目录」，
     * 好让它消失之后还能按原样重开（见 [SessionRegistry]）。
     */
    internal val registry: SessionRegistry = SessionRegistry(),
    /**
     * 「哪些 CLI 用结构化（ACP）起」的决策来源。
     *
     * 默认是真实目录（[dev.aircontrol.daemon.integration.AgentCatalog]）。
     * 可注入是为了 **E2E 测试能指向假 agent** —— 测试不该依赖本机装了什么 AI CLI。
     */
    internal val agentProvider: AgentProvider = AgentProvider(),
    private val taskSpecForRuntime: (String) -> AgentSpec? = {
        agentProvider.byCommand(RuntimeCatalog.commandOf(it))
    },
) {
    /**
     * 钩子桥的共享密钥（本机独有，0600 存在 `~/.aircontrol/hook-token`）。
     *
     * 为什么必须有：`/hook/permission` 以前**完全没有认证**。任何能碰到端口的人
     * ——甚至只是用户随手打开的网页，一个 CORS 简单请求（`text/plain`，不需要预检）
     * 就够了——都能：往手机上塞伪造的审批提示（那段文字是逐字渲染进通知和审批卡的）、
     * 把接入层永久切成 claude-hooks、再把用户点的允许/拒绝读走。
     *
     * 这个端点唯一的合法调用方是**本机的钩子脚本**，所以给它一个只有本机能读到的密钥，
     * 再叠一层回环来源校验。
     */
    private val hookToken: String by lazy { loadOrCreateHookToken() }

    /**
     * 宿主桌面的输入注入（屏幕视图用）。
     *
     * **建一次、共用**：它内部要问 TCC 权限、探屏幕尺寸，每次连接都建一遍没必要。
     *
     * 屏幕视图最难受的状态是"看得见但点不动"，所以连上时会把它的能力一并推给
     * Client客户端（见 `/screen` 的 attach）。坐标走**归一化 0..1** —— 采集缩过一次、
     * Client客户端又缩过一次，传绝对像素必然错位。
     */
    internal val hostInput: HostInput = HostInput.create()

    /**
     * **让输入层当场重跑一次注入自检** ✓✓（2026-09-26 加）。
     *
     * 为什么非要开这个口子 ✗：`hostInput` 是**私有**的 ✓，外面够不着 ✓；
     * 而「重新检测」这个动作**必须落在服务进程里** ✓（能力位是服务算的 ✓，窗口只读结果 ✗）。
     * 触发方式是实例目录里的 `recheck` 信令文件 ✓（见能力位那个循环 ✓）；
     * 真正的重测在 [dev.aircontrol.daemon.input.MacHostInput.recheckInjection] ✓。
     */
    fun recheckInput() {
        (hostInput as? dev.aircontrol.daemon.input.MacHostInput)?.recheckInjection()
    }

    /** `/update` 的结果缓存（见 UpdateProbeCache 的 KDoc：上游连不上时每次要 6.6 秒 ✗）。 */
    private val updateProbeCache = UpdateProbeCache()

    /** 每多少帧报一次屏幕流字节数统计（见发送循环里的注释）。 */
    private val SCREEN_STATS_EVERY = 20

    /**
     * 启动时把输入注入能力说一次（屏幕通道 attach 时还会再说一次，那条是给Client客户端的）。
     *
     * 为什么值得单独打：这是**第二个 TCC 授权**（「辅助功能」，与屏幕录制**不是同一个**），
     * 而且它有个最阴的失败形态 —— 没授权时 `CGEventPost` **不报错、只是什么都不发生** ✗，
     * 表现成"点了没反应"。排障的人看一眼启动日志就知道该去哪一行找原因。
     */
    fun logInputCapability() {
        val c = hostInput.click
        val t = hostInput.text
        println(
            "[daemon] 输入注入：click=${c.available} text=${t.available}" +
                if (c.available) "" else "（${c.reason}）",
        )
    }


    /** 定长比较，避免用 `==` 泄漏前缀信息。 */

    /**
     * 所有在线Client客户端。
     *
     * ## 为什么是集合而不是一个
     *
     * 早先这里只允许**一个**Client客户端（PoC 时代的限制），第二个连上来会被
     * `close("another client is connected")` 踢掉。
     *
     * 那跟产品自己的功能直接矛盾：数据模型支持多设备、App 上有「+ 新建连接」，
     * **而Server服务端只让一台手机连**。症状特别难查——手机 TCP/WS 都握手成功
     * （看起来"连上了"），然后立刻被Server服务端关闭，App 于是不断重试，
     * 用户看到的就是**永远"连接中"**。
     *
     * 一台手机连着、另一台就连不上，正是这个原因。
     */
    internal val clients: MutableSet<WebSocketSession> = ConcurrentHashMap.newKeySet()

    /**
     * 每个连接**认证时用的** deviceId。
     *
     * 用来给「撤销设备」加归属校验：撤销的语义是"我交还自己的通行证"，
     * 不是"替别人撤销"。以前处理器直接把消息里的 deviceId 交给 revoke()，
     * 任何已认证的连接都能指定别人的标识把Client客户端踢下线。
     */
    internal val sessionDevices: MutableMap<WebSocketSession, String> = ConcurrentHashMap()

    /** 每条连接**是什么时候连上的** ✓（给「连接设备」那页显示"已连 N 分钟" ✓）。 */
    internal val connectedSince: MutableMap<WebSocketSession, Long> = ConcurrentHashMap()

    /**
     * **每条连接用的是哪种凭据** ✓✓（2026-09-26 加，用户定的断连策略要用 ✓）。
     *
     * 用户原话 ✓：「一旦Server服务端在**临时与永久切换** ✓，**永久的不断开连接** ✓，但是**一次性的一旦提示失效
     * 就要断开** ✓。或者**更换则一次性和永久都断开连接** ✓。」
     * → 要按种类关连接，就得**先记住每条连接是什么种类** ✓（这是本表存在的唯一理由 ✓）。
     */
    /** `move` 的日志节流：只在"停顿之后的第一下"打一行 ✓（2026-09-26 ✓）。 */
    @Volatile
    internal var lastMoveLogAt = 0L

    /** 两次 move 日志之间至少隔这么久 ✓ —— 见 `"move"` 分支里的注释 ✓。 */
    internal val MOVE_LOG_GAP_MS = 300L

    internal enum class CredKind { TOKEN, PERMANENT, ONE_TIME }

    internal val sessionCred: MutableMap<WebSocketSession, CredKind> = ConcurrentHashMap()

    /**
     * **把「现在有哪几台设备连着」落盘** ✓（2026-10-03 加 ✓）。
     *
     * ⚠️ **为什么非写不可** ✗✓：桌面窗口是**另一个进程** ✗，它**看不见**
     * [sessionDevices] / [sessionCred] 这两个 Map ✓ —— 这不是权限问题，
     * 是**进程边界** ✓（见 [ConnectedDevices] 的 KDoc ✓）。
     * 用户要的那页「连接设备」就靠这个文件 ✓。
     *
     * ⚠️ **整体重写、不是追加** ✗✓：这个文件回答的是"**此刻**有哪几台" ✓。
     * ⚠️ **和 [ConnectCount.write] 一样，必须紧跟 认证成功／断开 两处** ✗✓ ——
     *   漏一处，列表就**长期多一台或少一台** ✗，而界面上**看不出是错的** ✓。
     */
    /**
     * **这条连接认证通过了** ✓ —— 记下设备／凭据／连上时刻 ✓，并把「现在有哪几台连着」落一次盘 ✓。
     *
     * ⚠️⚠️ **所有认证成功的地方都必须走这一个口子** ✗✓ —— **别自己去写那几个 Map** ✗。
     *
     * ## 为什么要有它（**这是本笔存在的全部理由** ✗✓）
     *
     * 2026-10-03 实测 ✓：第一版在四处 `sessionCred[...] = CredKind.X` 上**只挂了一处落盘** ✗，
     * 而 **Android 真机走的恰好是没挂的那条** ✓ ⇒ **设备明明连上了、「连接设备」页一个都不显示** ✗✓
     * —— 而**界面上看不出是错的** ✓（本仓最怕那类 ✓）。
     *
     * ⚠️ 而 `ConnectCount` 那边的注释**早就警告过** ✓：
     * > 「必须紧跟 add / remove 两处，漏一处角标就长期偏一个，而界面上看不出是错的」
     * ⇒ **"要记得做某事"本身就是 bug 的温床** ✗✓ —— 所以把这几个字段的写入**收成一个动作** ✓，
     *   落盘挂在这个动作里 ✓ ⇒ 以后**再加认证路径的人也不可能忘** ✓✓。
     *
     * @param deviceId 传 null 表示"这次不更新设备 id" ✓（有的路径进来时它已经写过了 ✓）。
     */


    /**
     * **按凭据种类关连接** ✓✓（策略的执行者 ✓）。
     *
     * @param kinds 要关掉哪些种类 ✓（`TOKEN` = 设备令牌 ✓ / `PERMANENT` = 永久码 ✓ / `ONE_TIME` = 一次性码 ✓）
     * @param why   写进日志与关闭原因 ✓（排查时要知道"是谁关的、按哪条规矩关的" ✓）
     */

    /**
     * 当前接入层。它是**智能体**的属性，会随切换智能体变化（ADR-8），
     * 所以不是启动时算一次就完——[watchLoop] 会持续重估并推送变化。
     */
    @Volatile
    internal var integration: AgentIntegration = AgentIntegration.PTY

    /**
     * 是否收到过钩子调用。这是**自证证据**：会调钩子的调用方必然会讲 hooks 协议。
     * pane 名会被智能体的启动方式骗到，所以一旦拿到自证证据就不再降级（见 [IntegrationSelector]）。
     */
    @Volatile
    internal var hookEvidence = false

    /** 智能体观测状态（ADR-6）：pane 里有没有非 shell 的进程在跑。 */
    @Volatile
    private var agentRunning = false
    @Volatile
    private var lastAgentCommand = ""

    /**
     * 用户**明确请求**打开的那个命令（`OpenAgent` 消息里带的那串）。
     *
     * 为什么不复用 [lastAgentCommand]：那个是从 **pane 里当前那行输出**探测来的，
     * 而 CLI 启动时常常先打一行**版本号** —— 实测 claude 的探测结果就是 `'2.1.278'`，
     * 于是"当前是不是 claude"根本判不出来（L3 那条路因此静默不通）。
     *
     * 用户请求打开什么，是**权威信息**；pane 探测只是尽力而为。
     */
    private var lastRequestedAgentCommand = ""

    /** 是否已经报过一次智能体状态：首次观测必报，见 observeAgent。 */
    /** CLI 启动到能吃下斜杠命令之间的等待（经验值，见 reopenSession）。 */
    private val CLI_SETTLE_MS = 2_500L

    private var reportedAgentOnce = false

    /**
     * 结构化会话用**长命**作用域：它比一次连接活得久。
     *
     * 手机断线、切后台、换一台手机连上来，会话都该还在 —— 终端视图靠 tmux
     * 做到这件事，转录视图就得自己做到（否则"切个后台回来活没了"）。
     */
    internal val agentScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            // 结构化会话跑在**长命**作用域里，没有任何人 await 它 ——
            // 不接住的话异常会冒成"未捕获异常"（测试里会算到**下一个**用例头上，
            // 现场就是一条毫不相干的用例莫名其妙地失败）。
            CoroutineExceptionHandler { _, e ->
                println("[daemon] 结构化会话出错：${e::class.simpleName}: ${e.message}")
            },
    )

    /**
     * 运行时刷新的**串行闸** ✓（2026-12-01 加 ✓）。
     *
     * 刷新是"起 5 个进程问版本" ✓ —— 并发跑两轮就是 10 个进程、结果还会互相覆盖 ✓。
     * 这条锁只保证**同一时刻只有一轮探测** ✓；它不是为了让收帧循环等它 ✗
     *（那正是这次要修掉的东西 ✓，见 [incomingLoop] 的 `HostRuntimesRefresh` 分支 ✓）。
     */
    private val refreshLock = Mutex()

    /**
     * 当前的结构化（ACP）会话。同一时刻只留一个 ——
     * 它是"当前那个智能体"，多开会让手机上的转录区不知道该渲染谁。
     *
     * 用 `@Volatile`：它在 WS 协程里写、在审批桥与关停钩子里读。
     */
    @Volatile
    internal var acp: AcpClient? = null

    /** 关停钩子只装一次。 */
    @Volatile
    internal var agentHookInstalled = false

    /** 已经打过日志的 ACP 事件条数（只打前几条，别刷屏）。 */
    @Volatile
    internal var acpEventLogCount = 0

    /**
     * 结构化会话的落盘记忆 ✓（2026-09-27 加 ✓）。
     *
     * ⚠️⚠️ **必须用 `InstanceHome.path()`，不能用 `userHome()`** ✗✓
     * —— 这是我实测踩到的 ✓：
     *
     * `userHome()` 读的是 `user.home` 系统属性 ✓，而 **`--home` 并不改那个属性** ✗
     *（它调的是 `InstanceHome.set(…)` ✓，见 main 里的处理 ✓）。
     * ⇒ 用 `userHome()` 的结果是：**会话记忆写到了用户家目录** ✗
     *（实测出现了 `/Users/zhaoyu/acp-session.json` ✓）——
     * **跑到Server服务端自己的目录之外去了** ✗，那是真错 ✓。
     *
     * ⚠️ 还要 **`by lazy`** ✗✓：`InstanceHome.set(…)` 是在 `main()` 里做的 ✓，
     * 类初始化时它还没跑 ✓。
     */
    internal val sessionStore: dev.aircontrol.daemon.agent.acp.AcpSessionStore by lazy {
        dev.aircontrol.daemon.agent.acp.AcpSessionStore(dev.aircontrol.daemon.InstanceHome.path())
    }

    internal val taskExecutions by lazy {
        TaskExecutionService(
            hostTasks = hostTasks,
            specForRuntime = taskSpecForRuntime,
            cwd = { agentCwd() },
            scope = agentScope,
            emit = { pushToClient(it) },
            hasClients = { clients.isNotEmpty() },
        )
    }

    /** [wait] = true 阻塞到进程退出（main 用）；测试传 false 并自行 stop。 */
    fun start(wait: Boolean = true): ApplicationEngine {
        // 预生成钩子密钥：让 `~/.aircontrol/hook-token` 在**任何请求之前**就存在。
        // 晚到的话，本机钩子脚本第一次调用会因为读不到文件而被拒（虽然它只输出 {} 不阻断，
        // 但那一次审批就白丢了）。启动时落盘，操作者也能直接看到这个文件。
        runCatching { hookToken }

        // 传输加密：**必须先建 environment，再把模块交给它**。
        //
        // ⚠️ 这里踩过两次：`connector` / `sslConnector` 的 receiver 是
        // `ApplicationEngineEnvironmentBuilder`，**不是** `embeddedServer(..., configure = {})`
        // 里的那个 receiver（`ApplicationEngineConfiguration`），而且后者**也没有**
        // `connectors` 属性 —— 写在 `configure` 里必然报 "receiver type mismatch"。
        // 正确形状就是下面这样（用 javap 反编译确认过签名）。
        val env = ktorEnvironment()
        val engine = embeddedServer(Netty, env)
        // 局域网自动发现：**只广播"我在 + 端口 + 证书指纹"，不带连接码**。
        // 广播线程和 engine 同生共死；`wait=false` 的测试里它随 start 返回即停。
        val beacon = DiscoveryBeacon(
            wsPort = port,
            wssPort = wssPort,
            fingerprintSha256 = tls?.fingerprintSha256.orEmpty(),
        ).also { it.start() }
        try {
            engine.start(wait = wait)
        } catch (e: Throwable) {
            // ⚠️ **端口被占是最常见的"第一次就失败"，而原来它抛的是一大段裸栈。**
            //
            // 实测（我自己撞的）：8080 已被占用时启动，用户看到的是一整屏
            // `java.net.BindException: Address already in use` 加 Netty 调用栈 ——
            // 得自己从里面刨出"端口被占"这一句，然后还得猜该干什么。
            //
            // 环境问题最该给人话：**哪个端口、为什么、怎么办**。
            val bind = generateSequence(e) { it.cause }
                .filterIsInstance<java.net.BindException>()
                .firstOrNull()
            if (bind != null) {
                System.err.println()
                System.err.println("[daemon] ❌ 起不来：端口被占了（${bind.message}）")
                System.err.println("[daemon]    明文端口：$port" + (wssPort?.let { "，加密端口：$it" } ?: ""))
                System.err.println()
                System.err.println("[daemon] 两个办法：")
                System.err.println("[daemon]   ① 换个端口：  --ws-port <别的端口>")
                System.err.println("[daemon]   ② 看看是谁占着：lsof -nP -iTCP:$port -sTCP:LISTEN")
                System.err.println("[daemon]      （多半是上一次的Server服务端没关干净 —— 那就把它停掉再来）")
                System.err.println()
                kotlin.system.exitProcess(1)
            }
            throw e
        } finally {
            beacon.stop()
        }
        return engine
    }

    /**
     * 搭 Ktor 的 environment：连接器（明文 / 加密）＋ 所有模块和路由。
     *
     * 从 `start()` 里搬出来的（2026-10-05）。它只读自己的字段，所以没有参数。
     * ⚠️ 方法体是**原样**的（含注释）—— 内层缩进恰好一致，一格都没动。
     */
    private fun ktorEnvironment(): ApplicationEngineEnvironment {
        return applicationEngineEnvironment {
            connector {
                // ⚠️ **必须 `this@DaemonServer.port`**，不能写 `this.port = port`：
                // lambda 里那个 `port` 两边都解析成 **builder 自己的** 属性（内层遮蔽外层），
                // 于是变成自我赋值 —— 实测结果是**静默监听到 80 端口**，
                // 而横幅照样打印你以为的那个端口。**只有 lsof 能发现。**
                this.port = this@DaemonServer.port
                this.host = "0.0.0.0"
            }
            if (tls != null && wssPort != null) {
                sslConnector(
                    keyStore = tls.keyStore,
                    keyAlias = TlsIdentity.ALIAS,
                    keyStorePassword = { tls.password.toCharArray() },
                    privateKeyPassword = { tls.password.toCharArray() },
                ) {
                    // 同上：必须显式限定，否则会静默落到 builder 的默认端口
                    this.port = this@DaemonServer.wssPort ?: 8443
                    this.host = "0.0.0.0"
                }
            }
            module {
                // 引擎停下就把结构化会话收掉：agent 是 daemon 的子进程，
                // 不收的话它会**变成孤儿继续活着**（还占着会话与配额），而用户以为已经关了。
                // 测试里也一样 —— 漏掉的子进程会让下一条用例莫名其妙地失败
                //（实测：真的漏了，表现是毫不相干的一条用例报 UncaughtExceptionsBeforeTest）。
                environment.monitor.subscribe(ApplicationStopped) {
                    runCatching { acp?.close() }
                    runCatching { taskExecutions.close() }
                    // codex 那条**同样要收**：它是一个真实子进程，
                    // 不收就是"Server服务端退了、codex 还在跑" ✗（而且测试里会漏到下一个用例头上）
                    runCatching { codex?.close() }
                    // ⚠️ **必须"有界地等它停"，不能只 cancel。**
                    //
                    // `cancel()` 只是**发出**取消信号就返回 —— 协程可能正卡在半路
                    //（典型是正往 WebSocket 写），而这时引擎的 Netty executor 已经在拆了。
                    // 于是"写一个已经拆掉的通道"变成 `RejectedExecutionException:
                    // event executor terminated`，而且**没人接**：它逃到协程的未捕获
                    // 异常处理器，在测试里被 coroutines-test 算到**下一条用例**头上
                    // （实测：CI 上偶发，中枪的用例每次都不同，报
                    // `UncaughtExceptionsBeforeTest`，极难查）。
                    //
                    // 这里做两件事：**取消并等它真正结束**（上限 3 秒）。
                    // 用超时兜底是因为"关闭"不能被一个卡住的协程拖死 ——
                    // 宁可 3 秒后放手，也不要关不掉。
                    runCatching {
                        runBlocking {
                            withTimeoutOrNull(SHUTDOWN_JOIN_MS) {
                                agentScope.coroutineContext[Job]?.cancelAndJoin()
                            }
                        }
                    }
                }

                // ⚠️ 这里**必须给一个有限值**。
                //
                // 原来写的是 `Long.MAX_VALUE`，注释说是为了放宽默认 64KB —— 但 Ktor 2.3.12
                // Server服务端的默认本来就是 Long.MAX_VALUE（反编译确认），所以那行是 no-op，
                // 而入站帧**在任何认证之前**就被整体读成 String。未认证的Client客户端于是可以
                // 用一帧决定 daemon 分配多少堆。
                //
                // 16MB 对入站来说绰绰有余：控制消息是几 KB 的 JSON，终端按键是几十字节。
                // 截图那几百 KB 是**出站**帧，不受这个上限约束。
                // ⚠️⚠️ **必须显式给 pingPeriod / timeout，不能用 Ktor 的默认值** ✗✓
                //（2026-09-30 加 —— 有实测线索 ✓）：
                //
                // 现场 ✓：屏幕通道连上之后，约 **26 秒**起Server服务端的 `send` 开始持续报
                //     `JobCancellationException: StandaloneCoroutine was cancelled`
                // 而**Client客户端那边还连着**（探针没报"通道结束" ✓）✗✓ —— 追下去：
                // 发帧循环挂在 `pump = launch { … }` 下 ✓，`pump` 被取消 ⇒ 说明 `incoming` 结束了 ✓
                // ⇒ **是整个会话被关掉的** ✓，而且是**Server服务端**关的 ✓。
                // 两边都没主动关的情况下还能关会话的，就是 **WebSockets 插件的 ping 超时** ✓
                //（按 `pingPeriod` 发 ping ✓、`timeout` 内没等到 pong 就**关连接** ✓）。
                //
                // ⚠️ **默认值对手机太紧** ✗：切网（Wi-Fi ↔ 蜂窝 ✓）、息屏、信号抖一下，
                // 都可能让一个 pong 迟到十几秒 ✓ ⇒ **连接被白白踢掉** ✓ ⇒
                // 用户看到的就是「**经常停在断开自动重连中**」✓✓。
                //
                // ⚠️ **而且这一层是重复的** ✗✓：App 自己已经有心跳
                //（每 10 秒发一个 `Ping` 消息 ✓、25 秒收不到任何帧才认断 ✓，见 `AirSession` ✓）——
                // **应用层已经负责"这条链路还活着吗"** ✓；传输层再激进地判一次死，
                // 只会在应用层正要把它救回来的那一刻掐断它 ✗。
                //
                // ⇒ 取值 ✓：ping 照发（20 秒 ✓，保住"能探到真死的Client客户端"这个能力 ✓），
                //   但**等 pong 的窗口放宽到 60 秒** ✓ —— 明显大于应用层的 25 秒 ✓，
                //   于是"谁说了算"只有一个答案 ✓：**应用层** ✓。
                install(WebSockets) {
                    maxFrameSize = MAX_INBOUND_FRAME_BYTES
                    // ⚠️⚠️ **字段名以 jar 为准，别信文档** ✗✓（2026-09-30 实测 ✓）：
                    // 官方那页 2.3.13 的文档写的是
                    //     `pingPeriod = Duration.ofSeconds(15)` ／ `timeout = Duration.ofSeconds(15)`
                    // ✗ —— 而 **2.3.12 的 `WebSocketOptions` 上根本没有这两个名字** ✓：
                    //     `javap` 一打就看见是 **`pingPeriodMillis: Long`** 与 **`timeoutMillis: Long`** ✓
                    //（**毫秒、Long** ✓，不是 `Duration` ✗）。照文档写会直接 `Unresolved reference` ✓。
                    //
                    // ⚠️ 默认值也是从**字节码**里读出来的 ✓（不是猜的 ✓）：
                    //     `timeoutMillis` = **15000**（15 秒 ✓）
                    //     `maxFrameSize`  = Long.MAX_VALUE（所以上面那条"必须给有限值"是对的 ✓）
                    pingPeriodMillis = 20_000L
                    timeoutMillis = 60_000L
                }
                routing {
                    webSocket("/ws") { handleClient() }
                    // 终端字节流通道：二进制帧 = 原始字节，见 handleTerminal
                    webSocket("/term") { handleTerminal() }
                    // 像素通道：编码后的画面，与 /term 平行（ADR-10）
                    webSocket("/screen") { handleScreen() }
                    post("/hook/permission") { call.handleHookRequest() }
                    // ── 安装包分发：手机只连Server服务端，不需要自己够得着 GitHub ──
                    //
                    // 手机查版本、下 APK 都走这两个端点。Server服务端用自己的网络（含代理）
                    // 去够外网，把结果和文件转给手机——这是国内网络下唯一稳定的结构。
                    get("/update") { call.handleUpdateProbe() }
                    get("/aircontrol.apk") { call.handleApkDownload() }
                    // ── **本地控制**：给"同机上的Server服务端窗口"用 ✓（2026-09-25 加，用户要求② ✓）──
                    //
                    // 为什么需要它 ✓：Server服务端窗口和Server服务端是**两个进程** ✓（`DesktopAdmin` 的注释写着
                    // "服务必须是独立进程" ✓）→ 窗口**碰不到**Server服务端内存里的 `PinCode`/`PermCode` ✗，
                    // 而"连接码二选一"必须**真的生成/作废** ✓（不能只改界面上的字 ✗）。
                    //
                    // ⚠️ **安全**：这个入口只给**本机同一个用户**用 ✓ —— 两道锁：
                    //   ① **只认环回地址** ✓（`127.0.0.1` / `::1` ✗ 其它一律 403 ✓）——
                    //      Server服务端是监听局域网的 ✓，少了这条，同网段任何人都能改你的连接码 ✗
                    //   ② 一个**本地令牌** ✓：Server服务端写一个 600 权限的文件 ✓，只有同用户读得到 ✓
                    // 两道缺一不可 ✓：只靠地址挡不住本机别的用户 ✓，只靠令牌在局域网里也会被撞 ✓。
                    get("/local/code") { call.handleLocalCode() }
                    post("/local/code") { call.handleLocalCode() }
                }
            }
        }
    }

    // ---- WS ----

    private suspend fun DefaultWebSocketServerSession.handleClient() {
        // 允许多个Client客户端同时在线（多台手机 / 一台手机多个页面）。
        // 早先这里是"只允许一个"，导致第二台设备永远连不上。
        //
        // ⚠️ **必须先认证再加入这个集合。**
        //
        // 以前 clients.add 在 authenticate() 之前，于是任何**未认证**的 TCP 连接
        // 都算"在线Client客户端"，一次拿到三样东西（审计确认，medium）：
        //   1. 广播里的 ApprovalRequest —— 里面是**完整未截断的命令文本**；
        //   2. 让 clients 非空 → 真正那台手机断开时 broker.cancelAll() 不触发，
        //      在途审批只能干等 45 秒超时；
        //   3. 让 /hook/permission 的"没人在看就交还 CLI"判断失效，每次白等 45 秒。
        //
        // 集合成员身份必须**等价于**"已认证"。未认证就直接 return，
        // 此时还没加进集合，finally 里的 remove 是空操作（无害）。
        try {
            if (!authenticate()) return
            // ⚠️ **上限**：每多一个连接，就多两条后台循环（每 300ms 抓一次屏、
            // 每 2 秒探测一次接入层），而 tmux 调用是**阻塞的**子进程。
            // 不设上限的话，一台已配对设备（或拿到令牌的任何东西）开几百条连接
            // 就能把进程和线程拖垮，连审批那条路一起堵住。
            if (clients.size >= MAX_CLIENTS) {
                sendJson(Error("E_TOO_MANY_CLIENTS", "Server服务端连接数已达上限（${MAX_CLIENTS}），请先关掉一些。"))
                delay(150)
                close(CloseReason(CloseReason.Codes.NORMAL, "too many clients"))
                return
            }
            clients.add(this)
            // ⚠️ **顺手把"连了几个"落盘** ✓（2026-10-03 加 ✓）：浮窗是**另一个进程** ✓，
            //   它靠读 `<home>/clients.count` 显示那个数字 ✓（见 ConnectCount 的 KDoc ✓）。
            //   ⚠️ **必须紧跟 add / remove 两处** ✗✓ —— 漏一处，角标就**长期偏一个** ✗，
            //   而界面上**看不出是错的** ✓（正是本仓最怕的那类 ✗）。
            runCatching { ConnectCount.write(InstanceHome.path(), clients.size) }
            // ⚠️⚠️ **这一段要挪出事件循环** ✗✓（2026-09-26 修 ✓，被 `CodexWiringE2ETest` 抓出来 ✓）：
            //
            // `ensureSession()` 是**阻塞的**子进程调用 ✓（`has-session` + `new-session` ✓）——
            // 在 macOS / Linux 上它几乎瞬间返回 ✓（unix socket ✓），所以一直没暴露 ✗；
            // 而 **Windows 上的 psmux 要现场把服务进程拉起来** ✓ → 这一下能卡**好几秒** ✗✓。
            // 卡住的不是"这一条连接" ✓ —— 是**整个 Netty 事件循环** ✗✓：
            // 同一时刻所有连接都收不到任何帧 ✓（真机表现：连上之后好几秒没反应 ✓；
            // 测试里的表现更干脆：`已经收到的：[]` ✓ —— 连 `Paired` 都没出来 ✓✓）。
            //
            // 所以：**放到 IO 调度器上，并给一个上限** ✓ ——
            // 会话管理是增强功能 ✓，绝不能拿它去堵连接 ✓（同上面那段"失败也要继续"的道理 ✓）。
            // ⚠️ **这一段里任何一步失败，都不能让连接断掉。**
            //
            // 实测踩到：没装 tmux 时这里有一处抛异常，整个 auth 协程中断 →
            // WebSocket 关闭 → 手机上**一直"重连中"** ✗，而用户什么错都看不到。
            //
            // 这些是**增强功能**（会话管理、接入层探测），不是连接的前提。
            // 失败就降级：连接照常建立，缺的那部分在功能上如实报错。
            //
            // ⚠️⚠️ **试过把它挪到 `Dispatchers.IO` 上，又挪回来了** ✗✓（2026-09-26 ✓，如实记 ✓）：
            // 动机是对的 ✓ —— `ensureSession()` 是**阻塞的子进程调用** ✓，Windows 上的 psmux
            // 首次要现场拉起服务进程 ✓，能把事件循环卡住好几秒 ✗（`CodexWiringE2ETest`
            // 就是这么从 0 红变成 6 红的 ✓）。**但挪出去之后 `ApprovalRoundTripTest` 5 条全红** ✗✓
            // —— 那几条要求"连上来第一帧能力位就是对的" ✓，而挪进协程后首帧**根本不到** ✓
            //（`Timed out waiting for 20000 ms` ✓）。
            // **结论** ✗：这条路要动就得连着"能力位怎么发、什么时候发"一起重新设计 ✓ ——
            // 那是独立一件事 ✓，不该塞在这次改动里 ✗。这里的**已知代价**如实写着：
            // **首次连接**（还没有会话时 ✓）在 Windows 上可能多等几秒 ✓；
            // 之后的连接只是 `has-session` ✓，几乎瞬时 ✓。
            runCatching {
                // 会话要先建出来，接入层才探测得到 pane 里跑的是什么智能体
                tmux.ensureSession()
            }.onFailure {
                // ⚠️ **建不出会话 ≠ 接入层没得选** ✗✓（2026-09-26 修 ✓）：
                // 原来这两句在**同一个 `runCatching`** 里 ✓ —— Windows 上 `ensureSession()` 必抛
                //（没有原生 tmux ✓）→ 下面那句 `refreshIntegration()` **根本没跑** ✗✓ →
                // `integration` 停在初始值 `pty` ✓ → **连 `--integration claude-hooks` 这种显式指定
                // 都被静默忽略** ✗（真机实测：用例拿到的是 `pty` ✓，而它明明传了 claude-hooks ✓）。
                // 拆成两段之后：会话管理照旧降级 ✓，而"接入层是谁"仍然按请求/探测给出 ✓。
                System.err.println("[daemon] 接入层初始化失败（连接继续，相关功能降级）：$it")
            }
            runCatching { refreshIntegration() }
                .onFailure { System.err.println("[daemon] 接入层判定失败（连接继续）：$it") }
            // 先告诉手机「本机智能体能提供什么」，UI 据此适配（ADR-8）
            runCatching { sendJson(integration.toCapabilities()) }
                .onFailure { System.err.println("[daemon] 推 capabilities 失败：$it") }
            // ── AHP 任务层（2026-10-30 加 ✓）：连上就把"有哪些运行时"推过去 ✓ ──
            //   为什么要推 ✗：客户端**不自己探测** ✓（它不在那台电脑上 ✓）；
            //   没有这一帧，任务视图永远是"没探测到" ✓。
            runCatching { sendJson(hostTasks.runtimesFrame()) }
                .onFailure { System.err.println("[daemon] 推运行时目录失败（不影响连接）：$it") }
            runCatching { sendJson(hostTasks.tasksFrame()) }
                .onFailure { System.err.println("[daemon] 推任务列表失败（不影响连接）：$it") }
            // 会话清单是快照帧（protocol.md §2）：整体覆盖，不靠回放
            runCatching { pushSessions() }
                .onFailure { System.err.println("[daemon] 推会话清单失败（不影响连接）：$it") }
            runCatching { sendJson(agentSnapshot()) }
                .onFailure { System.err.println("[daemon] 推智能体清单失败（不影响连接）：$it") }
            // 推送、重估、接收各占一个协程，WS 全双工
            val pushJob = launch { pushLoop() }
            val watchJob = launch { watchLoop() }
            incomingLoop(deviceId = call.request.queryParameters["deviceId"].orEmpty())
            // ⚠️ **要 `cancelAndJoin`，不能只 `cancel`**：
            // `cancel()` 只是**发出**取消信号就返回，而这两个协程很可能正卡在
            // `sendJson`（往一个正在关闭的 socket 写）—— 于是它们的**完成回调**
            // 会在**这个 WS 处理器之外**抛异常 ✗。
            //
            // 实测后果（2026-09-23）：测试里表现为 `UncaughtExceptionsBeforeTest`，
            // 而且**算到下一条用例头上**（被点名的那条完全无辜，单独跑必过 ✗）；
            // 报错的 `Suppressed` 里能看到它是 `raw-ws-handler` 的完成回调。
            // 等它们收敛，异常就落在这条连接的处理范围之内 ✓。
            pushJob.cancelAndJoin()
            watchJob.cancelAndJoin()
        } catch (_: ClosedReceiveChannelException) {
            // Client客户端正常断开
        } finally {
            // 在途审批随连接作废：不当作「拒绝」，交还 CLI 自己处理
            // 只在**最后一个**Client客户端断开时作废在途审批——
            // 还有别的手机在线的话，那个审批对它们仍然有效
            clients.remove(this)
            // ⚠️ **和上面 add 那处成对** ✗✓（见那儿的注释 ✓）—— 少写这一处，角标只会涨不会落 ✓。
            runCatching { ConnectCount.write(InstanceHome.path(), clients.size) }
            // ⚠️ 同一处也要**成对**收拾「连接设备」那页 ✗✓：把这条从"现在连着"里去掉 ✓，
            //   并往历史里记一笔 ✓（那页要"已断开的排在下面" ✓ —— 见 ConnectedDevices 的 KDoc ✓）。
            runCatching {
                val dev = sessionDevices.remove(this)
                val since = connectedSince.remove(this)
                val cred = sessionCred[this]
                if (dev != null && cred != null) {
                    ConnectedDevices.appendHistory(
                        InstanceHome.path(),
                        ConnectedDevices.Entry(
                            deviceId = dev, cred = cred.name,
                            atEpochSec = System.currentTimeMillis() / 1000,
                            reason = "断开",
                        ),
                    )
                }
                since // 保留上面的 remove 语义（不用也要取走 ✓）
                writeLiveDevices()
            }
            // ⚠️ 连接收尾时把**这条连接在途的上传**作废 ✓（见 [abortUploadsOf] ✓）——
            // 不做这一步的话，用户传一半就断的那些会话会永远留在表里 ✓，
            // 连带一个半截的目标文件 ✓（而日志一个字都不说 ✗）。
            abortUploadsOf(this)
            if (clients.isEmpty()) broker.cancelAll()
        }
    }

    /**
     * 首条消息必须是 Hello 且 pin 正确，否则断开。
     *
     * 失败时先发错误帧再**显式正常关闭**（而不是抛异常让 Ktor 带着缓冲帧硬关），
     * 否则Client客户端可能先看到断开、拿不到 E_AUTH。
     */
    /** 首次生成时能拿到明文；之后为空（只存哈希）。给启动横幅用。 */
    fun permDisplay(): String = perm.display

    /** 给终端 stdin 循环用：它来判断"这一行是不是在回答配对询问"。 */
    fun pairingGate(): PairingGate = gate

    /** 起"文件形式批准"的轮询——给 nohup 起的、没有终端的服务器用。 */
    fun watchApprovalFile() = gate.watchApprovalFile(defaultHome())

    /** 换一个永久码，返回新的明文（给终端的按键用）。 */
    fun rotatePerm(): String = perm.rotate()

    /**
     * `/term` 与 `/screen` 的凭据校验。
     *
     * ⚠️ **必须带节流**，理由和 `/ws` 完全一样。
     *
     * 这两个通道一个直接给 shell、一个直接给桌面，而它们认的是**4 位临时码**
     * （10^4）。以前这里只有一句 `verify`：没有计数器、没有延迟、没有锁定，
     * 输错也不消耗那个码。于是网络上的任何人都能直接穷举——180 秒一轮、
     * 失败不记账，猜中即得Server服务端权限（审计确认为 critical）。
     *
     * 现在把 `/ws` 那套限流原样套过来：先问 allowed、失败记账、成功清零。
     */
    /**
     * @return **null = 没过** ✓；否则是"靠哪条过的" ✓ ——
     *   `true` = **靠连接码**（⇒ 要不要人工批准由 [ensureChannelApproved] 决定 ✓）、
     *   `false` = **靠设备令牌**（已配对过 ✓ ⇒ 不需要再问人 ✓）。
     *
     *   ⚠️⚠️ **必须把"靠哪条过的"带出去** ✗✓（2026-09-30 修 ✓）——
     *   原来调用方是这样算的 ✗：`usedPin = params["token"].orEmpty().isBlank()` ✓
     *   ⇒ 它判的是"Client客户端**带没带**令牌" ✗，**不是"令牌对不对"** ✓✓
     *   ⇒ 攻击者只要**猜中连接码** ＋ **顺手塞一个假令牌** ✗ ⇒ `usedPin=false` ✓
     *   ⇒ **`/term` 直接拿到 shell，全程没人点同意** ✗✓（`/screen` 同理 ✓）。
     *   ⚠️ 而 `/ws` 用的是**另一套判据**（`permNeedsApproval` ✓）⇒
     *   于是真机上出现过"**终端连上了、会话还在等人点同意**"✓ —— 两条通道各说各话 ✓。
     */
    private suspend fun DefaultWebSocketServerSession.checkChannelCredential(
        deviceId: String,
        token: String,
        candidatePin: String,
    ): Boolean? {
        val source = call.request.origin.remoteHost
        val (ok, waitMs) = throttle.allowed(source)
        if (!ok) {
            println("[daemon] 拒绝通道接入：来源 $source 被限流，还需 ${AuthThrottle.humanWait(waitMs)}")
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "throttled"))
            return false
        }
        // 永久码在这两个通道上仍然**不算数**——它必须先过 /ws 的人工点头。
        // ⚠️ **要把"靠哪条过的"留下来** ✗✓ —— 见本函数开头的注释 ✓
        val byToken = devices.verify(deviceId, token)
        val good = byToken || pin.verify(candidatePin)
        if (!good) {
            throttle.recordFailure(source)
            // ⚠️⚠️ **被拒也要说清楚** ✗✓（2026-09-26 加 ✓，⑦「失败路径要说清原因」✓）：
            // 原来这里**只有Client客户端知道** ✗ —— 它收到 `1008 credential mismatch` ✓，
            // 而Server服务端这边**一个字都不打** ✗✓。于是"手机连不上终端/屏幕"时，
            // 运维的人翻日志只会看到**一片安静** ✓，只能去猜是网络、端口、还是码 ✓
            //（实测：我这一轮就是靠**手动** grep 才确认它确实是被拒的 ✓）。
            // `/ws` 那条路一直有这行 ✓（`认证失败（码不对）：deviceId=… 来源=…` ✓）——
            // 这两条通道照同一口径补齐 ✓：**谁、从哪来、带没带令牌、拿什么码** ✓。
            println(
                "[daemon] 通道认证失败（码不对）：${channelLabelOf()} deviceId=${deviceId.ifBlank { "（空）" }} " +
                    "带令牌=${token.isNotBlank()} 拿码=${candidatePin.isNotBlank()} 来源=$source",
            )
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "credential mismatch"))
            return null
        }
        throttle.recordSuccess(source)
        // ⚠️ 返回的是【靠哪条过的】✗✓ —— 见上面那段注释 ✓
        return !byToken
    }

    /** 给上面那行日志用：这两条通道各自叫什么（拒绝时**说得清是哪一条** ✓）。 */
    private suspend fun DefaultWebSocketServerSession.channelLabelOf(): String =
        if (call.request.local.uri.startsWith("/term")) "/term" else "/screen"

    private suspend fun DefaultWebSocketServerSession.authenticate(): Boolean {
        // 认证用的设备标识，成功后记到 sessionDevices 供撤销时校验归属
        var authedDeviceId = ""
        val first = withTimeoutOrNull(10_000) {
            val frame = incoming.receive()
            frame as? Frame.Text ?: throw IllegalArgumentException("binary frame")
        } ?: throw IllegalArgumentException("auth timeout")

        when (val msg = decodeMessageOrNull(first.readText())) {
            is Hello -> {
                // ⚠️ **Client客户端给的文本先清洗一次，再让它流向任何地方。**
                //
                // clientName / deviceId 来自网络，会流到两处：设备档案（TSV 落盘）
                // 和**审批提示**（操作员按 y 的唯一依据）。ESC 等控制字符能让那行
                // 提示被重画或伪造，`\n`/`\t` 能伪造档案记录。两处都要干净，
                // 所以在这里统一过一遍，而不是在每个消费点各修各的。
                val safeName = devices.sanitizeClientText(msg.clientName)
                val safeDeviceId = devices.sanitizeClientText(msg.deviceId)
                authedDeviceId = safeDeviceId
                // 先看设备令牌：**已经配对过的手机重连时不用再输连接码**。
                //
                // 为什么这条是必要的：手机会因为网络抖动反复重连，每次都要求
                // 跑回电脑前看新码，那是没法用的。
                // 令牌是 32 字节随机（不可枚举），跟 4 位连接码不是一回事——
                // 拿短码当长期凭证才是不安全的做法。
                // 来源标识：优先用真实远端地址。
                val source = call.request.origin.remoteHost
                val (ok, waitMs) = throttle.allowed(source)
                if (!ok) {
                    sendJson(
                        Error(
                            "E_THROTTLED",
                            "尝试太频繁了，请等 ${AuthThrottle.humanWait(waitMs)} 后再试。" +
                                "（连续输错会越锁越久。忘了码就用临时码连，或去Server服务端终端换一个永久码。）",
                        ),
                    )
                    delay(150)
                    close(CloseReason(CloseReason.Codes.NORMAL, "throttled"))
                    return false
                }
                // 三条路，**从强到弱**：设备令牌 → 永久码 → 临时码。
                // 令牌最强（32 字节，不可枚举），永久码次之（要限速兜着），
                // 临时码最弱但自保（3 分钟 + 一次即废）。
                val byToken = devices.verify(safeDeviceId, msg.token)
                if (!byToken) {
                    // 没有令牌（或令牌已失效）→ 走连接码，首次配对走这条
                    val byPerm = perm.verify(msg.pin)
                    if (!byPerm && !pin.verify(msg.pin)) {
                        val lockMs = throttle.recordFailure(source)
                        val extra = if (lockMs > 0) {
                            "（已锁 ${AuthThrottle.humanWait(lockMs)}）"
                        } else {
                            ""
                        }
                        // ⚠️ 发完错误帧**要等一下再关**。
                        //
                        // 立刻 close 的话，Client客户端在读那一帧之前连接就断了，
                        // 于是它只看到"Server服务端提前关闭了连接"——**根本不知道是认证失败**
                        // （实测：App 弹的是 `Failed to parse HTTP response: the server
                        // prematurely closed the connection`，用户完全看不懂，
                        // 而真实原因是连接码过期了）。
                        //
                        // 150ms 够帧出去，也不会让人等出感觉。
                        // ⚠️ **这一行必须有**：这条分支原来**只发帧、不打印** ✗ ——
                        // 排障时"Server服务端什么都没说"会让人以为是自己网络的问题
                        //（实测：我上一轮就是这样误判的 ✗）。
                        // **不打印码本身**（那是凭据）；打印"哪台设备、有没有带令牌"就够定位了。
                        println(
                            "[daemon] 认证失败（码不对）：deviceId=" +
                                (safeDeviceId.ifBlank { "（空）" }) +
                                " 带令牌=" + (msg.token.isNotBlank()) +
                                " 来源=$source",
                        )
                        sendJson(
                            Error(
                                "E_AUTH",
                                "连接码不对或已失效（3 分钟过期、用过一次也作废）$extra",
                            ),
                        )
                        delay(150)
                        close(CloseReason(CloseReason.Codes.NORMAL, "pin mismatch"))
                        return false
                    }
                    // 令牌没通过、但码对 ⇒ 要审批。**把这件事打出来**：
                    // 现场「App 有一枚令牌、devices.tsv 也有一枚、却还弹审批」时，
                    // 没有这句就只能猜是 token 空、deviceId 变、还是文件没加载。
                    println(
                        "[daemon] 令牌未通过，改走连接码审批：deviceId=" +
                            (safeDeviceId.ifBlank { "（空）" }) +
                            " 带令牌=" + (msg.token.isNotBlank()) +
                            " 已授权设备数=${devices.all.size}",
                    )
                    // ⚠️ **拿对码不等于被信任。**
                    //
                    // 新设备还要**Server服务端点头**：提示出在Server服务端的终端上，
                    // 只有本人能回答。这样即使永久码被爆破，攻击者也只是
                    // 触发一次"某某想连接，允许吗？"——**没人点，什么都进不来**。
                    //
                    // 这就是蓝牙配对 / AirDrop 的做法：
                    // **码不是通行证，人点的那一下才是。**
                    //
                    // 走令牌那条路（byToken）**不经这里**——已经信任过的设备
                    // 重连还要人点，那就等于每次都得跑回电脑前，没法用。
                    // ⚠️ **空 deviceId 必须拒绝，不能当成"跳过审批"。**
                    //
                    // 这块以前整段包在 `if (safeDeviceId.isNotBlank())` 里，于是
                    // 攻击者只要发一个空 deviceId 加上有效连接码，就**完全绕过了上面
                    // 那句"人点的那一下才是"**——没有提示、没有令牌，直接拿到完整控制
                    // 通道（审计确认为 high：可到 tmux send-keys / new-window）。
                    //
                    // deviceId 是信任模型的主键：配对门和令牌都挂在它上面。没有它，
                    // 审批无处记录、令牌无处绑定，所以这不是可选字段，是**认证失败**。
                    if (safeDeviceId.isBlank()) {
                        sendJson(
                            Error(
                                "E_BAD_FRAME",
                                "缺少设备标识（deviceId），无法完成配对审批。请更新Client客户端后重试。",
                            ),
                        )
                        delay(150)
                        close(CloseReason(CloseReason.Codes.NORMAL, "missing deviceId"))
                        return false
                    }
                    // 非空 → 一路走审批 + 发令牌（下面的 run 只是保留原有作用域）
                    run {
                        val who = safeName.ifBlank { source }
                        // ⚠️ **按"能不能问到人"分两种** ✓✓（2026-09-25 改，用户要求 ✓：
                        // "当有设备连接时，应该**弹窗同意** ✓。**只有Server服务端是在终端启动**才是终端回复 y ✓。"）
                        // · 终端启动 → 还是那几行 + 按 y ✓（不变 ✓）
                        // · GUI 启动（app 起的服务没有终端 ✗）→ **弹框** ✓✓
                        //   以前这种情形只能"往 ~/.aircontrol/approve 写个文件" ✓，
                        //   对普通用户等于**没有路** ✗（我自己测试时都得 printf y ✓）。
                        // ⭐⭐ **永久码直接算"已同意"** ✓✓（2026-09-26 按用户策略改 ✓）：
                        // 用户原话：「**永久码就不要同意就直接连接** ✓，**一次性的就每次连接都要同意** ✓」。
                        // ⚠️ **代价说清楚** ✓：上面那段注释的用意是"码不是通行证、**人点的那一下才是**" ✓
                        //（防的是**永久码被爆破** ✗）—— 按新策略这条路**不再拦** ✓，剩下的防线是
                        // **限流** ✓（`AuthThrottle` ✓：同一来源连续试错会被拒并给出等待时间 ✓）。
                        // 一次性码仍然**每次都问** ✓（它本来就是"当面给的一次机会" ✓）。
                        val approved = if (!permNeedsApproval(pin.isOneTime, pin.code, permApprovedCode)) true
                        else {
                            // ⚠️⚠️ **先告诉手机"我在等你点同意"** ✓✓（2026-09-30 加 ✓，用户第 1 条 ✓）。
                            //
                            // 为什么必须**在阻塞之前**发 ✗✓：`requestApproval` 会一直阻塞到
                            // 有人点同意 / 超时 ✓（默认 60 秒 ✓）—— 那段时间里手机只看到"连接中…" ✓，
                            // 而它**其实该去电脑上点一下** ✓。用户的原话是
                            // 「正常应该是连接转圈并提示请去Server服务端点弹窗的同意」✓。
                            //
                            // ⚠️ **用当前会话直接发** ✓，**不能**用 `pushToClient` ✗ ——
                            // 这一刻配对还没完成 ✓，Client客户端还没进 `clients` ✓，广播发不到它 ✓。
                            // ⚠️⚠️ **发没发出去必须【有声】** ✗✓（2026-09-30 修 ✓）：
                            //   原来这里是 `runCatching { … }` ✗ ⇒ **失败被静默吞掉** ✓，
                            //   而我打的 `发出=$ok` 更糟 ✗ —— `sendJson` 返回的是 `Unit` ✓
                            //   ⇒ 那行日志**永远打印 `kotlin.Unit`** ✓，**什么都没说明** ✓✓
                            //   （我在真机排查时就被它误导过一轮 ✓）。
                            //   ⇒ 现在：**成功说成功、失败把原因打出来** ✓。
                            try {
                                sendJson(
                                    AwaitingApproval(
                                        hint = "请在 Server服务端电脑上点一下「同意连接」",
                                        deadlineMs = System.currentTimeMillis() + PairingGate.DEFAULT_TIMEOUT_MS,
                                    ),
                                )
                                println("[daemon] 已告知「$who」：正在等 Server服务端确认（已发出 ✓）")
                            } catch (e: Throwable) {
                                // 发不出去**不影响**本机弹窗那条路 ✓（人还是能点同意 ✓），但**必须留痕** ✗
                                println(
                                    "[daemon] ⚠️ 没能把「正在等确认」告诉「$who」：" +
                                        "${e::class.simpleName}: ${e.message}（本机弹窗那条路不受影响 ✓）",
                                )
                            }
                            // ⚠️ **键用 deviceId** ✓（跨通道一致 ✓）、显示名另传 ✓
                            gate.requestApproval(key = safeDeviceId, name = who) { name ->
                            if (PairingGate.hasTerminal()) {
                                println()
                                println("[daemon] ──────────────────────────────────────────────")
                                println("[daemon] 设备「$name」想连接（来自 $source）。")
                                println("[daemon] 如果就是你现在正在连的这台，按 y 回车允许；")
                                println("[daemon] 不认识它就按 n 回车拒绝（也可以不理，${PairingGate.DEFAULT_TIMEOUT_MS / 1000} 秒后自动拒绝）。")
                                println("[daemon] ──────────────────────────────────────────────")
                            } else {
                                PairingGate.askViaWindowOrFile(InstanceHome.path(), name, source)
                            }
                        }
                        }   // ★ 闭合上面那句 `else {`（⚠️ 结构性改动后**立刻数一次括号平衡** ✗✓ —— 这次就是漏了它，报错却跑到 305 行去了 ✓）
                        // ⚠️ **不管结果如何，把框关掉** ✓✓（用户实测："点了**不关闭** ✗"）——
                        // 超时也要关 ✓：不然手机每次重试都会在屏幕上多留一个框 ✗。
                        // ⚠️ 它必须在 `else { }` **块外** ✗✓ —— 块的值要留给 `gate.requestApproval` ✓
                        //（写成块内最后一句会让 `val approved = if (…) … else { … }` 报
                        //  "'if' must have both main and 'else' branches" ✓ 实测 ✓）。
                        // 永久码**真批准之后**才记住 ✓；拒绝/超时不能把「问过」冒充「批过」。
                        permApprovedCode = nextPermApprovedCode(
                            isOneTime = pin.isOneTime,
                            currentCode = pin.code,
                            approved = approved,
                            approvedCode = permApprovedCode,
                        )
                        if (approved != true) {
                            val why = if (approved == false) "已被拒绝" else "没人确认（超时）"
                            println("[daemon] 拒绝设备「$who」的接入：$why")
                            sendJson(
                                Error(
                                    "E_NOT_TRUSTED",
                                    "Server服务端没有确认这次连接（$why）。" +
                                        (
                                            if (PairingGate.hasTerminal()) {
                                                "需要有人在Server服务端那个终端窗口里按 y 同意。"
                                            } else {
                                                // ⚠️ 这句是**发给 Client客户端的** ✗✓（`Error` 会原样显示在 App 里 ✓）
                                                //   ⇒ **不许带 markdown 的 `**`** ✗ —— 它不会被渲染，会露出星号 ✓
                                                //   （同族问题见 `MacHostInput.queryForeground` 那段 ✓）。
                                                "需要在那台电脑弹出的确认框里点「是」同意。"
                                            }
                                            ),
                                ),
                            )
                            delay(150)
                            close(CloseReason(CloseReason.Codes.NORMAL, "not trusted"))
                            return false
                        }
                        // 批准了 → 发设备令牌，下次重连不用再走这一套。
                        // 同一台设备重复配对会换新令牌，旧的自然失效——
                        // 这正好也是"撤销并重新授权"的语义。
                        val token = devices.pairIfNew(safeDeviceId, safeName)
                        if (token != null) {
                            sendJson(Paired(deviceId = safeDeviceId, token = token))
                            println("[daemon] 已授权设备「${safeName}」（${safeDeviceId.take(8)}…）")
                        } else {
                            // 已有令牌：不再轮换。重复发 Paired 会让两条 WS 各存一枚，
                            // 重启后总有一枚对不上（现场就是“又要同意一次”）。
                            println("[daemon] 设备已有令牌，不重复轮换：${safeDeviceId.take(8)}…")
                        }
                    }
                }
                // 版本兼容：两边独立升级，现场必然出现错配。
                // 低于能接受的线就别硬撑——与其让用户对着一个行为诡异的 App 猜，
                // 不如连上就说清「该升级 App 了」。
                // 老版本 Client客户端不带 protocol（缺省 0）也走这条，所以**升级Server服务端不会
                // 把比自己还老的 App 悄悄打死**，而是给一句能看懂的话。
                if (msg.protocol < MIN_SUPPORTED_CLIENT_PROTOCOL) {
                    println(
                        "[daemon] 拒绝连接：Client客户端协议 ${msg.protocol}" +
                            "（${msg.version.ifBlank { "未知版本" }}）< 最低要求 $MIN_SUPPORTED_CLIENT_PROTOCOL",
                    )
                    sendJson(
                        Error(
                            "E_CLIENT_TOO_OLD",
                            "App 版本过旧（协议 ${msg.protocol}，本机要求至少 $MIN_SUPPORTED_CLIENT_PROTOCOL），请更新 App",
                        ),
                    )
                    close(CloseReason(CloseReason.Codes.NORMAL, "client too old"))
                    return false
                }
            }
            null -> {
                sendJson(Error("E_BAD_FRAME", "malformed hello"))
                close(CloseReason(CloseReason.Codes.NORMAL, "malformed hello"))
                return false
            }
            else -> throw IllegalArgumentException("expected hello, got ${msg::class.simpleName}")
        }
        // 认证成功 → **清零这个来源的失败计数**。
        //
        // 以前这里只记失败、从不记成功，计数于是**单调递增**：正常用户攒够 20 次
        //（跨越多次成功登录）就被锁 1 小时，之后每错一次立刻又锁上。
        // AuthThrottle 自己的契约（"成功一次就清零"，还有对应单测）在这里从未兑现。
        throttle.recordSuccess(call.request.origin.remoteHost)
        if (authedDeviceId.isNotBlank()) sessionDevices[this] = authedDeviceId
        // 走令牌来的 ✓（已信任过的设备 ✓）—— 记下种类，供"换码/切换"时按策略处理 ✓
        markAuthed(this, authedDeviceId, CredKind.TOKEN)
        // ⚠️ 认证成功 ⇒ 「连接设备」那页该多一台 ✓（和 clients 那两处同规矩：**必须成对** ✗）
        return true
    }

    /**
     * 接入层重估循环。切换智能体（同会话切 CLI）后能力会变，手机 UI 要跟着变——
     * 探测到变化就重推 [dev.aircontrol.daemon.protocol.Capabilities]。
     */
    private suspend fun WebSocketSession.watchLoop() {
        while (true) {
            delay(WATCH_INTERVAL_MS)
            if (refreshIntegration()) sendJson(integration.toCapabilities())
            if (sessionsChanged()) pushSessions()
            observeAgent()
        }
    }

    /**
     * 观测智能体起落（ADR-6 的进程观测）。pane 里跑的是 shell 就没有智能体；跑别的就有。
     * 由「有」变「无」即「跑完或异常退出」——**只报告事实，不判断成败**（那是智能体的事）。
     */
    private suspend fun WebSocketSession.observeAgent() {
        val command = runCatching { tmux.currentCommand() }.getOrNull() ?: return
        val running = command.lowercase() !in SHELL_COMMANDS
        // 第一次观测必须报——否则Client客户端一开始就不知道「现在有没有智能体」，
        // 只能等状态变化，切换智能体这类操作就无从判断起点。
        if (reportedAgentOnce && running == agentRunning && (!running || command == lastAgentCommand)) return
        reportedAgentOnce = true
        val wasRunning = agentRunning
        // ⚠️ **退出【时【要【报【的【是【"**刚【走的【那个 ✗"✗ ÷ 【不【是【"**现在【这个 ✗"✗**（2026-09-28 修 ✓ ÷ 见 §352 ✓）：
        //   `command` 是**此刻**窗格里的命令 ✓ —— 智能体退出后它就是 shell 名 ✗，
        //   于是通知里写成「「zsh」已结束」✗（**实测撞到 ✓** ÷ 而真正走的是 `amp` ✓）。
        //   `lastAgentCommand` 记的正是**上一个** ✓ ⇒ 退出时报它 ✓。
        val prevCommand = lastAgentCommand
        agentRunning = running
        lastAgentCommand = command
        if (wasRunning && !running) println("[daemon] 智能体已退出（原命令 '$prevCommand'）")
        if (!wasRunning && running) println("[daemon] 智能体已启动（'$command'）")
        sendJson(AgentState(running = running, command = if (running) command else prevCommand, atMs = System.currentTimeMillis()))
    }

    /**
     * 重估接入层。
     * @return 是否发生变化
     */

    // ---- 终端字节流通道（终端管道的正确底座，见 docs/terminal-pipe-design.md）----

    /**
     * `/term`：把 PTY 的原始字节流灌给Client客户端。
     *
     * 协议：
     * - Server服务端 → Client客户端：**二进制帧** = PTY 吐出的原始字节（含全部转义序列）
     * - Client客户端 → Server服务端：**二进制帧** = 按键字节（Client客户端翻译好的，daemon 不理解语义）
     * - Client客户端 → Server服务端：**文本帧** = 控制 JSON，目前只有 `{"type":"resize","cols":..,"rows":..}`
     *
     * 每个连接一条 [PtySession]。因为默认挂在同一个 tmux 会话上，
     * **重连 = 重新 attach，tmux 会自动重绘整屏**——这正是 protocol.md §4.3 的挂接语义。
     */
    /**
     * ⭐⭐ **`/term` 与 `/screen` 也要"Server服务端点头"** ✓✓（2026-09-26 加，用户实测逼出来的 ✓）。
     *
     * ## 为什么（用户原话 ✓）
     * 「扫码连接，**没点 PC 的同意连接的弹窗**，Client客户端就进终端页面 ✓。正常应该是**在连接中**，
     *   信息变为**等待Server服务端同意** ✓」。
     *
     * ## 原来为什么会这样 ✗
     * 这两个通道**故意**认**临时连接码** ✓（本文件上面那段注释写着理由："它本来就是
     * 一次性、当面给的 ✓，本身即等价于已确认" ✓）—— 可 `/ws` **仍然会弹窗要同意** ✗✓，
     * 于是**同一台设备**出现两种待遇 ✓：弹窗还在等人点 ✓，终端已经开了 ✓。
     * 用户看到的就是这个不一致 ✓，而且它还是个**口子** ✗：未点头的设备拿到了 shell 和画面 ✓。
     *
     * ## 现在的规矩 ✓
     * · **凭设备令牌**来的 ✓ → 令牌本身就是 `/ws` 点头之后才发的 ✓ → **不再打扰** ✓
     * · **凭连接码**来的 ✓ → **要有人在Server服务端点一次同意** ✓（和 `/ws` 同一道闸 ✓、同一套提示 ✓）
     *
     * @return `true` = 放行 ✓；`false` = **已经回过错误并关掉了** ✓，调用方直接 `return` ✓
     */
    private suspend fun DefaultWebSocketServerSession.ensureChannelApproved(
        deviceId: String,
        usedPin: Boolean,
    ): Boolean {
        if (!usedPin) return true
        // ⭐⭐ **永久码直接放行** ✓✓（2026-09-26 按用户策略改 ✓）：
        // 用户原话：「**永久码就不要同意就直接连接** ✓，**一次性的就每次连接都要同意** ✓」——
        // 永久码本身就是"我允许了" ✓（它不会过期 ✓、也不会自己变 ✓），再弹一次是多余的 ✓；
        // 而一次性码**每次都要问** ✓（它是"当面给的一次机会" ✓，用完/过期就没了 ✓）。
        if (!permNeedsApproval(pin.isOneTime, pin.code, permApprovedCode)) {
            // ⚠️ 2026-09-29 按用户新策略改 ✓：永久码**也要"每个码第一次连接"确认一次** ✓ ——
            // 只有**同一个码已经确认过**时才直接放行 ✓（以前是永久码一律放行 ✗）。
            // 但要记下它是什么种类 ✓，这样"更换连接码"时才能按策略断掉它 ✓
            markAuthed(this, null, CredKind.PERMANENT)
            // ⚠️ **每一条认证成功都要落盘** ✗✓（2026-10-03 补 ✓）
            //   第一版只挂在 TOKEN 那条上 ✗ —— 而真机走的是【别的路】✓ ⇒
            //   设备明明连上了、「连接设备」页却一个都不显示 ✓✓
            //   （正是那两处注释警告过的：「漏一处就长期偏一个，而界面上看不出是错的」✗）
            return true
        }
        val who = deviceId.ifBlank { "未知设备" }
        val approved = gate.requestApproval(who) { name ->
            if (PairingGate.hasTerminal()) {
                println()
                println("[daemon] ────────────────────────────────────────")
                println("[daemon] 设备「$name」想连接（来自 $who）。")
                println("[daemon] 如果就是你现在正在连的这台，按 y 回车允许；")
                println("[daemon] 不认识它就按 n 回车拒绝（也可以不理，${PairingGate.DEFAULT_TIMEOUT_MS / 1000} 秒后自动拒绝）。")
                println("[daemon] ────────────────────────────────────────")
                println()
            } else {
                PairingGate.askViaWindowOrFile(InstanceHome.path(), name, who)
            }
        }
        if (approved == true) markAuthed(this, null, CredKind.ONE_TIME)
        // ⚠️ **批准之后也要落盘** ✗✓（2026-10-03 补 ✓）：Android 真机走的就是这一条 ✓，
        //   第一版漏了它 ⇒ 设备连上了、「连接设备」页却是空的 ✓✓
        if (approved == true) {
        }
        // 永久码批准之后也要**记住这个码** ✓（同一个码第二次连接就不再问 ✓）
        if (approved == true && !pin.isOneTime) {
            markAuthed(this, null, CredKind.PERMANENT)
            // ⚠️ 种类换了 ⇒ **再落一次盘** ✗✓（上面那次可能还是 ONE_TIME ✓）
            permApprovedCode = pin.code
        }
        if (approved == true) {
            println("[daemon] 凭据登记：本会话记为 ONE_TIME（用一次性码 + 已同意）")
        }
        if (approved != true) {
            val why = if (approved == false) "已被拒绝" else "没人确认（超时）"
            println("[daemon] 拒绝设备「$who」接入 ${call.request.local.uri}：$why")
            runCatching {
                send(
                    Frame.Text(
                        // ⚠️ 同上 ✗✓：这条 JSON 的 `message` 会**原样显示在 App 里** ✓
                        //   ⇒ 不许带 `**` ✓。
                        """{"type":"error","code":"E_NOT_TRUSTED","message":"Server服务端没有确认这次连接（$why）。""" +
                            """需要在那台电脑弹出的确认框里点「是」同意。"}""",
                    ),
                )
            }
            delay(150)
            runCatching { close(CloseReason(CloseReason.Codes.NORMAL, "not trusted")) }
            return false
        }
        return true
    }

    /**
     * **当前挂着 PTY 的连接**（每个 `deviceId` 一条）。
     *
     * ⚠️⚠️ **为什么需要它**（2026-09-28 ✓，用户要求查泄露时钉死的 ✓）：
     * `/term` 的设计是「**每个连接一条 [PtySession]**」✓（见上面那段注释 ✓），
     * 而清理挂在 `finally` 上 ✓ —— **如果那条 WebSocket 在 daemon 看来还活着**
     *（**而Client客户端其实已经换了新连接** ✓，手机上「重启 app」就是这个形状 ✓），
     * **`finally` 就永远不会跑** ✗ ⇒ **PTY 泄漏** ✗✗。
     *
     * **实测证据**（不是推测 ✓）：`/tmp/macd1400.log` 里
     * `/term attach` = **259** ÷ `/term detach` = **257** ⇒ **差 2** ✓，
     * 而 `tmux list-clients` 里**正好**多出两个**没人要的** `new-session -A -s work-5` ✓
     *（同一个父进程、同一秒创建 ✓）。
     *
     * ⇒ ⭐ 所以：**新连接进来时，先把同一个设备上那条旧 PTY 关掉** ✓ ——
     * 和 `/screen` 那边（[ScreenStreamer] 的旧流）**同一个处理方式** ✓。
     */
    private val activeTermPtys = TakeoverRegistry<PtySession>()

    private suspend fun DefaultWebSocketServerSession.handleTerminal() {
        val params = call.request.queryParameters
        // 认证顺序与 /ws 一致：**先设备令牌，再连接码**。
        //
        // ⚠️ 这里必须支持令牌，否则在"连接码一次性"的设定下**终端根本连不上**：
        // `/ws` 认证时会**消费**掉那个连接码，接着 App 用同一个码去连 `/term`
        // 就被拒了——表现成"已连接但终端一片空白"（实测踩到，而且是盯着
        // 渲染出来的界面才发现的：代码全对，屏幕是空的）。
        // ⚠️ **永久码在 /term 和 /screen 上不算数**——必须凭设备令牌。
        //
        // 为什么：永久码在 `/ws` 上要经过**Server服务端点头**才发令牌；而这两个通道
        // 如果直接认永久码，就等于**绕过了那个"点头"** ✗ ——
        // 攻击者拿爆破来的永久码虽然进不了 `/ws`，却能从这里拿到终端字节流
        // 和屏幕画面（实测发现这个缺口）。
        //
        // 临时码仍然认：它本来就是"一次性、当面给"的，本身即等价于已确认。
        // ⚠️ 但认它**必须配限流**：4 位码只有 10^4 种，没有计数器就等于敞开让人猜。
        // 审计确认：这里以前没有节流，是整条链路最严重的一个缺口。
        // ⚠️ `usedPin` **必须**用它返回的那个值 ✗✓ —— 见 [checkChannelCredential] 的注释 ✓
        val usedPin = checkChannelCredential(
            deviceId = params["deviceId"].orEmpty(),
            token = params["token"].orEmpty(),
            candidatePin = params["pin"].orEmpty(),
        ) ?: return
        // ⭐ **用连接码来的，要有人在那台电脑上点一次同意** ✓✓（见 [ensureChannelApproved] ✓）
        if (!ensureChannelApproved(
                deviceId = params["deviceId"].orEmpty(),
                usedPin = usedPin,
            )
        ) {
            return
        }
        // 同一台设备算同一个 key（老版本 Client客户端没有 `deviceId` ⇒ 空串 ✓，那时全局只有一条 ✓）
        val termKey = params["deviceId"].orEmpty()
        val cols = params["cols"]?.toIntOrNull()?.coerceIn(20, 500) ?: PtySession.DEFAULT_COLS
        val rows = params["rows"]?.toIntOrNull()?.coerceIn(5, 200) ?: PtySession.DEFAULT_ROWS

        // tmux 不在时**不能直接崩**：`/term` 是**无损投屏**那条路——原始字节原样发给手机，
        // 渲染在Client客户端（见 docs/terminal-pipe-design.md）。换成裸登录 shell 就能用，
        // 代价只是没有断线保持（会话随 daemon 起落）。
        //
        // **Windows 上必然走这一支**：那边没有 tmux（实测 `where tmux` 找不到）。
        val pty = if (tmux.available) {
            PtySession(sessionName = tmux.current, initialCols = cols, initialRows = rows)
        } else {
            println("[daemon] /term：没有 tmux，降级为裸 shell（无断线保持）")
            PtySession(
                initialCols = cols,
                initialRows = rows,
                command = PtySession.bareShellCommand(),
            )
        }
        // ⚠️ **先把同一个设备上的旧 PTY 关掉** ✓（理由见 [activeTermPtys] 的注释 ✓）——
        // 不关的话它会**一直挂着**（**进程 ＋ PTY ＋ 内存 ✓**），而 `finally` 永远等不到 ✗。
        activeTermPtys.takeOver(termKey, pty)?.let { stale ->
            runCatching { stale.close() }
            println("[daemon] /term 关掉了上一条还挂着的 PTY（同一个设备重连 ✓）")
        }
        println("[daemon] /term attach（${cols}x$rows）")
        try {
            // PTY → Client客户端：原样搬运，不做任何解析
            val pump = launch {
                val chunk = ByteArray(8192)
                while (true) {
                    val n = runCatching { withContext(Dispatchers.IO) { pty.output.read(chunk) } }
                        .getOrDefault(-1)
                    if (n <= 0) break
                    TrafficMeter.addDown(n)
                    send(Frame.Binary(true, chunk.copyOf(n)))
                }
            }

            // Client客户端 → PTY：按键字节原样写；文本帧当控制指令
            for (frame in incoming) {
                // 上行计数：按键与控制指令都从这里过
                when (frame) {
                    is Frame.Binary -> {
                                                TrafficMeter.addUp(frame.data.size)
                        pty.write(frame.data)
                    }
                    is Frame.Text -> {
                        val text = frame.readText()
                        TrafficMeter.addUp(text.length)
                        handleTerminalControl(text, pty)
                    }
                    else -> Unit
                }
            }
            pump.cancel()
        } catch (_: ClosedReceiveChannelException) {
            // Client客户端正常断开
        } finally {
            // ⚠️ **两参 `remove(key, value)`** ✓：**只在自己还是"当前那条"时才摘** ✗✓ ——
            // 否则**旧连接的 `finally` 会把新连接刚登记的那条顶掉** ✓（竞态 ✓）。
            activeTermPtys.release(termKey, pty)
            runCatching { pty.close() }
            println("[daemon] /term detach")
        }
    }

    /** `/term` 的控制指令：目前只有 resize。 */

    // ---- 像素通道（远程桌面，ADR-10 / docs/remote-desktop-design.md）----

    /**
     * `/screen`：把编码后的画面推给Client客户端。
     *
     * 协议：
     * - Server服务端 → Client客户端：**二进制帧** = `[4B 头长度][头 JSON][各块载荷依次拼接]`
     * - Client客户端 → Server服务端：文本帧 = 控制 JSON（目前只有 `{"type":"keyframe"}`）
     * - Client客户端 → Server服务端：二进制帧 = 输入事件（Stage B 落地，当前只解析不注入）
     *
     * 两条要点：
     * 1. **无变化不发帧**——这是「无变化时链路流量不涨」的兑现点；
     * 2. **有Client客户端连着才采集**——没人看就不截屏，这也是知情即控制的一部分。
     */
    private suspend fun DefaultWebSocketServerSession.handleScreen() {
        val params = call.request.queryParameters
        // 认证顺序与 /ws 一致：**先设备令牌，再连接码**。
        //
        // ⚠️ 这里必须支持令牌，否则在"连接码一次性"的设定下**终端根本连不上**：
        // `/ws` 认证时会**消费**掉那个连接码，接着 App 用同一个码去连 `/term`
        // 就被拒了——表现成"已连接但终端一片空白"（实测踩到，而且是盯着
        // 渲染出来的界面才发现的：代码全对，屏幕是空的）。
        // ⚠️ **永久码在 /term 和 /screen 上不算数**——必须凭设备令牌。
        //
        // 为什么：永久码在 `/ws` 上要经过**Server服务端点头**才发令牌；而这两个通道
        // 如果直接认永久码，就等于**绕过了那个"点头"** ✗ ——
        // 攻击者拿爆破来的永久码虽然进不了 `/ws`，却能从这里拿到终端字节流
        // 和屏幕画面（实测发现这个缺口）。
        //
        // 临时码仍然认：它本来就是"一次性、当面给"的，本身即等价于已确认。
        // ⚠️ 同样必须限流：这个通道直接把Server服务端桌面推出去，更不能让人穷举 4 位码。
        // ⚠️ `usedPin` **必须**用它返回的那个值 ✗✓ —— 见 [checkChannelCredential] 的注释 ✓
        val usedPin = checkChannelCredential(
            deviceId = params["deviceId"].orEmpty(),
            token = params["token"].orEmpty(),
            candidatePin = params["pin"].orEmpty(),
        ) ?: return

        // ⭐ **同上：用连接码来的，要有人在那台电脑上点一次同意** ✓✓（见 [ensureChannelApproved] ✓）
        // 画面这条**尤其**要堵 ✓ —— 未点头就能看到那台电脑的桌面，比终端更容易被忽视 ✗。
        if (!ensureChannelApproved(
                deviceId = params["deviceId"].orEmpty(),
                usedPin = usedPin,
            )
        ) {
            return
        }
        val caps = params["caps"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        val maxWidth = params["maxWidth"]?.toIntOrNull()?.coerceIn(160, 4096) ?: DEFAULT_SCREEN_MAX_WIDTH
        val maxFps = (params["maxFps"]?.toIntOrNull() ?: ScreenStreamer.DEFAULT_MAX_FPS).coerceIn(1, 30)

        // 采集后端：原生优先、AWT 兜底；理由要能说清（ADR-8 的「结果可解释」）
        val selection = runCatching { Capturers.select(maxWidth) }.getOrElse { e ->
            println("[daemon] /screen 无可用采集后端：${e.message}")
            sendJson(Error("E_SCREENSHOT", e.message ?: "no capturer"))
            close(CloseReason(CloseReason.Codes.NORMAL, "no capturer"))
            return
        }

        // 编码协商：只在Client客户端声明且Server服务端已实现的交集里选（ADR-10 §4.3）
        // 画质档位（`q=low|normal|high`，缺省 normal —— 老版本 Client客户端行为不变 ✓）
        val qualityRaw = call.request.queryParameters["q"]
        val quality = ScreenQuality.of(qualityRaw)
        // 给用户看的那一档（心跳里带回去 ✓）：认不出的值按 normal ✓，与 ScreenQuality.of 同口径 ✓
        val qualityTag = when (qualityRaw?.trim()?.lowercase()) {
            "low", "l" -> "low"
            "high", "h" -> "high"
            else -> "normal"
        }
        val picked = FrameEncoders.select(caps, quality)
        if (picked == null) {
            val msg = "无共同编码：Client客户端=$caps Server服务端=${FrameEncoders.implementedIds()}"
            println("[daemon] /screen $msg")
            sendJson(Error("E_SCREEN_CODEC", msg))
            close(CloseReason(CloseReason.Codes.NORMAL, "no common encoding"))
            return
        }
        var statFrames = 0
        var statBytes = 0L
        var statStartMs = System.currentTimeMillis()
        val (encoder, codecReason) = picked
        val streamer = ScreenStreamer(selection.capturer, encoder)
        // 新连接 = 重新给一次机会 ✓✓（上次失败不该跟着这一次 —— 这正是"授权之后还一直提醒"那个事故的根 ✓）。
        captureState.reset()
        println(
            "[daemon] /screen attach ${streamer.width}x${streamer.height} @${maxFps}fps" +
                " 采集=${selection.reason}；编码=$codecReason" +
                "；画质=${"%.2f".format(quality)}（q=" +
                (call.request.queryParameters["q"] ?: "缺省") + "）",
        )

        // ⚠️ **把"这会儿前台是谁"打出来** ✓✓（2026-09-25 加，Windows 那次真机验证逼出来的 ✓）。
        //
        // 为什么值得单独一行 ✓：Windows 上实测过 `SendInput` **返回值是满的** ✓ 而事件**一条没落地** ✗
        //（候选：UIPI / 完整性级别 / 会话规则 ✓）—— 而"这个会话有没有可交互的前台桌面"
        // 以前**完全看不见** ✗。有了这行 ✓：以后"注入了却没反应"，第一眼就能分清
        // **环境**（前台=没有 ✓ = 锁屏/无桌面 ✓）还是**我们的代码** ✓。
        // 不支持的平台它返回空串 ✓ → 这行就不打 ✓（不冒充 ✓）。
        hostInput.foregroundInfo().takeIf { it.isNotEmpty() }?.let {
            println("[daemon] /screen $it")
        }

        // ⭐ **注入自检** ✓✓（2026-09-26 加）：同一个进程、同一条注入线程上，
        // 读光标 → 发一次移动 → 再读 ✓。判据是**系统给的事实** ✓，
        // 比"SendInput 返回值"硬得多 ✓（真机实测过：返回值是满的 ✓，光标一动没动 ✗）。
        hostInput.cursorSelfTest().takeIf { it.isNotEmpty() }?.let {
            println("[daemon] /screen $it")
        }

        // 输入注入的能力**必须在连上时就说清楚**。
        //
        // 屏幕视图最难受的状态是"看得见但点不动"——如果只是静默不响应，
        // 用户会以为功能坏了。所以一 attach 就把「能不能点、能不能打字、
        // 不能的话缺什么」推过去，让界面自己决定是置灰还是隐藏，
        // 并把原因显示出来（integration-strategy.md §4「能力必须可见」）。
        //
        // 坐标一律用**归一化 0..1**（相对Client客户端看到的那一帧）：
        // 采集缩过一次、Client客户端又缩过一次，传绝对像素必然错位，
        // 而归一化把两次缩放一起消掉（见 HostInput 的注释）。
        //
        // ⚠️ 这里用**临时 JSON 文本帧**，和 /screen 上现有的 `keyframe` 一样 ——
        //    屏幕通道的控制报文本来就没走 AirMessage（那是给 /ws 的）。
        //    加进去要动三份协议文件（daemon/client/app），而这些只在屏幕通道上用。
        sendScreenState()
        println(
            "[daemon] /screen 输入注入：click=${hostInput.click.available}" +
                " text=${hostInput.text.available}",
        )
        if (!hostInput.click.available) println("[daemon] /screen 点击不可用：${hostInput.click.reason}")

        try {
            val pump = launch {
                // 自适应节奏：**上限是Client客户端要的 maxFps**，实际帧率由发送耗时自己调 ✓
                //（见 ScreenPacing 的 KDoc：慢链路降档、快链路升回去、抖动不来回跳）
                val pacing = ScreenPacing(capFps = maxFps)
                val screenStartedAt = System.currentTimeMillis()
                ScreenSendDelay.announceIfActive()
                var interval = 1000L / maxFps
                var failures = 0
                // ⚠️⚠️ **"上次真发了东西的时刻"必须声明在循环【外面】** ✗✓（2026-09-30 ——
                // **我第一版就写在了里面** ✓，而它**编译得过、看着也对、就是什么都不做** ✗✓✓：
                // 每进一轮循环都被重新赋成"现在" ⇒ `now - lastSentAt` **恒为 0** ⇒
                // 下面那个"静止超过 KEEPALIVE_MS 就报活"的判据**永远不成立** ✓。
                // **抓到它的不是读代码，是实测** ✓：起了个真Client客户端数帧 ✓ —— 30 秒只来了 1 帧 ✗。
                // 教训：**"状态"类变量声明在循环里 = 每轮清零** ✓，这类错编译器一句话都不会说 ✓。
                var lastSentAt = System.currentTimeMillis()
                // ⚠️⚠️ **"上次画面真的变了"的时刻** ✗✓（2026-10-03 加 ✓✓ —— 实测驱动 ✓）
                // 为什么不能复用 [lastSentAt] ✗：它**每 3 秒被报活帧刷新** ✓ ⇒ 永远超不过 3 秒 ✗
                // ⇒ 拿它当"静止多久"用，判据【永远不成立】✓（正是本文件另一处记过的坑 ✓）。
                var lastChangedAt = System.currentTimeMillis()
                /**
                 * 距上次真发东西超过 [ScreenStreamer.KEEPALIVE_MS] 就发一个空帧报活 ✓。
                 *
                 * ⚠️ **采集失败那条路也要调它** ✗✓（2026-09-30 补）：那条路是
                 * `delay(interval); continue` ✓ —— 直接在循环中途跳走 ✓，
                 * 把"报活"整段**跳过**了 ✗。而采集一直失败时**恰恰最需要报活** ✓：
                 * Client客户端那边只看"帧来没来" ✓，帧一停它就当成掉线、开始重连 ✓，
                 * 而真正的原因（权限 / 采集挂了）是走**状态帧**告诉它的 ✓（见 `sendScreenState` ✓）——
                 * 两条路各说各的事 ✓，**别让看门狗抢了状态帧的活** ✓。
                 */
                suspend fun keepAliveIfIdle() {
                    if (System.currentTimeMillis() - lastSentAt < ScreenStreamer.KEEPALIVE_MS) return
                    val ka = streamer.keepAlive()
                    runCatching { send(Frame.Binary(true, ka)) }
                        .onFailure { println("[daemon] /screen 报活帧没发出去（多半是Client客户端走了）：$it") }
                    lastSentAt = System.currentTimeMillis()
                }
                try {
                    while (true) {
                        val started = System.currentTimeMillis()
                        // 采集是阻塞的原生调用，放 IO 线程，不占 Netty 的协程线程。
                        //
                        // ⚠️ **这里不能用 runCatching**：它会把 CancellationException 一并吞掉，
                        // 于是「连接关闭导致的正常取消」会被记成「采集失败」进日志
                        // （实测见过 JobCancellationException 混在采集失败里）。
                        // 取消必须透传，否则连结构化并发都破了。
                        // ⚠️⚠️ **上一帧还在飞就跳过这一拍** ✓✓（2026-09-25 加，有实测依据 ✓）：
                        // GDI 一帧约 400ms ✓，流却按 5fps 请求 ✓ → 请求在单线程队列里越堆越多 ✗ →
                        // 每拍都在等前面所有拍 ✗ → 20 秒后集体超时 ✓（实测失败 2.7 次/秒 ✓ 就是这个形状 ✓）。
                        // 实时画面不需要旧帧 ✓ —— 跳过 ✓，别排队 ✓。
                        if (!captureInFlight.compareAndSet(false, true)) {
                            delay(1000L / maxFps)
                            continue
                        }
                        var current: ByteArray? = null
                        try {
                            // ⚠️⚠️ **采集调用必须带超时** ✓✓（2026-09-25 加，有实测依据 ✓）：
                            // 真机撞到过 —— AWT 兜底那条在授权对不上的时候
                            // `Robot.createScreenCapture` **不报错、也不返回** ✗，采集循环就
                            // **永远停在那一帧上** ✓（表现是"没有画面、也没有任何错误" ✓，
                            // 比报错难查得多 ✓）。挂住**不算失败** ✗ → 于是"攒够几次就重建"那条路
                            // **根本触发不了** ✓。现在：**挂过头就当一次软失败** ✓，
                            // 于是重建接得上 ✓（旧线程可能还挂着 ✓ —— 见下面的 awtHung 记账 ✓）。
                            // ⚠️⚠️ **超时改成"任务级"的** ✓✓（2026-09-26 改，有实测铁证 ✓）：
                            // 原来这里是 `withTimeoutOrNull(20s) { withContext(captureDispatcher) { … } }` ✗ ——
                            // 实测：50 秒里 `next` 进 49 次、`GDI` 进 49 次、**出 49 次** ✓（78~557ms ✓ 全毫秒级完成 ✓），
                            // **可是**它照样报了一大堆"采集调用挂住了" ✗ → 说明它量的**不是任务** ✗：
                            // 协程超时**取消的是协程** ✓，而阻塞任务在别的线程上照跑 ✓；
                            // 反过来，任务早就干完、协程没被及时唤醒，也会被算成超时 ✗✓。
                            // 现在：提交到那条采集单线程 ✓，用 `Future.get(超时)` 等**任务本身** ✓ ——
                            // 真超时就 `cancel(true)` 放弃这一帧 ✓，并照旧记一次软失败 ✓（让"攒够几次就重建"能触发 ✓）。
                            val captureFuture = captureExecutor.submit(java.util.concurrent.Callable {
                                try {
                                    streamer.next()
                                } finally {
                                    // ⚠️⚠️ **标志必须由"干活的人"清** ✓✓（2026-09-26 补 ✓ —— 这条之前踩过一次 ✓，
                                    // 我这次改任务级超时时**又漏掉了它** ✗：症状是"**只采了一帧就再也不动了**" ✓ ——
                                    // 标志永远停在 true ✓ → 之后每一拍都走"在飞就跳过" ✓ → 一帧都没有 ✓）。
                                    captureInFlight.set(false)
                                }
                            })
                            try {
                                current = captureFuture.get(SCREEN_CAPTURE_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                            } catch (e: java.util.concurrent.TimeoutException) {
                                captureFuture.cancel(true)
                                if (streamer.backend == "awt-robot") awtHung = true
                                throw dev.aircontrol.daemon.screen.CaptureFailedException(
                                    8,
                                    "采集调用挂住了（超过 ${SCREEN_CAPTURE_TIMEOUT_MS / 1000} 秒没返回）" +
                                        " —— 当作一次失败 ✓（这类「不报错也不返回」最难查 ✓）",
                                )
                            } catch (e: java.util.concurrent.ExecutionException) {
                                throw (e.cause ?: e)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            // ⚠️ **超时（rc=5）是软的** ✓✓（2026-09-25 修）：采集流卡一下很常见 ✓，
                            // 以前一律计数 ✗ → 3 次就**掐掉整个连接** ✗ → 用户看到"画面出不来" ✓。
                            // 现在软的单独数 ✓（给它多点耐心 ✓），而且**一旦有帧就成了**（下面清零 ✓）。
                            val soft = (e as? dev.aircontrol.daemon.screen.CaptureFailedException)?.isSoftTimeout == true
                            if (soft) softFailures++ else failures++
                            // ⚠️ **软超时攒够了就换一个采集器** ✓✓（2026-09-25 加，有实测依据 ✓）：
                            // 实测过：采集流一旦卡住，**在同一个采集器上重试 54 次也不会自愈** ✗（一帧都没来 ✓）——
                            // 所以"继续等"只是拖时间 ✓。而 macOS 上**重建一次采集流**通常能缓过来 ✓ →
                            // 每攒够 SOFT_RECREATE_EVERY 次就重建 ✓（重建完清零 ✓，好让它**反复换新的** ✓，而不是死等一个 ✓）。
                            if (soft && softFailures % SOFT_RECREATE_EVERY == 0) {
                                val why = runCatching {
                                    streamer.recreateCapturer {
            dev.aircontrol.daemon.screen.Capturers.select(maxWidth, allowAwt = !awtHung)
        }
                                }
                                if (why.isSuccess) {
                                    println("[daemon] /screen 采集流卡住了 ${softFailures} 次 → **重建采集器** ✓：${why.getOrNull()}")
                                    softFailures = 0
                                } else {
                                    println("[daemon] /screen 重建采集器也没成：${why.exceptionOrNull()?.message}")
                                }
                                // ⚠️⚠️ **"重建采集器"治不了的那一种：授权与本二进制对不上** ✗✓（2026-09-30 补 ✓）
                                //
                                // 恢复阶梯原来只有"重建采集器"一级 ✓ —— 它治的是"采集流卡了一下"✓。
                                // **但另一种病它【永远治不好】** ✗：`CGPreflightScreenCaptureAccess()` 说"已授权"✓，
                                // 而系统**实际一帧都不给** ✗（rc=5 ✓）—— 因为 TCC 里那条授权记的是**旧二进制** ✓：
                                // app 是**临时签名** ✓，身份退化成 **cdhash** ⇒ **每重打一次就变** ✗✓
                                //（真机日志原话：`Failed to match existing code requirement` ✓）。
                                //
                                // ⚠️ **而现成的解药到不了这儿** ✗✓：`requestOrOpenScreenRecordingSettings()` 第一句是
                                // `if (granted == true) { …; return }` ✓ —— **恰恰在"说已授权、实际不给画面"时直接返回** ✗
                                // ⇒ **用户永远看不到那段"删掉再加一次"的提示** ✓。
                                //
                                // ⇒ 在这里补一次、**且只补一次** ✓（不重复弹框 ✓ ——
                                // 用户当年明确抱怨过"弹窗很多个，要点好几次"✗），并把**"重启不管用"**说破 ✗✓
                                //（上一版那句"先退出再启动一次"对这种情况是没用的 ✗：重启不改 cdhash ✓）。
                                if (softFailures == 0 &&
                                    dev.aircontrol.daemon.screen.ScreenCaptureKitCapturer.permissionGranted() == true &&
                                    !screenReaskedStaleGrant
                                ) {
                                    screenReaskedStaleGrant = true
                                    println("\n[daemon] ⚠️ 屏幕录制权限**显示是开着的** ✓，但一帧都采不到 ✗ —— 这多半是**授权记的是旧版本** ✓。")
                                    println("[daemon]   本仓 app 是临时签名 ⇒ 每次重新打包，系统眼里的身份就换了一个 ✓，旧记录**匹配不上新二进制** ✗。")
                                    println("[daemon]   ⇒ **重启Server服务端【不管用】** ✗（重启不会改身份 ✓）。要这样做 ✓：")
                                    println("[daemon]     系统设置 → 隐私与安全性 → 屏幕录制 → 把 AirControl 那条用「−」**删掉** ✓，再重新加一次")
                                    println("[daemon]     （或把那个开关来回拨一下 ✓）—— 这样系统会在**当前这个二进制**上现记一次 ✓。")
                                    println("[daemon]   （根治办法是**真实签名**✓：身份变成「团队 ＋ bundle id」⇒ 跨构建、跨重启都稳 ✓。）\n")
                                }
                            }
                            if (failures >= SCREEN_CAPTURE_FAILURE_LIMIT || softFailures >= SOFT_FAILURE_LIMIT) {
                                println("\n[daemon] /screen 收摊：硬失败 $failures 次、软超时 $softFailures 次（软超时上限 $SOFT_FAILURE_LIMIT ✓）→ 结束本连接：$e",
                                )
                                runCatching { sendJson(Error("E_SCREENSHOT", e.message ?: "capture failed")) }
                                break
                            }
                            println("[daemon] /screen 采集失败（第 $failures 次，继续）：$e")
                            // ⚠️ **第一次失败就告诉手机** ✓✓（2026-09-25 加）：原来只在**连续 3 次之后**才发一个
                            // E_SCREENSHOT ✗ —— 用户要**干等 15 秒** ✓，而且那之前手机界面上什么都没有 ✓
                            //（"看着像卡住了" ✗）。现在第一次失败就把原因推过去 ✓，界面能立刻给「去开权限」✓。
                            if (captureState.onFailure(e.message ?: "采集失败")) {
                                runCatching { sendScreenState() }
                            }
                            keepAliveIfIdle()
                            delay(interval)
                            continue
                        }
                        failures = 0
                        softFailures = 0
                        // current == null 表示这一帧没有变化——正常情况，什么都不发
                        if (current != null) {
                            TrafficMeter.addScreen(current.size)
                            // 每 [SCREEN_STATS_EVERY] 帧报一次**平均每帧字节数**。
                            //
                            // ⚠️ **报"每秒"而不是"每帧"**（第一版报每帧，实测被它骗了 ✗）：
                            // 每帧大小**跟帧率强相关** —— 1fps 的一帧装着"一整秒的变化量"，
                            // 5fps 的一帧只装 0.2 秒的 ✗。于是省流量档（640 宽 / 画质 0.40 / **1fps**）
                            // 测出来**每帧反而更大** ✗（5281 vs 1831 字节），看着像"省流量更费流量" ✗✗。
                            // 而"只发变化块"的传输里，唯一有意义的量就是**单位时间多少字节** ✓。
                            // 这条也是"改编码/改画质之后有没有变坏"的回归依据 ✓。
                            statFrames++
                            statBytes += current.size
                            if (statFrames >= SCREEN_STATS_EVERY) {
                                val secs = ((System.currentTimeMillis() - statStartMs) / 1000.0)
                                    .coerceAtLeast(0.001)
                                val perSec = (statBytes / secs).toLong()
                                println(
                                    "[daemon] /screen ${streamer.width}x${streamer.height}" +
                                        " @${maxFps}fps 画质${"%.2f".format(quality)}：" +
                                        "${statFrames} 帧 / ${"%.1f".format(secs)} 秒 = " +
                                        FileReader.humanSize(statBytes) +
                                        "，即 ${FileReader.humanSize(perSec)}/秒" +
                                        "（平均 ${statBytes / statFrames} 字节/帧）" +
                                        // 发一帧花多久 = 驱动自适应的那个数 ✓。
                                        // 报出来，"为什么降到 3fps"这种问题就不用猜 ✓。
                                        "；发包约 ${"%.1f".format(pacing.emaMsForLog)}ms ${pacing.fps}fps",
                                )
                                statFrames = 0
                                statBytes = 0L
                                statStartMs = System.currentTimeMillis()
                            }
                            // 测试钩子（默认关闭 ✓）：让"发送"故意慢下来，用来验证自适应真的会降档。
                            // ⚠️ **必须算在 `sendMs` 里** —— 自适应看的就是那个数 ✓。
                            // 第一版把 `delay` 写在 `sendStarted` **之前** ✗，于是钩子的慢
                            // 根本没进"发送耗时" ✗ → 策略一次都没降档 ✓（实测发现：钩子开着
                            // 400ms，帧率照样打满 5fps ✗）。这条注释就是那次踩坑留下的 ✓。
                            val extraDelay = ScreenSendDelay.delayAt(
                                System.currentTimeMillis() - screenStartedAt,
                            )
                            val sendStarted = System.currentTimeMillis()
                            if (extraDelay > 0) delay(extraDelay)
                            // **这一帧成了 → 之前的毛病一笔勾销** ✓✓（2026-09-25 修）：
                            // ① 状态从"出不来"变回"好"时，推一次给手机，界面上的提醒**自己消失** ✓；
                            // ② **失败计数也要清零** ✗ —— 它原来同样只加不减 ✓：偶发失败两次之后，即使画面一直正常 ✓，
                            //    再来一次偶发失败就会凑满 3 次而**断开连接** ✗（同一类 bug，同一个现场 ✓）。
                            failures = 0
                            if (captureState.onFrameOk()) runCatching { sendScreenState() }
                            send(Frame.Binary(true, current))
                            lastSentAt = System.currentTimeMillis()
                            // ★ 画面【真的变了】⇒ 记住它 ✓（静止降频靠它 ✓）
                            lastChangedAt = System.currentTimeMillis()
                            val sendMs = System.currentTimeMillis() - sendStarted
                            // 让心跳能读到当前状态 ✓（每帧更新一次，代价可忽略 ✓）
                            ScreenStats.update(pacing.fps, qualityTag, sendMs.toInt())
                            if (pacing.recordSend(sendMs)) {
                                // 调档了就说一句：不然用户只会看到"一会儿流畅一会儿卡" ✗
                                println("[daemon] /screen $pacing")
                                interval = 1000L / pacing.fps
                            }
                        }
                        // ⚠️⚠️ **画面没变化时，定期发一个空帧** ✓✓（2026-09-30 加 —— 见 [lastSentAt] 那段注释 ✓）。
                        // 判据用的是**同一个** lastSentAt ✓：真发过帧就顺延 ✓，所以
                        // "一直在动"的画面**根本不会**多发这些空帧 ✓（不会白费流量 ✓）。
                        if (current == null) keepAliveIfIdle()
                        // ⚠️⚠️ **静止降频** ✗✓（2026-10-03 加 ✓✓ —— 用户问"有连接怎么省电"✓）
                        // 实测（ScreenSmoke，1280x832 ✓）：每帧 **~100ms** ✗，而差分后载荷只有 1.4~4.5KB ✓
                        // ⇒ ★【代价在"抓那一帧"，不在编码】✓ ⇒ 5fps ≈ 半个核 ✗，而屏幕【不动】时也这样 ✓。
                        // 做法：连续 [IDLE_BACKOFF_AFTER_MS] 没变 ⇒ 间隔 ×[IDLE_BACKOFF_FACTOR] ✓
                        // ⚠️ 一变就回原速 ✓ ⇒ "有变化时不迟钝"这条体验不受影响 ✓
                        val idleMs = System.currentTimeMillis() - lastChangedAt
                        val effective = idleBackoffInterval(interval, idleMs)
                        delay((effective - (System.currentTimeMillis() - started)).coerceAtLeast(0))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // Client客户端断开时 send 会抛（ClosedSendChannelException 等）。
                    // 这是连接生命周期的正常竞态，不是错误——不能让它漏成未捕获异常，
                    // 那会污染同一 JVM 里后续用例（kotlinx-coroutines-test 的
                    // UncaughtExceptionsBeforeTest 就是这么来的）。
                    println("[daemon] /screen 推送结束：${e.message}")
                }
            }
            for (frame in incoming) {
                when (frame) {
                    is Frame.Text -> {
                        // 上行计数：屏幕视图的输入（点击/滑动/按键）也走这条路
                        val text = frame.readText()
                        TrafficMeter.addUp(text.length)
                        // ⭐ **Client客户端主动来要状态**（2026-09-26 加 ✓）：
                        // Server服务端在 attach 时会推一帧能力状态（见 `sendScreenState()` ✓），
                        // 但它可能【早于Client客户端读取循环就绪】⇒ 那一帧就丢了 ✗
                        //（实测：Server服务端 `推状态帧：click=true …` 打了 ✓，App 那边 `能力：click=…` 一条也没有 ✗）
                        // ⇒ 于是 App 的 `canClick` 恒为 false ⇒ 触摸被 `onTouchEvent` 第一道门吞掉 ✓。
                        // ⇒ Client客户端在开始读之后补发一条 `{"type":"state?"}` ⇒ 这里顺手再推一次 ✓，
                        //    彻底绕开时序（不必赌"推得够快"✓）。
                        if (text.contains("state?")) runCatching { sendScreenState() }
                        // ⚠️⚠️ **单帧处理失败不能带走整条通道** ✗✓（2026-09-26 加 ✓）：
                        // 这条循环里一抛异常，后面的输入帧就**全丢** ✓ ——
                        // 表症是"点一下还能用、之后点哪儿都没反应" ✗，而且**两边都不报错** ✓
                        //（Server服务端这边只是一个协程悄悄结束 ✓，手机那边 socket 还活着 ✓）。
                        // 真机排查时就是它把"滚动为什么没反应"变成了"什么都没反应" ✓。
                        runCatching { handleScreenControl(text, streamer) }
                            .onFailure {
                                println("[daemon] /screen 控制帧处理失败（通道继续，这一帧丢掉）：$it")
                            }
                    }
                    is Frame.Binary -> Unit // Stage B：输入注入
                    else -> Unit
                }
            }
            // 必须 join：cancel() 只是发出请求，协程可能正卡在采集或编码里。
            // 不等它停就 close()，会 dispose 掉它正在用的 JPEG writer，
            // 抛 "Attempting to use writer after dispose()"（真机日志里抓到过）。
            pump.cancelAndJoin()
        } catch (_: ClosedReceiveChannelException) {
            // Client客户端正常断开
        } finally {
            runCatching { streamer.close() }
            // 屏幕流结束 → 状态清掉 ✓（不然手机会一直显示"上次那个 3fps" ✗）
            ScreenStats.clear()
            println("[daemon] /screen detach")
        }
    }

    /**
     * `/screen` 的控制指令。
     *
     * 走的是**临时 JSON 文本帧**（和Client客户端发 `keyframe` 一样），不进 `AirMessage` ——
     * 这些只在屏幕通道上用，塞进协议要动三份文件。
     *
     * 坐标一律是**归一化 0..1**（相对Client客户端看到的那一帧）：采集缩过一次、
     * Client客户端又缩过一次，传绝对像素必然错位。
     */

    /**
     * 打开**能解决当前问题**的那一页系统设置。
     *
     * 为什么值得做：缺权限时用户要**自己找**到那个开关（系统设置 → 隐私与安全性 →
     * 辅助功能），很容易找不到就放弃了。既然Server服务端已经知道缺什么，
     * 就该把他直接送到那一页 —— 这正是"替用户把路铺好"。
     *
     * ⚠️ 页面地址**由 [HostInput] 给**，不在这里按 os.name 猜：
     * "该开哪个开关"是那项能力自己的知识，而且**没有能解决问题的页面时就不该开**
     * （否则我们会给用户弹出一个跟他问题无关的设置窗口 ✗）。
     */
    /**
     * 给**状态窗口**用的三个小入口 ✓（窗口是给"从访达启动、看不到终端"的用户 ✓，
     * 它要的东西和终端横幅是同一份 ✓，所以从 server 上开三个口子 ✓，不复制逻辑 ✗）。
     */
    fun inputCapabilities(): Pair<HostInput.Capability, HostInput.Capability> = hostInput.click to hostInput.text

    fun permissionSettingsUrl(): String? = hostInput.permissionSettings

    /**
     * 把"屏幕上能做什么"推给手机 ✓✓（原来只有输入那一半 ✓，2026-09-25 补上采集这一半）。
     *
     * 为什么要补 ✓：屏幕采集**缺权限**时，Server服务端以前只在**自己终端里**打印一行 ✓，
     * 手机那边**什么也看不到** ✗ —— 而输入那边早就有"说清缺什么 + 给一条去开权限的路" ✓。
     * 现在两边对称 ✓：`screen.available=false` + `reason`（人话 ✓）+ `openSettings`（那一页能不能解决 ✓）。
     */
    private suspend fun DefaultWebSocketServerSession.sendScreenState() {
        // ⚠️ **加这一行是为了分开两种可能**（2026-09-26 ✓）：
        // 现象：Client客户端 `logcat -s AirControl` 里【没有】`能力：click=…`（那行由
        // `AirScreenRenderView.handleControl` 无条件打 ✓）⇒ 于是 `canClick` 恒为 `false`
        // ⇒ `onTouchEvent` 第一道门 `if (!canClick) return false` 把每次触摸都吞掉 ✓
        // ⇒ 表现就是"点了没反应、日志一个字都没有"✗（正是 objective 里那条最高优先 ✓）。
        //
        // 但状态帧【有三个推送点】（attach / 之后再推 / 首帧成功时再推 ✓），
        // 按理应当反复送到 ⇒ 与"App 收不到"矛盾 ✗ ⇒ 只能靠这一行把三种可能分开：
        //   ① 压根没走到这里 ⇒ 本行不出现 ✓
        //   ② 走到了、`send()` 也调了 ⇒ 本行出现而 App 无日志 ⇒ 传输或 App 侧 ✓
        //   ③ 走到了、但发的是陈旧/异常内容 ⇒ 看这里的取值 ✓
        println(
            "[daemon] 推状态帧：click=${hostInput.click.available}" +
                " text=${hostInput.text.available} 固定码=${pin.isFixed}",
        )
        send(
            Frame.Text(
                screenStateFrame(
                    clickAvailable = hostInput.click.available,
                    clickReason = hostInput.click.reason,
                    clickOpenSettings = hostInput.permissionSettings != null,
                    textAvailable = hostInput.text.available,
                    textReason = hostInput.text.reason,
                    // ⭐ **把"键盘会去哪"一起推给手机** ✓✓（2026-09-26 加）：
                    // 用户看不到Server服务端的日志 ✓，而 `text`/`key` 的落点由宿主前台决定 ✗
                    //（实测见 `docs/testing.md` §27）⇒ 推过去，界面就不必猜 ✓。
                    // 拿不到（Wayland / 无图形会话 / 无权限）就是空串 ⇒ 界面不显示这一句 ✓。
                    foreground = hostInput.foregroundInfo(),
                    captureFailure = captureFailure,
                    // 只在**确认缺权限**时才让界面给那个按钮 ✓（2026-09-25 修）：
                    // 以前是"只要失败过、又是 macOS 就给" ✗ —— 而 rc=5 的间歇超时**权限是好的** ✓，
                    // 用户跑去系统设置只会看到"已经开好了" ✗✓（这就是他反馈的那个现象 ✓）。
                    // 直接问系统 ✓：null（问不出来）也算"不能确定" ✗ → 不给按钮 ✓，宁可少给别给错 ✓。
                    captureOpenSettings = dev.aircontrol.daemon.screen.ScreenCaptureKitCapturer.permissionGranted() == false,
                    // 顺带告诉Client客户端"本机是永久码还是临时码"。
                    codePermanent = pin.isFixed,
                ),
            ),
        )
    }

    /**
     * 采集的当前状态 ✓✓ —— **失败过要说，好了也要能自己好** ✓（2026-09-25 修，这是一次真事故）。
     *
     * ⚠️ **原来这里只是一个"只写不读回"的字段** ✗：失败时写上原因 ✓，**从此再也不清零** ✗✓ ——
     * 于是只要**失败过一次**（最常见：当时还没给「屏幕录制」权限 ✓），
     * 之后**每次连接**都会告诉手机"画面出不来" ✗，哪怕权限早给了、画面早就好了 ✓✓。
     * 用户看到的就是：**装过、授权过、系统设置里明明是开的，App 还在提醒去开权限** ✗ ——
     * 报的正是这个 ✓（"安装过开启过还是提醒" ✓）。
     *
     * 现在它有三条规矩 ✓：
     * · **新连接重新给一次机会** ✓（[CaptureState.reset]）
     * · **这一帧成了，之前的毛病就不算** ✓（[CaptureState.onFrameOk]，界面上的提醒会自己消失 ✓）
     * · 只有**状态真的变了**才推给手机 ✓（不刷屏 ✓）
     */
    private val captureState = CaptureState()

    /** 软超时（rc=5）的连续次数 ✓ —— 和硬失败分开数 ✓。有帧就成了（下面清零 ✓）。 */
    private var softFailures = 0

    /**
     * **AWT 兜底挂过没有** ✓✓（2026-09-25 加）。
     *
     * 真机实测 ✓：授权和进程对不上的时候，`Robot.createScreenCapture` 会**挂住** ✗
     *（不报错、不返回 ✓）。挂过一次就记住 ✓ —— 重建采集器时**跳过它** ✓：
     * 宁可老老实实报"原生不可用" ✓，也别再挂一次 ✓（每次重挂都会漏一个线程 ✓）。
     */
    private var awtHung = false

    /**
     * **"这一轮问过权限了吗"** ✓✓（2026-09-25 加）。
     *
     * 为什么要有它 ✓：app 每次连上都会发 `screen-permission` / `input-permission` 那两帧 ✓，
     * 而处理函数原来**无条件**去请求 ✗ → **每次启动都弹、弹好几个** ✗✓（用户实测反馈 ✓）。
     * 记在这儿 ✓ → 同一个进程里**最多问一次** ✓✓（重启Server服务端才会再问 ✓ —— 而"已经授权过"的情况
     * 在上面那道"先查"就返回了 ✓，根本走不到这儿 ✓✓）。
     */
    internal var screenPermissionAsked = false
    /**
     * **"显示已授权、实际采不到"那种情况下，那条"删掉再加一次"的提示只打一次** ✓（2026-09-30 加 ✓）。
     *
     * 为什么要单独一个开关 ✗✓：它和 [screenPermissionAsked] **不是同一件事** ✓ ——
     * 那个管的是"请系统弹授权框"✓（`granted != true` 时才走到 ✓），
     * 而这一条管的是 `granted == true` **却一帧都采不到** ✗（授权记的是旧二进制 ✓）。
     *
     * 为什么要"只一次"✓：采集会**每 5 秒失败一次、一直失败下去** ✓ ——
     * 不设这个开关的话，**那段七八行的提示会刷满整个日志** ✗，反而把别的线索埋掉 ✓。
     * 而用户当年明确抱怨过"弹窗很多个，要点好几次"✗ ⇒ **一次说清就够了** ✓。
     */
    private var screenReaskedStaleGrant = false
    /**
     * **这个永久码已经为它确认过一次了吗** ✓✓（2026-09-29 用户新策略 ✓：永久码也要"每个码第一次连接"确认 ✓）。
     *
     * 语义：换码（`refresh`/`switchTo` ✓）或重启 ⇒ 清空 ⇒ **下一次连接重新确认** ✓；
     * 同一个码的第二次连接 ⇒ 不再打扰 ✓。
     */
    @Volatile
    private var permApprovedCode: String? = null
    private var inputPermissionAsked = false
    private val captureFailure: String? get() = captureState.failure

    private val onMacOs: Boolean
        get() = System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true)


    fun openInputSettingsForUser() = openInputSettings()

    /**
     * 打开**屏幕录制**那一页 ✓（和 [openInputSettings] 对称 ✓，理由见那边的注释 ✓：
     * 必须 `/usr/bin/open` ✓，`Desktop.browse` 会"返回成功但什么都没发生" ✗）。
     */
    /**
     * **先请系统弹授权框，再兜底打开设置页** ✓✓（2026-09-25 改）。
     *
     * 为什么改 ✓：原来直接 `open` 设置页 ✗ —— 而 app 是**临时签名** ✓，TCC 里那条旧记录
     * **匹配不上新二进制** ✗✓（真机日志：`Failed to match existing code requirement` ✓）→
     * 用户看到"开关明明亮着" ✓、怎么拨都没用 ✓。**正解是让系统在"当前这个二进制"上现记一次** ✓✓：
     * 先调 `CGRequestScreenCaptureAccess()` ✓（系统自己弹框 ✓），用户点允许之后就匹配得上了 ✓。
     */


    internal fun openInputSettings() {
    // ⚠️⚠️ **先请系统弹框，再兜底打开设置页** ✓✓（2026-09-25 改，和屏幕录制那边对称 ✓）。
    // 为什么 ✓：app 是**临时签名** ✓ → TCC 里那条旧记录**匹配不上新二进制** ✗
    //（日志：`Failed to match existing code requirement … kTCCServiceAccessibility` ✓）→
    // 用户在系统设置里看到的是"**开关亮着**" ✗✓，我们却一直报"缺权限" ✗ —— 怎么拨都没用 ✓。
    // `AXIsProcessTrustedWithOptions({prompt: true})` 让**系统自己弹框** ✓ →
    // 用户点允许之后记的就是**当前这个二进制** ✓✓。
    // ⚠️⚠️ **同样：已授权就别再问** ✓✓（2026-09-25 改 ✓，理由同上面屏幕那条 ✓ ——
    // 用户原话："每次启动应用都要提示权限没有设置，但是打开对应地方 AirControl 又都是滑亮的" ✗✓）。
    val capsNow = runCatching { inputCapabilities() }.getOrNull()
    if (capsNow != null && capsNow.first.available && capsNow.second.available) {
        println("[daemon] /screen 辅助功能权限**已就位** ✓ —— 不再打扰你（已授权就不该再弹框 ✓）")
        return
    }
    if (inputPermissionAsked) {
        println(
            "[daemon] /screen 辅助功能权限还没给 ✓（**这一轮已经问过了，不再重复弹框** ✗）——" +
                "真要开：系统设置 → 隐私与安全性 → 辅助功能 → 勾上 AirControl ✓（给完重启Server服务端 ✓）。",
        )
        return
    }
    inputPermissionAsked = true
    val asked = runCatching { hostInput.promptAccessibility() }.getOrDefault(false)
    if (asked) {
        println("[daemon] /screen 辅助功能权限已就位 ✓（不用再打开设置页了 ✓）")
        return
    }
    println(
        "[daemon] /screen 已经**请系统弹了授权框** ✓（屏幕上会问一次「允许 AirControl 控制这台电脑」✓）——" +
            "点「允许」之后**重启Server服务端**即可 ✓。若那个框没出现／点了还是不行，" +
            "再去 系统设置 → 隐私与安全性 → 辅助功能 里，把 **AirControl 那条用「−」删掉再加一次** ✓" +
            "（多半是旧记录匹配不上新版本 ✓）。",
    )
        val url = hostInput.permissionSettings
        if (url == null) {
            println("[daemon] /screen 没有可打开的权限设置页 —— 这项能力不是靠开权限解决的")
            return
        }
        // ⚠️ **必须用 `/usr/bin/open`，不能用 `Desktop.browse`** —— 实测（2026-09-22，真机）：
        //
        // `Desktop.browse("x-apple.systempreferences:…")` **返回成功、屏幕上却什么都没发生** ✗
        // （`System Settings` 进程根本没起来）。也就是说：用户按了「去开权限」，
        // 手机这边日志写着"请用户去开权限"，**而他那台电脑上一点动静都没有** ✗ ——
        // 这正是这个项目最不该有的那种反馈（"点了没反应"，而且比静默更糟：
        // 它**看起来成功了**，用户会以为是自己找错了地方）。
        //
        // `/usr/bin/open` 走的是同一条深链，实测能把那一页拉起来 ✓（判据：`System Settings` 进程出现）。
        val opened = runCatching {
            ProcessBuilder("/usr/bin/open", url).start().waitFor() == 0
        }.getOrDefault(false)
        if (opened) {
            println("[daemon] /screen 请用户去开权限：$url")
            return
        }
        // ⚠️ **不再退回 `java.awt.Desktop`**（原来这里是兜底）：AWT 一初始化，
        // 这个 JVM 就在 macOS 上注册成前台 App（`MainKt`）✗ —— 后台Server服务端不该抢前台。
        // 打不开就说清楚、让用户手动去，也不去动 AWT。
        println("[daemon] 打不开设置页（`open` 没成功）：手动去 系统设置 → 隐私与安全性 → 辅助功能")
    }

    // ---- 会话清单（快照帧）----

    /** 本次拖拽已经收了多少段 move（只为日志用，见 handleScreenControl 的 down/move/up）。 */
    internal var dragSegments = 0

    /** 当前打开的 codex app-server 会话（与 [acp] 二选一，同一时刻只留一个）。 */
    internal var codex: CodexSession? = null

    /** 最近一张 codex 命令卡的 id —— 输出靠它就地更新到同一张卡上。 */
    internal var codexCommandId: String? = null

    /** 最近一次推给手机的 codex 状态帧 —— token 用量来了要基于它更新（不能整份重造）。 */
    internal var codexState: AcpState? = null

    /** 上一次推给Client客户端的清单签名，用于「变了才推」。 */
    @Volatile
    private var lastSessionsSignature = ""

    /**
     * 会话清单 = **还活着的 tmux 会话** + **档案里已经不在的**（可重开）。
     *
     * 「会话」指 tmux 会话，不是窗口——用户自己 `tmux new -s work-1` 建的也算。
     * 早先只列 `--session` 那一个里的窗口，用户机器上另外几个会话在 App 里
     * 根本不存在（实测踩到：work-1/2/3 全看不见）。
     *
     * 已经不在的那些**照旧列出来**、标 `running=false`：用户想的是
     * 「我上次那个活儿」，不是「现在还剩几个 tmux」。点它能按档案重开。
     */
    /**
     * 会话清单 = **还活着的 tmux 会话** + **档案里已经不在的**（可重开）。
     *
     * 「会话」指 tmux 会话，不是窗口——用户自己 `tmux new -s work-1` 建的也算。
     * 早先只列 `--session` 那一个里的窗口，用户机器上另外几个会话在 App 里
     * 根本不存在（实测踩到：work-1/2/3 全看不见）。
     *
     * 合并逻辑在 [mergeSessionList]（纯函数，有单元测试）。
     * 这里只负责取数据 + 顺手补档案。
     */

    /** 清单变化的判据：名字/命令/是否当前/是否还在，任一变就要重推。 */
    private fun sessionSignature(items: List<SessionInfo>): String =
        items.joinToString("|") { "${it.name}:${it.command}:${it.active}:${it.running}" }

    private suspend fun WebSocketSession.pushSessions() {
        val snapshot = sessionSnapshot()
        lastSessionsSignature = sessionSignature(snapshot.items)
        sendJson(snapshot)
    }

    private fun sessionsChanged(): Boolean =
        sessionSignature(sessionSnapshot().items) != lastSessionsSignature

    // ---- 切换智能体（overview.md 的「水源出问题靠切换智能体解决」）----

    /**
     * 按档案重开一个已经不在了的会话。
     *
     * 做三件事，缺一不可：
     * 1. 起在**原来那个目录**——不在原目录，CLI 读不到工程，等于开了个空壳；
     * 2. 起**原来那个 CLI**——上次用 Claude Code，这次不该给他开个 zsh；
     * 3. 告诉它「我要接着上次」，然后**让用户自己选**：
     *    Claude Code 是敲 `/resume`、Codex 是直接起 `resume` 子命令，
     *    两者都会弹 CLI 自己的选择器。
     *
     * **我们不记 session id，也不替用户选**——那要读 CLI 的私有存储格式（越界），
     * 而且用户未必想接着"最近那一次"。
     */
    private suspend fun WebSocketSession.reopenSession(name: String) {
        val rec = registry.find(name)
        if (rec == null) {
            sendJson(Error("E_SESSION_NOT_FOUND", "没有这个会话的档案：$name"))
            return
        }
        if (rec.command.isBlank()) {
            // 只知道名字、不知道跑什么——建出来也帮不上忙，说清楚比糊弄强
            sendJson(Error("E_NO_ARCHIVE", "「$name」的档案里没记跑的是什么，重开也接不上上次"))
            return
        }

        val spec = SessionRegistry.REOPEN_SPECS[SessionRegistry.executableOf(rec.command)]
        val full = (rec.command + " " + spec?.args?.joinToString(" ").orEmpty()).trim()
        val made = tmux.createSession(name, full, rec.cwd)
        if (made == null) {
            sendJson(Error("E_SESSION_CREATE", "重开失败（tmux 装了吗？）"))
            return
        }
        tmux.switchTo(made)

        // 斜杠命令要等 CLI 起完才能敲——敲早了会掉进 shell 里当命令执行。
        // 这个等待是**经验值**：CLI 启动一般 1~3 秒。敲不进去也不会坏事，
        // 用户手动敲一次 /resume 就行。
        spec?.slashCommand?.let { cmd ->
            launch {
                delay(CLI_SETTLE_MS)
                runCatching { tmux.typeLine(cmd) }
            }
        }
        pushSessions()
    }

    /**
     * 探测本机装了哪些 AI CLI。
     *
     * 只查可执行文件，不改任何配置——**管道不碰用户环境**（Neo-Goal 里
     * 「不破坏用户原有服务」的延伸）。
     */

    /**
     * 这个命令在这台机器上**起不起得来** ✓✓。
     *
     * ⚠️ **不能 shell out 到 `which`** ✗✓（2026-09-26 修 ✓）：**Windows 上没有 `which`** ✗ →
     * IO 异常被吞 → **智能体列表永远是空的** ✓（"打开一个智能体"在 Windows 上整个是死的 ✗，
     * 而日志里一个字都不说 ✓）。换成纯 Kotlin 的 [CommandLookup] ✓
     *（`PATH` + `PATHEXT`，绝对路径就地看 ✓ —— 每一条都能单测 ✓）。
     */

    /**
     * **打开**一个智能体：新建一个会话（tmux 窗口）跑这个 CLI，成功后 tmux 会切到它。
     *
     * 与旧版「切换智能体」的区别是根本性的——这里是**再开一个**，
     * 当前窗口里跑着的东西一点不碰，所以多个智能体可以同时活着。
     *
     * tmux 缺失时明确报 **E004**（协议里早就定义了这个码），而不是崩掉或静默失败。
     */
    // ── 安装与工具管理（Phase A）────────────────────────────────────────────
    //
    // 设计依据见 docs/setup-and-tools.md。三条不能破的：
    //   ① 配置全在 ~/.aircontrol/ai-auth/ 下，**不碰 CLI 的官方默认目录**
    //   ② 写 shell 配置时**只动自己那个标记块**（逻辑在 ShellConfig 里）
    //   ③ API Key 只进该 CLI 的配置文件——**不落日志、不回显**

    /** 家目录。和 devices.tsv 用的是同一个来源，保持一致。 */
    private fun userHome(): Path = Path.of(System.getProperty("user.home"))

    private suspend fun WebSocketSession.handleListTerminals() {
        val home = userHome()
        val items = ShellConfig.detectShells(home).map { sh ->
            TerminalInfo(
                id = sh.id,
                displayName = sh.displayName,
                configPath = ShellConfig.resolveConfigPath(home, sh)?.toString() ?: "",
            )
        }
        sendJson(Terminals(items))
    }

    private suspend fun WebSocketSession.handleListAiProfiles() {
        val home = userHome()
        val items = AiProfile.list(home).map { spec ->
            AiProfileInfo(
                name = spec.name,
                tool = spec.tool.segment,
                provider = spec.provider,
                model = spec.model,
                permission = spec.permission.segment,
                alias = AiProfile.aliasLine(home, spec),
            )
        }
        println("[daemon] -> AiProfiles ${items.size} 个：${items.joinToString { it.name }}")
        sendJson(AiProfiles(items))
    }




    private suspend fun WebSocketSession.openAgent(command: String, forceTerminal: Boolean = false) {
        // 记下"用户请求打开什么" —— L3 的判据用它，而不是用 pane 探测出来的东西
        lastRequestedAgentCommand = command
        if (command.isBlank()) return

        // 能力级降级：**能结构化就用结构化**（事件流 + 可点的审批 + 多媒体输入），
        // 不能就回落到终端 —— 两种都不减弱"任意 CLI 都能被手机指挥"这条承诺。
        // 用户显式要终端（`forceTerminal`）就照他的：有人就是想看 CLI 自己的 TUI。
        val spec = agentProvider.byCommand(command)
        if (!forceTerminal && spec != null && spec.hasStructured) {
            // 起会话要握手（initialize + session/new，各可到 60s），
            // **不能占着接收循环** —— 详情见 handleAcpPrompt 的注释，同一个道理。
            agentScope.launch {
                // 走哪条路是**Server服务端**的事（手机只知道"这个 CLI 支持结构化"）：
                // ACP 优先，其次是 codex app-server。
                runCatching {
                    if (spec.hasAcp) openAcpClient(spec) else openCodexClient(spec)
                }.onFailure { e ->
                    // 打开失败要**说出来**；静默的话界面上就是"点了没反应"
                    pushToClient(Error("E_OPEN_FAILED", "打开 ${spec.command} 失败：${e.message}"))
                }
            }
            return
        }

        println("[daemon] 打开 -> $command（终端）")
        val result = tmux.openWindow(command)
        when {
            result.ok -> {
                // 记档案：这个会话跑的是什么、在哪个目录。
                // 有它，会话哪天没了（重启机器）才谈得上"按原样重开"。
                // 同一会话里连开几个智能体时只留最后一个——**够了**：
                // 重开时我们只需要知道"该起哪个 CLI"。
                val (_, cwd) = tmux.describe(tmux.current)
                registry.remember(tmux.current, command, cwd)
                // ⚠️ **两个都要推**。
                //
                // 原来只推了 sessions，没推 agents——而 agents 里带着
                // `current`（现在跑的是哪个 CLI）。结果：手机上点「打开 Codex」，
                // Server服务端确实起了，但**"哪个在跑"这个状态永远不更新**，
                // 芯片一直显示旧的（真机实测发现）。
                pushSessions()
                sendJson(agentSnapshot())
            }
            result.tmuxMissing -> sendJson(
                Error("E004", "当前环境没有 tmux，无法新建会话：${result.message}"),
            )
            else -> sendJson(Error("E_OPEN_FAILED", "打开 $command 失败：${result.message}"))
        }
    }

    // ── 结构化（ACP）会话：转录视图那一条 ─────────────────────────────────────

    /**
     * 起一个结构化会话。
     *
     * 与终端路径的关键不同：**它不占 tmux**。ACP 是我们自己按协议的参数把 CLI
     * 当子进程起起来、走 stdio 讲话（见 [AcpClient]），所以没有 tmux 的机器
     * （实测 Windows 官方就不支持 tmux）也能用这条 —— 这正是它的价值之一。
     */
    /**
     * 起一个 **codex `app-server`** 会话（L2 的另一条路）。
     *
     * 与 ACP 那条的**相同点**（这是"通用核心"的价值所在）：
     * 不占 tmux、审批翻成**同一张卡**（[bridgeAcpApproval]）、事件走**同一个通道**
     * （`pushAcpEvent` / `pushAcpState`）—— 于是**Client客户端一行都不用改**。
     *
     * 不同点只有三处：启动参数、`thread/start` 那一下、以及事件字段的名字。
     */

    /**
     * codex 的通知 → **我们已有的** [AcpEvent]。
     *
     * 只翻界面真的会渲染的那几种（`ConsolePage` 认 `agent_message_chunk` /
     * `tool_call` / `tool_call_update`）。**别造新 kind**：界面不认的 kind
     * 会安静地什么都不显示，而Server服务端以为推过了 ✗。
     */

    /** 事件与日志：与 ACP 那条共用一个出口（Client客户端不需要知道底下是谁）。 */


    /** 给启动横幅用 ✓（[agentCwd] 是私有的 ✓，而"它在哪个目录干活"必须说得出来 ✓）。 */
    fun currentAgentCwdForLog(): String = agentCwd()

    /**
     * **重新探测一次多路复用器** ✓（2026-09-26 加 ✓）。
     *
     * 只在一处调：**自动装完之后** ✓ —— 装之前那次探测的结果已经不作数了 ✓，
     * 不刷新的话 `available` 会一直说"没有" ✓，刚装好的那份白装 ✗。
     *
     * ⚠️ 平时**不要**调 ✗：这条判定会被每 300ms 的推流循环问到 ✓，
     * 反复起进程去问 `tmux -V` 那是拿用户机器做拒绝服务 ✓（同 [TmuxSession.refreshAvailability] 的注释 ✓）。
     */

    /**
     * agent 的工作目录。
     *
     * 取当前 tmux 会话的目录（那通常就是用户在做的项目）；拿不到就用 `--cwd`；
     * 都没有就用家目录。
     * **不能默认用 daemon 自己的 cwd** —— 那会让 agent 在"我们的"目录里读写文件，
     * 而用户看到的是"它说改了，可我在项目里找不到"。
     *
     * ⚠️ **Windows 上没有 tmux** ✗✓（2026-09-26 实测 ✓）→ 那条路永远拿不到 ✓，
     * 于是**必须**让 `--cwd` 站在它前面 ✓（否则搜文件/传文件全落在家目录 ✓，
     * 用户打 `@` 看到的是一堆 `AppData\…` ✗）。
     */

    /**
     * ACP 的审批 → **已有**那张审批卡。
     *
     * 返回 `true`/`false`/`null` 与 `ApprovalBroker.awaitDecision` 完全一致；
     * `null`（没人决定 / 超时 / 没手机在线 / 断线）会被翻成 ACP 的 `cancelled`，
     * 交回 agent 自己的策略。**管道不替水源裁决。**
     */

    /**
     * 跑一轮。忙/未就绪都回**明确的人话**，不静默吞掉。
     *
     * ## ⚠️ 这件事**必须异步做**，否则死锁
     *
     * `send()` 一直挂到这一轮结束。而这一轮的结束**可能正需要我们先回答审批**
     * （agent 问「这条命令能跑吗」），那条 `ApprovalDecision` 走的**就是本接收循环**。
     * 在循环里 await 整轮 = 审批答复永远读不进来，双方对望到超时。
     *
     * 这个死锁是 `AcpWiringE2ETest` 抓出来的 —— 单元测试看不见它，
     * 因为单元测试直接调 `agent.send`，不经过 WS 接收循环。
     */
    /**
     * Claude 的**一次性**问答：跑完一轮，把回答与成本推进转录。
     *
     * 与 ACP 那条路的区别只有两点：① 一次一轮（没有会话进程）；
     * ② **只读** —— 没有工具审批通道（claude 的一次性模式本来就不问）。
     * 推给手机的事件形状**与 ACP 完全一致**，所以界面一行都不用改。
     */
    private suspend fun WebSocketSession.runClaudeOneShot(text: String) {
        println("[daemon] Claude 一次性问答：${text.take(40)}")
        pushAcpState(
            ClaudeOneShotSession.state(
                busy = true,
                summary = "只读：能问、能看回答与这一轮的成本；工具审批不在这条路上",
            ),
        )
        val started = System.currentTimeMillis()
        val outcome = withContext(Dispatchers.IO) {
            ClaudeOnce.run(text, executable = ClaudeOneShotSession.executable())
        }
        for (e in ClaudeOneShotSession.entries(outcome, System.currentTimeMillis())) pushAcpEvent(e)

        val r = outcome.result
        // 失败时不报成本：那一轮没产生费用，报 0 会被读成"这次免费"。
        val ok = r != null && !r.isError
        pushAcpState(
            ClaudeOneShotSession.state(
                busy = false,
                costUsd = r?.takeIf { ok }?.costUsd,
                inputTokens = r?.takeIf { ok }?.inputTokens,
                outputTokens = r?.takeIf { ok }?.outputTokens,
                summary = outcome.summary(),
            ),
        )
        sendJson(AcpTurnDone(if (ok) "end_turn" else "error"))
        println("[daemon] Claude 一次性问答结束：${outcome.summary()}（${System.currentTimeMillis() - started} ms）")
    }

    /**
     * 手机上的「改一下」：把内容写回那台机器上的一个**已存在的文本文件**。
     *
     * 规矩全在 [FileWriter] 里（不改不建、先备份、原子替换、二进制拒绝、大小上限）——
     * 这里只负责**把结果原样转达**：成功告诉它**备份在哪**（改错了能找回来），
     * 失败把原因说清 ✓。
     */
    private suspend fun WebSocketSession.handleFileWrite(path: String, text: String) {
        if (path.isBlank()) return
        val cwd = agentCwd()
        println("[daemon] 写回文件：\"$path\"（${text.length} 字符，cwd=$cwd）")
        when (val r = FileWriter.write(path, text, cwd)) {
            is FileWriter.Result.Ok -> {
                println("[daemon] 写回成功：${r.bytesWritten} 字节（备份 ${r.backupPath}）")
                sendJson(
                    FileWriteResult(
                        path = r.path,
                        bytesWritten = r.bytesWritten,
                        backupPath = r.backupPath,
                    ),
                )
            }
            is FileWriter.Result.Failure -> {
                println("[daemon] 写回失败：${r.reason}")
                sendJson(Error("E_FILE_WRITE", r.reason))
            }
        }
    }

    /**
     * 手机上的「下载」：把一个文件**分块**发到手机上。
     *
     * 三步的顺序是有讲究的：**先检查、再逐块发、最后一块带 eof** ——
     * 检查放在最前面，是为了"这个不行"能在**发出任何一块之前**告诉手机；
     * 否则手机上会留下一个**半截文件**，而用户以为拿到了 ✗。
     *
     * 分块也必须在：一条 WS 帧塞几 MB 会让**同一连接上的心跳、审批、屏幕帧全排队等它** ✗。
     */
    /**
     * 列目录（"这底下有什么"）。
     *
     * 为什么要有：面板上那个按钮叫「看文件」✓，但它只能**读一个文件** ✗ ——
     * 想"看看 build 里有什么"时没有任何办法 ✓。**"看"本来就该包含"列"** ✓。
     */
    private suspend fun WebSocketSession.handleFileList(path: String) {
        val cwd = agentCwd()
        val (dir, why) = dev.aircontrol.daemon.files.FileLister.resolveDir(path, cwd)
        if (dir == null) {
            println("[daemon] 列目录失败：$why（path=$path）")
            sendJson(Error("E_FILE_LIST", why))
            return
        }
        val r = dev.aircontrol.daemon.files.FileLister.list(dir)
        println("[daemon] 列目录：${dir.name.ifBlank { dir.path }} → ${r.entries.size} 项${if (r.truncated) "（还有更多）" else ""}")
        sendJson(
            FileListResult(
                path = path,
                entries = r.entries,
                truncated = r.truncated,
            ),
        )
    }

    /**
     * 上传会话：**按连接**存 ✓（同一条 WS 上的多次上传互不干扰 ✓）。
     *
     * ⚠️⚠️ **两处 2026-09-27 修掉的问题** ✗✓（原来是一个 `mutableMapOf<String, Session>` ✓）：
     *
     * ① **键只有 `path`，没有连接** ✗ —— 于是**两台手机同时在线**时，
     *    它们上传的 `path` 一样就**撞进同一个会话** ✓✓：A 传了一半的字节会被算进 B 的文件里 ✓
     *    （协议上"一次传一个文件"是**对单条连接**说的 ✓，不是对整台Server服务端说的 ✗）。
     *    现在键是 `(连接, path)` ✓ —— 正是 KDoc 里那句"按连接存"本来该有的意思 ✓。
     *
     * ② **连接断了不清** ✗ —— 用户传一个大文件、中途手机锁屏/切网/退到后台 ✓，
     *    那条连接没了 ✓，而**在途的会话永远留在表里** ✓（连带一个已经截断的半成品文件 ✓）。
     *    传几次就攒几个 ✓，而且没有任何一行日志说它还在 ✓ —— 详见 [abortUploadsOf] ✓。
     *
     * ⚠️ 用 `ConcurrentHashMap` 而不是原来的 `mutableMapOf` ✗✓：这张表被**多条连接的协程并发**
     * 碰（`handleFileUploadBegin` / `Chunk` / 连接收尾 ✓）✓ —— `mutableMapOf` 并发写会丢更新甚至死循环 ✓，
     * 而这类问题在测试里几乎撞不到 ✗、在用户那儿表现为"偶发传坏" ✓。
     */
    internal val uploadSessions =
        java.util.concurrent.ConcurrentHashMap<Pair<WebSocketSession, String>, dev.aircontrol.daemon.files.FileUploader.Session>()

    /**
     * 这条连接走的时候，把它**在途的上传**全部作废 ✓（2026-09-27 加 ✓）。
     *
     * 为什么要 `abort()` 而不只是从表里删掉 ✗：会话手里**已经有一个打开的输出流** ✓
     *（`Session.begin` 就截断创建了目标文件 ✓）—— 只删引用的话，那个流要等 GC 才关 ✓，
     * 而目标是**用户目录里一个半截的文件** ✓（看起来像"传完了"，其实是残废的 ✗）。
     * `abort()` 会关流 ✓，日志里也留一句 ✓（不闷着 ✗）。
     */

    private suspend fun WebSocketSession.handleFileUploadBegin(path: String, totalBytes: Long) {
        val cwd = agentCwd()
        val (target, why) = dev.aircontrol.daemon.files.FileUploader.resolveTarget(path, cwd)
        if (target == null) {
            println("[daemon] 上传被拒：$why（path=$path）")
            sendJson(Error("E_FILE_UPLOAD", why))
            return
        }
        val session = dev.aircontrol.daemon.files.FileUploader.Session(target)
        val bad = session.begin(totalBytes)
        if (bad != null) {
            println("[daemon] 上传被拒：$bad")
            sendJson(Error("E_FILE_UPLOAD", bad))
            return
        }
        uploadSessions[this to path] = session
        println("[daemon] 上传开始：${target.name}（${totalBytes} 字节）→ ${target.parent}")
    }

    private suspend fun WebSocketSession.handleFileUploadChunk(
        path: String,
        index: Int,
        dataBase64: String,
        eof: Boolean,
    ) {
        val key = this to path
        val session = uploadSessions[key]
        if (session == null) {
            // ⚠️ 没 begin 就来块 = 协议顺序错了 ✓ —— 明确报错，别悄悄丢弃 ✗
            sendJson(Error("E_FILE_UPLOAD", "没有对应的上传会话（要先 file_upload_begin）"))
            return
        }
        val bad = session.append(dataBase64)
        if (bad != null) {
            session.abort()
            uploadSessions.remove(key)
            println("[daemon] 上传失败：$bad")
            sendJson(Error("E_FILE_UPLOAD", bad))
            return
        }
        if (eof) {
            uploadSessions.remove(key)
            val r = session.finish()
            println(
                if (r.ok) "[daemon] 上传完成：${session.target.name}（${r.bytesWritten} 字节）"
                else "[daemon] 上传落盘失败：${r.reason}",
            )
            sendJson(
                FileUploadResult(
                    path = path,
                    ok = r.ok,
                    bytesWritten = r.bytesWritten,
                    reason = r.reason,
                    savedPath = if (r.ok) session.target.absolutePath else "",
                ),
            )
        }
    }

    private suspend fun WebSocketSession.handleFileDownload(path: String, fromChunk: Int = 0) {
        if (path.isBlank()) return
        val cwd = agentCwd()
        when (val d = FileReader.prepareDownload(path, cwd)) {
            is FileReader.Download.Failure -> {
                println("[daemon] 下载失败：${d.reason}")
                sendJson(Error("E_FILE_DOWNLOAD", d.reason))
            }
            is FileReader.Download.Ok -> {
                val chunks = FileReader.chunkCount(d.sizeBytes)
                // ── 断点续传 ✓ ────────────────────────────────────────────────
                // Server服务端本来就是按固定偏移读块 ✓（`readChunk(file, i)` ✓），
                // 所以"接着传"只差**从第几块开始** ✓。越界一律夹到合法范围 ✓
                //（宁可多发/少发，也不要因为一个坏数字把整次下载搞砸 ✗）。
                val start = when {
                    fromChunk <= 0 -> 0
                    fromChunk >= chunks -> chunks   // 已经传完了 → 只回一个 eof ✓
                    else -> fromChunk
                }
                if (start > 0) {
                    println("[daemon] 下载续传：${d.name} 从第 $start 块开始（共 $chunks 块）")
                } else {
                    println("[daemon] 下载：${d.name}（${FileReader.humanSize(d.sizeBytes)}，$chunks 块）")
                }
                if (chunks == 0) {
                    // 空文件：也要发一块（eof），否则手机上永远等不到"完成"
                    sendJson(
                        FileChunk(
                            path = path,
                            index = 0,
                            totalBytes = 0,
                            dataBase64 = "",
                            eof = true,
                        ),
                    )
                    return
                }
                for (i in start until chunks) {
                    val bytes = FileReader.readChunk(d.file, i)
                    sendJson(
                        FileChunk(
                            path = path,
                            // ⚠️ `index` 是**绝对块号** ✓（不是"这次发的第几块" ✓）——
                            // 手机侧要靠它把块摆到正确的位置 ✓，从 0 开始编号会让续传接错地方 ✗。
                            index = i,
                            totalBytes = d.sizeBytes,
                            dataBase64 = java.util.Base64.getEncoder().encodeToString(bytes),
                            eof = i == chunks - 1,
                        ),
                    )
                }
                println("[daemon] 下载发完：${d.name}（$chunks 块）")
            }
        }
    }

    /**
     * 手机上的「看文件」：读那台机器上的一个文本文件，把内容发过去。
     *
     * 边界都在 [FileReader] 里（大小上限 / 二进制回绝 / 目录与不存在的区分），
     * 这里只负责把结果**原样转达**：成功发 `FileContent`，失败发 `Error` ——
     * **绝不用一个空内容冒充"读到了"** ✗（那会让用户以为文件是空的）。
     */
    private suspend fun WebSocketSession.handleFileRead(path: String) {
        if (path.isBlank()) return
        val cwd = agentCwd()
        println("[daemon] 看文件：\"$path\"（cwd=$cwd）")
        when (val r = FileReader.read(path, cwd)) {
            is FileReader.Result.Ok -> {
                println("[daemon] 看文件：给了 ${r.text.length} 个字符（${FileReader.humanSize(r.sizeBytes)}）")
                sendJson(
                    FileContent(
                        path = path,
                        text = r.text,
                        sizeBytes = r.sizeBytes,
                        truncatedNote = r.truncatedNote,
                    ),
                )
            }
            is FileReader.Result.Failure -> {
                println("[daemon] 看文件失败：${r.reason}")
                sendJson(Error("E_FILE_READ", r.reason))
            }
        }
    }

    /**
     * 手机上的 `@` 补全：模糊找文件。
     *
     * 只有**结构化会话**能搜（现在就是 codex 的 `app-server` 自带索引）——
     * 搜不了时**明确回绝**，别回一个空列表：空列表的意思是"这台机器上没有"，
     * 而真相是"这条路现在不支持"，两件事混起来用户会去找一个根本不存在的问题 ✗。
     */
    private suspend fun WebSocketSession.handleFileSearch(query: String) {
        if (query.isBlank()) return
        val session = codex
        val root = agentCwd()
        println("[daemon] 文件搜索：\"$query\"（root=$root，codex=${session != null}）")
        // **两条路，codex 优先、Server服务端兜底** ✓：
        // · codex 会话 → 用它自带的索引（更快、它自己维护 ✓）；
        // · 其它会话（Claude / Gemini / …）→ 用Server服务端自己那份有界搜索 ✓
        //   —— "想引用一个文件"跟用哪个 AI **毫无关系** ✗，以前这里只回一句
        //   「文件搜索要 codex 会话」，等于这个功能对别的 CLI 是死的 ✗。
        val hits = if (session != null) {
            runCatching { session.fuzzyFileSearch(query, listOf(root)) }
                .onFailure { println("[daemon] 文件搜索失败（codex）：${it::class.simpleName}: ${it.message}") }
                .getOrDefault(emptyList())
                .filter { it.matchType == "file" }   // 目录先不给：插进输入框的应该是文件
                .map { it.path }
                .ifEmpty {
                    // codex 没给结果（索引还没建好之类 ✓）→ 兜底也走一遍 ✓
                    LocalFileSearch.search(java.io.File(root), query)
                }
        } else {
            LocalFileSearch.search(java.io.File(root), query)
        }.take(20)
        println("[daemon] 文件搜索命中 ${hits.size} 条")
        sendJson(
            FileSearchResult(
                query = query,
                paths = hits,
                names = hits.map { it.substringAfterLast('/') },
            ),
        )
    }

    private suspend fun WebSocketSession.handleAcpPrompt(
        text: String,
        images: List<dev.aircontrol.daemon.protocol.AcpImage> = emptyList(),
    ) {
        val agent = acp
        // codex 那条路：同一个入口（手机发的是同一条 Prompt）
        codex?.let { cx ->
            if (text.isBlank()) return
            println("[daemon] codex 发一轮：${text.take(40)}")
            agentScope.launch {
                runCatching { cx.send(text) }.onFailure { e ->
                    println("[daemon] codex 一轮失败：${e.message}")
                    pushToClient(Error("E_AGENT_FAILED", e.message ?: "这一轮失败了"))
                }
            }
            return
        }
        if (agent == null) {
            // Claude 没有 ACP，但它有**官方的一次性结构化输出**（L3）。
            // 于是手机上的转录视图对它也能用了：问一句、看回答、看这一轮花了多少。
            //
            // 判据是"当前打开的 CLI 是不是 claude"而不是"装了没装 claude" ——
            // 后者会让用户打开 qwen 时莫名其妙跑起 claude。
            // 判据用**用户请求打开的命令**，pane 探测只当兜底
            val requested = lastRequestedAgentCommand.ifBlank { lastAgentCommand }
            if (ClaudeOneShotSession.isClaude(requested) && ClaudeOneShotSession.available()) {
                runClaudeOneShot(text)
                return
            }
            sendJson(Error("E_NO_ACP", "还没有结构化会话 —— 先在智能体列表里打开一个标注了结构化的 CLI。"))
            return
        }
        // 只有文本也没图 = 空消息，直接丢（真 agent 收到空的会当成一次空提问）
        if (text.isBlank() && images.isEmpty()) return

        // ⚠️ **能力校验不能只在界面上做。**
        //
        // 界面按 `AcpState.promptImage` 决定给不给图片入口，但那是**界面层**的事：
        // 老版本 Client客户端、或者有人直接发协议帧，都能把图塞进来。
        // 而给一个不支持图片的 agent 发 image block，Client客户端要么拒（-32602）、
        // 要么按它自己的理解处理 —— 两种都是"用户以为发出去了，其实没有"。
        // 所以这里**明确回绝**，而不是默默把图丢掉。
        if (images.isNotEmpty() && !agent.state().promptImage) {
            sendJson(
                Error(
                    "E_NO_IMAGE",
                    "这个 CLI 没报图片输入能力（promptCapabilities.image），" +
                        "图片没发出去。可以只发文字，或者换一个支持图片的 CLI。",
                ),
            )
            return
        }
        println(
            "[daemon] ACP 发一轮：${text.take(40)}" +
                if (images.isEmpty()) "" else "（附 ${images.size} 张图）",
        )
        agentScope.launch {
            runCatching {
                val turn = agent.send(
                    text,
                    images.map { dev.aircontrol.daemon.agent.acp.AcpPromptImage(it.dataBase64, it.mimeType) },
                )
                println("[daemon] ACP 一轮结束：${turn.stopReason}")
                // stopReason 是**Client客户端说的**：refusal / max_tokens / cancelled / end_turn
                // 是不同的事，界面该给的反馈也不同
                pushToClient(AcpTurnDone(turn.stopReason))
            }.onFailure { e ->
                val (code, msg) = when (e) {
                    is AcpBusyException -> "E_ACP_BUSY" to (e.message ?: "上一轮还在跑")
                    is IllegalStateException -> "E_ACP_NOT_READY" to (e.message ?: "结构化会话还没准备好")
                    else -> "E_ACP_FAILED" to (e.message ?: "这一轮失败了")
                }
                println("[daemon] ACP 一轮失败：$code ${e::class.simpleName}: ${e.message}")
                pushToClient(Error(code, msg))
            }
        }
    }

    /**
     * 走 agent 自己的登录流程。
     *
     * `terminal` 型的**不在协议里** —— 规范要求Client客户端另起一个交互式进程
     * （我们这边就是开一个终端窗口），所以那种由界面引导到终端视图，
     * 不走这条消息。传进来会被 [dev.aircontrol.daemon.agent.acp.AcpSession] 拦掉。
     */
    private suspend fun WebSocketSession.handleAcpAuth(methodId: String) {
        val agent = acp
        if (agent == null) {
            sendJson(Error("E_NO_ACP", "还没有结构化会话。"))
            return
        }
        // 登录也是"可能很久、且可能要 agent 那边交互"的动作，同样不占接收循环
        agentScope.launch {
            runCatching { agent.authenticate(methodId) }.onFailure { e ->
                pushToClient(Error("E_ACP_AUTH", e.message ?: "登录失败"))
                return@launch
            }
            runCatching {
                // 登录成功后会话会被重开，状态与转录都要重推
                pushAcpState(agent.state())
                pushToClient(AcpHistory(agent.spec.command, agent.transcript().map { it.toWire() }))
            }
        }
    }



    /**
     * 关停时把孩子收掉。
     *
     * agent 是 daemon 的子进程；daemon 被 Ctrl-C / kill 掉时不收的话，
     * 那些 CLI 会**变成孤儿继续活着**（还占着它们的会话与配额），
     * 而用户以为已经关了。
     *
     * ⚠️⚠️ **`codex` 原来漏了** ✗✓（2026-09-27 修 ✓）：这个钩子由 [openCodexClient] **和**
     * ACP 那条路都调 ✓，但里面只 `acp?.close()` ✓ → 于是**开着 codex 会话时关掉Server服务端**，
     * 那个 `codex app-server` 会**继续活着** ✗ —— 正是本函数 KDoc 里写着要避免的那件事 ✓
     *（它还占着模型会话与配额 ✓，而用户以为已经关了 ✓）。
     *
     * 为什么不是"两条路各注册一个钩子" ✗：`agentHookInstalled` 只让**第一次**装 ✓，
     * 后装的那个会被直接 return 掉 ✓ —— 所以**必须在一个钩子里把两个都收干净** ✓。
     * 结构化会话同一时刻只留一个（见 [openCodexClient] 的注释 ✓），
     * 所以这里两个都 close 是安全的 ✓（另一个本来就是 null ✓）。
     */

    /** 输出推送循环：全量画面 diff（内容变化才发）。 */
    private suspend fun WebSocketSession.pushLoop() {
        // 没有 tmux 就没有「渲染后的可见区」——**屏幕权威在 tmux**，
        // 这条推流路径整个不成立（captureScreen 内部是 `check(exitCode == 0)`，
        // 不拦住的话每 300ms 抛一次，协程直接崩，而手机侧只是"再也不更新了"）。
        //
        // 明确报一次然后退出循环，别静默。
        //
        // ⚠️ **提示语 2026-09-26 改对** ✓✓：原来只说"请改用终端模式（/term）" ✗ ——
        // 那是**只有终端**的年代 ✓。现在这台机器上**桌面像素流是能用的** ✓
        //（`/screen` 走 Windows GDI ✓，真机验过：手机屏上就是整块桌面 ✓）——
        // 所以只提 /term 会把人**指错方向** ✗（想要"看画面"的人被劝去看终端 ✓）。
        // 两个入口都点出来，并说清各自给什么 ✓。
        if (!tmux.available) {
            sendJson(
                Error(
                    "E004",
                    "当前环境没有 tmux，文字版画面（`capture-pane` 那种）用不了。" +
                        "要看画面请用「屏幕」（/screen，像素流，不需要 tmux）；" +
                        "要操作命令行请用「终端」（/term）。原因：${tmux.tmuxMissingReason}",
                ),
            )
            return
        }
        var lastScreen = ""
        while (true) {
            val screen = tmux.captureScreen()
            if (screen != lastScreen) {
                lastScreen = screen
                sendJson(Output(data = screen))
            }
            // ⚠️⚠️ **节奏从 300ms 放到 1s** ✗✓（2026-09-26 改 ✓，被"吃算力/耗电"那份分析逼出来 ✓）：
            //
            // `captureScreen()` 是**真的起一个子进程** ✓（`tmux capture-pane -p -e` ✓）——
            // 在 macOS / Linux 上那是个廉价的 unix socket 调用 ✓，而 **Windows 上每次都要
            // 起一个 psmux Client客户端进程** ✓（实测 50~150ms ✓，还带一个 conhost ✓✓）。
            // 300ms 一期就是**每秒 3.3 个进程** ✗ —— 一开一整天，进程表和 CPU 都被它吃掉 ✓
            //（用户报的那次：几百个 powershell / conhost ✓）。
            //
            // 为什么 1 秒够用 ✓：这条是**文字版画面** ✓（等宽文字的全量快照 ✓），
            // 它本来就不是给"看动画"用的 ✓ —— 要流畅有 `/screen` 的像素流 ✓，
            // 要原样终端有 `/term` 的原始字节 ✓（那两条都不走这里 ✓）。
            // 真机实测：1 秒一帧对"看着命令行在动"完全够 ✓。
            delay(TEXT_SCREEN_INTERVAL_MS)
        }
    }

    /** 接收循环：prompt / screenshot / approval / ping。 */
    /**
     * @param deviceId **这条连接的设备 id** ✓（2026-10-03 加 ✓✓）。
     *
     * ⚠️ 为什么要当参数传 ✗✓：`call` 在 Ktor 里挂在 **PipelineContext** 上 ✓，
     * 而这个函数是 `WebSocketSession.` 的扩展 ✗ ⇒ **这里取不到 HTTP call** ✓
     *（实测编译报 "None of the following candidates is applicable because of a
     *  receiver type mismatch: val PipelineContext<*, ApplicationCall>.call" ✓）。
     * ⇒ 由调用方 [handleClient]（它是 `DefaultWebSocketServerSession.` 的扩展 ✓，
     *   那里**有** `call` ✓）取好、传进来 ✓。
     * 用途：建会话时记一句「这个会话是哪台设备建的」✓（[SessionOwners] ✓）。
     */
    private suspend fun WebSocketSession.incomingLoop(deviceId: String) {
        for (frame in incoming) {
            if (frame !is Frame.Text) continue
            val text = frame.readText()
            TrafficMeter.addUp(text.length)
            // 容错：坏帧 / 未知 type 记日志跳过，绝不中断整条事件流（protocol.md 第 1 节）
            val msg = decodeMessageOrNull(text)
            if (msg == null) {
                println("[daemon] dropping undecodable frame: ${text.take(80)}")
                continue
            }
            // Output 帧很频繁，只记非输出帧便于排障
            if (msg !is Output) println("[daemon] <- ${msg::class.simpleName}")
            when (msg) {
                is FileSearch -> handleFileSearch(msg.query)
                is FileRead -> handleFileRead(msg.path)
                is FileDownload -> handleFileDownload(msg.path, msg.fromChunk)
                is FileList -> handleFileList(msg.path)
                is FileUploadBegin -> handleFileUploadBegin(msg.path, msg.totalBytes)
                is FileUploadChunk -> handleFileUploadChunk(msg.path, msg.index, msg.dataBase64, msg.eof)
                is FileWrite -> handleFileWrite(msg.path, msg.text)
                is Prompt -> tmux.sendLine(msg.text)
                is ScreenshotReq -> handleScreenshot()
                // ── AHP 任务层（2026-10-29 加 ✓，见 docs/three-views-and-task-model.md §3）──
                // ⚠️ 只做"帧 → 服务层 → 回一帧快照" ✓，**不在这里写业务判断** ✗（那在 TaskRegistry ✓）。
                // ⚠️ 刷新**必须离开这条收帧循环**（2026-12-01 修 ✓）：
                // `runtimesFrame()` 会真的给 5 个运行时各起一次 `--version`（每个上限 3 秒 ✓），
                // 同步做就是**最长 15 秒**不收任何帧 —— 同一连接上的心跳、按键、审批、屏幕输入
                // 全部排队，界面上就是"点了没反应"（用户点过名的那类故障 ✓）。
                // 断开 IO：探测是 `waitFor` 阻塞 ✓，别占 CPU 池；
                // 串行化：连点两次别同时起 10 个进程 ✓（后到的这次探测结果本来也会覆盖前一次）。
                is HostRuntimesRefresh -> agentScope.launch(Dispatchers.IO) {
                    refreshLock.withLock { sendJson(hostTasks.runtimesFrame()) }
                }
                is TaskNew -> agentScope.launch(Dispatchers.IO) {
                    // 同一条理由：`newTask` 要先探这个运行时（起 `--version`，上限 3 秒 ✓）。
                    // 它和刷新共用同一道闸 —— 任何时刻**只有一轮探测**在跑 ✓。
                    val snapshot = try {
                        refreshLock.withLock { hostTasks.newTask(msg) }
                    } catch (e: IllegalArgumentException) {
                        sendJson(Error("E_TASK_INVALID", e.message ?: "任务参数无效"))
                        null
                    }
                    if (snapshot != null) sendJson(snapshot)
                }
                is TaskAttach -> {
                    sendJson(hostTasks.tasksFrame())
                    taskExecutions.attach(msg.taskId)
                }
                is TaskPrompt -> agentScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    runCatching {
                        taskExecutions.prompt(msg.taskId, msg.text, msg.images)
                    }.onFailure { e ->
                        val code = when (e) {
                            is AcpBusyException -> "E_TASK_BUSY"
                            is IllegalArgumentException -> "E_TASK_INVALID"
                            else -> "E_TASK_FAILED"
                        }
                        pushToClient(Error(code, e.message ?: "任务执行失败", msg.taskId))
                    }
                }
                is TaskCancel -> taskExecutions.cancel(msg.taskId)
                is TaskApprove -> {
                    if (!taskExecutions.approve(msg.taskId, msg.requestId, msg.allow, msg.optionId)) {
                        sendJson(Error("E_TASK_APPROVAL_STALE", "该审批已失效或已被处理", msg.taskId))
                    }
                }
                is ApprovalDecision -> {
                    if (!broker.decide(msg.id, msg.allow, msg.optionId)) {
                        sendJson(Error("E_APPROVAL_STALE", "该审批已失效或已被处理"))
                    }
                }
                is SwitchSession -> {
                    // 老版本 Client客户端只发 index，新Client客户端发 name。name 优先。
                    val target = msg.name.takeIf { it.isNotBlank() }
                        ?: sessionSnapshot().items.getOrNull(msg.index)?.name
                    if (target == null || !tmux.switchTo(target)) {
                        sendJson(Error("E_SESSION_NOT_FOUND", "找不到该会话：${msg.name.ifBlank { msg.index.toString() }}"))
                    }
                    // 换会话后整屏重绘，终端画面由字节流自己更新，这里只需更新清单
                    pushSessions()
                }
                is NewSession -> {
                    val made = tmux.createSession(msg.name.takeIf { it.isNotBlank() })
                    if (made == null) {
                        sendJson(Error("E_SESSION_CREATE", "建不了会话（tmux 装了吗？）"))
                    } else {
                        // ⚠️⚠️ **记一句「这个会话是哪台设备建的」** ✗✓（2026-10-03 加 ✓✓）
                        //
                        // 用户早就定了那条：「**一个连接设备，可以创建无数终端会话**」✓。
                        // 而现状：服务端只有一个 `TmuxSession` ✓（Main.kt:344 ✓），
                        // 谁建的**压根没记** ✗ ⇒ 「连接设备」页只能把所有会话平铺 ✓，
                        // 界面上那句实话就是「终端是【整台服务器】的，**还没按设备分** ✗」✓。
                        //
                        // ⚠️ **必须落文件** ✗✓：桌面窗口是**另一个 JVM** ✗ ——
                        //   存内存里它永远看不到 ✓（见 [SessionOwners] 的 KDoc ✓）。
                        // ⚠️ **尽力而为** ✓：写不进去也不该让"建会话"失败 ✗（那是用户的正事 ✓）。
                        runCatching { SessionOwners.remember(InstanceHome.path(), made, deviceId) }
                        // 新会话里第一件事通常是 cd 到工程再起 CLI，所以此刻
                        // 记下的目录是家目录——**不记**，免得"重开"时把它起在家目录。
                        // 等用户真在里面起了东西，watchLoop 里的 sessionsChanged 会补记。
                        pushSessions()
                    }
                }
                is ReopenSession -> reopenSession(msg.name)
                is RevokeDevice -> {
                    // 手工断开的语义：**主动交还长期通行证**。
                    // 下次连必须用Server服务端上的新连接码。
                    //
                    // ⚠️ **只能撤销自己那台**：这个动作的语义是"我不要这个通行证了"，
                    // 不是"替别人撤销"。不校验归属的话，任何已认证的连接都能指定
                    // 别人的 deviceId 把Client客户端踢下线（Client客户端还得重新配对）。
                    val mine = sessionDevices[this]
                    if (mine == null || mine != msg.deviceId) {
                        // 不是自己那条 → 拒绝，但**不断流**（坏请求不该拖垮整条连接）
                        sendJson(Error("E_NOT_OWNER", "只能撤销本机自己的授权。"))
                    } else {
                        val gone = devices.revoke(msg.deviceId)
                        if (gone) {
                            // 撤销 = 这台设备的授权没了；**同一个永久码也必须重新同意**。
                            // 不清的话 permApprovedCode 还等于当前码 ⇒ 下一次连接直接放行，
                            // “撤销后要重新确认”就是假话（真机实测：撤销后立刻又连上了）。
                            permApprovedCode = ""
                        }
                        println(
                            if (gone) "[daemon] 设备已撤销授权（${msg.deviceId.take(8)}…），下次连接需要重新同意（连接码可以不变）"
                            else "[daemon] 收到撤销请求，但该设备本来就没被授权",
                        )
                    }
                }
                is ForgetSession -> {
                    registry.forget(msg.name)
                    pushSessions()
                }
                is OpenAgent -> openAgent(msg.command, msg.forceTerminal)

                // ── 结构化（ACP）会话：转录视图那一条 ───────────────────────
                is AcpPrompt -> handleAcpPrompt(msg.text, msg.images)
                // ACP 一个会话同时只有一轮，所以不用带 id（见 AcpCancel 的注释）
                is AcpCancel -> {
                    acp?.cancelTurn()
                    codex?.let { agentScope.launch { runCatching { it.interrupt() } } }
                }
                is AcpAuth -> handleAcpAuth(msg.methodId)
                is Ping -> sendJson(
                    // 流量搭心跳的车：心跳本来就有，不用为统计再加一个定时器
                    Pong(
                        ts = msg.ts,
                        upBytes = TrafficMeter.upBytes,
                        downBytes = TrafficMeter.downBytes,
                        screenBytes = TrafficMeter.screenBytes,
                        // 屏幕流现在的状态（用户看得见的那行字 ✓）—— 自适应是Server服务端
                        // 自己做的决定，不做声用户只会觉得"怎么变卡了" ✗
                        screenFps = ScreenStats.snapshot().fps,
                        screenQuality = ScreenStats.snapshot().quality,
                        screenSendMs = ScreenStats.snapshot().sendMs,
                    ),
                )

                // ── 安装与工具管理（Phase A）────────────────────────────────
                // ⚠️ **只有读**。写档案（生成配置、改 .zshrc）**不在协议里**——
                // 那类操作权限太敏感，不该由远程设备触发（见 setup-and-tools.md §2.1）。
                // 落地写入由Server服务端本地界面完成，这里只把结果读给手机看。
                is ListTerminals -> handleListTerminals()
                is ListAiProfiles -> handleListAiProfiles()

                // ⚠️ **Client客户端要一份结构化会话的现状** ✓✓（2026-09-27 加 ✓）——
                // 起因：转录的状态**全在本进程内存里** ✓，而推送是纯推的 ✗
                // ⇒ Client客户端重连（切后台 / 重开 app / 断线回来 ✓）之后**没人推给它** ✗
                // ⇒ 转录是空的 ✓（实测 §107 ✓）。
                //
                // 这里**只回现状，不重建会话** ✗ —— 重建要 sessionId 落盘，
                // 是另一件事（§108 第二步 ✓）。会话还在就回真的 ✓，不在就回空的 ✓ ——
                // **回空的比不回重要** ✓：界面能据此说"这边没了" ✓，
                // 而不是停在一个和"正在恢复"长得一样的状态里 ✗✓。
                is AcpSync -> {
                    val live = acp
                    if (live == null) {
                        println("[daemon] <- AcpSync（这边没有会话，回空的 ✓）")
                        // ⚠️ `pushAcpState` 要的是 [AcpClientState]（非空 ✓），
                        // 而"没有会话"该发的是 **wire 层的空 [AcpState]** ✓ ——
                        // 它和"从来没有过会话"是同一个语义 ✓（界面本来就在那个状态 ✓），
                        // **而"回一个空的"比"什么都不回"重要** ✓：
                        // Client客户端能据此确定"那边真没有" ✓，而不是一直等 ✓。
                        pushToClient(AcpState(agent = "", label = ""))
                    } else {
                        println("[daemon] <- AcpSync（会话还在，回状态 + 转录 ✓）")
                        pushAcpState(live.state())
                        pushToClient(
                            AcpHistory(live.spec.command, live.transcript().map { it.toWire() }),
                        )
                    }
                }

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

    private suspend fun WebSocketSession.sendJson(message: AirMessage) {
        val text = encodeMessage(message)
        TrafficMeter.addDown(text.length)
        send(Frame.Text(text))
    }

    /**
     * 从路由协程推消息给**所有**在线手机；一台都没有返回 false。
     *
     * 审批这类消息必须**广播**：哪台手机在线就推给哪台，
     * 谁先点谁的决定算数（后到的会被 `E_APPROVAL_STALE` 挡住）。
     * 只推给"某一个"的话，用户拿着另一台手机就永远等不到。
     */

    // ---- 钩子桥（L2：Claude Code hooks） ----

    /**
     * Claude Code `PreToolUse` hook 的落点。
     *
     * 把批准请求递给手机并**阻塞**等待；拿到决定就回灌 hook 响应，
     * 超时/无Client客户端则返回 `{}`（没意见），由 Claude Code 自己的确认流程接管。
     */
    /** 供 main 打印启动时的接入层选择。 */
    fun initialIntegration(): IntegrationSelector.Selection =
        IntegrationSelector.select(requestedIntegration, tmux)

    /**
     * 钩子被调用是**最有说服力的探测**：调用方必然会讲 hooks 协议。
     * pane 名探测拿不准时（例如智能体是 node/bun 起的二进制），以这个为准。
     * 显式 `--integration` 优先级更高，不受此影响。
     */
    private suspend fun upgradeToHookedIfAuto() {
        if (requestedIntegration != "auto" || hookEvidence) return
        hookEvidence = true
        if (integration == AgentIntegration.CLAUDE_HOOKS) return
        integration = AgentIntegration.CLAUDE_HOOKS
        println("[daemon] 接入层切换为 ${AgentIntegration.CLAUDE_HOOKS.id}：收到钩子调用（自证）")
        pushToClient(integration.toCapabilities())
    }

    /**
     * 手机问「有新版本吗」。
     *
     * 返回 `{"version":"0.1.1","source":"gitee"}`；查不到就返回 `{"version":""}`——
     * **用空字符串而不是 HTTP 错误码**：手机侧只需要知道「这次没问到」，
     * 用 5xx 会让人以为Server服务端坏了。
     */
    /**
     * **本地控制：读/切连接码** ✓✓（2026-09-25 加，用户要求② ✓）。
     *
     * 给同机上的**Server服务端窗口**用 ✓ —— 窗口与服务是两个进程 ✓，只能走这个入口 ✓。
     *
     * ## 两道锁（缺一不可 ✓）
     *
     * ① **只认环回地址** ✓：Server服务端是**监听局域网**的 ✓（手机要连 ✓），少了这条，
     *    同网段任何人都能改你的连接码 ✗。
     * ② **本地令牌** ✓：启动时写一个 600 权限的文件（`local-token` ✓），只有**同一个用户**读得到 ✓。
     *    只靠地址挡不住本机别的用户 ✗。
     *
     * 参数走**查询串** ✓（`?action=switch&mode=perm` ✓）—— 比收 JSON 少一层出错的余地 ✓，
     * 而且 `curl` 就能试 ✓（排查时很值 ✓）。
     */
    /**
     * **把连接卡按当前选中的码重写一份** ✓✓（2026-09-25 加）。
     *
     * 窗口显示的就是这张卡 ✓（`ConnectCardFile` ✓）—— 换了码不重写 ✗，
     * 用户看到的就还是旧的 ✓，然后拿着旧码连不上 ✓，最后怀疑"这功能是坏的" ✗。
     */

    private suspend fun ApplicationCall.handleLocalCode() {
        // ⚠️ **两个来源都看** ✓（2026-09-25 实测踩到 ✓）：第一次只看了 `origin.remoteHost` ✗，
        // 结果**从 127.0.0.1 发来的请求也被挡了** ✗✓ —— 光看名字猜不出它到底返回什么 ✓，
        // 所以：① 两个 API 都取 ✓；② 认一组环回写法 ✓；③ **挡住时把看到的地址说出来** ✓
        //（报错要能诊断 ✓ —— 不然下次还是只能猜 ✓）。
        val candidates = listOf(
            runCatching { request.origin.remoteHost }.getOrDefault(""),
            runCatching { request.origin.remoteAddress }.getOrDefault(""),
            runCatching { request.local.remoteHost }.getOrDefault(""),
        ).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        val loopbackNames = setOf(
            "127.0.0.1", "::1", "0:0:0:0:0:0:0:1", "localhost", "localhost.localdomain",
        )
        val loopback = candidates.any { it in loopbackNames }
        if (!loopback) {
            respondText(
                """{"error":"这个入口只给本机用（看到的地址：${candidates.joinToString("/")}）"}""",
                ContentType.Application.Json,
                HttpStatusCode.Forbidden,
            )
            return
        }
        val given = request.headers["X-AirControl-Local"]
        if (given.isNullOrBlank() || given != localToken) {
            respondText(
                """{"error":"本地令牌不对 —— 去实例目录读 local-token 那个文件"}""",
                ContentType.Application.Json,
                HttpStatusCode.Forbidden,
            )
            return
        }
        val action = request.queryParameters["action"] ?: "status"
        val modeParam = request.queryParameters["mode"]
        when (action) {
            "switch" -> {
                // ⭐ **临时 ↔ 永久 切换**：**永久的不动** ✓、**一次性的断开** ✓（用户原话 ✓）
                // 注意：这里**不关 TOKEN** ✓ —— 已经信任过的设备（拿令牌的）不该因为码切换被踢 ✗。
                closeSessionsByCred(setOf(CredKind.ONE_TIME), "连接码在临时与永久之间切换了 ✓")
                val next = when (modeParam) {
                    "perm" -> CodeMode.PERM
                    "temp" -> CodeMode.TEMP
                    else -> {
                        respondText(
                            """{"error":"mode 只能是 temp 或 perm"}""",
                            ContentType.Application.Json,
                            HttpStatusCode.BadRequest,
                        )
                        return
                    }
                }
                connectCode.switchTo(next)
            }
            "refresh" -> {
                connectCode.refresh()
                // ⭐ **更换连接码 → 一次性和永久的连接都断开** ✓✓（用户原话 ✓）
                closeSessionsByCred(setOf(CredKind.TOKEN, CredKind.PERMANENT, CredKind.ONE_TIME), "连接码已更换 ✓")
            }
            "status" -> Unit
            else -> {
                respondText(
                    """{"error":"action 只能是 status / switch / refresh"}""",
                    ContentType.Application.Json,
                    HttpStatusCode.BadRequest,
                )
                return
            }
        }
        // 换了码就把卡片重写一份 ✓ —— 窗口读的就是那张卡 ✓（见 [refreshConnectCardForCurrentMode] ✓）。
        runCatching { refreshConnectCardForCurrentMode() }
        // ⚠️ **两个码都报** ✓✓（2026-09-25 改，用户要求"框内连接码要两个，一个临时一个永久" ✓）：
        // `tempCode` 总有 ✓；`permCode` **只在刚生成那一刻有** ✓（只存哈希 ✓，重启后找不回来 ✓）
        // → 没有就报 null ✓，界面**如实说"已设置"** ✓，绝不编 ✗。
        // ⚠️⚠️ **这一段必须能【说清自己为什么失败】** ✗✓（2026-09-30 修，实测踩到 ✓）
        //
        // ## 现场（实测 ✓，不是推的 ✓）
        //
        // `GET /local/code?action=status` 在**令牌正确**的前提下返回
        // **HTTP 500 ＋ `Content-Length: 0`** ✗ —— 而对照组是：令牌不对时**403 ＋ 一句人话** ✓
        // ⇒ **鉴权那关是过的** ✓，问题在这一段里 ✓。
        // 而**服务日志里【一个字都没有】** ✗✗ ⇒ 面板那边只能显示
        // 「和服务的连接超时了」✗ —— **既不是超时、也无从查起** ✓。
        //
        // 根因：这里把几个取值**直接拼进 JSON** ✓（`current` / `tempPlain` / `permPlain` / `hint()` ✓），
        // **任何一个抛异常都会被 Ktor 兜成"空体 500"** ✗ —— 连异常原文都留不下来 ✓。
        //
        // ⇒ 两件事一起做 ✓：
        //   ① `runCatching` 兜住 ✓，失败时**把异常写进日志** ✓（下次不用靠猜 ✓）；
        //   ② 回一个**有内容的 500** ✓，让面板能说出真正发生了什么 ✓，而不是笼统的"超时" ✗。
        //
        // ⚠️ 另外：**不能把码值当 JSON 字符串原样拼** ✗ —— 里面若含 `"` 或 `\`
        // 会拼出**非法 JSON** ✓（那不是 500，是"200 但解不开" ✓，同样难查 ✓）。
        // 这里用 `JsonPrimitive` 转义 ✓。
        val body = runCatching {
            buildString {
                append("{\"mode\":")
                append(JsonPrimitive(if (connectCode.mode == CodeMode.TEMP) "temp" else "perm"))
                append(",\"code\":").append(JsonPrimitive(connectCode.current))
                append(",\"tempCode\":").append(JsonPrimitive(connectCode.tempPlain))
                append(",\"permCode\":").append(
                    connectCode.permPlain?.let { JsonPrimitive(it).toString() } ?: "null",
                )
                append(",\"permSet\":").append(connectCode.permSet)
                append(",\"hint\":").append(JsonPrimitive(connectCode.hint()))
                append("}")
            }
        }
        body.onSuccess {
            respondText(it, ContentType.Application.Json, HttpStatusCode.OK)
        }.onFailure { e ->
            // ① 记下来 ✓（原来这里是【静默】的 ✗ —— 实测查这个 bug 时日志一片空白 ✓）
            System.err.println("[daemon] ❌ /local/code?action=status 失败：${e::class.simpleName}: ${e.message}")
            e.stackTrace.take(6).forEach { System.err.println("[daemon]     at $it") }
            // ② 回有内容的错 ✓（面板据此说人话 ✓）
            respondText(
                """{"error":"读连接码状态失败：${e::class.simpleName}"}""",
                ContentType.Application.Json,
                HttpStatusCode.InternalServerError,
            )
        }
    }

    private suspend fun ApplicationCall.handleUpdateProbe() {
        // ⚠️ **必须切到 IO 调度器**：ReleaseFeed.latest() 是阻塞的同步 HTTP，
        // 最坏情况（两个源 × 直连/代理 × 3 秒连接 + 3 秒读）能占住调用线程约 24 秒。
        // 这个端点**不需要认证**，所以谁都能用它在工作线程上排一堆阻塞请求 ——
        // 包括把 /hook/permission（本地 CLI 正阻塞等着的那个）一起拖住。
        // 本项目自己的约定就是这么做的（截图/采集那些地方都 withContext(IO)）。
        // 结果缓存：手机是**周期性轮询**这个端点的 ✓，而上游连不上时每次要 6.6 秒 ✗
        //（实测）。成功缓存 5 分钟、失败只缓存 30 秒（别把"刚恢复"挡住 ✗）。
        val found = withContext(Dispatchers.IO) {
            updateProbeCache.get(System.currentTimeMillis()) { ReleaseFeed.latest() }
        }
        val version = found?.version ?: ""
        val source = found?.source ?: ""
        // 有安装包才告诉手机「可以下」——没有的话指过去也是 404
        val apkReady = apkPath?.let { java.io.File(it).isFile } == true
        // ⚠️ 手拼 JSON 最容易漏收尾引号括号（这里就漏过一次，Client客户端直接解析失败）。
        // 所以拼完**自己先验一遍**——宁可当场炸，也别把一个坏 JSON 发给手机。
        val body = buildJsonObject {
            put("version", version)
            put("source", source)
            put("apkReady", apkReady)
            put("apk", "/aircontrol.apk")
            put("apkVersion", apkVersion())
        }.toString()
        runCatching { kotlinx.serialization.json.Json.parseToJsonElement(body) }.onFailure {
            println("[daemon] /update 拼出的 JSON 不合法，这是 bug：$body")
        }
        respondText(body, ContentType.Application.Json)
    }

    /**
     * **本机这个 APK 文件自己的版本**。
     *
     * 为什么手机需要知道这个：它会把Server服务端的 `/aircontrol.apk` 当成一个下载源
     * （局域网直连，通常比走外网快一个数量级）。但Server服务端上的文件**可能是旧的**——
     * 实测踩到：`/update` 报"最新 0.1.10"，而它手里那个文件其实是 0.1.9，
     * 用户下完装上才发现版本不对。
     *
     * 所以手机必须能核对：**文件版本 == 要下的版本**才用它，否则跳过。
     *
     * 从**文件名**里读（`aircontrol-app-android7+-0.1.13.apk` → `0.1.13`）——
     * 这正是产物命名要规范的原因。读不出来就返回空串，手机那边自然跳过它。
     */

    /**
     * 手机从这里下 APK。
     *
     * 没配 `--apk` 或文件不在，就明确 404 并说明原因——**不返回一个空文件**：
     * 空文件在手机上会表现成「下载成功但安装失败」，比直接 404 难查得多。
     */
    private suspend fun ApplicationCall.handleApkDownload() {
        val path = apkPath
        val file = path?.let { java.io.File(it) }
        if (file == null || !file.isFile) {
            respondText(
                "本机没有可分发的安装包。启动时加 --apk <APK 路径> 即可从这里分发。",
                ContentType.Text.Plain,
                HttpStatusCode.NotFound,
            )
            return
        }
        respondFile(file)
    }

    private suspend fun ApplicationCall.handleHookRequest() {
        // ⚠️ **先认证，再碰任何状态。**
        //
        // 顺序是关键：以前 upgradeToHookedIfAuto() 在**任何校验之前**就执行了，
        // 于是未认证的请求也能改接入层状态（而且 hookEvidence 一旦置真就永不回退）。
        //
        // 两道门：只有本机能读到的密钥（钩子脚本从 ~/.aircontrol/hook-token 取），
        // 以及来源必须是回环。合法调用方只有本机脚本，所以两者都成立才行。
        val presented = request.headers["X-AirControl-Hook-Token"]
        if (presented == null || !constantTimeEquals(presented, hookToken)) {
            // 不泄漏"是没带还是带错了"，一律拒绝且不改状态
            respondText(HOOK_DEFER, ContentType.Application.Json, HttpStatusCode.Unauthorized)
            return
        }
        val peer = request.origin.remoteHost
        if (peer != "127.0.0.1" && peer != "::1" && peer != "localhost") {
            respondText(HOOK_DEFER, ContentType.Application.Json, HttpStatusCode.Forbidden)
            return
        }

        val body = runCatching { receiveText() }.getOrDefault("")
        upgradeToHookedIfAuto()
        if (clients.isEmpty()) {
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
        respondText(hookResponse(decision?.allow), ContentType.Application.Json)
    }

    /** 从 Claude Code 的 hook 报文里取出「工具名 + 完整请求内容」（不截断）。 */

    /**
     * 回灌给 Claude Code 的 hook 响应。
     * `null`（超时/无Client客户端/断线）返回 `{}`——即「没意见」，不替 CLI 裁决。
     */
    private fun hookResponse(decision: Boolean?): String = when (decision) {
        true -> """{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"allow","permissionDecisionReason":"AirControl: 手机已批准"}}"""
        false -> """{"hookSpecificOutput":{"hookEventName":"PreToolUse","permissionDecision":"deny","permissionDecisionReason":"AirControl: 手机已拒绝"}}"""
        null -> HOOK_DEFER
    }

    /**
     * 打印「① 连接信息」那一节（永久码、安装包地址、连接卡、二维码）。
     *
     * 从 `main()` 里搬出来的（2026-10-05）。它只读自己的字段，所以参数只有三个。
     * ⚠️ 方法体是**原样**的（含注释），只做了整体缩进平移 4 格。
     */
    internal fun printConnectionInfo(apkPath: String?, session: String, pre: Preflight.Report) {
        // ── ① 连接信息（最要紧，放开头）────────────────────────────────────────
        section("连接信息")
        // 永久码：只在**首次生成**时能打印明文（之后只存哈希，读不回来）。
        // 所以这里必须提示用户"抄下来"——错过这次就只能换一个。
        if (permDisplay().isNotEmpty()) {
            println()
            println("[daemon] ══════════════════════════════════════════════════")
            println("[daemon] 永久连接码：${permDisplay()}")
            println("[daemon]   你自己的手机用这个，不用赶 3 分钟。")
            println("[daemon]   注意区分大小写，照着抄（手机输入法可能自作主张把首字母大写）。")
            println("[daemon]   它只存哈希、不存明文——错过这次就得换一个，请现在记下。")
            println("[daemon]   换一个：在Server服务端按 d 回车（旧的立刻作废）。")
        println("[daemon]   新设备首次连接要你在这里按 y 同意；")
        println("[daemon]   如果没有可交互的终端（nohup 起的），用：")
        // ⚠️ **必须打印真实路径** ✗✓（2026-09-24 实测）：轮询盯的是 `InstanceHome.path()`
                // （也就是 `--home` 那个目录 ✓），而这里原来写死成 `~/.aircontrol/approve` ✗ ——
                // 用 `--home` 起的时候那条提示**是错的** ✓，照着做的人会一直等不到批准 ✓。
                println("[daemon]       echo y > ${defaultHome().resolve("approve")}")
            println("[daemon] ══════════════════════════════════════════════════")
            println()
        }
        println(
            if (apkPath != null) "[daemon] 安装包分发：http://<本机地址>:$port/aircontrol.apk（来自 $apkPath）"
            else "[daemon] 未配置 --apk，手机无法从本机下载安装包（/update 仍可用）",
        )
        // 任何一次换码都重新打印——屏幕上那份必须始终是**当前有效**的
        // 换码时重打**整张卡**（终端那份 + 文件那份一起更新 ✓）——
        // 只打 pairing 那段的话，文件里的码会停在旧值 ✓，而窗口读的正是文件 ✗（实测这种"两边不一样"最难查 ✓）。
        pin.onRotate = { printConnectCard(port, it, this) }
        // ── 连接信息卡：地址 + 两种码，**一次打全** ──────────────────────────
        //
        // 为什么要有这一块：地址和码以前散在三处（自检里、二维码上方、
        // 永久码横幅里），用户要拼起来才能连。**启动时给一张能照抄的卡**，
        // 比让他到处找强。
        printConnectCard(port, pin, this)

        printPairing(port, pin, session, tls, wssPort)
        // 卡片给不出的动作（Client客户端装 Tailscale、公网放行端口…）✓ —— 也归"连接信息"这一节 ✓
        Preflight.printConnectionNotes(pre)
    }

    /**
     * 打印「② 本机状态」那一节（状态目录、工作目录、接入层、会话名、环境自检）。
     *
     * 从 `main()` 里搬出来的（2026-10-05）。它只读自己的字段，所以参数只有三个。
     * ⚠️ 方法体是**原样**的（含注释），只做了整体缩进平移 4 格。
     */
    internal fun printMachineStatus(session: String, requested: String, pre: Preflight.Report) {
        // ── ② 本机状态（这台机器现在具备什么、缺什么）──────────────────────────
        section("本机状态")
        // 状态目录先说出来：并排跑两个实例时，这是**一眼分清哪个是哪个**的唯一线索。
        println("[daemon]   状态目录：${InstanceHome.path()}")
        // 工作目录也说一次 ✓：手机上 `@` 搜索、看文件、传文件都以它为根 ✓ ——
        // "它到底在哪个目录里干活"必须是**看得见**的（Windows 上尤其：没有 tmux 时全靠它 ✓）。
        println("[daemon]   工作目录：${currentAgentCwdForLog()}（agent / 文件面板的根）")
        // 启动时先打印一次意图；真正的接入层要等会话建出来、探测到 pane 才能定
        val initial = initialIntegration()
        println("[daemon]   接入层：${initial.integration.id}（${initial.reason}）")
        println("[daemon]   会话：'$session'，钩子端点 POST /hook/permission，--integration=$requested")
        // 环境自检：**在用户撞墙之前把话说清楚**（会话管理缺不缺、防火墙要不要点 ✓）。
        // 非交互（AI/CI/nohup）时只报告、不提问——没人回答的话程序会卡住。
        Preflight.print(pre, interactive = Preflight.isInteractive())
    }
}
