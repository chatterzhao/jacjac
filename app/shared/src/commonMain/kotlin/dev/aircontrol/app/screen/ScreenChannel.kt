package dev.aircontrol.app.screen

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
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

    private companion object {
        /** 通道实例计数器 ✓（诊断用 ✓，见 [instance] 的注释 ✓）。 */
        var instances = 0

        /**
         * **补要能力状态的节奏**（毫秒，逐次累加 ✓）。
         *
         * 为什么要补要 ✗：Server服务端在 `/screen` attach 那一刻推一帧能力 ✓，
         * 但那帧可能**早于读循环就绪**而丢掉 ✓（无 replay ✓）⇒ 界面以为"只能看" ✗
         * ⇒ 原生视图第一道门就把触摸吞掉 ✓（表现：点了没反应、日志一个字都没有 ✗）。
         * Android 那份连接早就有一条 300ms 的兜底 ✓（`ScreenConnection` ✓），
         * **而 iOS 走的这条共有层通道一直没有** ✗✓（2026-10-25 补 ✓）。
         *
         * 三次够不够 ✗：300ms 覆盖正常的"读循环就绪" ✓；后两次只用于
         * 极端网络或 Server服务端恰好卡在推帧上 ✓ —— **收到第一帧能力就停** ✓，
         * 所以正常情况下只会多出两条几十字节的请求 ✓。
         */
        val CAPABILITY_ASKS_MS = longArrayOf(300L, 1_200L, 2_500L)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    @Volatile private var ws: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession? = null

    /** 这条连接**收到过能力帧没有** ✓（决定还要不要补要 ✓，见 [CAPABILITY_ASKS_MS] ✓）。 */
    @Volatile private var capabilitySeen = false

    /** **连接身份 ＝ 地址 ＋ 凭据** ✓✓（只比地址是不够的 ✗ —— 见 [ScreenChannel] 的由来 ✓）。 */
    private val identity: String get() = "$host:$port|pin=$pin|token=$token"

    /**
     * **这条通道的实例号** ✓✓（2026-09-30 加 ✓，纯诊断 ✓）。
     *
     * 为什么需要它 ✗：真机上出现过「**`/screen attach` 两条、收到能力两次**」✓，
     * 而"报文到底写进了哪一条"**靠读代码推不出来** ✗✓ —— 只能让每条通道自报家门 ✓。
     * 它就是那个"数一数到底活着几条"的判据 ✓（同 `hitTest` 之于触摸 ✓）。
     */
    private val instance: Int = ++instances

    /** 正在运行的 [connect] 记下的身份 ✓ —— **用来判断"身份变了没"** ✓。 */
    private var liveIdentity: String? = null

    /**
     * 幂等 ✓：**同一身份**重复调不会重开 ✓；**身份变了会断开重连** ✓。
     *
     * ⚠️⚠️ **这句话原来只是文档** ✗✓（2026-09-30 修 ✓）：
     * 原来只有 `if (job?.isActive == true) return` ✗ —— **它根本没看 [identity]** ✓，
     * 而 `identity` 那个属性**全文件没人用过** ✓✓ ⇒ **"身份变了会重连"从来没发生过** ✗。
     *
     * **为什么这句非兑现不可** ✗：配对那一瞬间令牌才到 ✓ ⇒ 身份**必然变化** ✓ ⇒
     * 若这里不重连，那条通道就**一直拿着一次性码** ✓（它已经被 `/ws` 用掉了 ✓）⇒
     * 画面永远不来 ✓ —— 而这正是"配对成功后屏幕还是黑的"那条 ✓。
     */
    fun connect() {
        val want = identity
        if (job?.isActive == true) {
            if (liveIdentity == want) return                 // 同一身份，真的幂等 ✓
            // 身份变了 ⇒ **断开重连** ✓（而不是"当没听见" ✗）
            println("[acp] /screen 通道#$instance 身份变了（凭据换过）⇒ 重连 ✓")
            disconnect()
        }
        liveIdentity = want
        println("[acp] /screen 通道#$instance 连（$host:$port 凭据=${if (token.isNotEmpty()) "令牌" else "一次性码"}）✓")
        job = scope.launch { runLoop() }
    }

    fun disconnect() {
        // ⚠️⚠️ **必须先关 socket、再 cancel** ✗✓（2026-10-26 修 ✓，由 #13 的 E2E 抓到 ✓）：
        //   原来只 `job?.cancel()` + 把 ws 置空 ✗ ⇒ Ktor 的 WebSocket **没有立刻关** ✓
        //   ⇒ 服务端那边仍认为连着、继续推流 ✓（实测：切档后旧流还在打 `1470x956 @8fps`，
        //     新流 `280x182 @10fps` 同时存在 ✓ —— 三条流并行 ✓）。
        //   显式 close 才会发关闭帧并让引擎关连接 ✓。
        val s = ws
        ws = null
        if (s != null) {
            scope.launch {
                runCatching { s.close(CloseReason(CloseReason.Codes.NORMAL, "client-disconnect")) }
                    // 连关闭帧都发不出去（半死 socket）⇒ 直接取消会话，让引擎强拆 ✓
                    .onFailure { runCatching { s.cancel() } }
            }
        }
        job?.cancel()
        job = null
        liveIdentity = null
        println("[acp] /screen 通道#$instance 已断开 ✓（同时活着的还有几条？见其它通道的日志 ✓）")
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
            var asker: Job? = null
            try {
                // ⚠️ **URL 抽成纯函数** ✓✓（2026-10-25）：原来这段在循环里写死，
                //   而 q 写死成 `0.5 / 0.6` ✗ ⇒ 服务端只认 low/normal/high ⇒ **三档全落到 0.72** ✓。
                //   抽出来之后 [screenChannelUrl] 有单测钉住「q 是词、不是数字」 ✓。
                val url = screenChannelUrl(
                    host = host, port = port, maxWidth = maxWidth, maxFps = maxFps,
                    quality = quality, pin = pin, deviceId = deviceId, token = token,
                )
                val s = withTimeout(10_000) { http.webSocketSession(url) }
                ws = s
                attempt = 0
                capabilitySeen = false
                onStatus(ScreenChannelStatus.CONNECTED)
                // ⭐ **补要能力状态**（2026-10-25 加 ✓）：attach 那一帧可能早于本循环就绪而丢 ✓，
                //    丢了就整块屏幕"只能看"✗ ⇒ 按 [CAPABILITY_ASKS_MS] 补要，
                //    **收到第一帧能力就停** ✓（写清理由见那个常量的注释 ✓）。
                asker = scope.launch {
                    for ((i, gap) in CAPABILITY_ASKS_MS.withIndex()) {
                        delay(gap)
                        if (capabilitySeen || ws !== s || !isActive) return@launch
                        println("[acp] /screen 通道#$instance 补要能力状态（第 ${i + 1} 次）")
                        runCatching { s.send(Frame.Text("""{"type":"state?"}""")) }
                            .onFailure {
                                println(
                                    "[acp] /screen 通道#$instance 补要能力状态失败：" +
                                        (it.message ?: it::class.simpleName),
                                )
                            }
                    }
                }
                for (frame in s.incoming) {
                    when (frame) {
                        // ⚠️ **二进制帧是画面** ✓；解析失败就当这一帧坏了丢掉 ✓ ——
                        //    一条坏帧绝不该把整条连接搞崩 ✗（与Server服务端"缺参数就丢掉"同一条规矩 ✓）。
                        is Frame.Binary -> ScreenProtocol.parse(frame.readBytes())?.let(onFrame)
                        // ⚠️⚠️ **文本帧是"能力"** ✗✓ —— 这一条我踩过 ✓：
                        //    iOS 那边原来**只处理二进制** ✗ ⇒ 能力全丢 ✓ ⇒ 界面以为"这机器抓不了屏" ✓
                        //    ⇒ 正中那块"画面还没来"**被强制显示** ✓（跟收没收到画面毫无关系 ✓）。
                        is Frame.Text -> {
                            val json = frame.readText()
                            if (!capabilitySeen) {
                                capabilitySeen = true
                                println("[acp] /screen 通道#$instance 收到能力：" + json.take(160))
                            }
                            onCapability(json)
                        }
                        else -> Unit
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                // 断了就退到重连 ✓（真因由 onStatus 报出去 ✓，不在这里刷屏 ✗）
            } finally {
                asker?.cancel()
                runCatching { ws?.close() }
                ws = null
                capabilitySeen = false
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

// ═══════════════════════════════════════════════════════════════════════
// URL 构造 —— **必须是纯函数** ✓✓（2026-10-25 抽出来 ＋ 补单测）
// ═══════════════════════════════════════════════════════════════════════
//
// ## 为什么抽出来 ✗✓（这不是洁癖，是一条真 bug 逼出来的 ✓）
//
// 原来这段 URL 写在 [ScreenChannel.runLoop] 里，`q` 是这么拼的 ✗：
//
// ```kotlin
// append("&q=").append(if (quality == "low") "0.5" else "0.6")
// ```
//
// 而**服务端只认三个词**（`daemon/.../screen/FrameEncoder.kt` 的 `ScreenQuality.of`）：
// `low` → 0.40 / `normal` → 0.72 / `high` → 0.92；**认不出的（包括数字）一律 normal** ✓。
//
// ⇒ 实测（2026-10-25，模拟器 + 服务端 0.2.10）：
// ```
// 界面写着「画面 8fps · 原画」          ← 用户看到的
// /screen attach … 画质=0.72（q=0.6）   ← 服务端实际收到的
// ```
// ⇒ **原画跑 0.72；省流发 0.5，也落到 0.72** ⇒ 三档在服务端**完全一样** ✗✗。
//
// ## 判据
//
// · 词就原样发（`low` / `normal` / `high`）✓ —— 服务端认得；
// · 历史调用方可能传数字（0.5 / 0.6）✓ —— 按它**本来的意图**折算成词 ✓，
//   别把"0.6"静默成 normal（那正是这次的 bug 形态）✓；
// · 认不出的值不报错、退回 normal ✓（与旧行为一致 ✓，一个拼错的参数不该让屏幕流直接失败 ✓）。

/** 把画质值归一成服务端认的三个词之一 ✓（纯函数，单测钉住 ✓）。 */
internal fun normalizeScreenQuality(raw: String): String {
    val v = raw.trim().lowercase()
    return when {
        v == "low" -> "low"
        v == "high" -> "high"
        v == "normal" || v.isEmpty() -> "normal"
        else -> {
            // 旧写法发的是数字：0.5 = 省流、0.6 = 普通（见上面那段历史 ✓）。
            val d = v.toDoubleOrNull()
            if (d != null && d <= 0.55) "low" else "normal"
        }
    }
}

/** `/screen` 的连接 URL ✓（纯函数：给它参数，它给 URL ✓）。 */
internal fun screenChannelUrl(
    host: String,
    port: Int,
    maxWidth: Int,
    maxFps: Int,
    quality: String,
    pin: String,
    deviceId: String,
    token: String,
): String = buildString {
    append("ws://").append(host).append(':').append(port)
    append("/screen?caps=jpeg&maxWidth=").append(maxWidth)
    append("&maxFps=").append(maxFps)
    append("&q=").append(normalizeScreenQuality(quality))
    append("&pin=").append(pin)
    append("&deviceId=").append(deviceId)
    append("&token=").append(token)
}
