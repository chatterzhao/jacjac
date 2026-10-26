package dev.aircontrol.app.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.widget.Toast
import android.view.View
import com.tencent.kuikly.core.render.android.export.IKuiklyRenderViewExport
import com.tencent.kuikly.core.render.android.export.KuiklyRenderCallback
import dev.aircontrol.app.view.ScreenTap
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot
import dev.aircontrol.app.terminal.connectionKey

/**
 * 屏幕画面控件（Kuikly 自定义 View 的 Android 实现，ADR-10）。
 *
 * 自持到 daemon `/screen` 的 WebSocket——**像素不走 Kuikly 的属性/方法通道**
 * （那条通道不支持二进制）。与 [AirTerminalRenderView] 同一个模型：控件自己管自己的 socket。
 *
 * 职责边界（docs/remote-desktop-design.md §1）：
 * **只把块贴到 (x, y)**。不识别窗口、不解析文字、不做 UI 元素识别——
 * 屏幕上是什么应用，不由管道关心。
 *
 * 线格式：`[4B 大端头长度][头 JSON][各块 JPEG 载荷依次拼接]`。
 */
class AirScreenRenderView(context: Context) : View(context), IKuiklyRenderViewExport {

    private val conn by lazy {
        ScreenConnection(
            geometry = { ScreenConnection.Geometry(width, height, screenFit) },
            onFrame = { bytes -> compose(bytes); invalidate() },
            onCapability = { text -> handleControl(text) },
            onStatus = { msg -> notifyStatus(msg) },
            onConnected = { startWatchdog() },
        )
    }
    /** 重连期间为 false：页面保留，但触摸/打字/按键不写进死 socket。 */
    @Volatile
    private var inputEnabled: Boolean = true

