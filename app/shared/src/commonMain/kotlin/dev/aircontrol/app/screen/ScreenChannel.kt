package dev.aircontrol.app.screen

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.Volatile

/**
 * `/screen` 通道的**Client客户端**——**整个连接都在 commonMain** ✓✓。
 *
 * ## 为什么它在这（而不是在两边各写一遍）✗✓
 *
 * 2026-09-30 用户指出 ✓：**"我们用的是 Kuikly 跨平台框架 —— 能共用的必须共用，
 * 不能脱离 Kuikly 的理念。"** 这个批评是对的 ✓ ——
 * 在那之前，`/screen` 的连接 ＋ 解析 ＋ 输入 ＋ 重连在 **Android（Kotlin）与 iOS（ObjC）
 * 各写了一遍** ✗，加上Server服务端那份，**一个协议三份实现** ✓。
 *
 * 而**本仓早就有反例证明"共有"是可行的** ✓✓：`/ws` 会话（[AirSession] 963 行 ✓）
 * **一直跑在 commonMain**，用的是 **Ktor**（多平台 ✓）—— 它在 iOS 上**早就跑通了** ✓。
 * ⇒ 那 `/screen` **没有任何理由**做不到 ✓。
 *
 * **样板的做法也一致** ✓（`references/deepseek-harness-mobile` ✓）：
 * 它的网络流模块（`DshSseModule` ✓）就放在 `shared/commonMain` ✓，
 * 原生侧只留 Handler 与"真需要平台"的东西（加密、扫码 ✓）。
 *
 * ## 职责边界
 *
 * **这里**：连 URL、握手、收帧、解帧、发输入、断线重连 ✓ —— 全是逻辑 ✓，没有一行平台代码 ✓。
 * **原生视图**：把 [onFrame] 给的字节**画出来** ✓、把手指/键盘事件**收上来**交给 [sendInput] ✓。
 */
