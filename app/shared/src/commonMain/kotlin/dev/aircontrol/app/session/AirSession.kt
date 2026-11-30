package dev.aircontrol.app.session

import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

import dev.aircontrol.app.protocol.FileChunk
import dev.aircontrol.app.protocol.FileContent
import dev.aircontrol.app.protocol.FileWrite
import dev.aircontrol.app.protocol.FileWriteResult
import dev.aircontrol.app.protocol.FileDownload
import dev.aircontrol.app.protocol.FileUploadBegin
import dev.aircontrol.app.protocol.FileUploadChunk
import dev.aircontrol.app.protocol.FileListResult
import dev.aircontrol.app.protocol.FileUploadResult
import dev.aircontrol.app.protocol.FileRead
import dev.aircontrol.app.protocol.FileSearch
import dev.aircontrol.app.protocol.FileSearchResult
import dev.aircontrol.app.protocol.AirMessage
import dev.aircontrol.app.protocol.ApprovalDecision
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.AwaitingApproval
import dev.aircontrol.app.protocol.AgentState
import dev.aircontrol.app.protocol.AiProfiles
import dev.aircontrol.app.protocol.Agents
import dev.aircontrol.app.protocol.Capabilities
import dev.aircontrol.app.protocol.OpenAgent
import dev.aircontrol.app.protocol.AcpAuth
import dev.aircontrol.app.protocol.AcpCancel
import dev.aircontrol.app.protocol.AcpEvent
import dev.aircontrol.app.protocol.AcpHistory
import dev.aircontrol.app.protocol.AcpImage
import dev.aircontrol.app.protocol.AcpPrompt
import dev.aircontrol.app.protocol.AcpState
import dev.aircontrol.app.protocol.AcpSync
import dev.aircontrol.app.protocol.AcpTurnDone
import dev.aircontrol.app.protocol.Error as ProtocolError
import dev.aircontrol.app.protocol.Hello
import dev.aircontrol.app.protocol.ListAiProfiles
import dev.aircontrol.app.protocol.Ping
import dev.aircontrol.app.protocol.Pong
import dev.aircontrol.app.protocol.Paired
import dev.aircontrol.app.protocol.Prompt
import dev.aircontrol.app.protocol.Screenshot
import dev.aircontrol.app.protocol.ScreenshotReq
import dev.aircontrol.app.protocol.RevokeDevice
import dev.aircontrol.app.protocol.Sessions
import dev.aircontrol.app.protocol.ForgetSession
import dev.aircontrol.app.protocol.NewSession
import dev.aircontrol.app.protocol.ReopenSession
import dev.aircontrol.app.protocol.SwitchSession
import dev.aircontrol.app.protocol.decodeMessageOrNull
import dev.aircontrol.app.store.loadDeviceToken
import dev.aircontrol.app.protocol.encodeMessage
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * WebSocket 握手超时：**必须翻译成普通异常**，不能把 `TimeoutCancellationException`
 * 原样抛给 `supervise()`。
 *
 * 原因：`TimeoutCancellationException` 是 `CancellationException` 的子类，而
 * `supervise()` 里有一条 `catch (e: CancellationException) { throw e }`（真取消要往上抛）。
 * 不翻译的话，**一次握手超时会被当成"协程被取消"** ⇒ 整个重连循环直接退出
 * ⇒ 界面永远停在「重连中（第 N 次 · 已试 X 秒）」，即使 Server服务端重新起来也没人再试。
 *
 * 独立出来是为了能单测：真起一个永不完成的 block，断言抛的是 HandshakeTimeoutException。
 */
internal class HandshakeTimeoutException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal suspend fun <T> withHandshakeTimeout(ms: Long, block: suspend () -> T): T =
    try {
        withTimeout(ms) { block() }
    } catch (e: TimeoutCancellationException) {
        throw HandshakeTimeoutException("连接超时（${ms}ms 内没建立 WebSocket）", e)
    }

/** 会话状态；断线按 protocol.md 第 4 节自动重连，认证失败是永久错误。 */
enum class SessionState { CONNECTING, READY, RECONNECTING, CLOSED }

/**
 * Client客户端会话：WS 建连 + pin 握手 + 终端帧 / 截图 + 断线重连。
 *
 * 走 Ktor client（参考项目 DshSseModule 的做法：共享层用 Ktor，平台侧只换 engine）。
 *
 * 重连语义（protocol.md 第 4 节）：
 * - 每次建连 generation++，旧世代的读取循环不再写入状态；
 * - 断线后在途请求作废（E006 语义）；
 * - 重连后 daemon 重新推送当前画面，**不重发用户 Prompt**（挂接现有会话流）。
 *
 * 回调在调用方线程触发；切回 Kuikly 线程由 UI 层负责（setTimeout(pagerId, 0)）。
 */