    /** **触摸手势状态机** ✓✓（2026-10-05 从本文件搬进 `TouchGesture` ✓）。 */
    private val gestures by lazy {
        TouchGesture(
            context = context,
            frame = { canvasBitmap },
            geometry = { TouchGesture.Geometry(width, height, screenFit, screenOffX, screenOffY) },
            send = { json -> sendControl(json) },
            releaseIntercept = { parent?.requestDisallowInterceptTouchEvent(false) },
            cancelStartDrag = { },
            haptic = { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) },
            requestFocusIfNeeded = { requestFocus() },
            onRedraw = { invalidate() },
            onPan = { o -> panCallback?.invoke(o) },
            postDelayed = { r, ms -> postDelayed(r, ms) },
            holdIntercept = { parent?.requestDisallowInterceptTouchEvent(true) },
            cancelClearTap = { removeCallbacks(clearTap) },
            onOutsideTap = {
                // 用系统 Toast，别把顶栏的帧率/连状态挤掉；这条只活 2 秒。
                Toast.makeText(context, "点在黑边，未发送", Toast.LENGTH_SHORT).show()
            },
            superTouch = { e -> super.onTouchEvent(e) },
        )
    }

    /** 切设备 / 换凭据：断开旧的，连新的。 */
    /**
     * 画面看门狗：**新帧迟到超过 [STALL_MS]** ⇒ 提示一句人话 ✓ + 自动重连 ✓。
     *
     * ⚠️ **只在"自以为连着"时才开火** ✓ —— 正常断开/重连由 socket 那条路管 ✓，不在这里插一脚 ✗。
     */
    private fun startWatchdog() {
        if (watchdogStarted) return
        watchdogStarted = true
        postDelayed(object : Runnable {
            override fun run() {
                val ep = connectedEndpoint
                val now = System.currentTimeMillis()
                if (connected && ep.isNotEmpty() && lastFrameAtMs > 0 && now - lastFrameAtMs > STALL_MS) {
                    lastFrameAtMs = now      // 先推到当下，避免每 2 秒重复开火 ✓
                    stalledNotified = true
                    notifyStatus("画面卡住了，正在重连…")
                    reconnect(ep)
                }
                postDelayed(this, TICK_MS)
            }
        }, TICK_MS)
    }

    private var host: String
        get() = conn.host
        set(v) { conn.host = v }
    private var port: Int
        get() = conn.port
        set(v) { conn.port = v }
    private var pin: String
        get() = conn.pin
        set(v) { conn.pin = v }

    /**
     * 设备标识 + 设备令牌。
     *
     * **必须带**：连接码是一次性的，`/ws` 认证时已经把它用掉了；
     * 这条通道再用同一个码去连会被拒——表现成"已连接但终端一片空白"
     * （实测踩到，还是盯着渲染出来的界面才发现的：代码全对，屏幕是空的）。
     */
    private var deviceId: String
        get() = conn.deviceId
        set(v) { conn.deviceId = v }
    private var token: String
        get() = conn.token
        set(v) { conn.token = v }
    private var maxWidth: Int
        get() = conn.maxWidth
        set(v) { conn.maxWidth = v }
    private var maxFps: Int
        get() = conn.maxFps
        set(v) { conn.maxFps = v }
    private var quality: String
        get() = conn.quality
        set(v) { conn.quality = v }

    private var statusCallback: KuiklyRenderCallback? = null
    /**
     * ⭐ **画面被拖动了** ✓✓（2026-09-30 加 ✓ —— 只有 [ScreenFit.ORIGINAL] 那一档会调 ✓）。
     *
     * ⚠️ **这里只报"拖了多少"和"自己多大"** ✗✓ —— **边界是共有层算的** ✓
     *（`clampScreenOffset` ✓）：**原生不知道、也不该知道"能拖到哪儿"** ✓。
     */
    private var panCallback: KuiklyRenderCallback? = null

    // ── 画面看门狗（2026-09-26 加 ✓）──────────────────────────────────────────
    // 为什么需要 ✓：Server服务端的画面流会**间歇性停顿**（实测帧计数在
    // `1388→1779` 与 `1867→1867` 之间来回 ✓）—— 停顿期间面板里是**一张冻住的图** ✗，
    // 而"冻住"与"Server服务端电脑睡着了"在用户眼里**一模一样** ✗。所以这里主动察觉 ✓：
    // 超时没有新帧 ⇒ 说一句人话 ✓ + 自动重连 ✓。
    private companion object {
        /** 多久没有新帧就认为"卡住了"✓（实测停顿可达十几秒 ✓，6 秒足够保守 ✓）。 */
        const val STALL_MS = 6_000L
        /** 看门狗检查间隔 ✓。 */
        const val TICK_MS = 2_000L
    }

    private var lastFrameAtMs: Long
        get() = conn.lastFrameAtMs
        set(v) { conn.lastFrameAtMs = v }
    /** 是否已经就"这次停顿"报过一次 ✓ —— 用来在恢复时**把提示撤掉** ✓（不然它会一直挂着 ✗）。 */
    private var stalledNotified: Boolean
        get() = conn.stalledNotified
        set(v) { conn.stalledNotified = v }
    /**
     * **这一条连接里见过帧没有** ✓（2026-09-29 加 ✓）—— 只用来**发一次**"第一帧到了"的信号 ✓
     *（每帧都发就是白刷事件通道 ✗）。共享侧那块「画面还没来」靠它消失 ✓。
     */
    private var frameSeen: Boolean
        get() = conn.frameSeen
        set(v) { conn.frameSeen = v }
    private var watchdogStarted: Boolean
        get() = conn.watchdogStarted
        set(v) { conn.watchdogStarted = v }

    /**
     * 输入注入能力（Server服务端 attach 时推的 `{"type":"input"}`）转发给页面的回调。
     *
     * 与 [statusCallback] 一样，**从后台线程调**（socket 那条协程）——
     * 碰 Kuikly 的东西绝不能在主线程（见 `docs/kuikly-thread-discipline.md`）。
     */
    private var inputCallback: KuiklyRenderCallback? = null

    /**
     * **最近一次从Server服务端收到的能力** ✓✓（2026-09-26 加，真机定位 ✓）。
     *
     * 为什么必须有它 ✗：能力是Server服务端在 **attach 时推一次** ✓（走 [handleControl] ✓），
     * 而 Kuikly 侧的字段**默认是 false** ✓、**视图子树一重建就回到默认** ✗
     *（切视图 / 键盘弹起都会引起重建 ✓）→ 新注册回来的回调**永远等不到那一帧** ✗ →
     * 屏幕上就会出现「**只能看，点不动**」✓，并且**输入框整个消失** ✓
     *（`vif({ screenCanType })` ✓）。真机实测就是这个形状 ✓。
     *
     * 有了它 ✓：谁重新注册回调，就**立刻把最近一次能力喂给它** ✓ —— 重建不再丢状态 ✓。
     * 没收到过就保持 null ✓（那就什么都不做 ✓，**不猜、也不撒谎** ✓）。
     */
    private var lastCapability: Map<String, Any>? = null

    /**
     * 现在能不能点（Server服务端说的）。
     *
     * `@Volatile`：写在 socket 协程里，读在**主线程**的 `onTouchEvent` 里。
     * 默认 false = 不能点 —— **没拿到能力之前不假装能点**。
     */

    private var canClick: Boolean
        get() = gestures.canClick
        set(v) { gestures.canClick = v }

    /** 「去开权限」入口该不该出现（只有Server服务端说"那一页能解决"时才是 true）。 */

    private var canOpenSettings = false
    private var canCapture = true
    private var canOpenScreenSettings = false

    /**
     * 现在能不能打字（Server服务端说的）。
     *
     * 和 [canClick] 分开：能不能点 ≠ 能不能打字（虽然现在 macOS 上两者同源）。
     * Client客户端这一侧不接管输入框的显示与否 —— 那是页面的事（只看能力帧），
     * 这里留着只是为了日志与"发之前再确认一次"。
     */

    private var canType = false

    private var scope: CoroutineScope?
        get() = conn.scope
        set(v) { conn.scope = v }

    /**
     * 这次连接所属的 scope ✓ —— 配合 `myScope !== s` 判断"我是否还是当前那次连接" ✓
     * （退出时**只有还属于当前那次**才清状态 ✓：视图已销毁/已换连接时，
     * 那些字段归新的那条管 ✗，乱清会把新连接踩掉 ✓）。
     */
    private var myScope: CoroutineScope?
        get() = conn.myScope
        set(v) { conn.myScope = v }
    private var client: HttpClient?
        get() = conn.client
        set(v) { conn.client = v }
    private var socket: DefaultClientWebSocketSession?
        get() = conn.socket
        set(v) { conn.socket = v }
    private var connected: Boolean
        get() = conn.connected
        set(v) { conn.connected = v }
    private var connectedEndpoint: String
        get() = conn.connectedEndpoint
        set(v) { conn.connectedEndpoint = v }

    /**
     * **连接代际号** ✓✓（2026-09-27 加 ✓，修一个真漏 ✗）。
     *
     * 为什么需要它：`connect()` 里 `client` / `socket` **是在 `launch` 里才赋值的**（异步 ✓），
     * 而 `maybeConnect()` 会被【五个 attr setter】各调一次（`262/267/272/277/282` ✓）
     * ⇒ **凭据（token）后到 ⇒ key 一变 ⇒ `reconnect()`** ✓，而那一刻 `socket` 还是 `null`
     * ⇒ **`reconnect()` 没有旧的可关** ⇒ **第一条 socket 没人关** ✗。
     *
     * 实测（2026-09-27 ✓）：一次开「屏幕」⇒ `21:13:30 /screen attach` **两条**，
     * 而关掉只有**一条** `detach` ⇒ **净漏一条**，那条流**继续采、继续发** ✗
     *（跑 40 秒仍多出 3 条统计行 ✓）。
     *
     * 修法：每次 `connect()` 领一个号 ✓；`launch` 回来先看号**还是不是自己的** ✓ ——
     * **不是就自己关掉** ✓（标准的「过期请求自己清理」写法 ✓）。
     */
    private var gen: Int
        get() = conn.gen
        set(v) { conn.gen = v }

    // ── 触摸 → 点击 ──

    /** 一次「点」的判定：按下到抬起之间没有明显移动才算（否则那是在滚动/拖）。 */

    /**
     * 手指底下那个圈。
     *
     * 为什么值得画：这个项目被反馈过一次「点了感觉没点到」✗。屏幕上的点击尤其如此 ——
     * 它要经过一条网络到另一台机器，**这边不给反馈，用户就不知道那一下到底发出去没有**。
     */
    private var tapX: Float
        get() = gestures.tapX
        set(v) { gestures.tapX = v }
    private var tapY: Float
        get() = gestures.tapY
        set(v) { gestures.tapY = v }
    private val tapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.argb(220, 255, 255, 255)
    }
    /** ★ 清掉那次点击的落点 ✓（★ 双向 ＋ 被 `新类` 块引用 ⇒ 留在这儿 ✓）。 */
    private val clearTap: Runnable
        get() = gestures.clearTap

    /** 正在连的地址（连接异步，"连上之前"这段时间也得挡住重复发起）。 */
    private var connectingEndpoint: String?
        get() = conn.connectingEndpoint
        set(v) { conn.connectingEndpoint = v }

    /** 画布：所有块贴在这上面，由它承当前画面。 */
    private var canvasBitmap: Bitmap? = null
    private var lastLogW = -1
    private var lastLogH = -1
    private var lastLogPaneW = -1
    private var lastLogPaneH = -1
    private var canvasValid = false
    private var keyframePending = false

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val srcRect = Rect()
    private val dstRect = RectF()

    init {
        // ⭐ **必须可聚焦、且在触摸模式下可聚焦**（2026-09-26 补 ✓）：
        // objective ④ 要求"最后点的那块拥有输入"✓ —— 终端侧早就设了这两行 ✓
        //（`AirTerminalRenderView` 的 `isFocusable = true` / `isFocusableInTouchMode = true` ✓），
        // **而画面侧一直没设** ✗ ⇒ 它拿不到焦点 ⇒ `onFocusChanged` 永不触发
        // ⇒ 「键盘输入 → 屏幕区」这条提示【永远不出现】✗（实测：交替点两边都不出 ✓）。
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(Color.BLACK)
        // ⚠️⚠️ **必须显式声明"可点/可聚焦"** ✗✓（2026-09-26 实测 ✓）：
        // Kuikly 的容器会先过一遍触摸 ✓，而一个既不可点也不可聚焦的子 View 往往**收不到**
        // `onTouchEvent` ✗ —— 表症正是"桌面好好画出来了、点哪儿都没反应" ✓：
        // 控件可见 ✓、`dumpsys` 里它的边界也对 ✓（`AirScreenRenderView{… 0,636-998,1180}` ✓），
        // 但触摸探针**一行都不打** ✗（我是靠这行探针才分清"没点到"和"canClick=false"的 ✓）。
        //
        // 终端控件那边一直有这两句 ✓（所以它一直能收按键 ✓，见 AirTerminalRenderView.init ✓）；
        // 屏幕控件当初漏了 ✗ —— 这就是"点一下/拖动/打进去"全都石沉大海的真因 ✓。
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true
    }

    // ---- Kuikly 属性 / 方法 ----

    override fun setProp(propKey: String, propValue: Any): Boolean = when (propKey) {
        "host" -> {
            host = propValue as? String ?: ""
            maybeConnect()
            true
        }
        "port" -> {
            port = (propValue as? Number)?.toInt() ?: 8080
            maybeConnect()
            true
        }
        "pin" -> {
            pin = propValue as? String ?: ""
            maybeConnect()
            true
        }
        "deviceId" -> {
            deviceId = propValue as? String ?: ""
            maybeConnect()
            true
        }
        "token" -> {
            token = propValue as? String ?: ""
            maybeConnect()
            true
        }
        "inputEnabled" -> {
            inputEnabled = propValue as? Boolean ?: true
            true
        }
        "maxWidth" -> {
            maxWidth = (propValue as? Number)?.toInt() ?: 1280
            true
        }
        // 画质档位（low/normal/high）。**老调用方不设它** → 用 normal，
        // 于是 URL 里不带 q，Server服务端按默认档处理 ✓（行为与以前完全一致 ✓）。
        "quality" -> {
            quality = (propValue as? String)?.takeIf { it.isNotBlank() } ?: "normal"
            true
        }
        // ⭐ 画面怎么放 ✓（走**既有的属性链** ✓，和 maxFps/quality 一样 ✓）——
        //   ⚠️ **取值只许由共有层的 `ScreenFit.wire()` 产出** ✗✓，这里不写字面量 ✓，
        //   还原也走 `fromWire` ✓（一处定义、三处引用 ✓；写歪一个字母的表现是"某一档静默失效" ✗，
        //   没有报错 ✓）。
        // ⭐ **拖动回报的通道** ✓（只有 ORIGINAL 那一档会用到 ✓）。
        "screenPan" -> {
            panCallback = propValue as KuiklyRenderCallback
            true
        }
        // ⭐ **画面滚到哪儿了** ✓（只有 ORIGINAL 那一档会非 0 ✓）。
        //   ⚠️ 状态在 Kuikly 那侧 ✓，这里只是"收到就用" ✓（见 `AirScreenAttr.offX` 的注释 ✓）。
        "offX" -> {
            screenOffX = (propValue as? Number)?.toFloat() ?: 0f
            true
        }
        "offY" -> {
            screenOffY = (propValue as? Number)?.toFloat() ?: 0f
            true
        }
        "fit" -> {
            screenFit = dev.aircontrol.app.view.ScreenFit.fromWire(propValue as? String ?: "")
            true
        }
        "maxFps" -> {
            maxFps = (propValue as? Number)?.toInt() ?: 5
            true
        }
        "status" -> {
            statusCallback = propValue as KuiklyRenderCallback
            true
        }
        "input" -> {
            inputCallback = propValue as KuiklyRenderCallback
            // ⚠️⚠️ **重建后立刻重放最近一次能力** ✓✓（见 [lastCapability] 的注释 ✓）——
            // 不重放的话，这一份新回调会一直等到"下一次Server服务端推能力" ✓，而那只在 attach 时发生 ✗。
            lastCapability?.let { cap -> inputCallback?.invoke(cap) }
            true
        }
        else -> super.setProp(propKey, propValue)
    }

    override fun call(method: String, params: String?, callback: KuiklyRenderCallback?): Any? =
        when (method) {
            "reconnectNow" -> {
                if (host.isNotBlank()) reconnect("$host:$port")
                null
            }
            // ⭐ 输入模式开关 ✓（触摸 / 光标 ✓，见 docs/input-ux.md ✓）
            "inputMode" -> {
                cursorMode = runCatching {
                    org.json.JSONObject(params ?: "{}").optBoolean("cursor", false)
                }.getOrDefault(false)
                null
            }
            "keyframe" -> {
                sendKeyframe()
                null
            }
            // 请Server服务端打开「屏幕录制」设置页 ✓（和上面那条对称 ✓ —— 采集缺权限时用户唯一的出路 ✓）
            "screen-permission" -> {
                android.util.Log.d(TAG, "请Server服务端打开屏幕录制权限设置页")
                sendControl("""{"type":"screen-permission"}""")
                null
            }
            // 请Server服务端打开「辅助功能」设置页（缺权限时用户唯一的出路）
            "input-permission" -> {
                android.util.Log.d(TAG, "请Server服务端打开输入权限设置页")
                sendControl("""{"type":"input-permission"}""")
                null
            }
            // 把一段文字打进Server服务端的当前焦点（Stage B 的 `text` 事件）。
            //
            // params 是 `{"text":"…"}`（Kuikly 侧转义过）。解出来之后再**用 org.json 重新拼**
            // 要发出去的报文 —— 转义有两道，是因为中间隔了一层 Kuikly 的字符串参数；
            // 少一道的表现都是"Server服务端收到半句话"，而用户看到的是"打了没反应"。
            "type" -> {
                val value = runCatching { JSONObject(params ?: "{}").optString("text") }
                    .getOrNull()
                    .orEmpty()
                if (value.isNotEmpty()) {
                    android.util.Log.d(TAG, "打字 → Server服务端 ${value.length} 个字符")
                    // ⚠️⚠️ **mods 必须一起透传** ✓✓（2026-09-26 修，真机实测暴露 ✓）：
                    // Kuikly 侧在**带修饰键**时会多发一个 `"mods":[…]` ✓（见 `screenTypeParams` ✓），
                    // 而这里原来**只搬了 text、把 mods 丢了** ✗ →
                    // 表现是"屏幕上的 CTRL 明明亮着 ✓，打 a 发出去的还是普通打字" ✓
                    //（Server服务端日志 `/screen 打字 1 个字符：a` ✗，而不是 `/screen 按键组合 ctrl+a` ✓）。
                    // 这类"中间层把字段吃掉"的 bug 最难查 ✓ —— 两头各自的代码看着都是对的 ✓。
                    val msg = JSONObject().put("type", "text").put("text", value)
                    runCatching { JSONObject(params ?: "{}").optJSONArray("mods") }
                        .getOrNull()
                        ?.takeIf { it.length() > 0 }
                        ?.let { msg.put("mods", it) }
                    sendControl(msg.toString())
                }
                null
            }
            // 具名按键（ESC/TAB/方向键/回车…）。params 就是**名字本身**；
            // 报文用 org.json 拼（名字虽然是自己写的常量，但没理由在这儿手写转义）。
            "key" -> {
                // params 有两种形态：老的**裸名字**（"TAB"），和带修饰键的 JSON
                // （`{"name":"TAB","mods":["shift"]}`）。两种都要认 ——
                // 只认新的话，旧版本的调用方会静默失效 ✗。
                val raw = params.orEmpty()
                val name: String
                val mods: List<String>
                if (raw.startsWith("{")) {
                    val o = runCatching { JSONObject(raw) }.getOrNull()
                    name = o?.optString("name").orEmpty()
                    mods = o?.optJSONArray("mods")?.let { arr ->
                        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { m -> m.isNotEmpty() } }
                    }.orEmpty()
                } else {
                    name = raw
                    mods = emptyList()
                }
                if (name.isNotEmpty()) {
                    android.util.Log.d(TAG, "按键 → Server服务端 $name" + if (mods.isEmpty()) "" else "（修饰键 $mods）")
                    val frame = JSONObject().put("type", "key").put("name", name)
                    if (mods.isNotEmpty()) {
                        frame.put("mods", org.json.JSONArray(mods))
                    }
                    sendControl(frame.toString())
                }
                null
            }
            else -> super.call(method, params, callback)
        }

    // ---- 连接 ----

    /**
     * **连接身份 = 地址 + 凭据** ✓✓（2026-09-26 加 —— 与终端那边同一个坑 ✓）。
     *
     * `/screen` 的凭据规矩与 `/term` 一样 ✓：**永久码不算数，必须凭设备令牌** ✓
     *（永久码在 `/ws` 上要过Server服务端点头 ✓，这两个通道直接认它就等于绕过了那个点头 ✗ ——
     * 这是**对的设计** ✓）。而Client客户端**第一次**连的时候手上还没有令牌 ✓ →
     * 第一次必然被拒 ✓ → 之后 `/ws` 发来 `paired{token}` ✓ → 该拿令牌重连 ✓。
     *
     * 只比 `host:port` 的话，这一步**不会触发重连** ✗（真机实测：`/screen` 在Server服务端
     * **一条 attach 都没有** ✓，而手机上的屏幕页一直空着 ✗）。
     */
    private fun screenConnectionKey(endpoint: String): String = connectionKey(endpoint, pin, token)

    // ---- 贴块 ----

    private fun compose(bytes: ByteArray) {
        // ⚠️⚠️ **拆帧在共有层** ✓✓（2026-09-30 拽回来 ✓）——
        // 大端读长度 ✓、切 JSON 头 ✓、数块 ✓ 原来这里自己写了一份 ✗，
        // iOS 也有一份 ✗，Server服务端还有第三份 ✓ ⇒ **一个协议三份实现** ✓。
        // 现在只调 `ScreenProtocol.parse` ✓ —— 它与Server服务端 `pack()` 逐字对齐 ✓，还有单测钉着 ✓
        //（`ScreenProtocolTest` ✓：大端 ✓、**0 块帧是心跳不是坏帧** ✓）。
        // **本方法剩下的职责**：把块**画出来** ✓ —— 那才是必须留在原生的事 ✓。
        val frame = dev.aircontrol.app.screen.ScreenProtocol.parse(bytes) ?: return
        val header = frame.header
        val payload = frame.payload

        // 没有基线却收到增量帧：往空画布上贴只会得到一张错图。
        // 正确做法是请求关键帧（协议里的 `full` 就是为这个存在的）。
        if (!header.full && !canvasValid) {
            sendKeyframe()
            return
        }

        val w = header.width
        val h = header.height
        // ⚠️ **必须夹住上界**，不能只判正负。
        //
        // 宽高来自帧头（Server服务端给的），而 Bitmap.createBitmap(w,h,ARGB_8888) 会按
        // w*h*4 **立刻分配**。以前只判 `w <= 0 || h <= 0`，于是一个 100000×100000
        // 的帧头就能让主线程抛 OutOfMemoryError —— 那是 Error，外层只 catch
        // Exception，进程直接挂。maxWidth=1280 只是**发给Server服务端的请求**，
        // 从来不是对**收到的**帧的约束。
        if (w <= 0 || h <= 0) return
        if (w > MAX_FRAME_DIM || h > MAX_FRAME_DIM || w.toLong() * h > MAX_FRAME_PIXELS) {
            // 超限丢帧并要求关键帧（按 protocol.md §1，坏帧降级跳过，不断流）
            keyframePending = true
            sendKeyframe()
            return
        }

        var target = canvasBitmap
        if (header.full || target == null || target.width != w || target.height != h) {
            target = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            canvasBitmap = target
            canvasValid = true
            keyframePending = false
        }

        // ⚠️ **0 块 = 心跳** ✓✓（画面静止时Server服务端会定期发一个没块的帧 ✓）——
        // 共有解析器对它会给出**空列表** ✓ ⇒ 这里什么都不画 ✓，但**绝不返回/断流** ✗
        //（"看一会儿就断"那类反馈的一半就在这 ✓）。
        val tiles = header.tiles
        val target0 = target ?: return
        val gc = Canvas(target0)
        for (t in tiles) {
            val off = t.off
            val len = t.len
            if (off < 0 || len <= 0 || off + len > payload.size) continue
            val decoded = runCatching { BitmapFactory.decodeByteArray(payload, off, len) }.getOrNull() ?: continue
            gc.drawBitmap(decoded, t.x.toFloat(), t.y.toFloat(), paint)
            decoded.recycle()
        }
    }

    private fun sendKeyframe() {
        if (keyframePending) return
        if (socket == null) return
        keyframePending = true
        sendControl(dev.aircontrol.app.screen.ScreenInputMessages.keyframe())
    }

    /**
     * 发一条 `/screen` 控制报文。
     *
     * socket 不在就**丢掉**：这条通道是尽力而为的（画面本身断了，控制报文也没有意义），
     * 而让调用方到处判空只会把错误处理撒得到处都是。
     */
    /**
     * 发一条控制帧 ✓。
     *
     * ⚠️⚠️ **不许静默失败** ✗✓（2026-09-26 修 ✓）：原来是
     * `val ws = socket ?: return` + 协程里 `runCatching { ws.send(...) }` ✗ ——
     * 于是"socket 为空 / 协程已停 / send 抛异常"这三种情况**全都无声无息** ✓。
     * 真机上就是这样：App 日志明明写着「打字 → Server服务端 10 个字符」✓，
     * 而Server服务端**一个字都没收到** ✗、也不报错 ✓ —— 排查时只能靠猜 ✗。
     *
     * 现在三种情况各留一条 warning ✓（`AirScreenTap` 这个 tag 一 grep 就知道卡在哪一步 ✓）。
     */
    private fun sendControl(text: String) {
        if (!inputEnabled && (text.contains("\"type\":\"text\"") || text.contains("\"type\":\"key\""))) {
            return
        }
        val ws = socket
        if (ws == null) {
            android.util.Log.w(TAG, "控制帧没发出去：socket 为空（还没连上或已断开）")
            return
        }
        val s = scope
        if (s == null || !s.isActive) {
            android.util.Log.w(TAG, "控制帧没发出去：scope 已停（换过连接或视图已销毁）")
            return
        }
        s.launch {
            runCatching { ws.send(Frame.Text(text)) }
                .onFailure { android.util.Log.w(TAG, "控制帧发失败：${it.message}", it) }
        }
    }

    private var cursorMode: Boolean
        get() = gestures.cursorMode
        set(v) { gestures.cursorMode = v }

    /**
     * ⭐ **画面怎么放进控件** ✓✓（2026-09-30 加 ✓ —— 治"点不动" ✓，见 `ScreenFit`）。
     *
     * ⚠️ **默认 `FIT`** ✓（= 一直以来的行为 ✓）—— 页面没设过时保持它 ✓。
     */
    private var screenFit = dev.aircontrol.app.view.ScreenFit.FIT
    /** **画面滚到哪儿了** ✓（只有 `ORIGINAL` 那一档会非 0 ✓）。 */
    private var screenOffX: Float
        get() = gestures.screenOffX
        set(v) { gestures.screenOffX = v }
    private var screenOffY: Float
        get() = gestures.screenOffY
        set(v) { gestures.screenOffY = v }

    /**
     * ⭐ **有意保留的 debug 日志** ✓✓（2026-09-26 ✓，roadmap #469 ✓）：报出画面区**当前**的几何 ✓。
     *
     * 为什么留着 ✗：这个视图的位置**随"键盘是否弹起 / 面板是否打开"在变** ✓
     *（实测 y 在 946 ↔ 902 ↔ 946 之间跳 ✓），而自动化测试要点它 ——
     * 靠目测截图或复用旧坐标已经**栽过三次** ✗✓。用 `Log.d` 级别 ✓：平时不吵 ✓、
     * `adb logcat -s AirControl` 一喊就有 ✓。
     */
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        // ⚠️ **用 TAG，别再写字面量**（2026-09-26 统一 ✓）：
        // 这里原来是字面量 `"AirControl"` ✗，而本文件其余日志用 `TAG = "AirScreenTap"` ✓ ⇒
        // 同一个文件【两条日志通道】、只差几个字母 ✗ ⇒ 我用 `logcat -s AirControl` 过滤时，
        // `handleControl` 那行「能力：click=…」【永远看不到】✗ ⇒ 据此误判了二十轮 ✓。
        android.util.Log.d(
            TAG,
            "screen view geometry: ${w}x$h at (${loc[0]},${loc[1]})",
        )
    }

    /**
     * ⭐ **焦点归属：让用户一眼看出"手机键盘现在打进哪一块"** ✓✓（2026-09-26 加 ✓，用户提的 ✓）。
     *
     * 用户原话 ✓：「终端模式和屏幕模式分屏时，手机键盘到底焦点在哪个输入框 ✓，
     * 或者怎么判断失焦 ✓ —— 用户即使分屏，还是**最后焦点点那边输入在哪边** ✓」。
     * 规矩本来就是 Android 的规矩 ✓（**最后点的那个拿焦点** ✓，两个视图都会 `requestFocus()` ✓）；
     * 缺的只是**让人看得见** ✗ → 焦点一变就推一句状态提示 ✓（复用现成的 status 通道 ✓，零新管道 ✓）。
     */
    override fun onFocusChanged(
        focused: Boolean,
        direction: Int,
        previouslyFocusedRect: android.graphics.Rect?,
    ) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        if (focused) notifyStatus("键盘输入 → 屏幕区")
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!inputEnabled) return false
        // ★ 触摸状态机已搬进 `TouchGesture`（2026-10-05）—— 这里只转调。
        return gestures.handle(event)
    }

    /**
     * `/screen` 上的控制报文（文本 JSON）。
     *
     * 目前只有一条：Server服务端 attach 时推的**输入注入能力** ——
     * 能不能点、不能的话缺什么、以及要不要给「去开权限」。
     */
    private fun handleControl(text: String) {
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (obj.optString("type") != "input") return
        val click = obj.optJSONObject("click")
        val type = obj.optJSONObject("text")
        // 采集这一半 ✓（2026-09-25 加）：缺屏幕录制权限时，用户以前在手机上什么也看不到 ✗ ——
        // 现在Server服务端把「能不能采集 / 为什么不能 / 去开权限那一页能不能解决」一起推过来 ✓。
        val screen = obj.optJSONObject("screen")
        canClick = click?.optBoolean("available") ?: false
        canOpenSettings = click?.optBoolean("openSettings") ?: false
        canType = type?.optBoolean("available") ?: false
        canCapture = screen?.optBoolean("available") ?: true
        canOpenScreenSettings = screen?.optBoolean("openSettings") ?: false
        val reason = click?.optString("reason").orEmpty()
        val typeReason = type?.optString("reason").orEmpty()
        val captureReason = screen?.optString("reason").orEmpty()
        // ⭐ **"键盘会注进哪"** ✓✓（2026-09-26 加）：Server服务端在状态帧**顶层**推的 ✓
        //（`screenStateFrame` 里的 `put("foreground", …)` ✓）—— 注意它**不在** `click`/`text`/`screen`
        // 那三个嵌套对象里 ✗，所以要从 `obj` 直接取 ✓。
        // 空串 = Server服务端没拿到（Wayland / 无图形会话 / 还没 attach ✓）⇒ 界面不显示那一句 ✓。
        val foreground = obj.optString("foreground").orEmpty()
        // ⚠️ **采集这一半也要打出来** ✓✓（2026-09-29 加 ✓）：排查"连上了但没画面"时，
        // 最要紧的一条就是"Server服务端到底说自己能不能采集" ✗ —— 原来这行只打点击/打字 ✓，
        // 于是只能靠**猜**（实测：我为此多跑了一轮 ✗）。判据是**Server服务端给的那个布尔** ✓。
        android.util.Log.d(
            TAG,
            "能力：click=$canClick openSettings=$canOpenScreenSettings type=$canType " +
                "capture=$canCapture 因为 captureReason=$captureReason | clickReason=$reason",
        )
        // ⚠️ 这条是在 socket 协程上（后台线程）调的 —— 只有后台线程才准碰 Kuikly。
        // ⚠️ **先记账、再回调** ✓（顺序要紧：回调里可能又触发重建 ✓，那时要能立刻重放 ✓）
        val capability = mapOf(
                "canClick" to canClick,
                "clickReason" to reason,
                "canOpenSettings" to canOpenSettings,
                "canType" to canType,
                "typeReason" to typeReason,
                "canCapture" to canCapture,
                "captureReason" to captureReason,
            "canOpenScreenSettings" to canOpenScreenSettings,
            // ⚠️ 这个 Map 用的是【扁平键】✗（与上面 `handleControl` 读的嵌套不同 ✓）——
            // 而共享侧（`AirScreen.kt`）**先读嵌套、读不到再退回扁平** ✓ ⇒ 这里补上就够 ✓。
            "foreground" to foreground,
        )
        lastCapability = capability
        inputCallback?.invoke(capability)
    }

    private fun notifyStatus(text: String) {
        // Kuikly 的事件通道按 JSON 解析参数，必须传 Map 而非裸字符串
        statusCallback?.invoke(mapOf("text" to text))
    }

    // ---- 绘制 ----

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bitmap = canvasBitmap ?: return
        if (bitmap.width <= 0 || bitmap.height <= 0) return
        // ⚠️⚠️ **画面三档必须真的画出来** ✗✓（2026-10-26 修 ✓）：
        //   这里原来写死"等比铺满、留黑边" ✗ ⇒ 用户点「铺满屏幕 / 原始尺寸」，
        //   屏幕上**一动不动** ✓（iOS 那边同一轮修好 ✓，见 e2e/runs 第十三轮）。
        //   算式抽进了共有层 `screenLayout` ✓ —— 和 `ScreenTap`（点按换算）**同一套** ✓，
        //   画在哪儿、点就落在哪儿 ✓。
        val l = dev.aircontrol.app.view.screenLayout(
            viewW = width.toFloat(),
            viewH = height.toFloat(),
            frameW = bitmap.width.toFloat(),
            frameH = bitmap.height.toFloat(),
            fit = screenFit,
            offX = screenOffX,
            offY = screenOffY,
        )
        if (l.width <= 0f || l.height <= 0f) return
        srcRect.set(0, 0, bitmap.width, bitmap.height)
        dstRect.set(l.left, l.top, l.left + l.width, l.top + l.height)
        // ── 画面到底画了多大：只在尺寸/旋转变化时打一行 ──
        //
        // 为什么要有这行：想量"画面到底画了多大"时，**从截图里量不准** ——
        // 面板背景不是纯黑、壁纸颜色也干扰，试了几种阈值都分离不出来 ✗。
        // 而这里的数字是**画图用的真值**，一眼就能比。
        //
        // 只在变化时打（不是每帧），所以不会刷屏；排查现场问题时也直接可用。
        // ⚠️⚠️ **触发条件必须同时看"控件尺寸"** ✓✓（2026-09-26 修 ✓）：
        // 原来只看【图像尺寸】✗ ⇒ **旋转屏幕时视频帧还是 640x416 ⇒ 一个字都不打** ✗
        // ⇒ **"横屏下控件被挤成多宽"这类问题，在日志里【完全看不见】** ✗
        //（实测踩到：清空 logcat 后转横屏、读三次都是空，一度以为日志坏了 ✗）。
        // 而 `pane=` 那个数**恰恰是随旋转变的那个** ✓ —— 它才是排查布局问题的关键 ✓。
        if (lastLogW != bitmap.width || lastLogH != bitmap.height ||
            lastLogPaneW != width || lastLogPaneH != height
        ) {
            lastLogW = bitmap.width; lastLogH = bitmap.height
            lastLogPaneW = width; lastLogPaneH = height
            android.util.Log.d(
                "AirScreenSize",
                "pane=${width}x${height} 图=${bitmap.width}x${bitmap.height} " +
                    "画出=${l.width.toInt()}x${l.height.toInt()} fit=$screenFit off=(${screenOffX},${screenOffY}) " +
                    "占面板面积=${"%.0f".format(l.width * l.height * 100f / (width * height))}%",
            )
        }
        canvas.drawBitmap(bitmap, srcRect, dstRect, paint)
        // 刚点过的那一下：在手指底下留个圈，260ms 后自己消失
        if (tapX >= 0f) canvas.drawCircle(tapX, tapY, 24f, tapPaint)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        val old = socket
        val oldClient = client
        val oldScope = scope
        socket = null
        client = null
        connected = false
        canvasValid = false
        scope = null
        // ⚠️⚠️ **先关完，再取消 scope** ✓✓（2026-09-27 修一个真漏 ✗）：
        //
        // 原来这两句是**反的** ✗ —— `scope.launch { close() }` 之后**立刻** `scope.cancel()`
        // ⇒ 那个刚起来的 close 协程**还没跑到就被取消了** ✗ ⇒ **socket 根本没关** ✓。
        // ⚠️ 为什么以前没暴露：`onWindowVisibilityChanged`（退到后台那条 ✓）走的是**同一段
        // close 代码但【不取消 scope】** ✓ ⇒ 那条路一直是对的 ✓，只有"控件被卸载"这条路漏 ✗。
        //
        // 实测后果（2026-09-27 ✓）：反复开关「屏幕」视图 ⇒ **多条 `/screen` 流同时在跑** ✗ ——
        // 日志里 `640x416 @1fps` 与 `1280x832 @5fps` **只差 56 秒交错出现** ✓，
        // 而 daemon 侧**每个 WS 各起一条流**（`Main.kt:1484`）⇒ 旧的没人关 ⇒
        // **白耗带宽 ＋ 白耗 CPU（每次截屏 85~130ms）** ✗。
        //
        // ⚠️ **close() 是挂起函数**（Ktor 的 `WebSocketSession.close` ✓）⇒ 不能直接调 ✓，
        // 所以仍然要 `launch` ✓ —— 只是**取消【放在它跑完之后】** ✓。
        closeScreenSocketQuietly(old, oldClient)
        oldScope?.cancel()      // ← 关的动作已经交给独立 scope ✓ ⇒ 这时取消才安全 ✓
        canvasBitmap?.recycle()
        canvasBitmap = null
    }

    /**
     * **App 退到后台时把流停掉** ✓✓（2026-09-26 加 ✓，用户提的"吃算力和耗电" ✓）。
     *
     * ## 为什么要它 ✗✓
     *
     * Server服务端推的每一帧都是一次 **Windows GDI 截屏** ✓（实测 85~130ms ✓ ≈ 半个 CPU 核 ✓）——
     * 用户按下 Home、切到别的 App、锁屏之后 ✓，**画面根本没人看** ✗，
     * 而那条流会一直采下去 ✓（真机实测：一次会话里 2850 帧 ✓，
     * 也就是"手机放在兜里，电脑一直在截屏" ✓✓）。
     *
     * ## 怎么停、怎么回来 ✓
     *
     * 只关**这一条 socket** ✓（`改回前台会自己接上` ✓）—— 不销毁控件 ✓、不清画布 ✓
     *（回来时先显示最后一帧 ✓，不闪黑 ✓）。Server服务端那边看到的是 `/screen detach` ✓，
     * 采集循环随之结束 ✓✓（`pump.cancelAndJoin()` + `streamer.close()` ✓）。
     *
     * ⚠️ 只在**确实不可见**时停 ✗✓：`VISIBLE` 之外的两种（INVISIBLE / GONE ✓）都停 ✓；
     * 别用 `onStop` 之类 ✓ —— 那样连"切到另一个 App 再回来"都要重连一次 ✓，太频繁 ✗。
     */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) {
            if (socket == null && client == null) return
            android.util.Log.d(TAG, "退到后台 → 停掉屏幕流（省 CPU/电）")
            val old = socket
            val oldClient = client
            socket = null
            client = null
            connected = false
            // 画布**留着** ✓（回来先显示最后一帧 ✓）；只是不再收新帧 ✓
            closeScreenSocketQuietly(old, oldClient)   // 同 reconnect：别借 `scope` ✓
        } else {
            // 回到前台 → 自己接上 ✓（凭据没变的话就是同一条流 ✓）
            android.util.Log.d(TAG, "回到前台 → 重新接上屏幕流")
            maybeConnect()
        }
    }

    /** 屏幕那条连接 ✓✓（2026-10-05 从本文件搬进 `ScreenConnection` ✓）。
     *  20 个字段改成委托属性 ⇒ 本文件原有引用一处不改 ✓；5 个方法留一行转发 ⇒ 调用点也不改 ✓。 */

    private fun maybeConnect() = conn.maybeConnect()
    private fun closeScreenSocketQuietly(old: DefaultClientWebSocketSession?, oldClient: HttpClient?) =
        conn.closeScreenSocketQuietly(old, oldClient)
    private fun reconnect(endpoint: String) = conn.reconnect(endpoint)
    private fun connect(endpoint: String, key: String) = conn.connect(endpoint, key)
}

