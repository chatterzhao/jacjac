package dev.aircontrol.app.android

// 从 AirTerminalRenderView.kt 里【搬出来】的连接态（2026-10-05）。
// ★ 一个 View 【不该持有 socket 和 HttpClient】——
//   连接有自己的生命周期（连 / 断 / 重连），它该有自己的归属。
// ★ 它【不抓整个 View】✗：只拿【它真的需要的】—— 终端尺寸与三个回调。

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import kotlinx.coroutines.withContext
import dev.aircontrol.app.terminal.connectionKey


/** 到 Server服务端的那条连接。★ 视图负责【告诉它多大】和【接住三件事】。 */
internal class TerminalConnection(
    /** 终端有多少列（★ 连接时要把尺寸报给Server服务端）。 */
    private val colsOf: () -> Int,
    /** 终端有多少行。 */
    private val rowsOf: () -> Int,
    /** 状态变化（★ 已连接 / 已断开 / 失败）。 */
    private val onStatus: (String) -> Unit,
    /** 收到一个二进制帧（★ 视图负责喂给屏幕、钳制滚动、重绘）。 */
    private val onData: (ByteArray) -> Unit,
    /** ★ 连接【想】重试（★ 而【什么时候重试、还方不方便 ✗，由视图决定）。 */
    private val onRetryNeeded: () -> Unit,
) {

    private companion object {
        /** 重试间隔（★ 够便宜 ✓）。 */
        const val RETRY_MS = 2_000L
    }
    var host = ""
    var port = 8080
    var pin = ""
    var deviceId = ""
    var token = ""
    var scope: CoroutineScope? = null
    var client: HttpClient? = null
    var socket: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession? = null
    var connected = false

    // ⚠️ **本字段与下面的 [gen] 都是【主线程写、IO 线程读】** ✗✓（2026-10-25 补 ✓）：
    // 少了 `@Volatile`，IO 线程可能读到**旧值** ⇒ 被顶替的那条仍以为自己是当前 ✓
    // ⇒ 又回到"旧连接清掉新连接的状态"那个 bug 上 ✓。
    // 两个字段**都只有一个写者**（`connect()` ✓）⇒ `@Volatile` 就够，不必上 atomic ✓。
    @Volatile
    var myScope: CoroutineScope? = null
    var connectedEndpoint = ""
    var connectingEndpoint: String? = null
    var autoReconnect = true

    /**
     * 每次 `connect()` 领一个号，**握手回来时核对**（与 `ScreenConnection` 同一套 ✓）。
     *
     * ⚠️ **为什么必须有它**（2026-10-25 实测 ✓）：
     * Kuikly 的 `attr{}` 会随布局变化（弹出键盘 ✓、分屏 ✓）**重推一遍 prop** ✓，
     * 于是 `pin` 先到、`token` 后到 ⇒ `connect()` 连开两次 ✓。
     * 没有号的话，**第一次的握手回来照样会 attach** ✗ —— daemon 侧
     * 「同一个设备重连」会**把刚 attach 的那条 PTY 关掉** ✗（`/term attach` 连打两条 ✓）。
     * 有 tmux 时会话本身还在 ✓（只是客户端被重挂 ✓）；**没有 tmux 的 Windows 上**
     * 裸 shell 和正在跑的命令会**一起没掉** ✗。
     * 领号之后，过期的那条**连 socket 都不留** ✓。
     */
    @Volatile
    private var gen = 0

    /** ★ 连接身份【提成了 common 的纯函数 ✗】（★ 见 `ConnectionKey.kt` ✓）—— 那样它可测 ✓。 */
    internal fun currentKey(endpoint: String): String = connectionKey(endpoint, pin, token)

    internal fun maybeConnect() {
        // ⚠️ **探针**：终端空白那个问题（"已连接但终端一片空白、Server服务端一条 /term 都没有"）
        // 是**间歇性**的 ✓，靠肉眼复现很难。这两条 `Log.d` 把"早退"的两个出口说清楚，
        // 出问题时 `adb logcat -s AirTerminalDiag` 一眼就知道卡在哪个条件上 ✓。
        //
        // 留着的理由：这**一类**问题的代价很高（用户第一眼就是空白），而探针零成本。
        // 用 debug 级别，生产日志不会刷屏 ✓。
        // ⚠️⚠️ **闸门必须在【入口】** ✓✓（2026-09-26 修 ✓）：我先前只把闸门加在"2 秒自动重试"
        // 那一条路上 ✗ ⇒ **等于没加** ✓ —— 因为 `maybeConnect()` 还有【五个】调用点：
        // `host` / `port` / `pin` / `deviceId` / `token` 的 setProp 各一处 ✓，
        // 而 Kuikly 的 `attr{}` 会随响应式字段重跑 ✓ ⇒ **任何 prop 变化都会重新触发连接** ✗
        // （实测：主动断开后 40 秒，`/term attach` 又出现了 ✓）。
        // `autoReconnect = false` 的语义 = **用户主动断开，别再连** ✓
        // ⇒ 此时**任何**连接尝试都该被挡住 ✓（用户要重连就走连接流程，那里会置回 true ✓）。
        // ⚠️ 这三处 `AirTerminalDiag` 探针是**临时的** ✓（2026-09-26 加 ✓）：
        // 用来盯"自动重连开关"那一对相互拉扯的行为 ✓（主动断开不重连 ✓ / 被动掉线自愈 ✓）。
        // **两者都稳定之后就该删掉** ✗；`Log.d` 是 debug 级 ✓，生产日志不会刷屏 ✓，
        // 所以留到"下一次间歇问题也被解释掉"再删也安全 ✓。
        android.util.Log.d(
            "AirTerminalDiag",
            "maybeConnect 进入：autoReconnect=$autoReconnect 已连=$connected 端点=$connectedEndpoint",
        )
        if (!autoReconnect) {
            android.util.Log.d("AirTerminalDiag", "不连：用户已主动断开（autoReconnect=false）")
            return
        }
        if (host.isBlank()) {
            android.util.Log.d("AirTerminalDiag", "还没连：host 空（port=$port pin空=${pin.isBlank()} token空=${token.isBlank()}）")
            return
        }
        // 凭据：**连接码或设备令牌，有一个就行**。
        // 早先写的是 `pin.isBlank() → return`——那是只有连接码的年代。
        // 现在配对过的机器重连时 PIN 是空的、靠令牌认证，这条判断会让
        // 终端**永远连不上**（实测踩到：一直显示"终端已断开"）。
        if (pin.isBlank() && token.isBlank()) {
            android.util.Log.d("AirTerminalDiag", "还没连：host=$host port=$port 但 pin 与 token 都空")
            return
        }
        val endpoint = "$host:$port"
        val key = currentKey(endpoint)
        android.util.Log.d(
            "AirTerminalDiag",
            "要连：$endpoint（pin空=${pin.isBlank()} token空=${token.isBlank()}）" +
                if (key != connectedEndpoint) "（凭据变了 → 重连）" else "",
        )
        // 已经连上、或**正在连**同一个地址**且凭据也一样**，都不该再发起——
        // Kuikly 的 attr{} 会随响应式字段变化反复重跑，每次都设一遍这几个 prop。
        // 少了"正在连"这一条，一次连接还没落地就会再开第二条，
        // 旧的那条没人关 → Server服务端看到 attach/detach 反复抖（实测 12 条）。
        if (key == connectedEndpoint && (connected || connectingEndpoint == key)) return
        if (connected || connectedEndpoint.isNotEmpty()) reconnect(endpoint) else connect(endpoint, key)
    }

    internal fun reconnect(endpoint: String) {
        connectingEndpoint = null
        val old = socket
        val oldClient = client
        socket = null
        client = null
        connected = false
        scope?.launch {
            runCatching { old?.close() }
            runCatching { oldClient?.close() }
        }
        connect(endpoint, currentKey(endpoint))
    }

    internal fun connect(endpoint: String, key: String) {
        val myGen = ++gen
        android.util.Log.d("AirTerminalDiag", "connect() 被直接调用：$endpoint（gen=$myGen）")
        connectedEndpoint = key
        connectingEndpoint = key
        connected = true
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = s
        myScope = s
        s.launch {
            var http: HttpClient? = null
            try {
                // 领号后先核对一次：已被更新的一次连接顶替时，连 HttpClient 都不必建 ✓
                if (myGen != gen) return@launch
                val h = HttpClient { install(WebSockets) { maxFrameSize = Long.MAX_VALUE } }
                http = h
                val ws = h.webSocketSession(
                    // 带上 deviceId + 令牌：连接码是一次性的，/ws 已经用掉了它，
                    // 这里再用同一个码会被拒（表现成"已连接但终端一片空白"）
                    "ws://$host:$port/term?pin=$pin&cols=${colsOf()}&rows=${rowsOf()}" +
                        "&deviceId=${java.net.URLEncoder.encode(deviceId, "UTF-8")}" +
                        "&token=${java.net.URLEncoder.encode(token, "UTF-8")}",
                )
                // ⚠️ **握手期间又连过一次 ⇒ 这条是废的** ✓（2026-10-25 ✓）：
                // 不关的话它照样会 attach ✓ ⇒ daemon 会把活着的那条 PTY 关掉 ✗
                //（tmux 下只是多挂/重挂一次客户端 ✓；无 tmux 时 shell 与命令一起没 ✗）。
                if (myGen != gen) {
                    runCatching { ws.close() }
                    return@launch
                }
                client = h
                socket = ws
                onStatus("终端已连接 $host:$port")
                for (frame in ws.incoming) {
                    if (frame is Frame.Binary) {
                        val bytes = frame.readBytes()
                        // 模拟器非线程安全；喂字节与绘制都在主线程串行
                        withContext(Dispatchers.Main) {
                            onData(bytes)
                        }
                    }
                }
                // ⚠️ **只有"我还是当前这次连接"才有资格改顶栏** ✓（2026-10-25 ✓）：
                // 旧连接被顶替后 loop 也会结束 ✓，它那句"终端已断开"会把**新连接**的
                // "终端已连接"盖掉 ✗（实测：终端明明能敲命令，顶栏却写着已断开 ✓）。
                if (myScope === s) onStatus("终端已断开")
            } catch (e: Exception) {
                // 顶栏只说人话；原始异常留在日志里（`Network is unreachable` 这类英文
                // 直接印给用户，只会让人以为 App 坏了，而且会把顶栏挤成一长条）。
                // 被顶替的连接连这句都不报 ✓：那是我们自己关的，不是给用户看的故障 ✓。
                if (myScope === s) {
                    println("[term] 连接失败：${e::class.simpleName}: ${e.message}")
                    onStatus("终端断开，正在重连…")
                }
            } finally {
                // ⚠️ **单次连接的 HTTP 归它自己关**（原来只在 reconnect 时才关 ✗）
                runCatching { http?.close() }
                // ⚠️ **必须把"我以为还连着"清掉。**
                //
                // 这里是**Server服务端重启之后终端永远空白**的真因 ✓：
                // `connect()` 一开始就乐观地 `connected = true`，而**两个出口都没把它还原** ✗
                // → 之后每次 `maybeConnect()` 都命中"endpoint 没变 && 已连接"这条 → **直接早退**
                // → **再也不会重新 attach**（Server服务端那边一条 `/term` 日志都没有）。
                //
                // ⚠️⚠️ **判据必须是【这次 launch 的】scope** ✓✓（2026-10-25 修 ✓）：
                // 原来调 `scopeActive()` ✗ —— 它比的是**字段**（`scope === myScope`），
                // 而两者在每次 `connect()` 时**一起被换掉** ⇒ 旧的 job 也永远判成"当前" ✗
                // ⇒ 旧 job 收尾时把**新连接**刚登记的 socket/状态清空 ✗。
                //
                // 实测（2026-10-25 20:20:19 ✓）：弹键盘 → prop 重推 → pin/token 前后脚到 ⇒ 连开两条 ✓；
                // 旧那条收尾后顶栏变「终端已断开」✓（而 /term 明明活着、`echo term-alive` 有输出 ✓）、
                // 2 秒后又 attach 一条、**把刚 attach 的那条 PTY 关掉** ✓（daemon 连打两条
                // 「关掉了上一条还挂着的 PTY」✓）。tmux 会话没死 ✓，但客户端被无谓地重挂了一遍 ✓。
                if (myScope === s) {
                    connected = false
                    connectedEndpoint = ""
                    connectingEndpoint = null
                    socket = null
                    // ⚠️ **清理之后必须主动重试** ✓✓：光清理还不够 —— `maybeConnect()` 只在 Kuikly 重跑
                    // `attr{}` 设 prop 时才被调用 ✓，而**Server服务端重启并不会触发它** ✗ ⇒ 不重试就还是连不上 ✓。
                    // ★ 重试【怎么安排】是视图的事 ✗ —— 这里只说"我该重试了" ✓。
                    onRetryNeeded()
                }
                // 被顶替 / 视图已销毁 ⇒ 状态归新的那条管 ✓，这里什么都不碰 ✗
            }
        }
    }
}
