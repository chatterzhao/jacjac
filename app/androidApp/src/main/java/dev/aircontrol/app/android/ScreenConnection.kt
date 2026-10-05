package dev.aircontrol.app.android

import android.util.Log
import dev.aircontrol.app.terminal.connectionKey
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import io.ktor.websocket.close
import io.ktor.client.plugins.websocket.*

/**
 * **屏幕那条连接** ✓✓ —— 从 `AirScreenRenderView` 搬出来的（2026-10-05 ✓）。
 *
 * 接口只有四个回调 ✗：`geometry()` ／ `onFrame(bytes)` ／ `onCapability(text)` ／ `onStatus(msg)` ✓。
 * ★【**渲染态（`canvasValid` ／`canvasBitmap`）故意留在 View**】✗ —— 它属于「画」那一侧 ✓。
 */
internal class ScreenConnection(
    private val geometry: () -> Geometry,
    private val onFrame: (ByteArray) -> Unit,
    private val onCapability: (String) -> Unit,
    private val onStatus: (String) -> Unit,
    /** 连上之后【叫一声】✗（★ 看门狗【留在 View ✗ —— 它是界面定时器 ✓）。 */
    private val onConnected: () -> Unit = {},
) {

    /** 看门狗两个阈值 ✓（★ 从 View 搬来 ✓）。 */

    /** 日志标签 ✓（★ 跟着这几个方法走 ✓）。 */
    private val TAG = "AirScreen"

    /** 连接身份 ✓（★ 算它的那个纯函数在 common ✓）。 */
    private fun screenConnectionKey(endpoint: String): String = connectionKey(endpoint, pin, token)

    /** 几何三件套 ✓（★ 都由 View 提供 —— 是 Kuikly 给它的 ✓）。 */
    internal data class Geometry(val viewW: Int, val viewH: Int, val fit: Any?)

    internal var host: String = ""
    internal var port: Int = 8080
    internal var pin: String = ""
    internal var deviceId: String = ""
    internal var token: String = ""
    internal var maxWidth: Int = 1280
    internal var maxFps: Int = 5
    internal var quality: String = "normal"
    internal var gen: Int = 0
    internal var connected: Boolean = false
    internal var connectedEndpoint: String = ""
    internal var connectingEndpoint: String? = null
    internal var socket: DefaultClientWebSocketSession? = null
    internal var client: HttpClient? = null
    internal var scope: CoroutineScope? = null
    internal var myScope: CoroutineScope? = null
    internal var frameSeen: Boolean = false
    internal var stalledNotified: Boolean = false
    internal var lastFrameAtMs: Long = 0L
    internal var watchdogStarted: Boolean = false

    /**
     * 尝试连接。
     *
     * ⚠️ **每个属性 setter 都要调它**（host/port/pin/deviceId/token），
     * 不能只在 `pin` 那一支调。
     *
     * 这里踩过坑：原来只有 `pin` 触发，于是当 Kuikly 把属性**按别的顺序**传下来
     * （比如 pin 先到、host 还没到），这一次调用会因 host 为空**早退**，
     * 而之后再也没人叫它 —— 表现成"已连接但终端一直空白"，
     * 且Server服务端那边**一条 /term 日志都没有**（实测）。
     *
     * 每个分支都调一遍，顺序就无所谓了；[maybeConnect] 自己是幂等的。
     */
    internal fun maybeConnect() {
        if (host.isBlank()) return
        // 凭据：**连接码或设备令牌，有一个就行**。
        // 早先写的是 `pin.isBlank() → return`——那是只有连接码的年代。
        // 现在配对过的机器重连时 PIN 是空的、靠令牌认证，这条判断会让
        // 终端**永远连不上**（实测踩到：一直显示"终端已断开"）。
        if (pin.isBlank() && token.isBlank()) return
        val endpoint = "$host:$port"
        val key = screenConnectionKey(endpoint)
        android.util.Log.d(TAG, "要连：$endpoint（pin空=${pin.isBlank()} token空=${token.isBlank()})" +
            if (key != connectedEndpoint) "（凭据变了 → 重连）" else "")
        // 已经连上、或**正在连**同一个地址**且凭据也一样**，都不该再发起——
        // Kuikly 的 attr{} 会随响应式字段变化反复重跑，每次都设一遍这几个 prop。
        // 少了"正在连"这一条，一次连接还没落地就会再开第二条，
        // 旧的那条没人关 → Server服务端看到 attach/detach 反复抖（实测 12 条）。
        if (key == connectedEndpoint && (connected || connectingEndpoint == key)) return
        if (connected || connectedEndpoint.isNotEmpty()) reconnect(endpoint) else connect(endpoint, key)
    }

    /** 切设备 / 换凭据：断开旧的，连新的。 */
    /**
     * 画面看门狗：**新帧迟到超过 [STALL_MS]** ⇒ 提示一句人话 ✓ + 自动重连 ✓。
     *
     * ⚠️ **只在"自以为连着"时才开火** ✓ —— 正常断开/重连由 socket 那条路管 ✓，不在这里插一脚 ✗。
     */

    /**
     * 把一条屏幕 socket 连它的 client 一起关掉。
     *
     * ⚠️⚠️ **必须用一个【独立的、不会被取消的】scope** ✗✓（2026-09-27 修，实测踩到 ✓）：
     *
     * `WebSocketSession.close()` 是**挂起函数** ⇒ 只能 `launch` ✓；但**不能**借用
     * `scope` / `myScope` ✗ —— 那两个都可能在关闭之前就被取消（卸载时 `scope.cancel()` ✓、
     * 看门狗重连 ✓）⇒ 那样 `launch` 的 body **根本不会跑** ⇒ **旧 socket 没人关** ✗。
     *
     * 后果实测（2026-09-27 ✓）：一次开「屏幕」出现**两条** `/screen attach`，
     * 而关掉只有**一条** `/screen detach` ⇒ **净漏一条** ✓；而 daemon 侧
     * **每个 WS 各起一条采集流**（`Main.kt:1484` ✓）⇒ 漏掉的那条**继续采、继续发** ✗
     *（每次截屏 85~130ms ≈ 半个 CPU 核 ✓ —— 而这正是"省电就靠它"要防的事 ✗）。
     */
    internal fun closeScreenSocketQuietly(
        old: DefaultClientWebSocketSession?,
        oldClient: HttpClient?,
    ) {
        runCatching { oldClient?.close() }      // `HttpClient.close()` 不是挂起函数 ✓
        if (old == null) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { old.close() }
        }
    }

    internal fun reconnect(endpoint: String) {
        connectingEndpoint = null
        val old = socket
        val oldClient = client
        socket = null
        client = null
        connected = false
        /* ★ 帧状态【留在 View】✗ ⇒ 由 onFrame 那侧管 ✓ */
        /* ★ 同上 ✓ */
        // ⚠️ **不能借 `scope` 来关** ✗（2026-09-27 修【第二处】漏 ✓）：
        // 它可能已经被取消过（上一次卸载 ✓ / 看门狗 ✓）⇒ `launch` 的 body
        // **根本不会跑** ⇒ 旧 socket 没人关 ✗
        //（实测：一次开视图出现**两条** `attach`，而关掉只有**一条** `detach` ✓）。
        closeScreenSocketQuietly(old, oldClient)
        connect(endpoint, screenConnectionKey(endpoint))
    }

    internal fun connect(endpoint: String, key: String) {
        val myGen = ++gen          // ⚠️ 领号 ⇒ launch 回来要核对（见 [gen] 的注释 ✓）
        connectedEndpoint = key
        onConnected()
        connectingEndpoint = key
        connected = true
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = s
        myScope = s
        s.launch {
            try {
                val http = HttpClient { install(WebSockets) { maxFrameSize = Long.MAX_VALUE } }
                if (myGen != gen) {            // 过期了 ⇒ 自己收拾，别占着 daemon 那条流 ✗
                    runCatching { http.close() }
                    return@launch
                }
                client = http
                val ws = http.webSocketSession(
                    "ws://$host:$port/screen?pin=$pin&caps=jpeg&maxWidth=$maxWidth&maxFps=$maxFps&q=$quality" +
                        "&deviceId=${java.net.URLEncoder.encode(deviceId, "UTF-8")}" +
                        "&token=${java.net.URLEncoder.encode(token, "UTF-8")}",
                )
                if (myGen != gen) {            // 期间又连过一次 ⇒ 这条是废的，关掉 ✓
                    runCatching { ws.close() }
                    runCatching { http.close() }
                    return@launch
                }
                socket = ws
                // ⚠️ **新连接 ⇒ "见过帧"归零** ✓（2026-09-29 ✓）：不归零的话，重连之后
                // 共享侧会以为"画面已经有了" ✗ ⇒ 那块「画面还没来」永远不出现 ✓（等于白加 ✗）。
                frameSeen = false
                // ⚠️ **走共有层的词表** ✗✓（2026-09-30 改 ✓）—— 文案与原来**一字不差** ✓，
                //   但从此和 iOS 是**同一个函数**产出的 ✓（原来两端各写一份，然后漂移了 ✗）。
                onStatus(dev.aircontrol.app.view.ScreenStatusText.channelConnected(host, port))
                // ⭐ **主动要一次能力状态**（2026-09-26 加 ✓）：Server服务端在 attach 时就推过一帧 ✓，
                // 但它常常【早于本循环就绪】⇒ 丢了 ✗ ⇒ `canClick` 恒 false
                // ⇒ `onTouchEvent` 第一道门 `if (!canClick) return false` 把每次触摸都吞掉 ✓
                //（表现：点了没反应、日志一个字都没有 ✓）。
                // ⇒ 这里补要一次，Server服务端会再推一帧 ✓（见 `Main.kt` 里 `"state?"` 那一支 ✓）。
                // ⚠️ **必须【晚一点】发**（2026-09-26 修 ✓）：Server服务端是毫秒级回复 ✓，
// 若在这里直接发，回复会【早于下面的 `for (frame in ws.incoming)` 开始】到达 ✗ ⇒ 照样没人接 ✓
//（实测：Server服务端打了两次「推状态帧」✓，App 仍一条「能力」都没有 ✗ ⇒ 就是"要得太早"✓）。
// ⇒ 挪进一个协程、延迟 300ms ⇒ 那时循环已经在消费了 ✓。
// ⭐ **这条往返【留着】，不是补丁残留**（2026-09-26 决定 ✓）：
// 后来的排查证明：能力帧【本来就会到达】✓ —— 我之前判它"没到"✗，是因为 logcat 标签写错 ✓。
// 但它仍然值得留 ✓：Server服务端在 attach 那一刻推状态 ✓，若Client客户端读循环恰好晚一步，
// 帧就丢了 ✗（`SharedFlow` 无 replay ✓）⇒ 这一条"Client客户端主动来要"把那种时序不确定性【彻底消掉】✓，
// 代价只是一条几十字节的请求 ✓ ⇒ **用确定性换一点点流量，值** ✓。
launch {
                kotlinx.coroutines.delay(300)
                runCatching { ws.send(Frame.Text("""{"type":"state?"}""")) }
}
                for (frame in ws.incoming) {
                    if (frame is Frame.Binary) {
                        if (stalledNotified) {
                            // 画面回来了 ⇒ 把那句"卡住了"撤掉 ✓（发空字符串 ⇒ app 侧那行 vif 自动隐藏 ✓）。
                            stalledNotified = false
                            onStatus("")
                        }
                        lastFrameAtMs = System.currentTimeMillis()   // 看门狗的"还活着"信号 ✓
                        // ⭐ **本连接的第一帧 ⇒ 告诉共享侧一声** ✓✓（2026-09-29 加 ✓）：
                        // 共享侧那块「画面还没来」就靠这条信号自己消失 ✓（见 `AirScreenEvent.FRAME_ARRIVED` ✓）。
                        // ⚠️ 只在**第一次**发 ✓（每帧都发就是白刷事件通道 ✓）：判据是 `!frameSeen` ✓。
                        if (!frameSeen) {
                            frameSeen = true
                            onStatus(dev.aircontrol.app.view.AirScreenEvent.FRAME_ARRIVED)
                        }
                        val bytes = frame.readBytes()
                        // Bitmap 与 View 都不是线程安全的；解码贴图与绘制都在主线程串行
                        withContext(Dispatchers.Main) { onFrame(bytes) }
                    } else if (frame is Frame.Text) {
                        // 控制报文（目前只有「能不能点」那条）——**在后台线程处理**，
                        // 它要回调进 Kuikly，而主线程碰 Kuikly 必崩（见线程纪律那篇）。
                        onCapability(frame.readText())
                    }
                }
                onStatus("屏幕已断开")
            } catch (e: Exception) {
                onStatus("屏幕连接失败：${e.message}")
            } finally {
                // ⚠️⚠️ **必须把"我以为还连着"清掉** ✓✓（2026-09-26 加 ✓）——
                // 这里原来**连 `finally` 都没有** ✗：`connected` 一开始就乐观地设成 true ✓，
                // 于是第一次失败之后 **每一次 `maybeConnect()` 都命中"已连接"直接早退** ✗
                // → 屏幕页**永远**不会再 attach（真机实测：Server服务端一条 `/screen` 都没有 ✓）。
                if (myScope !== s) {
                    // 视图已销毁或已经换过一条连接 —— 那种情况下状态归新的那条管，别乱清
                } else {
                    val wanted = screenConnectionKey(endpoint)
                    connected = false
                    connectedEndpoint = ""
                    connectingEndpoint = null
                    socket = null
                    // 连接期间凭据变了（典型：永久码首连 → /ws 点头后发来设备令牌）→ 立刻重试 ✓
                    if (wanted != key) {
                        android.util.Log.d(TAG, "这次用的凭据已过期（token 到了）→ 立刻重连")
                        maybeConnect()
                    }
                }
            }
        }
    }

}