@OptIn(ExperimentalAtomicApi::class)
class AirSession(
    private val clientName: String = "aircontrol-app",
    /** Server服务端证书指纹。非空则走 `wss://` 并**固定**这张证书（见 [airWebSocketClient]）。 */
    private val fp: String = "",
    private val reconnectBaseDelayMs: Long = 1_000L,
    private val reconnectMaxDelayMs: Long = 10_000L,
    private val maxReconnectAttempts: Int = Int.MAX_VALUE,
) : SessionHost {
    // 连接被硬切断时 Ktor 内部可能抛出清理异常；兜底记日志，不让它冒到全局崩掉 App
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e ->
            onError?.invoke("会话异常：${e.message ?: e::class.simpleName}")
        },
    )
    private var client: HttpClient? = null
    override var ws: DefaultClientWebSocketSession? = null

    var onState: ((SessionState, String) -> Unit)? = null
    var onOutput: ((String) -> Unit)? = null
    var onScreenshot: ((String) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    /**
     * 带**错误码**的那一路 ✓（`E_FILE_LIST` 这类要按码分辨的用它 ✓）。
     *
     * 面板上"列目录失败"必须能认出来 ✓ —— 只拿一句话的话，
     * 任何错误都会被塞进列表里 ✗（比如一次无关的截图失败 ✓）。
     */
    override var onProtocolError: ((String, String) -> Unit)? = null
    override var onTaskError: ((String, String) -> Unit)? = null

    /** 本机智能体的接入能力；连上后由 daemon 推送，UI 据此决定显示哪些入口（ADR-8）。 */
    override var onCapabilities: ((Capabilities) -> Unit)? = null

    /** 有一个待人工决定的批准请求（daemon 侧阻塞中）。 */
    override var onApprovalRequest: ((ApprovalRequest) -> Unit)? = null
    /** ⚠️ **"Server服务端在等你点同意"** ✓（配对【之前】就会到 ✓，用户第 1 条 ✓）。 */
    override var onAwaitingApproval: ((AwaitingApproval) -> Unit)? = null

    /** 智能体起落（跑起来了 / 退出了）。退出即「跑完或异常」——只报事实。 */
    override var onAgentState: ((AgentState) -> Unit)? = null

    /** 会话清单（快照帧，整体覆盖）。 */
    override var onSessions: ((Sessions) -> Unit)? = null

    /** 本机可用的智能体清单（快照帧）。 */
    override var onAgents: ((Agents) -> Unit)? = null

    // ── AHP 任务层（2026-10-30 加 ✓，见 docs/three-views-and-task-model.md §3）──
    /** 运行时目录（快照帧）✓；失败项带原因 ✓。 */
    override var onHostRuntimes: ((dev.aircontrol.app.protocol.HostRuntimes) -> Unit)? = null
    /** 任务列表（快照帧）✓。 */
    override var onHostTasks: ((dev.aircontrol.app.protocol.HostTasks) -> Unit)? = null

    // ── 结构化（ACP）会话：转录视图那一条 ──────────────────────────────────

    /**
     * 会话级状态（不是"某条消息"）：成本条、上下文占用、命令面板、能力按钮。
     * 打开/重连/状态变化时都会来。
     */
    override var onAcpState: ((AcpState) -> Unit)? = null

    /** 转录**快照**，只在打开会话或重连时来一次；之后靠 [onAcpEvent] 增量。 */
    override var onAcpHistory: ((AcpHistory) -> Unit)? = null

    /** 一条转录事件（边来边推）。这就是"像终端一样滚动渲染"的来源。 */
    override var onAcpEvent: ((AcpEvent) -> Unit)? = null

    /**
     * `@` 补全的搜索结果。
     *
     * 与转录事件分开：它是**输入框的辅助**，不是会话内容 ——
     * 塞进转录流里的话，用户每打一个字就多出一条"搜索了 Code" ✗。
     */
    override var onFileSearchResult: ((FileSearchResult) -> Unit)? = null

    /** 「看文件」读到的内容。 */
    override var onFileContent: ((FileContent) -> Unit)? = null

    /** 列目录的结果 ✓（条目 + 有没有被截断 ✓）。 */
    override var onFileListResult: ((FileListResult) -> Unit)? = null

    /** 上传收尾（成功/失败与**落到哪儿了**都在这里 ✓）。 */
    override var onUploadResult: ((FileUploadResult) -> Unit)? = null

    /** 下载：一块一块回来（界面拼、存盘由界面层做）。 */
    override var onFileChunk: ((FileChunk) -> Unit)? = null

    /** 写回的结果（成功时带着备份路径）。 */
    override var onFileWriteResult: ((FileWriteResult) -> Unit)? = null

    /** 一轮结束，带上**Server服务端说的** stopReason（refusal / cancelled / end_turn…）。 */
    override var onAcpTurnDone: ((AcpTurnDone) -> Unit)? = null

    /**
     * Server服务端上配好的 AI 档案（= 别名）列表。
     *
     * **这是只读的**——写入在Server服务端本地做（见 docs/setup-and-tools.md §1.2）。
     * Client客户端拿到它只为了"选择用哪个启动"。
     */
    override var onAiProfiles: ((AiProfiles) -> Unit)? = null

    /**
     * 心跳往返结果，单位毫秒；**-1 表示没测到**（超时或发不出去）。
     *
     * 为什么要有这个回调：Pong 一直是被丢掉的，于是「心跳」按钮点了
     * 等于什么都没发生。测延迟却不出结果，比不提供这个按钮更糟。
     */
    override var onRtt: ((Long) -> Unit)? = null

    /**
     * Server服务端报回来的流量（上行 / 下行 / 其中屏幕占多少）。
     *
     * 搭心跳的车 —— 所以**只有按过心跳才更新**。这是刻意的（不为统计加定时器），
     * 但要说清楚：它不是实时计数器，是"上次心跳那一刻的累计值"。
     */
    override var onTraffic: ((Long, Long, Long) -> Unit)? = null

    /** 心跳里的屏幕流状态：帧率 / 画质档 / 发包耗时（没在看屏幕时是 0 / 空 / 0 ✓）。 */
    override var onScreenStats: ((Int, String, Int) -> Unit)? = null

    private var host = ""
    private var port = 0
    private var pin = ""

    /** 最近一次 Ping 的发出时刻；收到 Pong 或超时后置 -1，用来判断该不该报超时。 */
    override var lastPingAt = -1L

    /**
     * 本机这个 App 安装的稳定标识——Server服务端用它把设备令牌绑到具体一台手机。
     * 由 [DeviceSession] 注入（一处生成、全局共用）。
     */
    var deviceId: String = ""

    /**
     * 设备令牌。**配对过之后重连带它就不用再输连接码**。
     *
     * 认证通过（Server服务端发 Paired）时[onPaired]会被调用，调用方负责持久化；
     * 手工断开时调用方把它清掉并发 [RevokeDevice]。
     */
    override var deviceToken: String = ""

    /** Server服务端发来设备令牌时回调（调用方存起来）。 */
    override var onPaired: ((String, String) -> Unit)? = null

    /**
     * **手工断开**时撤销本机授权。
     *
     * 与"网络抖动"要区分开：
     *   - 抖动：用户没表达意图 → 令牌留着，自动重连无感
     *   - 手工断开：用户明确不连了 → 撤销令牌，下次要新的连接码
     * 分不清这两者，要么重连很烦，要么"断开"形同虚设。
     *
     * 尽力而为：连发都发不出去（已经断了）也没关系，本地清掉令牌就够了，
     * Server服务端那条记录留着也不会被谁用上（它绑的是这台设备的 deviceId）。
     */
    fun revokeDeviceToken(onSent: (() -> Unit)? = null) {
        val id = deviceId
        val token = deviceToken
        deviceToken = ""
        if (id.isBlank()) return
        scope.launch {
            runCatching { send(encodeMessage(RevokeDevice(id))) }
            // ⚠️ **不能发完立刻关 socket** ✗✓（2026-10-23 真机）：
            // `disconnectAndRevoke` 原来同步 removeDevice → socket 在帧飞出去前就关了，
            // 服务端 devices.tsv 里令牌还在，界面却说“已撤销”。
            // 给帧 300ms，再由回调把设备摘掉。
            if (onSent != null) {
                kotlinx.coroutines.delay(300)
                onSent()
            }
        }
    }

    private val terminatedFlag = AtomicBoolean(false)
    override var terminated: Boolean
        get() = terminatedFlag.load()
        set(v) { terminatedFlag.store(v) }
    private var generation = 0
    override var authOutcome = CompletableDeferred<Unit>()
    private var sessionEnded: CompletableDeferred<String>? = null

    /**
     * 正在跑的那条**重连监督协程** ✓（2026-09-27 加 ✓）。
     *
     * ## 为什么必须有它 ✗✓ —— 否则每点一次「连接」就多一条重连循环
     *
     * [connect] 每次都会 `scope.launch { … supervise() }` ✓，而 [supervise] 是个
     * **等断线 → 重连 → 再等** 的 `while` 循环 ✓✓。它**没有**"上一轮先结束"的保证 ✗：
     * * `terminated` 拦不住 ✗ —— `connect` 头一件事就是把它复位成 false ✓；
     * * 连上之后再点一次「连接」✓、自动重连**还没跑完**时用户再点一次 ✓、
     *   或者 UI 两条路都触发了同一件事 ✓ —— 都会**叠出第二条 supervise** ✓。
     *
     * 叠出来的后果不只是"多发一次连接" ✗✓：两条循环**共用同一个 [sessionEnded]** ✓，
     * 于是一次断线会把**两条都唤醒** ✓ → 两个 socket ✓、两条 [readLoop] ✓、
     * 两条心跳看门狗 ✓，而 [generation] 只认最后一个 ✓ → 前面那些谁也不会去收 ✗
     *（半开连接 + 心跳协程就是这么攒起来的 ✓，见 [startHeartbeat] ✓）。
     *
     * 所以规矩很简单 ✓：**同一时刻只允许一条** ✓ —— 起新的之前，先把旧的取消掉 ✓。
     * 取消是安全的 ✓：[supervise] 里所有等待（`ended.await()` / `delay(backoff)`）都是
     * 可取消的挂起点 ✓，不会有"取消失不干净"的残留 ✓。
     */
    private var supervisor: Job? = null

    /** 最近一次**收到任何帧**的时刻 ✓（心跳看门狗用它判链路还活着吗 ✓，见 [startHeartbeat] ✓）。 */
    private var lastFrameAt = nowMillis()

    /** 最近一次**发出**帧的时刻 ✓（只看门狗归因用 ✓，见 [dropCause] ✓）。 */
    private var lastSendAt = nowMillis()

    /**
     * **谁最先发现链路断了** ✓✓（2026-09-27 加 ✓）。
     *
     * 加它的原因：看门狗与读循环**能同时**发现断开 ✓ —— 看门狗 `s.close()` 之后，
     * socket 收尾也会让读循环结束 ✓。只看到"重连了、提示是链路没动静"**分不出**是谁先动的手 ✗：
     * * 看门狗先喊 ✓ → 说明 TCP 半开、读循环当时**还卡着** ✓（这正是看门狗存在的意义 ✓）；
     * * 读循环先结束 ✓ → 说明 socket 自己**报了**断（FIN/RST 到了 ✓），看门狗只是没来得及 ✗。
     * 这两者的修法完全不同 ✗✓，所以必须**记第一个**（`takeIf` 之后不再写 ✓）。
     */
    @Volatile
    private var dropCause: String? = null

    /** **这一轮重试是从什么时候开始的** ✓（毫秒 ✓；连上后归零 ✓）。见 `supervise()` 里那处 ✓。 */
    private var retrySinceMs: Long = 0L

    /**
     * **这一轮断开有没有记过归因** ✓✓（2026-10-26 加 ✓，由 E2E #10 抓到 ✓）。
     *
     * 同一段断开可能有**两个**发现者（读循环收尾 / 看门狗 / 重连循环 ✓），
     * 但用户只需要**一条**"为什么断" ✓；记多了诊断区会被同一件事刷屏 ✗。
     * ⇒ 只记第一个（信息量最大：谁先发现的）✓，连上之后复位 ✓。
     */
    @Volatile
    private var outageNoted = false

    /** 这一轮断开只记一次（见 [outageNoted] ✓）。 */
    private fun noteOutage(who: String, detail: String) {
        if (outageNoted) return
        outageNoted = true
        noteDrop(who, detail)
    }

    private fun noteDrop(who: String, detail: String) {
        val line = "$who｜$detail"
        if (dropCause == null) dropCause = line
        println("[acp] 断开归因：$line")
        // ⚠️ **光打 logcat 不够** ✗✓（2026-09-29 加 ✓）：
        //   用户报"经常提示断开重连" ✓，可 `println` 只进 logcat ✗ ——
        //   手机在他手上，他看不到 ✓；而「怎么会经常断开」这个问题，
        //   **必须能看到"每次断在哪一步"** 才答得上来 ✓（TCP 半开？读循环报断？
        //   还是看门狗判定静默？这三者的修法完全不同 ✓）。
        //   ⇒ 这里留一份**最近几次**的（毫秒时间戳 + 原因 ✓），由页面显示 ✓。
        recentDrops.add(nowMillis() to line)
        while (recentDrops.size > 8) recentDrops.removeAt(0)
        onDrop?.invoke(recentDrops.toList())
    }

    /**
     * 最近几次断开的归因（毫秒时间戳 ＋ 那句原因 ✓），最新的在最后 ✓。
     *
     * 页面把它显示出来 ✓ —— 用户的手机上看得到 ✓，截图就能当证据 ✓。
     */
    val recentDrops: MutableList<Pair<Long, String>> = mutableListOf()

    /** 断开归因有更新时回调（页面拿来刷新 ✓）。 */
    var onDrop: ((List<Pair<Long, String>>) -> Unit)? = null

    override var pendingScreenshot: CompletableDeferred<String?>? = null

    /** 连接参数由调用方传入：模拟器用 `10.0.2.2`，真机用 daemon 机器的 Tailscale IP。 */
    fun connect(host: String, port: Int, pin: String) {
        this.host = host
        this.port = port
        this.pin = pin
        // ⚠️ 必须复位终止标志：手动断开把它置成了 true，不复位的话即使这次
        // 连上了，supervise() 的循环也会立刻退出——之后网络抖动不再自动重连。
        // 而"断开之后重新连"恰恰是最需要自动重连的场景。
        terminatedFlag.store(false)
        // ⭐ **同一时刻只留一条监督循环** ✓（见 [supervisor] 的注释 ✓）——
        // 不取消旧的，每点一次「连接」就多一条循环 ✓，一次断线唤醒两条 ✓
        // → 两个 socket / 两条读循环 / 两个看门狗，而只有一个会被收 ✓。
        supervisor?.cancel()
        supervisor = scope.launch {
            // ⚠️⚠️ **第一次连接【也要重试** ✗✓（2026-09-28 修 ✓ ÷ 见 §297 ✗ 的根因 ✓）——
            //   原来是：`open()` 抛了 ⇒ `notifyState(CLOSED, …)` ⇒ **`return@launch` ✗** ⇒
            //   ⭐ **"**第一次【没连上 ⇒ 【【【永远【不【再【试 ✗"✗** ⇒
            //   **而【用户【看到【的【是【【【"**连接中… ✗"✗ 【一直【转 ✓**（**因为 UI ✗ 没跟上 `CLOSED ✗` ✓**）✗✗。
            //   ⭐ **而"**app ✗ 刚【起来【而【网络【还没【就绪 ✗"✗ 【【【正是【用户【最【常【遇到【的【形状 ✓**：
            //     **地铁里打开 app ✗ ÷ 信号刚回来 ÷ 或者【 daemon ✗ 刚好在重启 ✓**。
            //   ⇒ **修法**：**把【那【一【段【包进【重试【循环 ✓ ÷ 【复用【同【一套【退避【和【上限 ✓** ——
            //     **`supervise() ✗` 【一个【字【都【不【用【改 ✓**（**它【本来【就【负责【"**断开【之后【怎么【重连 ✗"✗ ✓**）。
            var attempt = 0
            while (true) {
                attempt++
                // ⚠️ **只有第一次【用"连接中…"** ✗✓（2026-09-28 改 ✓ ÷ 见 §298 ✗ 的观察 ✓）——
                //   原来每次尝试都设它 ⇒ 而退避才 1~2 秒 ⇒ **界面在两句之间【来回跳 ✗**，
                //   用户看到的是"闪"。⇒ **第一次说"连接中" ÷ 【之后【保持上一轮那句
                //   "连接失败 ÷ 重试中（第 N 次）" ✓**（**它【本身【就【说明【"正在【试 ✗"✗ ✓**）。
                if (attempt == 1) {
                    notifyState(SessionState.CONNECTING, "连接中 $host:$port …")
                }
            try {
                open()
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // ⚠️ **别只看异常。** 实测：证书不匹配时Client客户端拿到的是
                //     java.io.EOFException: Failed to parse HTTP response: the server
                //     prematurely closed the connection
                // —— 一个**没有 cause 链**的裸 EOFException，而"连接码不对"抛出来的
                // **一模一样**。所以异常本身分不出"对面不是那台机器"和"码过期了"。
                // 真正能区分的是信任管理器留下的记号（见 PinGuard 的注释）。
                val certChanged = PinGuard.takeMismatch() != null
                val detail = if (certChanged) {
                    CERT_CHANGED_MESSAGE
                } else {
                    "连接失败：${e.message ?: e::class.simpleName}"
                }
                // 证书不对 / **码不对 / 等人点同意**：**重试一万次也不会变对** ✗ ⇒ 直接说清 ✓
                // （判据在 `shouldAutoRetry` ✓ 带单测；和 `supervise()` 里同一个 ✓）
                // ⚠️ 2026-10-30 补：这条以前只认"证书变了"✗ ⇒ 服务端明说"连接码不对"时
                //    这里**照样一路重试** ✓、界面被钉在"重试中"✗、也盖住了"去抄新码"那句 ✓。
                val fault = dev.aircontrol.app.page.diagnoseConnect(detail).fault
                val hopeless = certChanged || !dev.aircontrol.app.page.shouldAutoRetry(fault)
                if (hopeless || attempt >= maxReconnectAttempts) {
                    notifyState(SessionState.CLOSED, detail)
                    return@launch
                }
                // 其余失败：**退避之后【再来 ✓** —— 而【界面【上【要【说得【清【楚 ✓
                // （**"**连接中… ✗"✗ 【和【"**连接失败 ÷ 重试中 ✗"✗ 【【【对用户【是【两【件【事 ✓**）
                notifyState(
                    SessionState.RECONNECTING,
                    run {
                        val t = retryElapsedText(nowMillis(), retrySinceMs)
                        "$detail ÷ 重试中（第 $attempt 次${if (t.isEmpty()) "" else " · 已试 $t"}）…"
                    },)
                delay(backoffMs(attempt))
                if (terminatedFlag.load()) return@launch
            }
            }
            supervise()
        }
    }

    /**
     * **发一帧任意消息** ✓（2026-10-30 加 ✓，给 AHP 任务层用 ✓）。
     *
     * ⚠️ 只给"小而确定"的帧用 ✓（`task_new` / `task_attach` / `task_approve` ✓）——
     * 大帧（截图/文件分块）有各自的通道 ✓，别走这里 ✗。
     */
    fun sendFrame(msg: AirMessage, onFailure: ((Throwable) -> Unit)? = null) {
        scope.launch {
            runCatching { send(dev.aircontrol.app.protocol.encodeMessage(msg)) }
                .onFailure { onFailure?.invoke(it) }
        }
    }

    fun refreshRuntimes() {
        scope.launch {
            runCatching { send(encodeMessage(dev.aircontrol.app.protocol.HostRuntimesRefresh)) }
                .onFailure { notifyError("重新检测失败：${it.message}") }
        }
    }

    fun sendPrompt(text: String) {
        scope.launch { runCatching { send(encodeMessage(Prompt(text))) }.onFailure { notifyError("发送失败：${it.message}") } }
    }

    fun requestScreenshot() {
        scope.launch {
            val reply = CompletableDeferred<String?>()
            pendingScreenshot = reply
            try {
                send(encodeMessage(ScreenshotReq))
                val b64 = withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) { reply.await() }
                if (b64 == null) {
                    notifyError("截图失败（无桌面环境时属预期降级）")
                } else {
                    notifyScreenshot(b64)
                }
            } catch (e: Exception) {
                notifyError("截图失败：${e.message}")
            } finally {
                pendingScreenshot = null
            }
        }
    }

    /**
     * 测一次往返延迟（心跳）。
     *
     * 必须**有结果**：只发不收的话，用户点了按钮什么都看不到，
     * 会以为按钮坏了或者网络断了——那比不提供这个按钮更糟。
     * 超时也算结果，直接报「没回」，不要永远转圈。
     */
    fun ping() {
        scope.launch {
            val sentAt = nowMillis()
            lastPingAt = sentAt
            runCatching { send(encodeMessage(Ping(sentAt))) }
                .onFailure {
                    lastPingAt = -1L
                    onRtt?.invoke(-1L)
                }
            delay(PING_TIMEOUT_MS)
            if (lastPingAt == sentAt) {
                lastPingAt = -1L
                onRtt?.invoke(-1L)
            }
        }
    }

    /**
     * **心跳看门狗**：连上之后一直在跑 ✓✓（2026-09-26 加 ✓，⑦「网络断开」逼出来的 ✓）。
     *
     * ## 为什么必须有它 ✗✓
     *
     * 实测（模拟器 + 本机Server服务端 ✓）：把Server服务端**直接杀掉**之后 ✓，
     * 手机上**仍然显示「已连接」** ✗、也不重连 ✗ —— 一直到我手动点「重新连接」为止 ✓✓。
     * 根因是 TCP 层面的**半开连接** ✗：对面进程没了 ✓，但那个 RST 不一定传到（模拟器的
     * 用户态 NAT 就会吞掉 ✓；真机上换 Wi-Fi、NAT 重绑定同样会造成 ✓）。
     * 而 `supervise()` 只在 `readLoop` **结束**时才会重连 ✓ —— 读循环卡着 ✗，
     * 于是界面**说着"已连接"、实际什么都做不了** ✗✓ —— 正是最该避免的那种"看起来成功了" ✗。
     *
     * ## 怎么判 ✓
     *
     * 每 [HEARTBEAT_INTERVAL_MS] 发一个 `Ping` ✓；只要**任何**帧在
     * [HEARTBEAT_TIMEOUT_MS] 内到过 ✓，就认为链路活着 ✓（不要求一定是 Pong ✓ ——
     * 屏幕上一直在推帧时也没必要再要求它回话 ✓）；超了就把 socket **主动关掉** ✓，
     * 让读循环正常收尾 ✓ → `supervise()` 接手重连 ✓✓。
     */
    private fun startHeartbeat(gen: Int, s: DefaultClientWebSocketSession) {
        scope.launch {
            while (!terminatedFlag.load() && gen == generation) {
                delay(HEARTBEAT_INTERVAL_MS)
                if (terminatedFlag.load() || gen != generation) return@launch
                val silenceMs = nowMillis() - lastFrameAt
                runCatching { send(encodeMessage(Ping(nowMillis()))) }
                    .onSuccess { lastSendAt = nowMillis() }
                    .onFailure {
                        // 连 Ping 都发不出去 → 这本身就是一条**独立**的判据 ✓（通常是 RST 已到 ✓）。
                        noteOutage("看门狗", "Ping 发出即失败：${it.message ?: it::class.simpleName}（已静默 ${silenceMs / 1000} 秒）")
                    }
                if (silenceMs > HEARTBEAT_TIMEOUT_MS) {
                    noteOutage("看门狗", "静默 ${silenceMs / 1000} 秒 > ${HEARTBEAT_TIMEOUT_MS / 1000} 秒，主动关 socket")
                    notifyState(
                        SessionState.RECONNECTING,
                        "链路没动静（${silenceMs / 1000} 秒）—— 当作断开，重连中…",
                    )
                    runCatching { s.close() }
                    return@launch
                }
            }
        }
    }

    /** 切换智能体：终止当前 CLI，在同一会话里换上另一个。 */    /**
     * 请求Server服务端把**配好的 AI 档案列表**推过来（结果从 [onAiProfiles] 回来）。
     *
     * 只读操作——Client客户端不提供"新增/删除档案"，那类写入权限太敏感，
     * 只能在Server服务端本地做（见 docs/setup-and-tools.md §1.2）。
     */
    fun listAiProfiles() {
        scope.launch { runCatching { send(encodeMessage(ListAiProfiles)) } }
    }

    /**
     * 要一份**结构化会话的现状**（状态 ＋ 转录全量）。
     *
     * 为什么要它：转录只在 daemon 的内存里，而推送是**纯推**的 ——
     * 切后台、重开 app、断线回来之后**没人推给你**，界面就停在空态。
     * 连上后主动要一次，界面就自己回来了（见 `docs/testing.md` §108）。
     *
     * **只读**：Server服务端只回 [AcpState] ＋ [AcpHistory]，不重建会话、不写任何东西。
     */
    fun acpSync() {
        scope.launch { runCatching { send(encodeMessage(AcpSync)) } }
    }

    /**
     * 打开一个智能体（**再开一个**，不动当前那个）。
     *
     * @param forceTerminal `true` = 就算这个 CLI 支持结构化也照样开终端 ——
     *   有人就是想看 CLI 自己的 TUI。默认走能力最强的那条。
     */
    fun openAgent(command: String, forceTerminal: Boolean = false) {
        scope.launch {
            runCatching { send(encodeMessage(OpenAgent(command, forceTerminal))) }
                .onFailure { notifyError("打开失败：${it.message}") }
        }
    }

    /**
     * 在结构化会话里跑一轮。
     *
     * [images] 里的图片**在手机侧就已经缩过并编好 base64**（见 `ImageBridge`）——
     * 这里只负责把它们挂上协议。
     */
    fun acpPrompt(text: String, images: List<AcpImage> = emptyList()) {
        scope.launch {
            runCatching { send(encodeMessage(AcpPrompt(text, images))) }
                .onFailure { notifyError("发送失败：${it.message}") }
        }
    }

    /**
     * 读那台机器上的一个文本文件。**结果不等这里返回** —— 它作为 `FileContent`
     * 从消息流里回来（与其它消息一条路）。
     */
    /** 列一下那台机器上某个目录里有什么 ✓（"看"的一部分 ✓）。 */
    fun fileList(path: String) {
        scope.launch {
            runCatching { send(encodeMessage(dev.aircontrol.app.protocol.FileList(path))) }
                .onFailure { notifyError("列目录失败：${it.message}") }
        }
    }

    fun fileRead(path: String) {
        if (path.isBlank()) return
        scope.launch {
            runCatching { send(encodeMessage(FileRead(path))) }
                .onFailure { notifyError("读文件失败：${it.message}") }
        }
    }

    /** 停下当前这一轮。 */
    fun acpCancel() {
        scope.launch {
            runCatching { send(encodeMessage(AcpCancel)) }
                .onFailure { notifyError("取消失败：${it.message}") }
        }
    }

    /** 走 agent 自己的登录流程（`terminal` 型的不走这里，那种要开终端窗口）。 */
    fun acpAuth(methodId: String) {
        scope.launch {
            runCatching { send(encodeMessage(AcpAuth(methodId))) }
                .onFailure { notifyError("登录失败：${it.message}") }
        }
    }

    /**
     * 切到某个会话。
     *
     * 传**名字**——App 的「会话」是 tmux 会话（一个工作现场），
     * 不是某个会话里的窗口。老协议按 index，这里两个都给，daemon 优先认名字。
     */
    fun switchSession(name: String) {
        scope.launch {
            runCatching { send(encodeMessage(SwitchSession(name = name))) }
                .onFailure { notifyError("切换会话失败：${it.message}") }
        }
    }

    /** 新建一个会话。[name] 留空则让 tmux 自己编号。 */
    fun newSession(name: String = "") {
        scope.launch {
            runCatching { send(encodeMessage(NewSession(name))) }
                .onFailure { notifyError("新建会话失败：${it.message}") }
        }
    }

    /**
     * 按**档案**重开一个已经不在了的会话。
     *
     * daemon 会起在原目录、跑原来的 CLI，并告诉它「接着上次」——
     * 由 CLI 弹自己的选择器，**用户自己挑哪一次**。
     */
    fun reopenSession(name: String) {
        scope.launch {
            runCatching { send(encodeMessage(ReopenSession(name))) }
                .onFailure { notifyError("重开会话失败：${it.message}") }
        }
    }

    /** 忘掉一条会话档案。 */
    fun forgetSession(name: String) {
        scope.launch {
            runCatching { send(encodeMessage(ForgetSession(name))) }
                .onFailure { notifyError("删除会话记录失败：${it.message}") }
        }
    }

    /**
     * 对某个待决审批给出决定。
     * daemon 侧阻塞等这个回答；超时或断线时它会交还给 CLI 自己的确认流程。
     */
    fun decideApproval(id: String, allow: Boolean, optionId: String? = null) {
        scope.launch {
            runCatching { send(encodeMessage(ApprovalDecision(id, allow, optionId))) }
                .onFailure { notifyError("审批回传失败：${it.message}") }
        }
    }

    fun close() {
        if (!terminatedFlag.compareAndSet(false, true)) return
        scope.launch {
            runCatching { ws?.close(CloseReason(CloseReason.Codes.NORMAL, "client closing")) }
            client?.close()
            notifyState(SessionState.CLOSED, "已断开")
        }
    }

    // ---- 建连 ----

    private suspend fun open() {
        val gen = ++generation
        // ⚠️⚠️ **每一代连接都必须复位 `authorized`** ✗✓（2026-10-23 实测抓到的）
        //
        // 它原来只在 `connect()` 里复位 ⇒ 第一次连上后 `authorized=true` 一直留着。
        // 断线重连时 `markAuthorized()` 一进门就 `if (authorized) return` ⇒
        // **新连接其实已经认证成功、daemon 也发了 Capabilities，界面却永远停在「正在连接」**。
        // 现场：daemon 的 `connected.tsv` 明明写着 TOKEN、`<- Ping` 也在，手机就是不显示已连接；
        // 重启 App 反而好了（新对象 `authorized` 是 false）—— 正是这个标志没复位。
        authorized = false
        // ⚠️ **每次重连都从磁盘取一次令牌**（2026-10-23）——
        //   内存里那枚可能是旧世代 / 被另一条通道换过；磁盘才是唯一那份。
        //   不取的话：磁盘已经是新令牌，主 WS 还拿旧令牌去连 ⇒ daemon 不认 ⇒
        //   被当成新设备重新审批，而终端/屏幕通道（如果它们读磁盘）却是通的。
        runCatching { loadDeviceToken("$host:$port") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { deviceToken = it }
        // 截图帧是几百 KB 的 base64，必须放开默认帧上限（默认 64KB）
        val http = airWebSocketClient(fp)
        client = http
        // 带了指纹就走 wss（并且只认那张证书）；没带就还是明文 ws（老地址不能连不上）
        val scheme = if (fp.isNotBlank()) "wss" else "ws"
        // ⚠️⚠️ **握手超时必须转成普通异常** ✗✓（2026-10-23 实测抓到的重连死锁）
        //
        // `withTimeout` 抛的是 `TimeoutCancellationException` —— 它是 `CancellationException`
        // 的子类。而 `supervise()` 里有一条 `catch (e: CancellationException) { throw e }`
        // （那条本身是对的：真取消要往上抛）⇒ **握手超时被当成"协程被取消"**
        // ⇒ **整个重连循环直接退出** ✗✓。
        //
        // 现场：连上 → kill -9 Server服务端 → 第一次重连 10 秒握手超时 → 循环死
        // ⇒ 界面永远停在「重连中（第 N 次 · 已试 16 秒）」；即使 Server服务端重新起来，
        //   也**再也没有人来试** ✗（但终端/屏幕两条通道有自己的重连，仍在 Ping，
        //   于是出现"通道活着、界面说重连中"的假象）。
        // ⇒ 在 `open()` 这一层就把超时翻译成普通异常（HandshakeTimeoutException），让 `supervise()` 的
        //   `catch (e: Exception)` 接住并继续下一次 ✓。
        val s = withHandshakeTimeout(HANDSHAKE_TIMEOUT_MS) {
            http.webSocketSession("$scheme://$host:$port/ws")
        }
        ws = s
        val outcome = CompletableDeferred<Unit>()
        authOutcome = outcome
        val ended = CompletableDeferred<String>()
        sessionEnded = ended
        scope.launch { readLoop(gen, s, ended) }
        // 带上 deviceId + 设备令牌：**配对过的手机重连不用再输连接码**。
        // 令牌是 32 字节随机（不可枚举），跟 4 位连接码不是一回事——
        // 没有它的话，网络抖动重连就得跑回电脑前看新码，那是没法用的。
        // 首次连接两者都空，走连接码；Server服务端会在认证通过后发 Paired 下来。
        println("[session] Hello: deviceId=${deviceId.take(8)} tokenLen=${deviceToken.length}")
        s.send(
            Frame.Text(
                encodeMessage(
                    Hello(
                        pin = pin,
                        clientName = clientName,
                        deviceId = deviceId,
                        token = deviceToken,
                    ),
                ),
            ),
        )
        // daemon 对正确 pin 静默回帧；宽限期内没收到 E_AUTH 即视为**没被当场拒绝**。
        withTimeoutOrNull(AUTH_GRACE_MS) { outcome.await() }
        // ⭐ 新连接建立 → **归因复位** ✓（不清的话上一轮的断开原因会串到这一轮 ✓，见 [dropCause] ✓）。
        dropCause = null
        val nowAtReady = nowMillis()
        lastFrameAt = nowAtReady
        lastSendAt = nowAtReady
        // ⚠️⚠️ **这里【不】置 READY** ✗✓（2026-09-30 改 ✓，用户当场指出 ✓）——
        //
        // 原来写的是 `notifyState(READY, "已连接")` ✗，理由是"宽限期内没收到 E_AUTH 就算握手通过" ✓。
        // 而**Server服务端对正确的连接码是静默的** ✗ —— 它正在 `gate.requestApproval` 里**等人点同意** ✓
        // ⇒ **Server服务端还转着圈等人点，Client客户端先说了"已连接"** ✗✓。用户原话：
        //   「serverServer服务端弹窗没点，client 就显示已连接，这不对啊。client 应该是转圈等待点击同意」✓。
        //
        // ⇒ 改成：**READY 只由"被批准了的证据"触发** ✓✓ ——
        //   · 收到 `Paired`（Server服务端明说"你被授权了" ✓）；或
        //   · 收到**第一条真实数据**（`Capabilities` 等 ✓）—— 那是给"凭令牌重连"那条路的 ✓
        //     （它**不发** `Paired` ✗✓，见 `byToken` 分支 ✓）。
        //   在那之前状态**停在 CONNECTING** ✓ ⇒ 界面转圈 ✓；
        //   收到 `awaiting_approval` 时，再把"在等 Server服务端同意"显示出来 ✓✓。
        // ⚠️⚠️ **只有"还没被授权"时才能说"连接中"** ✗✓（2026-09-30 修 ✓，**用户第 1 条的第二个根因** ✓）
        //
        // 现场（探针原文 ✓）：
        //   59.208  notifyState(CONNECTING, "连接中 127.0.0.1:8080 …")   ← connect() 开场
        //   59.208  open(): ++generation -> 1
        //   00.145  notifyState(READY, "已连接（已授权）")                ← ★ Paired 在【宽限期内】就到了 ✓
        //   00.454  notifyState(CONNECTING, "连接中…")                   ← ★★ 被这一句【覆盖】✗✗
        //
        // **为什么会这样** ✓：`open()` 从递增世代（630 行 ✓）走到这句（681 行 ✓）**要花 1.25 秒** ——
        // 中间是 WebSocket 握手 ＋ `withTimeoutOrNull(AUTH_GRACE_MS=1 秒)` 那段等待 ✓。
        // 而**Server服务端批准得快的时候，`Paired` 会在宽限期【之内】就到达** ✓ ⇒ `markAuthorized` 先跑 ✓
        // ⇒ READY 已经正确置上了 ✓ —— **然后 `open()` 走到这里，又把它摁回 CONNECTING** ✗✗。
        //
        // ⇒ 后果：**只要那条路上没有后续的真数据（`Capabilities` 等 ✓）来"救"一次** ✓，
        //   界面就**永久停在「连接中…」** ✗ —— 那正是用户第 1 条 ✓
        //（"实际直接连上了，界面却表现成转圈等待"✓）。
        //
        // ⇒ 判据：**已经 authorized 就别再喊"连接中"** ✓（`authorized` 正是"这次连接拿到证据了"✓）。
        if (!authorized) {
            notifyState(SessionState.CONNECTING, "连接中…")
        }
        // ★ 连上就把**看门狗**挂上 ✓（2026-09-26 加 ✓）：TCP 半开时读循环会一直卡着 ✗，
        //   `supervise()` 等不到它结束 ✓ → 界面就"说着已连接、实际什么都做不了" ✗✓。
        //   看门狗靠"多久没收到任何帧"判死 ✓，主动关掉 socket ✓ → 读循环收尾 ✓ → 重连 ✓。
        startHeartbeat(gen, s)
    }

    /**
     * 回调 UI 时**不许让 UI 的异常打死重连循环** ✗✓（2026-10-23）。
     *
     * `notifyState` 最终会走平台回调（Android 上 `postToKuikly` 是直接跑）。
     * 真机上见过 `Callback function must create on context thread` 这类校验失败；
     * 如果它抛出来，`supervise()` 的 catch 只能接业务异常，循环会**静默退出** ——
     * 表现就是界面永远停在「重连中（第 N 次）」，而终端/屏幕两条通道还在 Ping。
     * ⇒ 通知失败只记日志，重连照常继续。
     */
    private fun notifyStateSafely(state: SessionState, detail: String) {
        runCatching { notifyState(state, detail) }
            .onFailure { println("[session] ⚠️ 通知 UI 失败（$state）：${it::class.simpleName}: ${it.message}") }
    }

    private suspend fun supervise() {
        var attempt = 0
        while (!terminatedFlag.load()) {
            val ended = sessionEnded ?: return
            val reason = ended.await()
            if (terminatedFlag.load()) return

            // ⚠️⚠️ **"这个错重试也没用"就别重试** ✗✓（2026-10-30 加 ✓，实测现场 ✓）
            //
            // 现场：服务端明说「连接码不对或已失效」✓，而这里**照样一路重试** ✓ ——
            //   界面被钉死在失败态 ✓，"去抄新码"那句反而被盖住 ✓（用户点三次都停不下来 ✗）。
            // 判据在 [dev.aircontrol.app.page.shouldAutoRetry] ✓（带单测 ✓）：
            //   码不对 / 等人点同意 ⇒ **停** ✓；网络抖 / 服务端刚起 ⇒ 继续重试 ✓。
            val fault = dev.aircontrol.app.page.diagnoseConnect(reason).fault
            if (!dev.aircontrol.app.page.shouldAutoRetry(fault)) {
                notifyStateSafely(
                    SessionState.CLOSED,
                    "不再自动重试：" + when (fault) {
                        dev.aircontrol.app.page.ConnectFault.BAD_PIN -> "这个连接码 Server服务端不认，去电脑上抄一个新的"
                        dev.aircontrol.app.page.ConnectFault.NEEDS_APPROVAL -> "等电脑上点「同意连接」"
                        else -> reason
                    },
                )
                return
            }

            attempt++
            // ⭐ **第一次重试的时刻** ✓✓（2026-09-30 加 ✓）—— 用来算"**试了多久**" ✓。
            //
            // 为什么非有它不可 ✗：用户真机问「**到底是怎么一直显示连接中的**」✓ ——
            // 而当时界面上**只有一个"连接中"三个字** ✓，他连"这是刚试还是试了半小时"都看不出来 ✗✓。
            // ⚠️ 重置的时机是**连上之后**（见下面 `attempt = 0` 那处 ✓）——
            // 不是"每次重试都重置"✗（那样"试了多久"永远是 0 ✓）。
            if (attempt == 1) {
                retrySinceMs = nowMillis()
                // ⚠️ **兜底记一条归因** ✗✓（2026-10-26 加 ✓，E2E #10）：
                //   服务端进程被杀时，读循环常常被 `gen != generation` **静默顶掉** ✓
                //   ⇒ 它收尾前就 return、根本走不到 noteOutage ✗ ⇒ 诊断区永远空 ✓。
                //   重连的第一轮是"确实断了"的确定信号 ✓ ⇒ 这里补记（同一轮只会记一次 ✓）。
                noteOutage("会话", "断开后开始重连：$reason")
            }
            if (attempt > maxReconnectAttempts) {
                notifyStateSafely(SessionState.CLOSED, "重连失败（$attempt 次）：$reason")
                return
            }
            // ⚠️ **把断开原因带上** ✗✓（2026-09-30 加 ✓）—— 两重价值 ✓：
            //   ① **诊断**：查"为什么一秒抖一次"时，这一句直接给出原因 ✓
            //     （原来只有"重连失败（N 次）：原因"那一句带 ✓，而它只在**放弃**时才说 ✗）；
            //   ② **用户**：他看到的"断开自动重连中"背后到底为什么，现在有据可依 ✓
            //     —— 用户第 8 条「整体连接不稳定：经常停在"断开自动重连中"」问的就是这个 ✓。
            // ⭐ **带上"试了多久"** ✗✓（2026-09-30 加 ✓）——
            //   "第 N 次"只说明频率 ✓，"已经试了 X 分 Y 秒"才说明**这件事有多严重** ✓。
            // （参考实现里那个 30 秒的"判死"就是这个意思：**有终点，用户才知道该怎么办** ✓。）
            val triedText = retryElapsedText(nowMillis(), retrySinceMs)
            println("[session] 重连尝试 #$attempt（已试 $triedText）：$reason")
            notifyStateSafely(
                SessionState.RECONNECTING,
                "连接断开（$reason），重连中（第 $attempt 次 · 已试 $triedText）…",
            )
            delay(backoffMs(attempt))
            if (terminatedFlag.load()) return

            try {
                open()
                println("[session] 重连 open() 返回（attempt #$attempt）")
                attempt = 0
                outageNoted = false   // 这一轮结束了 ✓ 下一段断开可以再记 ✓
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                println("[session] 重连失败 #$attempt：${e::class.simpleName}: ${e.message}")
                if (terminatedFlag.load()) return
                // 证书不对：**重试一万次也不会变对**，而且它意味着"对面可能不是同一台机器"。
                // 一直显示"重连中"会让用户以为只是网络不好 —— 那是最糟的结果：
                // 一个安全事件被当成网络抖动。
                if (PinGuard.takeMismatch() != null) {
                    notifyStateSafely(SessionState.CLOSED, CERT_CHANGED_MESSAGE)
                    return
                }
                // 其余失败原来**被吞了**，界面只有"重连中（第 N 次）"，永远不知道原因
                notifyStateSafely(
                    SessionState.RECONNECTING,
                    run {
                        // ⚠️ **三处写重试状态的地方都要带上"已试多久"** ✗✓（见 `retryElapsedText` ✓）——
                        //   **只改一处 = 用户看到的还是老样子** ✓（这一轮就是这么栽的 ✓）。
                        val t = retryElapsedText(nowMillis(), retrySinceMs)
                        "重连中（第 $attempt 次${if (t.isEmpty()) "" else " · 已试 $t"}）：" +
                            (e.message ?: e::class.simpleName)
                    },
                )
            }
        }
    }

    private fun backoffMs(attempt: Int): Long =
        minOf(reconnectMaxDelayMs, reconnectBaseDelayMs shl minOf(attempt - 1, 10))

    // ---- 读循环 ----

    /**
     * **这一次连接有没有拿到"被批准"的证据** ✓✓（`connect()` 里复位 ✓）。
     *
     * ⚠️ 用它而不是"代号" ✗✓：`markAuthorized` 是在**消息分发**那个函数里调的 ✓，
     * 那里拿不到 `gen` ✓（实测编译报 `Unresolved reference 'gen'` ✓）——
     * 而每次 `connect()` 都会先复位它 ✓，语义一样清楚 ✓。
     */
    @Volatile
    private var authorized: Boolean = false

    /**
     * **"被批准了"的收口** ✓✓ —— 只有走到这里，界面才会从"转圈"变成"已连接" ✓。
     *
     * ⚠️ 判据是**Server服务端给了真东西** ✗✓（`Paired` / 第一条真实数据 ✓），
     * 而**不是**"我把 Hello 发出去了、它没当场骂我" ✗ —— 后者在"等人点同意"时**也成立** ✓✓，
     * 那正是"没点同意却显示已连接"的由来 ✓。
     */
    override fun markAuthorized(why: String) {
        if (authorized) return
        authorized = true
        notifyState(SessionState.READY, "已连接（$why）")
    }

    private suspend fun readLoop(gen: Int, s: DefaultClientWebSocketSession, ended: CompletableDeferred<String>) {
        var reason = "connection closed"
        try {
            for (frame in s.incoming) {
                if (gen != generation) return
                lastFrameAt = nowMillis()
                val text = (frame as? Frame.Text)?.readText() ?: continue
                dispatch(text)
            }
            if (!terminatedFlag.load()) {
                // 读循环自己走完了 → 说明 socket **自己报了断**（Server服务端关帧 / FIN / RST 到了 ✓）。
                // 这条与"看门狗主动关"是**两种不同的断法** ✓，归因要分开记 ✓。
                noteOutage("读循环", "incoming 正常收尾（Server服务端发了关帧，或 socket 自己 EOF）")
                reason = "连接已被 daemon 关闭"
            }
        } catch (e: CancellationException) {
            // ⚠️⚠️ **Ktor 用 CancellationException 表示"会话被关闭"** ✗✓（2026-10-26 修 ✓）：
            //   原来一律当成"我们自己取消的" ⇒ `ended.complete("cancelled")` ✗
            //   ⇒ 服务端进程被杀时，诊断里只留下一句没用的「cancelled」✓（E2E #10 实测 ✓）。
            //   判据：**代号还是当前代号、也没有主动终止** ⇒ 是 socket 自己断了 ✓。
            if (gen == generation && !terminatedFlag.load()) {
                noteOutage("读循环", "socket 被关（CancellationException，多半是对端关闭）")
                reason = "连接已被 daemon 关闭"
                ended.complete(reason)
            } else {
                ended.complete("cancelled")
            }
            throw e
        } catch (e: Exception) {
            reason = e.message ?: "读取中断"
            noteOutage("读循环", "抛异常：${e::class.simpleName}: $reason")
        } finally {
            if (gen == generation) {
                pendingScreenshot?.complete(null)
        ended.complete(reason)
                // ⭐ 一行收口 ✓：谁先发现的、距最后一次收到帧/发出帧各多久 ✓（见 [dropCause] ✓）。
                val now = nowMillis()
                println(
                    "[acp] 断开收口：${dropCause ?: "没有任何一方报断（进程被杀？）"}" +
                        "；距最后收到帧 ${(now - lastFrameAt) / 1000} 秒" +
                        "、距最后发出帧 ${(now - lastSendAt) / 1000} 秒" +
                        "；原因=$reason",
                )
            }
        }
    }

    private val dispatcher = SessionDispatcher(this)

    private suspend fun dispatch(text: String) {
        // ★ 路由表已搬进 `SessionDispatcher`（2026-10-05）—— 这里只转调。
        dispatcher.dispatch(text)
    }

    /** 把内容写回那台机器上的一个已存在的文本文件（Server服务端会先备份）。 */
    fun fileWrite(path: String, text: String) {
        if (path.isBlank()) return
        scope.launch {
            runCatching { send(encodeMessage(FileWrite(path, text))) }
                .onFailure { notifyError("写回失败：${it.message}") }
        }
    }

    /** 把那台机器上的一个文件下载过来（分块回来，见 [onFileChunk]）。 */
    /**
     * 把一个文件传上去（分块发 ✓，最后一块带 eof）。
     *
     * 与 [fileDownload] 对称 ✓：这里只管"发出去" ✓，
     * "到底落到哪儿了"由Server服务端回 `FileUploadResult.savedPath` ✓。
     */
    fun fileUpload(path: String, bytes: ByteArray) {
        if (path.isBlank()) return
        scope.launch {
            runCatching { fileUploadChunks(path, bytes) }
                .onFailure { notifyError("上传失败：${it.message}") }
        }
    }

    /**
     * 分块把字节发出去（**Client客户端那边同一套分块大小** ✓ 256KB）。
     *
     * 空文件也要发一块 eof ✓ —— 否则Server服务端永远等不到"完成" ✗（下载那边同一条规矩 ✓）。
     */
    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    // ⚠️ 这个 opt-in 是**有意的** ✓：`kotlin.io.encoding.Base64` 在当前 Kotlin 版本里还带
    // 实验标记 ✗，而它是**平台无关**的那个编码器 ✓（Android 侧的 `android.util.Base64` 只存在于
    // 安卓 ✗ —— 将来 iOS / 鸿蒙还得各写一份 ✗）。作用域就这一个函数 ✓。
    private suspend fun fileUploadChunks(path: String, bytes: ByteArray, chunkSize: Int = 256 * 1024) {
        send(encodeMessage(FileUploadBegin(path = path, totalBytes = bytes.size.toLong())))
        if (bytes.isEmpty()) {
            send(encodeMessage(FileUploadChunk(path = path, index = 0, dataBase64 = "", eof = true)))
            return
        }
        var offset = 0
        var index = 0
        while (offset < bytes.size) {
            val end = minOf(offset + chunkSize, bytes.size)
            val piece = bytes.copyOfRange(offset, end)
            send(
                encodeMessage(
                    FileUploadChunk(
                        path = path,
                        index = index,
                        dataBase64 = kotlin.io.encoding.Base64.Default.encode(piece),
                        eof = end == bytes.size,
                    ),
                ),
            )
            offset = end
            index++
        }
    }

    /** 下载（[fromChunk] > 0 = **断点续传** ✓：从第几块开始 ✓，块号是绝对的 ✓）。 */
    fun fileDownload(path: String, fromChunk: Int = 0) {
        if (path.isBlank()) return
        scope.launch {
            runCatching { send(encodeMessage(FileDownload(path, fromChunk))) }
                .onFailure { notifyError("下载失败：${it.message}") }
        }
    }

    /**
     * 模糊找文件。结果**不等这里**返回 —— 它作为 `FileSearchResult` 从消息流里回来
     *（与其它消息一条路，界面只需要挂一个回调）。所以这里也用 `scope.launch`，
     * 与 [acpPrompt] 同款：界面是**每打一个字**调它，不能阻塞输入。
     */
    fun fileSearch(query: String) {
        scope.launch {
            runCatching { send(encodeMessage(FileSearch(query))) }
                .onFailure { notifyError("搜索失败：${it.message}") }
        }
    }

    private suspend fun send(text: String) {
        val s = ws ?: error("not connected")
        s.send(Frame.Text(text))
        lastSendAt = nowMillis()
    }

    override fun notifyState(state: SessionState, detail: String): Unit {
        onState?.invoke(state, detail)
    }

    override fun notifyOutput(data: String) { onOutput?.invoke(data) }

    private fun notifyScreenshot(b64: String) = onScreenshot?.invoke(b64)

    override fun notifyError(message: String) { onError?.invoke(message) }

    private companion object {
        const val HANDSHAKE_TIMEOUT_MS = 10_000L
        const val AUTH_GRACE_MS = 1_000L
        const val SCREENSHOT_TIMEOUT_MS = 15_000L
        const val PING_TIMEOUT_MS = 5_000L

        /**
         * 心跳看门狗的节奏 ✓（2026-09-26 加 ✓，见 [startHeartbeat] ✓）。
         *
         * 为什么是"10 秒发一次 / 25 秒没动静就判死" ✗✓：
         * * **别太勤** ✓ —— 手机在兜里、屏幕关着时也要省电 ✓（每 10 秒一个几十字节的帧 ✓，
         *   可以忽略 ✓）；
         * * **别太钝** ✗ —— 半开连接下用户会一直以为"还连着" ✓；25 秒是个能接受的上限 ✓
         *（比任何人的耐心短 ✓，又比一次正常的网络抖动长 ✓）。
         */
        const val HEARTBEAT_INTERVAL_MS = 10_000L
        const val HEARTBEAT_TIMEOUT_MS = 25_000L

    }
}