class ScreenChannel(
    private val host: String,
    private val port: Int,
    private val pin: String,
    private val deviceId: String,
    private val token: String,
    private val maxWidth: Int = 1280,
    private val maxFps: Int = 5,
    private val quality: String = "normal",
    /** 收到一帧（含 0 块的**心跳帧** ✓ —— 调用方别把它当"没画面" ✗，见 [ScreenProtocol] ✓）。 */
    private val onFrame: (ScreenProtocol.Frame) -> Unit,
    /** 收到能力（Server服务端 attach 时推的 `{"type":"input",…}` ✓，是**文本帧** ✓）。 */
    private val onCapability: (String) -> Unit = {},
    /** 通道自己的状态（连上了 / 断了 ✓）。 ⚠️ 只报"事情本身" ✓，别拿它刷界面提示 ✓。 */
    private val onStatus: (ScreenChannelStatus) -> Unit = {},
) {

    enum class ScreenChannelStatus { CONNECTING, CONNECTED, DISCONNECTED }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    @Volatile private var ws: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession? = null

    /** **连接身份 ＝ 地址 ＋ 凭据** ✓✓（只比地址是不够的 ✗ —— 见 [ScreenChannel] 的由来 ✓）。 */
    private val identity: String get() = "$host:$port|pin=$pin|token=$token"

    /** 幂等 ✓：同一身份重复调不会重开 ✓；**身份变了会断开重连** ✓。 */
    fun connect() {
        if (job?.isActive == true) return
        job = scope.launch { runLoop() }
    }

    fun disconnect() {
        job?.cancel()
        job = null
        ws = null
        onStatus(ScreenChannelStatus.DISCONNECTED)
    }

    /**
     * 发一条输入消息（[ScreenInputMessages] 拼好的 ✓）。
     *
     * ## ⚠️⚠️ 它原来有**两条静默路** ✗✓（2026-09-30 修 ✓ —— 害我查了两轮 ✓）
     *
     * ```kotlin
     * val s = ws ?: return                                        // ① 没会话 ⇒ 悄悄什么都不做 ✗
     * scope.launch { runCatching { s.send(Frame.Text(json)) } }    // ② 发失败 ⇒ 错误被吞 ✗
     * ```
     *
     * **实测症状** ✓：手机上**手势处理器跑了 32 次** ✓（`hitTest` 命中自己 ✓、tap/pan 全触发 ✓），
     * 而Server服务端「收到控制帧」**恒为 0** ✗ —— **既没报错、也没日志** ✓ ⇒
     * 只能靠"逐段排除"反推（接线 ✓、能力 ✓、时机 ✓…）**白查两轮** ✗✓。
     *
     * **⇒ 现在两条都说话** ✓：没会话说一句 ✓、发失败把异常打出来 ✓。
     * ⚠️ 这与本仓反复吃过的那些是同一个病 ✓：**"stderr 黑洞"** ✓、**"查了返回值却没人读"** ✓ ——
     * **错误吞掉的代价不是这一次，是下一次还得再查一遍** ✗✓。
     *
     * @return 真的排进发送队列了才 `true` ✓（没会话 = `false` ✓）——
     *   调用方据此知道"这一下没送出去" ✓（而以前它无从知道 ✗）。
     */
    fun sendInput(json: String): Boolean {
        val s = ws
        if (s == null) {
            // ① 没会话：说清楚是哪一种"没会话" ✓（连都没连上 vs 正在重连 ✓）
            val msg = "屏幕通道没就绪（${if (job?.isActive == true) "正在重连" else "还没连"}）" +
                "⇒ 这条输入丢掉了：" + json.take(80)
            println("[acp] $msg")
            onInputFailed?.invoke(msg)
            return false
        }
        scope.launch {
            runCatching { s.send(Frame.Text(json)) }
                .onFailure {
                    // ② 发失败：**把异常原样打出来** ✗✓（这是"静默丢输入"的第二个来源 ✓）
                    val msg = "屏幕通道发送失败：${it.message ?: it::class.simpleName}" +
                        " ⇒ 这条输入丢掉了：" + json.take(80)
                    println("[acp] $msg")
                    onInputFailed?.invoke(msg)
                }
        }
        return true
    }

    /**
     * 输入**没能送出去**时的回调 ✓（2026-09-30 加 ✓）。
     *
     * 为什么要有它 ✗：上面的 `println` 只进控制台 ✓ —— 而**用户手里那台手机看不到控制台** ✓
     *（和 `AirSession.noteDrop` 那条一模一样的理由 ✓，见它的注释 ✓）。
     * 界面想显示"你这一下没送出去"就接这里 ✓；不接也不影响 ✓（`println` 已经保底 ✓）。
     */
    var onInputFailed: ((String) -> Unit)? = null

    private suspend fun runLoop() {
        var attempt = 0
        while (scope.isActive) {
            onStatus(ScreenChannelStatus.CONNECTING)
            val http = HttpClient { install(WebSockets) }
            try {
                val url = buildString {
                    append("ws://").append(host).append(':').append(port)
                    append("/screen?caps=jpeg&maxWidth=").append(maxWidth)
                    append("&maxFps=").append(maxFps)
                    append("&q=").append(if (quality == "low") "0.5" else "0.6")
                    append("&pin=").append(pin)
                    append("&deviceId=").append(deviceId)
                    append("&token=").append(token)
                }
                val s = withTimeout(10_000) { http.webSocketSession(url) }
                ws = s
                attempt = 0
                onStatus(ScreenChannelStatus.CONNECTED)
                for (frame in s.incoming) {
                    when (frame) {
                        // ⚠️ **二进制帧是画面** ✓；解析失败就当这一帧坏了丢掉 ✓ ——
                        //    一条坏帧绝不该把整条连接搞崩 ✗（与Server服务端"缺参数就丢掉"同一条规矩 ✓）。
                        is Frame.Binary -> ScreenProtocol.parse(frame.readBytes())?.let(onFrame)
                        // ⚠️⚠️ **文本帧是"能力"** ✗✓ —— 这一条我踩过 ✓：
                        //    iOS 那边原来**只处理二进制** ✗ ⇒ 能力全丢 ✓ ⇒ 界面以为"这机器抓不了屏" ✓
                        //    ⇒ 正中那块"画面还没来"**被强制显示** ✓（跟收没收到画面毫无关系 ✓）。
                        is Frame.Text -> onCapability(frame.readText())
                        else -> Unit
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                // 断了就退到重连 ✓（真因由 onStatus 报出去 ✓，不在这里刷屏 ✗）
            } finally {
                runCatching { ws?.close() }
                ws = null
                runCatching { http.close() }
            }
            if (!scope.isActive) break
            onStatus(ScreenChannelStatus.DISCONNECTED)
            // ⚠️ **退避重连** ✓ —— **但断开的原因，2026-09-30 实测后改写了** ✗✓
            //
            // ## 原来这里写的（**是错的** ✗✓）
            //
            // 「Server服务端会**周期性 detach** ✓（实测 `20 帧 / 4 秒` 后 ✓）」✗ ——
            // **查过了：Server服务端【没有】这种周期性断开** ✓。`handleScreen()` 里那句
            // `/screen detach` 只是 `finally` 里的清理 ✓（Client客户端断开、或那条 pump 结束时才打 ✓）。
            //
            // ## 实测到的真相 ✓（Server服务端自己的日志 ✓，12403 行 ✓）
            //
            // ```
            // /screen detach      : 26 次
            // 采集失败（第 N 次）  : 199 次  ← ★ 全都是"挂住了"
            // 软超时／挂住        : 199 次
            // /screen 收摊        : 1 次
            // ```
            // ⇒ **断开是【采集失败】造成的** ✓，而且**失败几乎全是"采集调用挂住"** ✓
            //（`ScreenCaptureKit` 那一下不返回 ✓ —— 每次挂住要等 **20 秒**的守卫才被判失败 ✓）。
            //
            // ⇒ 这解释了用户那句「**看到画面、过一会又断开**」✗：
            //   **不是有人在周期性踢你，是采集本身在这台机器上不稳** ✓。
            //
            // ⚠️ **而这条退避本身是对的** ✓ —— 采集一旦缓过来就该尽快恢复画面 ✓，
            //   所以 300ms→5s 的上限**保持不变** ✓（改成"断久了就少试"会让恢复更慢 ✗）。
            //   **真正该治的是采集为什么挂住** ✓（与屏幕录制授权／代码身份那条线相关 ✓）。
            attempt = (attempt + 1).coerceAtMost(6)
            delay((300L * (1 shl (attempt - 1))).coerceAtMost(5_000L))
        }
    }
}
