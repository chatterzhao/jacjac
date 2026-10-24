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
    var myScope: CoroutineScope? = null
    var connectedEndpoint = ""
    var connectingEndpoint: String? = null
    var autoReconnect = true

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

    internal fun scopeActive(): Boolean = scope === myScope

    internal fun connect(endpoint: String, key: String) {
        android.util.Log.d("AirTerminalDiag", "connect() 被直接调用：$endpoint")
        connectedEndpoint = key
        connectingEndpoint = key
        connected = true
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = s
        myScope = s
        s.launch {
            try {
                val http = HttpClient { install(WebSockets) { maxFrameSize = Long.MAX_VALUE } }
                client = http
                val ws = http.webSocketSession(
                    // 带上 deviceId + 令牌：连接码是一次性的，/ws 已经用掉了它，
                    // 这里再用同一个码会被拒（表现成"已连接但终端一片空白"）
                    "ws://$host:$port/term?pin=$pin&cols=${colsOf()}&rows=${rowsOf()}" +
                        "&deviceId=${java.net.URLEncoder.encode(deviceId, "UTF-8")}" +
                        "&token=${java.net.URLEncoder.encode(token, "UTF-8")}",
                )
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
                onStatus("终端已断开")
            } catch (e: Exception) {
                // 顶栏只说人话；原始异常留在日志里（`Network is unreachable` 这类英文
                // 直接印给用户，只会让人以为 App 坏了，而且会把顶栏挤成一长条）。
                println("[term] 连接失败：${e::class.simpleName}: ${e.message}")
                onStatus("终端断开，正在重连…")
            } finally {
                // ⚠️ **必须把"我以为还连着"清掉。**
                //
                // 这里是**Server服务端重启之后终端永远空白**的真因 ✓：
                // `connect()` 一开始就乐观地 `connected = true`，而**两个出口都没把它还原** ✗
                // → 之后每次 `maybeConnect()` 都命中"endpoint 没变 && 已连接"这条 → **直接早退**
                // → **再也不会重新 attach**（Server服务端那边一条 `/term` 日志都没有）。
                //
                // 为什么难复现 ✓：重启 **App** 时视图是新的（`connected = false`）→ 一切正常 ✓；
                // 只有**Server服务端先死、后活**这条序列才会踩到 —— 我头几轮重复了 10 次"重启 App"，
                // 一次都没复现，就是没走这条序列 ✓。
                // ⚠️⚠️ **条件原来写反了** ✗✓（2026-09-26 修 ✓）—— 这是"Server服务端重启后终端永远空白"的
                // **另一半真因** ✓：`scopeActive()` 的语义是「**当前 scope 还是我这次 launch 用的那个**」
                // （即"没被更新的连接顶替"✓）。原来写 `if (!scopeActive())` ✗ ⇒ **只在被顶替之后才清理** ✓，
                // 而**正常的 socket 断开**（还是当前连接 ✓）**反而不清理** ✗✗ ⇒ `connected` 永远停在 true
                // ⇒ `maybeConnect()` 一直早退 ⇒ **永不重连** ✓。
                if (scopeActive() || scope == null) {      // 没被顶替就清理 ✓（视图已销毁也清一次，无害 ✓）
                    connected = false
                    connectedEndpoint = ""
                    connectingEndpoint = null
                    socket = null
                } else {
                    // ⚠️⚠️ **连接期间凭据变了 → 立刻用新凭据重试** ✓✓（2026-09-26 加 ✓）。
                    //
                    // 这是"**永久码首连 → 终端永远空白**"的另一半真因 ✓：
                    // 第一次用永久码连 `/term` 会被Server服务端拒 ✗（永久码在 /term 上不算数 ✓，
                    // 必须凭设备令牌 ✓ —— 这是对的设计 ✓）；而**同一时刻** `/ws` 刚拿到
                    // `paired{token}` ✓ → `token` 这个 prop 在"正在连"的时候就被设下来了 ✓
                    // → 那一次 `maybeConnect()` 命中"正在连同一条" → **早退** ✗；
                    // 等这次连接失败、状态被清干净之后，**再也没有人来叫我们** ✗ ——
                    // props 都已经设过了，Kuikly 不会再推一遍 ✓。
                    //
                    // 症状（真机实测 ✓）：App 显示「已连接 · 通用终端」✓，终端一片空白 ✗，
                    // 而Server服务端那边**一条 `/term` 日志都没有** ✓。
                    // 补这一句之后：失败收尾时发现"想要的凭据 ≠ 刚试过的凭据" → 立刻重连 ✓。
                    val wanted = currentKey(endpoint)
                    connected = false
                    connectedEndpoint = ""
                    connectingEndpoint = null
                    socket = null
                    if (wanted != key) {
                        android.util.Log.d("AirTerminalDiag", "这次用的凭据已过期（token 到了）→ 立刻重连")
                        maybeConnect()
                    }
                }
                                // ⚠️ **清理之后必须主动重试** ✓✓：光清理还不够 —— `maybeConnect()` 只在 Kuikly 重跑
                // `attr{}` 设 prop 时才被调用 ✓，而**Server服务端重启并不会触发它** ✗ ⇒ 不重试就还是连不上 ✓。
                // ★ 重试【怎么安排】是视图的事 ✗ —— 这里只说"我该重试了" ✓。
                onRetryNeeded()
            }
        }
    }
}