/** KMP 可用的当前毫秒（kotlin.time 不依赖 JVM）。 */
internal expect fun nowMillis(): Long

/**
 * 证书变了时给用户看的话。
 *
 * 前面那个标记是给界面**认**的（跟 E_NOT_TRUSTED / E_THROTTLED 一个路子）：
 * 光看异常分不出"证书问题"和"连接被掐断"（实测两者是同一个裸 EOFException），
 * 而把证书问题误报成"连接码不对"会让用户跑去终端抄新码 —— **完全没用，问题在证书**。
 *
 * 说清三件事：**发生了什么**、**可能的两种原因**、**能怎么办**。不吓人，但也不含糊 ——
 * 这是安全提示，含糊等于没有。
 */
internal const val CERT_CHANGED_MESSAGE =
    "E_CERT_CHANGED:连不上：Server服务端的证书和上次不一样（可能是它换过证书，也可能有人在中间）。" +
        "要连它就重新配一次对 —— 先确认那真的是你的机器。"

/**
 * ⭐ **"这一轮已经试了多久"那句话** ✓✓（2026-09-30 抽出来 ✓ —— 见下面那段注释 ✓）。
 *
 * ## 为什么必须抽成一个 ✗✓
 *
 * 写重试状态的地方**有三处** ✗✓（实测：真机上看到的那句来自第一处，而我先只改了第二处 ✗）：
 * · `open()` 的握手失败分支 ✓ ← **真机上看到的就是它** ✗；
 * · `supervise()` 的重连循环 ✓；
 * · `supervise()` 里 `open()` 抛异常那处 ✓。
 * 三处**都进 `RECONNECTING`** ✓ ⇒ **谁最后跑谁说了算** ✗✓ ⇒
 * **只改一处 = 用户看到的还是老样子** ✓（这一轮就是这么栽的 ✗）。
 *
 * ## 为什么"第几次"不够 ✗✓
 *
 * **它只说明频率** ✓ —— "**已经试了 2 分 13 秒**"才说明这件事有多严重 ✓。
 *（参考实现里那个 30 秒的"判死"就是这个意思 ✓：**有终点，用户才知道该怎么办** ✓。）
 *
 * @param sinceMs 这一轮重试的起点（[AirSession.retrySinceMs] ✓；0 = 还没开始 ✓）
 */
internal fun retryElapsedText(nowMs: Long, sinceMs: Long): String {
    if (sinceMs <= 0L) return ""
    val sec = ((nowMs - sinceMs) / 1000).coerceAtLeast(0)
    return if (sec >= 60) "${sec / 60} 分 ${sec % 60} 秒" else "$sec 秒"
}
