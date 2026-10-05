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

    private var host = ""
    private var port = 8080
    private var pin = ""

    /**
     * 设备标识 + 设备令牌。
     *
     * **必须带**：连接码是一次性的，`/ws` 认证时已经把它用掉了；
     * 这条通道再用同一个码去连会被拒——表现成"已连接但终端一片空白"
     * （实测踩到，还是盯着渲染出来的界面才发现的：代码全对，屏幕是空的）。
     */
    private var deviceId = ""
    private var token = ""
    private var maxWidth = 1280
    private var maxFps = 5
    private var quality = "normal"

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

    private var lastFrameAtMs = 0L
    /** 是否已经就"这次停顿"报过一次 ✓ —— 用来在恢复时**把提示撤掉** ✓（不然它会一直挂着 ✗）。 */
    private var stalledNotified = false
    /**
     * **这一条连接里见过帧没有** ✓（2026-09-29 加 ✓）—— 只用来**发一次**"第一帧到了"的信号 ✓
     *（每帧都发就是白刷事件通道 ✗）。共享侧那块「画面还没来」靠它消失 ✓。
     */
    private var frameSeen = false
    private var watchdogStarted = false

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
    @Volatile
    private var canClick = false

    /** 「去开权限」入口该不该出现（只有Server服务端说"那一页能解决"时才是 true）。 */
    @Volatile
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
    @Volatile
    private var canType = false

    private var scope: CoroutineScope? = null

    /**
     * 这次连接所属的 scope ✓ —— 配合 `myScope !== s` 判断"我是否还是当前那次连接" ✓
     * （退出时**只有还属于当前那次**才清状态 ✓：视图已销毁/已换连接时，
     * 那些字段归新的那条管 ✗，乱清会把新连接踩掉 ✓）。
     */
    private var myScope: CoroutineScope? = null
    private var client: HttpClient? = null
    private var socket: DefaultClientWebSocketSession? = null
    private var connected = false
    private var connectedEndpoint = ""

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
    private var gen = 0

    // ── 触摸 → 点击 ──

    /** 一次「点」的判定：按下到抬起之间没有明显移动才算（否则那是在滚动/拖）。 */
    private var downX = 0f
    private var downY = 0f
    private var moved = false

    // ── 拖动滚动 ──

    /** 正在拖动滚动。这时**绝不能**把手指抬起当成"点一下"。 */
    private var scrolling = false
    private var lastScrollY = 0f
    private var lastScrollAtX = 0f

    /** 还没发出去的滚动量（面板像素）；攒够一点再发，别让每个 MOVE 都过一趟网络。 */
    private var scrollAccum = 0f
    private var lastScrollAt = 0L

    // ── 长按 → 拖拽 ──

    /**
     * 是不是"按住不放"（长按已触发）。
     *
     * 为什么要有这个状态：**单指拖动已经被滚动占了**（手机上那是滚动的通用手势），
     * 所以"拖拽"（拖窗口、拖滑杆）另给一个手势：**长按之后不松手再拖** ——
     * 这是Client客户端"拖东西"的通用做法，也正因为这样两者不会互相打架。
     */
    private var dragging = false
    private var dragSegments = 0
    private var lastDragAt = 0L

    /** 长按计时器：按下之后到点还没抬手、也没变成滚动 → 进入拖拽。 */
    private val startDrag = Runnable {
        val bitmap = canvasBitmap ?: return@Runnable
        if (moved || scrolling) return@Runnable
        val point = ScreenTap.toFrameNormalized(width, height, bitmap.width, bitmap.height, downX, downY, screenFit, offX = screenOffX, offY = screenOffY)
        if (point == null) {
            android.util.Log.d(TAG, "长按落在画面之外（黑边），不进拖拽")
            return@Runnable
        }
        dragging = true
        dragSegments = 0
        markTap(downX, downY)
        // 触觉反馈：手指底下那圈是"看得见"的反馈，震动是"摸得着"的那半 ——
        // 长按有没有生效，用户必须在**不抬手的**情况下就知道。
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        val (nx, ny) = point
        android.util.Log.d(TAG, "拖拽开始 ($nx, $ny)")
        sendControl(dev.aircontrol.app.screen.ScreenInputMessages.down(nx, ny))
    }

    /** 超过这个距离就不算"点一下"了（View 标准值，和系统手势一致）。 */
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop

    /**
     * 手指底下那个圈。
     *
     * 为什么值得画：这个项目被反馈过一次「点了感觉没点到」✗。屏幕上的点击尤其如此 ——
     * 它要经过一条网络到另一台机器，**这边不给反馈，用户就不知道那一下到底发出去没有**。
     */
    private var tapX = -1f
    private var tapY = -1f
    private val tapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.argb(220, 255, 255, 255)
    }
    private val clearTap = Runnable {
        tapX = -1f
        tapY = -1f
        invalidate()
    }

    /** 正在连的地址（连接异步，"连上之前"这段时间也得挡住重复发起）。 */
    private var connectingEndpoint: String? = null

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
    private fun maybeConnect() {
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
    private fun closeScreenSocketQuietly(
        old: DefaultClientWebSocketSession?,
        oldClient: HttpClient?,
    ) {
        runCatching { oldClient?.close() }      // `HttpClient.close()` 不是挂起函数 ✓
        if (old == null) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { old.close() }
        }
    }

    private fun reconnect(endpoint: String) {
        connectingEndpoint = null
        val old = socket
        val oldClient = client
        socket = null
        client = null
        connected = false
        canvasValid = false
        canvasBitmap = null
        // ⚠️ **不能借 `scope` 来关** ✗（2026-09-27 修【第二处】漏 ✓）：
        // 它可能已经被取消过（上一次卸载 ✓ / 看门狗 ✓）⇒ `launch` 的 body
        // **根本不会跑** ⇒ 旧 socket 没人关 ✗
        //（实测：一次开视图出现**两条** `attach`，而关掉只有**一条** `detach` ✓）。
        closeScreenSocketQuietly(old, oldClient)
        postInvalidate()
        connect(endpoint, screenConnectionKey(endpoint))
    }

    private fun connect(endpoint: String, key: String) {
        val myGen = ++gen          // ⚠️ 领号 ⇒ launch 回来要核对（见 [gen] 的注释 ✓）
        connectedEndpoint = key
        startWatchdog()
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
                notifyStatus(dev.aircontrol.app.view.ScreenStatusText.channelConnected(host, port))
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
                            notifyStatus("")
                        }
                        lastFrameAtMs = System.currentTimeMillis()   // 看门狗的"还活着"信号 ✓
                        // ⭐ **本连接的第一帧 ⇒ 告诉共享侧一声** ✓✓（2026-09-29 加 ✓）：
                        // 共享侧那块「画面还没来」就靠这条信号自己消失 ✓（见 `AirScreenEvent.FRAME_ARRIVED` ✓）。
                        // ⚠️ 只在**第一次**发 ✓（每帧都发就是白刷事件通道 ✓）：判据是 `!frameSeen` ✓。
                        if (!frameSeen) {
                            frameSeen = true
                            notifyStatus(dev.aircontrol.app.view.AirScreenEvent.FRAME_ARRIVED)
                        }
                        val bytes = frame.readBytes()
                        // Bitmap 与 View 都不是线程安全的；解码贴图与绘制都在主线程串行
                        withContext(Dispatchers.Main) {
                            compose(bytes)
                            invalidate()
                        }
                    } else if (frame is Frame.Text) {
                        // 控制报文（目前只有「能不能点」那条）——**在后台线程处理**，
                        // 它要回调进 Kuikly，而主线程碰 Kuikly 必崩（见线程纪律那篇）。
                        handleControl(frame.readText())
                    }
                }
                notifyStatus("屏幕已断开")
            } catch (e: Exception) {
                notifyStatus("屏幕连接失败：${e.message}")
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

    // ---- 触摸 → 点击 / 拖动滚动 ----

    /**
     * 点一下 = 在**那台机器**上点一下；**按住拖动 = 滚动**。
     *
     * 三条纪律：
     * ① **不能点的时候不吃手势**（返回 false）—— 让外面的滚动照常工作，
     *    也免得用户以为"这里能点、只是没反应"；
     * ② **主线程里不许碰 Kuikly**：这一支只发帧（协程）和画那个圈；
     *    能力回调走 socket 那条后台协程（见 [handleControl]）；
     * ③ **"点"与"拖"靠位移分**（和 ScrollView 同一条规矩）：位移超过两个 slop
     *    就进入滚动，抬起时不再当点击 —— 手指抖一下不该变成在别人桌面上点错地方。
     *
     * 为什么不是"两指 = 滚动"：手机上**拖动才是滚动的通用手势**（触控板那套两指
     * 在这里既别扭又难被发现）；单指既然已经用来点了，就让位移来分这两件事。
     */
    /**
     * ⭐⭐ **光标模式** ✓✓（2026-09-26 加 ✓，用户要求"触摸/光标分开、一个按钮切" ✓，见 `docs/input-ux.md` ✓）。
     *
     * · **触摸模式**（默认 ✓）：手指就是鼠标 —— 点哪儿点哪儿 ✓、拖 = 滚动 ✓、长按后拖 = 拖拽 ✓。
     * · **光标模式**：手指当**触控板** ✓ —— 拖动 = **移动远端光标** ✓（相对位移 ✓），
     *   点一下 = **在光标处点击** ✓（注意：**不是手指的位置** ✗ —— 这正是两种模式的分水岭 ✓）。
     *
     * 远端光标的归一化位置由**共有层**记着 ✓（`ScreenCursor` ✓，初始在屏幕正中 ✓）。
     *
     * ⚠️ **它原来内联在这里** ✗✓（2026-09-30 收上去 ✓）—— 两个字段 ＋ 三行算式 ✓。
     * 判据是那条：**这段里没有 `MotionEvent`，只有"位移进、位置出"的算术**
     * ⇒ **它就该在 `commonMain`** ✓（而且 iOS 那边还没写第二份 ✓，正好赶在前面 ✓）。
     */
    private var lastMoveX = 0f
    private var lastMoveY = 0f
    private var cursorMode = false

    /** 光标模式的**状态机** ✓（增益／夹紧／边界／变化检测都在它里面 ✓，有单测钉着 ✓）。 */
    private val cursor = dev.aircontrol.app.view.ScreenCursor()
    /**
     * ⭐ **画面怎么放进控件** ✓✓（2026-09-30 加 ✓ —— 治"点不动" ✓，见 `ScreenFit`）。
     *
     * ⚠️ **默认 `FIT`** ✓（= 一直以来的行为 ✓）—— 页面没设过时保持它 ✓。
     */
    private var screenFit = dev.aircontrol.app.view.ScreenFit.FIT
    /** **画面滚到哪儿了** ✓（只有 `ORIGINAL` 那一档会非 0 ✓）。 */
    private var screenOffX = 0f
    private var screenOffY = 0f

    /**
     * ⭐ **把这一下拖动报上去** ✓✓（只有 [ScreenFit.ORIGINAL] 那一档会调 ✓）。
     *
     * ⚠️ **报的是【这一下的增量】，不是总位移** ✗✓ ——
     * **边界在共有层**（`clampScreenOffset` ✓），**收方才有资格说"能到哪儿"** ✓；
     * 原生若自己攒总数 ✓，**钳过之后再攒就会越攒越偏** ✗✓。
     *
     * ⚠️ **连自己多大一起报** ✗✓：**帧尺寸就活在这一侧** ✓（画图要用 ✓），
     * **页面从来没收到过它** ✓ —— 与其新增一份要同步的状态 ✓，不如顺手带上 ✓
     *（**判据不破：原生只报数 ✓，边界仍由共有层算** ✓）。
     */
    private fun notifyPan(dx: Float, dy: Float) {
        val cb = panCallback ?: return
        val o = JSONObject()
        o.put("viewW", width.toString())
        o.put("viewH", height.toString())
        o.put("frameW", canvasBitmap?.width?.toString() ?: "0")
        o.put("frameH", canvasBitmap?.height?.toString() ?: "0")
        o.put("dx", dx.toString())
        o.put("dy", dy.toString())
        cb.invoke(o)
    }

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
        if (focused) notifyStatus("键盘输入 → 屏幕区 ✓")
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // ⚠️ **探针**（2026-09-26 加 ✓）：这一行在最前面 —— 分得清两种"点了没反应" ✗✓：
        //   * **完全看不到这行** → 触摸**根本没到**这个控件（被上层吃掉了 / 位置不对 ✓）；
        //   * 看到这行但后面没有「点击/滚动」→ 是 `canClick` 或 `canvasBitmap` 把它挡了 ✓。
        // 之前只能靠猜 ✗（两种情况的表症一模一样 ✓）。
        // 用 verbose ✓：正常使用不刷屏 ✓，排查时 `logcat -s AirScreenTap:V` 就能看见 ✓。
        android.util.Log.v(TAG, "onTouchEvent ${event.actionMasked} @(${event.x.toInt()},${event.y.toInt()}) canClick=$canClick 有图=${canvasBitmap != null} 尺寸=${width}x${height}")
        // Server服务端还没说能不能点，或明说了不能点 → **完全不接管**触摸。
        //
        // ⚠️ 这两道门都是【静默】的 ✓（详见 `docs/testing.md` §19.B ✓）：
        // 挡下来时表现就是"点了没反应、日志里一个字都没有" ✗ —— 排查时先怀疑这里 ✓。
        if (!canClick) return false
        val bitmap = canvasBitmap ?: return false
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // ⭐ **点一下就抢焦点**（2026-09-26 补 ✓）：这样"键盘打进哪一块"才跟手 ✓。
                // 终端侧在它的手势里也这么做 ✓（`AirTerminalRenderView` 的 `requestFocus()` ✓）；
                // 画面侧原来【一次都没调过】✗ ⇒ 焦点永远留在终端 ✓ ⇒ 那条提示也就永远只报"终端" ✓。
                requestFocus()
                downX = event.x
                downY = event.y
                lastMoveX = event.x
                lastMoveY = event.y
                moved = false
                scrolling = false
                scrollAccum = 0f
                // ⚠️ **别让父容器半路把手势抢走**：Kuikly 的页面容器自己会拦截滑动，
                // 一旦它接管，后面的 MOVE 就不再送到这里 —— 表现是"滑了一大段只滚了一点点"
                // （实测：400px 的滑动只送出 172px 的位移，剩下的被父容器吃掉了 ✗）。
                parent?.requestDisallowInterceptTouchEvent(true)
                // 长按到点还没动 → 进拖拽（见 startDrag 的注释）
                removeCallbacks(startDrag)
                postDelayed(startDrag, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                true
            }
            MotionEvent.ACTION_MOVE -> {
                if (cursorMode) {
                    // 手指位移 → **归一化增量** ✓（除以控件尺寸 ✓）⇒ 交给**共有层**的状态机 ✓。
                    // ⚠️ 增益／单步夹紧／边界／"真的变了才发"**全在 `ScreenCursor` 里** ✓ ——
                    //   这一层只干两件平台的事：**读手指在哪** ✓、**把结果发出去** ✓。
                    val dx = (event.x - lastMoveX) / width
                    val dy = (event.y - lastMoveY) / height
                    lastMoveX = event.x
                    lastMoveY = event.y
                    if (cursor.drag(dx.toDouble(), dy.toDouble())) {
                        sendControl(
                            dev.aircontrol.app.screen.ScreenInputMessages.move(cursor.x, cursor.y),
                        )
                    }
                    return true
                }
                // ⭐⭐ **原始尺寸那一档：单指拖 = 平移画面** ✓✓（2026-09-30 加 ✓）。
                //   ⚠️ **必须排在光标/拖拽那两条【前面】** ✗✓ —— 那一档不缩放 ✓，
                //   画面通常比控件大 ✓ ⇒ **拖动的意思就是"看别处"** ✓，不是"移动远端光标" ✗，
                //   也不是"在桌面上拖拽" ✗（那两个是别的档里手指的意思 ✓）。
                //
                //   ⚠️ **只报增量、不自己攒** ✗✓（见 `notifyPan` 的注释 ✓）：
                //   **边界在共有层**（`clampScreenOffset` ✓）⇒ 攒了也白攒 ✓（钳完就对不上了 ✗）。
                if (dragging && screenFit == dev.aircontrol.app.view.ScreenFit.ORIGINAL) {
                    notifyPan(event.x - lastMoveX, event.y - lastMoveY)
                    lastMoveX = event.x
                    lastMoveY = event.y
                    return true
                }
                if (dragging) {
                    val now = System.currentTimeMillis()
                    // 限频 40ms：拖拽要的是"跟得上"，不是"每秒一百条"
                    if (now - lastDragAt >= 40) {
                        val p = ScreenTap.toFrameNormalized(
                            width, height, bitmap.width, bitmap.height, event.x, event.y,
                            screenFit,
                            offX = screenOffX,
                            offY = screenOffY,
                        )
                        if (p != null) {
                            lastDragAt = now
                            dragSegments += 1
                            sendControl(dev.aircontrol.app.screen.ScreenInputMessages.move(p.first, p.second))
                        }
                    }
                    return true
                }
                if (!scrolling) {
                    // 越过阈值就算"拖"：这一轮不再是点击，也**不再可能变成拖拽**
                    //（长按要求手指基本没动过 —— 动了就是把意图说清楚了）
                    if (hypot(event.x - downX, event.y - downY) > touchSlop * 2) {
                        moved = true
                        scrolling = true
                        lastScrollY = event.y
                        removeCallbacks(startDrag)
                    }
                    return true
                }
                // ⚠️ **必须把「历史采样点」也算上** —— Android 会把来不及处理的 MOVE
                // **合并**成一个事件（`historySize > 0`，中间那些点只存在于 history 里）。
                // 只读 `event.y` 的话，一次快滑会**丢掉大部分位移**：实测一次 400px 的滑动
                // 只送出 ~150px（改成读 history 之后才对得上）。
                var prevY = lastScrollY
                for (i in 0 until event.historySize) {
                    val hy = event.getHistoricalY(i)
                    accumulateScroll(hy - prevY, event.getHistoricalX(i), hy, bitmap)
                    prevY = hy
                }
                accumulateScroll(event.y - prevY, event.x, event.y, bitmap)
                lastScrollY = event.y
                true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(startDrag)
                if (cursorMode) {
                    // ⭐ **点一下 = 在【光标处】点击** ✓（不是手指处 ✗ —— 这就是触控板的手感 ✓）
                    sendControl(
                        dev.aircontrol.app.screen.ScreenInputMessages.click(cursor.x, cursor.y),
                    )
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                if (dragging) {
                    endDrag(event.x, event.y, bitmap)
                    parent?.requestDisallowInterceptTouchEvent(false)
                } else if (scrolling) {
                    // 抬手那一下也可能带一段位移（最后一个 MOVE 到 UP 之间），别丢
                    accumulateScroll(event.y - lastScrollY, event.x, event.y, bitmap)
                    lastScrollY = event.y
                    finishScroll(bitmap)
                    parent?.requestDisallowInterceptTouchEvent(false)
                } else if (!moved) {
                    sendTap(event.x, event.y, bitmap)
                }
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(startDrag)
                moved = true
                scrolling = false
                scrollAccum = 0f
                // ⚠️ **被系统收走手势时也必须把 up 发出去** —— 否则对面那个鼠标键
                // 一直按着，用户回到那台机器上会发现"鼠标粘住了" ✗（这种错最讨厌：
                // 手机这边什么都没显示，问题全留在别人桌面上）。
                if (dragging) endDrag(event.x, event.y, bitmap)
                true
            }
            else -> super.onTouchEvent(event)
        }
    }

    /** 拖拽收尾：把最后一段位置和 up 都发出去（up 一定要发，见 ACTION_CANCEL 的注释）。 */
    private fun endDrag(x: Float, y: Float, bitmap: Bitmap) {
        dragging = false
        val p = ScreenTap.toFrameNormalized(width, height, bitmap.width, bitmap.height, x, y, screenFit, offX = screenOffX, offY = screenOffY)
        if (p != null) {
            sendControl(dev.aircontrol.app.screen.ScreenInputMessages.move(p.first, p.second))
            sendControl(dev.aircontrol.app.screen.ScreenInputMessages.up(p.first, p.second))
        }
        android.util.Log.d(TAG, "拖拽结束（中间 $dragSegments 段移动）")
        dragSegments = 0
    }

    /**
     * 攒滚动量，够了就发一条。
     *
     * 两条阈值都是为了"跟手但不刷屏"：12 个面板像素、最快 40ms 一条 ——
     * 屏幕流本身 5fps（每 200ms 才可能更新一帧画面），发得再密用户也看不出来，
     * 只是白占通道。
     */
    private fun accumulateScroll(dyPanePx: Float, x: Float, y: Float, bitmap: Bitmap) {
        lastScrollAtX = x
        scrollAccum += dyPanePx
        val now = System.currentTimeMillis()
        if (abs(scrollAccum) < 12f || now - lastScrollAt < 40) return
        sendScroll(scrollAccum, x, y, bitmap)
        scrollAccum = 0f
        lastScrollAt = now
    }

    /** 手势结束：把最后那点零头也发出去（不然慢速小幅滚动会"丢最后一下"）。 */
    private fun finishScroll(bitmap: Bitmap) {
        scrolling = false
        if (abs(scrollAccum) >= 2f) sendScroll(scrollAccum, lastScrollAtX, lastScrollY, bitmap)
        scrollAccum = 0f
    }

    /**
     * 发一条滚动事件。
     *
     * **归一化的是"滚了多少"，不是"滚到哪"**：Client客户端只知道"我看到的这一屏的百分之几"，
     * Server服务端才知道那在本机是多少像素（两块屏幕不一样大）。位置同样按帧内比例给 ——
     * Server服务端要拿它把光标挪过去，因为**滚动事件打在哪个窗口上由光标位置决定**。
     */
    private fun sendScroll(dyPanePx: Float, x: Float, y: Float, bitmap: Bitmap) {
        val point = ScreenTap.toFrameNormalized(width, height, bitmap.width, bitmap.height, x, y, screenFit, offX = screenOffX, offY = screenOffY)
        if (point == null) {
            android.util.Log.d(TAG, "滚动落在画面之外（黑边），没发")
            return
        }
        val scale = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val drawnHeight = bitmap.height * scale
        if (drawnHeight <= 0f) return
        // 方向：**手指往上滑 = 想看后面的内容**（Client客户端通用），所以这里取负；
        // Server服务端再把"看后面"翻译成 CoreGraphics 的负 wheel 值（见 MacHostInput.scroll）。
        val dyNorm = (-dyPanePx / drawnHeight).toDouble()
        val (nx, ny) = point
        android.util.Log.d(TAG, "滚动 dy=${"%.3f".format(dyNorm)} 位置=($nx, $ny)")
        sendControl(dev.aircontrol.app.screen.ScreenInputMessages.scroll(nx, ny, dyNorm))
    }

    /**
     * 把这一下换算成**帧内归一化坐标**发出去。
     *
     * 换算是纯函数（[ScreenTap]，单独测过）—— 这类几何错误从截图上根本看不出来，
     * 只有真在桌面上点才知道偏了。
     */
    private fun sendTap(x: Float, y: Float, bitmap: Bitmap) {
        // ⚠️⚠️ **三方几何都打出来** ✓✓（2026-09-26 加，有实测依据 ✓）：
        // 归一化那个纯函数**已经证明是对的** ✓（等比/居中/黑边不发 ✓），
        // 可真机上出现过"**两次不同的点击算出同一个归一化值**" ✗（都是 (0.592, 0.189) ✓）——
        // 按公式这不可能 ✓ → 所以问题只可能在**喂给它的几何**上 ✓。
        // 把这三个值一次打全 ✓：**控件尺寸**（Kuikly 给的 ✓）/ **帧尺寸**（帧头 ✓）/ **触点**（手势 ✓）——
        // 谁没跟上（比如面板被键盘压扁了、控件却还报旧尺寸 ✓）一眼就能看出来 ✓。
        android.util.Log.d(
            TAG,
            "点击几何：控件=${width}x$height 帧=${bitmap.width}x${bitmap.height}" +
                " 触点=(${x.toInt()}, ${y.toInt()})",
        )
        val point = ScreenTap.toFrameNormalized(width, height, bitmap.width, bitmap.height, x, y, screenFit, offX = screenOffX, offY = screenOffY)
        if (point == null) {
            // 点在黑边上（画面之外）：**不发**。夹住会让桌面"跟着动一下"，
            // 而用户点的明明是黑边 —— 没反应至少是诚实的。
            android.util.Log.d(TAG, "点在画面之外（黑边），没发：($x, $y)")
            return
        }
        val (nx, ny) = point
        markTap(x, y)
        android.util.Log.d(
            TAG,
            "点击 → 归一化 ($nx, $ny)  [面板 ${width}x$height 图 ${bitmap.width}x${bitmap.height}]",
        )
        sendControl(dev.aircontrol.app.screen.ScreenInputMessages.click(nx, ny))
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

    /** 手指底下留个圈，让用户知道这一下发出去了（以及发到哪儿了）。 */
    private fun markTap(x: Float, y: Float) {
        tapX = x
        tapY = y
        invalidate()
        removeCallbacks(clearTap)
        postDelayed(clearTap, 260)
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
        // 等比铺满，留黑边——不拉伸变形，看清楚比填满重要
        //
        val scale = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val dw = bitmap.width * scale
        val dh = bitmap.height * scale
        val left = (width - dw) / 2f
        val top = (height - dh) / 2f
        srcRect.set(0, 0, bitmap.width, bitmap.height)
        dstRect.set(left, top, left + dw, top + dh)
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
                    "画出=${dw.toInt()}x${dh.toInt()} " +
                    "占面板面积=${"%.0f".format(dw * dh * 100f / (width * height))}%",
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
            android.util.Log.d(TAG, "退到后台 → 停掉屏幕流（省 CPU/电 ✓）")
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