/**
 * 屏幕帧的尺寸上限。
 *
 * 宽高来自帧头（Server服务端给的），而 `Bitmap.createBitmap(w, h, ARGB_8888)` 会按
 * `w * h * 4` **立刻分配**。没有上界的话，一个 `100000 x 100000` 的帧头
 * 就能在主线程抛 OutOfMemoryError —— 那是 Error，外层只 catch Exception，
 * 进程直接挂。这两个上限就是给它兜底的。
 *
 * 4096 边长、约 1600 万像素（~64MB ARGB）远大于任何真实桌面分辨率。
 */
private const val MAX_FRAME_DIM = 4096
private const val MAX_FRAME_PIXELS = 16_000_000L

/** 点击那条路的日志标签（与 `AirScreenSize` 同一个用法：现场问题时直接可查）。 */
/**
 * ⚠️⚠️ **本文件所有日志都用这一个标签** ✓✓（2026-09-26 统一 ✓）。
 *
 * 为什么写这条注释 ✗：这里原来是【两条通道】—— 这里叫 `AirScreenTap` ✓、
 * 而 `onSizeChanged` 那处写的是字面量 `"AirControl"` ✗。
 * 排查时我用 `logcat -s AirControl` 过滤 ✓ ⇒ `handleControl` 打的「能力：click=…」
 * **永远看不到** ✗ ⇒ 于是断定"能力帧没到、触摸被吞"，**追了二十轮** ✓。
 * ⇒ 新增日志请一律用 `TAG` ✓，不要再写字面量 ✓。
 */
private const val TAG = "AirScreenTap"
