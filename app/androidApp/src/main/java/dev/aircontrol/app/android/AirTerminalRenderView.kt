package dev.aircontrol.app.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.termux.terminal.TerminalColors
import com.termux.terminal.TextStyle
import com.tencent.kuikly.core.render.android.export.IKuiklyRenderViewExport
import com.tencent.kuikly.core.render.android.export.KuiklyRenderCallback
import dev.aircontrol.term.TerminalScreen
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 真终端控件（Kuikly 自定义 View 的 Android 实现）。
 *
 * 自持到 daemon `/term` 的 WebSocket——**字节不走 Kuikly 的属性/方法通道**
 * （那条通道不支持二进制）。这也是 ttyd 的模型：终端组件自己管自己的 socket。
 *
 * 职责边界（docs/terminal-pipe-design.md §5.1）：
 * 屏幕的权威在 tmux，daemon 只搬字节，本控件把字节**执行**成可渲染的网格。
 */
class AirTerminalRenderView(context: Context) : View(context), IKuiklyRenderViewExport {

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

    private var statusCallback: KuiklyRenderCallback? = null
    private var modifiersCallback: KuiklyRenderCallback? = null
    private var scope: CoroutineScope? = null
    private var client: HttpClient? = null
    private var socket: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession? = null

    /** 终端模拟器：字节进，字符网格出。与 daemon 侧共用同一份实现。 */
    private val screen = TerminalScreen(cols = DEFAULT_COLS, rows = DEFAULT_ROWS)

    private var cols = DEFAULT_COLS
    private var rows = DEFAULT_ROWS

    // ---- 渲染 ----

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        // 字号**不写死**——由 onSizeChanged 按屏宽反推（见那里）。
        // 写死的话：小屏字太大、列太少；平板字太小、一屏挤上百列，都不好用。
        textSize = DEFAULT_TEXT_SIZE
    }

    /** 一格的实际像素宽高，按当前字号量出来。 */
    private var cellW = 0f
    private var cellH = 0f

    /** 每行字符的复用缓冲，避免每帧分配。 */
    private var rowChars = CharArray(0)

    init {
        // 模拟器会生成要回灌给 PTY 的字节（光标位置查询的应答、鼠标事件…），
        // 不接上这条就全丢了——远端会一直等不到应答。
        // ⚠️⚠️ **实验：先掐掉这条转发** ✗（2026-09-26 ✓，见 roadmap #454 ✓）
        // 现象：tmux 的 pane 里被回显出一堆 `;31;40t;30;40t;…` ✗（`capture-pane` 命中 9 行 ✓），
        //       而 hex 日志证明**字节本身是对的** ✓（`1b 5b 38 3b 31 36 3b 34 30 74` = ESC[8;16;40t ✓），
        //       所以问题在"**这些应答该不该穿过 tmux 落到 shell 的输入里**" ✓。
        // 这条转发本来是给"**光标位置查询的应答、鼠标事件**"用的 ✓（见上面注释 ✓）——
        // 但我们的链路上中间有 **tmux** ✓（它自己就是终端模拟器 ✓、也自己应答 ✓），
        // 转发过去反而变成**多余输入**被回显 ✗。先用实验分清：掐掉之后
        //   ① pane 里还会不会有垃圾 ✓   ② 敲键盘/退格还正不正常 ✓   ③ 画面/尺寸还对不对 ✓
        // screen.onWriteToPty = { sendBytes(it) }

        setBackgroundColor(DEFAULT_BG)
        isFocusable = true
        isFocusableInTouchMode = true
    }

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
        "autoReconnect" -> {
            // 用户主动断开时页面会置 false ✓ ⇒ 那条"2 秒自动重试"就停下 ✓
            // （否则终端会在断开后又自己连回来 ✗ —— 实测：/term detach 后 32 秒又 attach ✓）。
            autoReconnect = propValue as? Boolean ?: true
            android.util.Log.d("AirTerminalDiag", "收到 autoReconnect=$autoReconnect")
            true
        }
        "connected" -> {
            // 和 overlayOpen 一样只是"中转站"：Activity 的 onBackPressed 读它 ✓。
            OverlayGate.connected = propValue as? Boolean ?: false
            true
        }
        "overlayOpen" -> {
            // 只是个"中转站"：Kuikly 侧把浮层状态带出来 ✓，Activity 的 onBackPressed 读它 ✓。
            OverlayGate.open = propValue as? Boolean ?: false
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
        "status" -> {
            statusCallback = propValue as KuiklyRenderCallback
            true
        }
        "modifiers" -> {
            modifiersCallback = propValue as KuiklyRenderCallback
            true
        }
        else -> super.setProp(propKey, propValue)
    }

    override fun call(method: String, params: String?, callback: KuiklyRenderCallback?): Any? =
        when (method) {
            "key" -> {
                sendSpecialKey(org.json.JSONObject(params ?: "{}").optString("name"))
                null
            }
            "modifier" -> {
                val obj = org.json.JSONObject(params ?: "{}")
                // ⚠️ **临时诊断日志**（2026-09-28 ✓）：为了定"**修饰键那一跳【丢【在【哪 ✗"✗** ——
                //   如果【点了 SHIFT ✗ 【而【这行【不【出现 ⇒ 【【【"**Kotlin ✗ 那一侧【就没【发【出来 ✗"✗（**或没点到 ✓**）；
                //   如果【它【出现【了 ⇒ 【【【"**到了渲染端 ÷ 【而【后面【用【它【的【地方【不对 ✗"✗ ✓。
                android.util.Log.i("AirTerminalDiag", "modifier 到了：name=" + obj.optString("name") + " mode=" + obj.optString("mode", "tap"))
                toggleModifier(obj.optString("name"), obj.optString("mode", "tap"))
                null
            }
            // 键条上那个键盘键：把系统输入法叫回来。
            // 和点终端走同一条路——终端自己实现了 onCreateInputConnection，
            // 所以不需要任何中间输入框。
            "enterCopyMode" -> {
                // tmux 的 copy-mode 进入键 `Ctrl-B [` ✓（0x02 = Ctrl-B ✓，`[` = 0x5b ✓）。
                // 为什么由原生侧发而不是页面发字符串 ✗：**不让页面有机会传任意字节给 PTY** ✓。
                sendBytes(byteArrayOf(0x02, 0x5b))
                true
            }
            "showKeyboard" -> {
                requestFocus()
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                    as? android.view.inputmethod.InputMethodManager
                imm?.showSoftInput(this, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                null
            }
            else -> super.call(method, params, callback)
        }

    // ---- 粘滞修饰键（Termux 那套：轻点=一次性，长按=锁定）----

    private var ctrlActive = false
    private var altActive = false
    private var shiftActive = false
    private var ctrlLocked = false
    private var altLocked = false
    private var shiftLocked = false

    private fun toggleModifier(name: String, mode: String) {
        val lock = mode == "lock"
        android.util.Log.i("AirTerminalDiag", "toggleModifier: name=" + name + " mode=" + mode + " lock=" + lock)
        when (name.lowercase()) {
            "ctrl" -> {
                ctrlLocked = if (lock) !ctrlLocked else false
                ctrlActive = ctrlLocked || !ctrlActive
            }
            "alt" -> {
                altLocked = if (lock) !altLocked else false
                altActive = altLocked || !altActive
            }
            "shift" -> {
                shiftLocked = if (lock) !shiftLocked else false
                shiftActive = shiftLocked || !shiftActive
            }
        }
        notifyModifiers()
    }

    /** 一次性修饰键用过即清；锁定的保持。 */
    private fun consumeSticky() {
        if (!ctrlLocked) ctrlActive = false
        if (!altLocked) altActive = false
        if (!shiftLocked) shiftActive = false
        notifyModifiers()
    }

    private fun notifyModifiers() {
        modifiersCallback?.invoke(
            mapOf("ctrl" to (ctrlActive || ctrlLocked), "alt" to (altActive || altLocked), "shift" to (shiftActive || shiftLocked)),
        )
    }

    // ⚠️⚠️ **这里【必须【用 `KeyHandler` ✗ 自己那套位** ✗✓（2026-09-28 修 ✓）——
    //   踩到的现象：**`SHIFT` ✗ 按下去【灯亮不了 ÷ 【而 `TAB` ✗ 【还是【普通 TAB ✗**（**不是反向制表 ✗**）。
    //
    //   **根因【就是【这几【个【数 ✗**：原来写的是 `1 / 2 / 4` ✗ ÷
    //   而 `com.termux.terminal.KeyHandler` ✗ 要的是**它【自己【那【一套**（`KeyHandler.java:59~61` ✓）：
    //     `KEYMOD_ALT = 0x80000000` ✗ ÷ `KEYMOD_CTRL = 0x40000000` ✗ ÷ `KEYMOD_SHIFT = 0x20000000` ✗
    //   ⇒ **`1` ✗ 【在【它【眼里【【【不【是 SHIFT ✗ ⇒ 【所以【修饰【【【完全【没【生效 ✓**（**而【普通键【全【好 ⇒ 【所以【一直【没【被【发【现 ✓**）✓
    //
    //   ⚠️ **别再【自己【编【一套【位** ✗：**直接用【对面【的【常量 ✓**（**`stickyMask()` ✗ 的【唯一【消费者【就是 `KeyHandler.getCode(…) ✗` ✓**）。
    private fun stickyMask(): Int =
        (if (shiftActive || shiftLocked) com.termux.terminal.KeyHandler.KEYMOD_SHIFT else 0) or
            (if (altActive || altLocked) com.termux.terminal.KeyHandler.KEYMOD_ALT else 0) or
            (if (ctrlActive || ctrlLocked) com.termux.terminal.KeyHandler.KEYMOD_CTRL else 0)

    /**
     * 特殊键 → 终端字节。**翻译用 vendored 的按键表**，并按 DECCKM 决定方向键编码——
     * 手写一张表迟早会和终端模式脱节。
     */
    private fun sendSpecialKey(name: String) {
        val keyCode = SPECIAL_KEYS[name.uppercase()] ?: return
        val code = com.termux.terminal.KeyHandler.getCode(
            keyCode,
            stickyMask(),
            screen.cursorKeysApplicationMode,
            screen.keypadApplicationMode,
        ) ?: return
        sendBytes(code.toByteArray())
        consumeSticky()
    }

    // ---- 连接与字节搬运 ----

    private var connected = false

    /** 当前这条终端连接连的是谁；变了就得换一条。 */
    /** 这次连接所属的 scope；配合 [scopeActive] 判断"我是否还是当前那次连接"。 */
    private var myScope: CoroutineScope? = null

    private var connectedEndpoint = ""

    /** 正在连的地址（连接异步，"连上之前"这段时间也得挡住重复发起）。 */
    private var connectingEndpoint: String? = null

    /**
     * **连接身份 = 地址 + 凭据** ✓✓（2026-09-26 加）。
     *
     * 为什么不能只比 `host:port` ✗✓：`/term` 的凭据会**在会话中途变** ✓ ——
     * 最典型的是**用永久码首连**：
     *
     * ```
     * t0  用永久码连 /term → 服务端**拒**（永久码在 /term 上不算数，必须凭设备令牌 ✓，这是对的设计 ✓）
     * t1  /ws 那边服务端点头 → 发来 paired{token} → Kuikly 把 token 这个 prop 设下来 ✓
     * t2  → 本该拿令牌重连 /term ✓，可"地址没变" → 被判成"同一条连接" → **直接早退** ✗
     * ```
     * 用户看到的就是**「已连接」+ 永远空白的终端** ✓（真机实测：执行端那边一条 `/term` 日志都没有 ✓）。
     * 把凭据也算进身份 ✓，t1 那一步就自然触发重连 ✓。
     */
    private fun connectionKey(endpoint: String): String = "$endpoint|pin=$pin|token=$token"

    /**
     * 尝试连接。
     *
     * ⚠️ **每个属性 setter 都要调它**（host/port/pin/deviceId/token），
     * 不能只在 `pin` 那一支调。
     *
     * 这里踩过坑：原来只有 `pin` 触发，于是当 Kuikly 把属性**按别的顺序**传下来
     * （比如 pin 先到、host 还没到），这一次调用会因 host 为空**早退**，
     * 而之后再也没人叫它 —— 表现成"已连接但终端一直空白"，
     * 且执行端那边**一条 /term 日志都没有**（实测）。
     *
     * 每个分支都调一遍，顺序就无所谓了；[maybeConnect] 自己是幂等的。
     */
    private fun maybeConnect() {
        // ⚠️ **探针**：终端空白那个问题（"已连接但终端一片空白、执行端一条 /term 都没有"）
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
        val key = connectionKey(endpoint)
        android.util.Log.d(
            "AirTerminalDiag",
            "要连：$endpoint（pin空=${pin.isBlank()} token空=${token.isBlank()}）" +
                if (key != connectedEndpoint) "（凭据变了 → 重连）" else "",
        )
        // 已经连上、或**正在连**同一个地址**且凭据也一样**，都不该再发起——
        // Kuikly 的 attr{} 会随响应式字段变化反复重跑，每次都设一遍这几个 prop。
        // 少了"正在连"这一条，一次连接还没落地就会再开第二条，
        // 旧的那条没人关 → 服务端看到 attach/detach 反复抖（实测 12 条）。
        if (key == connectedEndpoint && (connected || connectingEndpoint == key)) return
        if (connected || connectedEndpoint.isNotEmpty()) reconnect(endpoint) else connect(endpoint, key)
    }

    /** 切设备 / 换凭据：断开旧终端，连新的。 */
    private fun reconnect(endpoint: String) {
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
        connect(endpoint, connectionKey(endpoint))
    }

    /** 这次 launch 所属的 scope 还是当前那个吗（视图没被销毁/没换连接）。 */
    private fun scopeActive(): Boolean = scope === myScope

    private fun connect(endpoint: String, key: String) {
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
                    "ws://$host:$port/term?pin=$pin&cols=$cols&rows=$rows" +
                        "&deviceId=${java.net.URLEncoder.encode(deviceId, "UTF-8")}" +
                        "&token=${java.net.URLEncoder.encode(token, "UTF-8")}",
                )
                socket = ws
                notifyStatus("终端已连接 $host:$port")
                for (frame in ws.incoming) {
                    if (frame is Frame.Binary) {
                        val bytes = frame.readBytes()
                        // 模拟器非线程安全；喂字节与绘制都在主线程串行
                        withContext(Dispatchers.Main) {
                            screen.feed(bytes)
                            // 翻历史时来了新输出，别把用户弹回底部；只夹紧边界
                            if (scrollOffset > screen.scrollbackRows) scrollOffset = screen.scrollbackRows
                            invalidate()
                        }
                    }
                }
                notifyStatus("终端已断开")
            } catch (e: Exception) {
                notifyStatus("终端连接失败：${e.message}")
            } finally {
                // ⚠️ **必须把"我以为还连着"清掉。**
                //
                // 这里是**执行端重启之后终端永远空白**的真因 ✓：
                // `connect()` 一开始就乐观地 `connected = true`，而**两个出口都没把它还原** ✗
                // → 之后每次 `maybeConnect()` 都命中"endpoint 没变 && 已连接"这条 → **直接早退**
                // → **再也不会重新 attach**（执行端那边一条 `/term` 日志都没有）。
                //
                // 为什么难复现 ✓：重启 **App** 时视图是新的（`connected = false`）→ 一切正常 ✓；
                // 只有**执行端先死、后活**这条序列才会踩到 —— 我头几轮重复了 10 次"重启 App"，
                // 一次都没复现，就是没走这条序列 ✓。
                // ⚠️⚠️ **条件原来写反了** ✗✓（2026-09-26 修 ✓）—— 这是"执行端重启后终端永远空白"的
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
                    // 第一次用永久码连 `/term` 会被服务端拒 ✗（永久码在 /term 上不算数 ✓，
                    // 必须凭设备令牌 ✓ —— 这是对的设计 ✓）；而**同一时刻** `/ws` 刚拿到
                    // `paired{token}` ✓ → `token` 这个 prop 在"正在连"的时候就被设下来了 ✓
                    // → 那一次 `maybeConnect()` 命中"正在连同一条" → **早退** ✗；
                    // 等这次连接失败、状态被清干净之后，**再也没有人来叫我们** ✗ ——
                    // props 都已经设过了，Kuikly 不会再推一遍 ✓。
                    //
                    // 症状（真机实测 ✓）：App 显示「已连接 · 通用终端」✓，终端一片空白 ✗，
                    // 而执行端那边**一条 `/term` 日志都没有** ✓。
                    // 补这一句之后：失败收尾时发现"想要的凭据 ≠ 刚试过的凭据" → 立刻重连 ✓。
                    val wanted = connectionKey(endpoint)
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
                // `attr{}` 设 prop 时才被调用 ✓，而**执行端重启并不会触发它** ✗ ⇒ 不重试就还是连不上 ✓。
                // 用固定间隔（够便宜 ✓）；视图已销毁就不再重试 ✓。
                val v = this@AirTerminalRenderView      // ⚠️ 这里在协程作用域里，`this` 不是 View ✓
                v.postDelayed(object : Runnable {
                    override fun run() {
                        // 视图还在、**且页面允许**才重试 ✓（用户主动断开后不许连回来 ✗）
                        if (v.scope != null && v.autoReconnect) v.maybeConnect()
                    }
                }, RETRY_MS)
            }
        }
    }

    private fun notifyStatus(text: String) {
        // Kuikly 的事件通道按 JSON 解析参数，必须传 Map/JSONObject 而非裸字符串
        statusCallback?.invoke(mapOf("text" to text))
    }

    /** 把按键/输入字节送回 daemon——**daemon 不理解语义，原样写进 PTY**。 */
    private fun sendBytes(bytes: ByteArray) {
        val ws = socket ?: return
        scope?.launch { runCatching { ws.send(Frame.Binary(true, bytes)) } }
    }

    // ---- 触摸：单指点按取焦；两指上下滑 = 滚动 ----

    /** 往上翻多少行（0 = 停在底部）。 */
    /** 页面允许时才自动重连 ✓（用户主动断开后置 false ✓，见 setProp 的 "autoReconnect" ✓）。 */
    @Volatile
    private var autoReconnect = true

    private var scrollOffset = 0
    private var scrolling = false
    private var lastScrollY = 0f
    private var downY = 0f

    /** 攒不够一行的滑动余量，见 scrollBy。 */
    private var pendingScroll = 0f

    /** 最近一次触摸位置：发鼠标事件时要带上坐标。 */
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    /** 超过这个位移才当滚动，避免把点按误判成滑动（单位：像素）。 */
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()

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
        if (focused) notifyStatus("键盘输入 → 终端 ✓")
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downY = event.getY()
                lastScrollY = downY
                lastTouchX = event.getX()
                lastTouchY = event.getY()
                scrolling = false
                requestFocus()
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                    as? android.view.inputmethod.InputMethodManager
                imm?.showSoftInput(this, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
            // 两指也算滚动（手持时更稳），单指拖动同样可以
            android.view.MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount >= 2) {
                scrolling = true
                lastScrollY = event.getY(0)
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (!scrolling && kotlin.math.abs(event.getY() - downY) > touchSlop) scrolling = true
                if (scrolling) {
                    // 手指下滑 = 内容下拉 = 看更早的内容（与所有滚动视图一致）
                    val dy = event.getY(0) - lastScrollY
                    lastScrollY = event.getY(0)
                    lastTouchX = event.getX(0)
                    lastTouchY = event.getY(0)
                    scrollBy(dy)
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                // 没越过阈值的「点按」= 鼠标点击（远端开了鼠标上报才有意义）
                if (!scrolling) sendTapAt(event.getX(), event.getY())
                scrolling = false
            }
            android.view.MotionEvent.ACTION_POINTER_UP,
            android.view.MotionEvent.ACTION_CANCEL,
            -> scrolling = false
        }
        return true
    }

    /** 把点按位置换算成终端格并送出一次点击。 */
    private fun sendTapAt(x: Float, y: Float) {
        if (cellW <= 0f || cellH <= 0f) return
        if (!screen.isMouseTrackingActive) return
        // 屏幕上显示的是「第 bufferRow 行」，点击要落在同一行上
        val col = (x / cellW).toInt().coerceIn(0, cols - 1) + 1
        val row = (y / cellH).toInt().coerceIn(0, rows - 1) + 1
        screen.sendMouseClick(col, row)
    }

    /**
     * 滚动的三层语义（这是终端滚动的标准做法）：
     * 1. **备用屏**（vim/less/htop）没有回滚缓冲 → 转成方向键发给程序——这正是
     *    `less`/`man` 在手机上的滚动方式；
     * 2. 主屏 → 翻本地回滚缓冲；
     * 3. 到边界就不动，不做无谓的重绘。
     *
     * [dyPixels] 为正表示「想看更早的内容」（手指下滑）。
     */
    private fun scrollBy(dyPixels: Float) {
        if (cellH <= 0f) return
        // 滑动是一连串小位移，每次都不足一行；必须把余量攒起来，
        // 否则「每帧取整」会把所有零头丢掉，表现为**完全滚不动**。
        pendingScroll += dyPixels
        val lines = (pendingScroll / cellH).toInt()
        if (lines == 0) return
        pendingScroll -= lines * cellH

        // 分层：谁能滚就让谁滚（见 docs/terminal-pipe-design.md §5.1 的职责边界）
        // 1) 远端开着鼠标上报（tmux `mouse on` 就会，且它会切到备用屏，
        //    本地根本没有回滚缓冲）→ 发滚轮事件，让 tmux/程序自己滚；
        // 2) 有本地回滚缓冲 → 自己翻；
        // 3) 备用屏且无鼠标上报（vim/less 的默认态）→ 发方向键。
        if (screen.isMouseTrackingActive) {
            val col = (lastTouchX / cellW).toInt().coerceAtLeast(0) + 1
            val row = (lastTouchY / cellH).toInt().coerceAtLeast(0) + 1
            repeat(kotlin.math.abs(lines)) { screen.sendMouseWheel(up = lines > 0, col = col, row = row) }
            return
        }

        if (screen.isAlternateBuffer) {
            repeat(kotlin.math.abs(lines)) {
                sendSpecialKey(if (lines > 0) "UP" else "DOWN")
            }
            return
        }

        val next = (scrollOffset + lines).coerceIn(0, screen.scrollbackRows)
        if (next != scrollOffset) {
            scrollOffset = next
            invalidate()
        }
    }

    // ---- 尺寸：网格由控件大小决定（这正是 capture-pane 做不到的）----

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // ⭐ **和 `AirScreenRenderView` 那条 `AirScreenSize` 对称的一行** ✓✓（2026-09-26 加 ✓）：
        // 为什么要有它：排查"横屏下分栏不对称"时，**只量屏幕那一栏是不够的** ✗ ——
        // 必须**同时知道终端那一栏多高** ✓，才能判断"是屏幕被压扁 ✗"还是"两个都扁 ✗"。
        //（实测背景：2026-09-26 横屏下 `AirScreenSize` 报 `pane=1089x91` ✗，
        //  而竖屏是 `pane=493x1242` ✓ —— 差 98% ✓，但不知道终端那边是多少 ✓）。
        android.util.Log.d("AirTerminalSize", "pane=${w}x$h")
        if (w <= 0 || h <= 0) return
        // ⚠️ **先按屏宽定字号，再由字号算列数**（原来是反的、而且字号根本没变过）。
        //
        // 原来字号写死 28f、只让列数跟着宽度走，于是同一份代码在小屏上只能放
        // 二十来列、在平板上又挤到上百列。注释写着"字号按屏宽自适应"，
        // 但代码里从来没有这一步。
        //
        // 现在反过来：先假定**目标列数**（TARGET_COLS），由它反推一格多宽、
        // 字号多大，再夹到上下限。这样「一屏多少列」在各设备上基本一致，
        // 字随屏幕缩放。
        run {
            val byWidth = (w.toFloat() / TARGET_COLS) / 0.62f
            paint.textSize = byWidth.coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)
        }
        val targetCols = (w / (paint.textSize * 0.62f)).toInt().coerceAtLeast(20)
        cellW = w.toFloat() / targetCols
        cellH = paint.textSize * 1.35f
        val newCols = targetCols
        val newRows = (h / cellH).toInt().coerceAtLeast(5)
        if (newCols == cols && newRows == rows) return
        cols = newCols
        rows = newRows
        screen.resize(cols, rows)
        if (rowChars.size < cols * 2) rowChars = CharArray(cols * 2)
        sendControl("""{"type":"resize","cols":$cols,"rows":$rows}""")
        invalidate()
    }

    private fun sendControl(json: String) {
        val ws = socket ?: return
        scope?.launch { runCatching { ws.send(Frame.Text(json)) } }
    }

    // ---- 绘制 ----

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val defaultFg = TerminalColors.COLOR_SCHEME.mDefaultColors[TextStyle.COLOR_INDEX_FOREGROUND]
        val defaultBg = TerminalColors.COLOR_SCHEME.mDefaultColors[TextStyle.COLOR_INDEX_BACKGROUND]
        paint.textSize = cellH / 1.35f
        val baselineOffset = cellH * 0.78f

        for (y in 0 until rows) {
            // 画布位置用 y；缓冲行号用 y - scrollOffset（负数即回滚缓冲）
            val bufferRow = y - scrollOffset
            var x = 0
            while (x < cols) {
                val range = screen.cellCharRange(bufferRow, x)
                val style = screen.cellStyle(bufferRow, x)
                val fg = colorOf(TextStyle.decodeForeColor(style))
                val bg = colorOf(TextStyle.decodeBackColor(style))

                // 背景：每个格子都画（宽字符的延续列 range 为空，跳过即可）
                if (range.isEmpty()) {
                    x++
                    continue
                }
                if (bg != defaultBg) {
                    paint.color = bg
                    canvas.drawRect(x * cellW, y * cellH, (x + range.count()) * cellW, (y + 1) * cellH, paint)
                }

                val text = String(rowText(bufferRow), range.first, range.count())
                if (text.isNotBlank()) {
                    paint.color = fg
                    paint.isFakeBoldText = (TextStyle.decodeEffect(style) and TextStyle.CHARACTER_ATTRIBUTE_BOLD) != 0
                    paint.isUnderlineText = (TextStyle.decodeEffect(style) and TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE) != 0
                    canvas.drawText(text, x * cellW, y * cellH + baselineOffset, paint)
                }
                x += range.count()
            }
        }
    }

    /** 取第 y 行的字符（复用缓冲，避免每帧分配）。 */
    private fun rowText(y: Int): CharArray {
        val n = screen.copyRowChars(y, rowChars)
        return rowChars
    }

    /**
     * `decodeForeColor/decodeBackColor` 的返回值有两种可能：
     * - **调色板索引**：0..NUM_INDEXED_COLORS-1，要去查表；
     * - **真彩色**：`0xff000000 | rgb`，作为 Int 是负数，直接用。
     *
     * （TRUECOLOR 标志位在 TextStyle 里是 private，所以按取值范围区分。）
     */
    private fun colorOf(value: Int): Int =
        if (value in 0 until TextStyle.NUM_INDEXED_COLORS) {
            TerminalColors.COLOR_SCHEME.mDefaultColors.getOrElse(value) { value }
        } else {
            value
        }

    // ---- 输入 ----

    /**
     * 软键盘：文字走 InputConnection 的提交回调，转成 UTF-8 字节发走。
     * 硬件键走 [onKeyDown]，用终端模拟器的按键表翻译成转义序列。
     */
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        // 关掉联想/自动纠错：终端里这些会污染输入
        outAttrs.inputType = InputType.TYPE_NULL
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
        return object : BaseInputConnection(this, true) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                text?.toString()?.let { sendBytes(it.toByteArray()) }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent?): Boolean {
                if (event?.action == KeyEvent.ACTION_DOWN) handleKeyCode(event)
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                repeat(beforeLength.coerceAtMost(64)) { sendBytes(byteArrayOf(0x7f)) }
                return true
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (handleKeyCode(event)) return true
        return super.onKeyDown(keyCode, event)
    }

    /**
     * 按键 → 终端字节。两条路径都要走：
     * 1. 特殊键（方向键/F1/Tab/回车…）走 vendored 的按键表，翻译成转义序列；
     * 2. **普通字符走 `unicodeChar`**——`inputType = TYPE_NULL` 时软键盘不发 commitText，
     *    而是发带 unicodeChar 的按键事件（Gboard 等的行为）。
     */
    private fun handleKeyCode(event: KeyEvent): Boolean {
        val mod = stickyMask() or
            (if (event.isShiftPressed) 1 else 0) or
            (if (event.isAltPressed) 2 else 0) or
            (if (event.isCtrlPressed) 4 else 0)
        val ctrl = event.isCtrlPressed || (mod and 4) != 0
        val alt = event.isAltPressed || (mod and 2) != 0

        com.termux.terminal.KeyHandler.getCode(
            event.keyCode,
            mod,
            screen.cursorKeysApplicationMode,
            screen.keypadApplicationMode,
        )?.let {
            sendBytes(it.toByteArray())
            consumeSticky()
            return true
        }

        val cp = event.unicodeChar
        if (cp != 0) {
            sendBytes(encodeChar(cp, ctrl, alt))
            consumeSticky()
            return true
        }
        return false
    }

    /** 普通字符 → UTF-8 字节；Ctrl/Alt 修饰按终端的惯例处理。 */
    private fun encodeChar(codePoint: Int, ctrl: Boolean, alt: Boolean): ByteArray {
        if (ctrl) {
            val lower = Character.toLowerCase(codePoint)
            val c = if (lower in 'a'.code..'z'.code) lower - 'a'.code + 1 else codePoint and 0x1f
            return byteArrayOf(c.toByte())
        }
        val bytes = String(Character.toChars(codePoint)).toByteArray()
        // Alt 在终端里就是前缀一个 ESC
        return if (alt) byteArrayOf(0x1b) + bytes else bytes
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        val s = scope
        val ws = socket
        val http = client
        scope = null
        socket = null
        client = null
        connected = false
        // close 是挂起的，得在协程里收尾
        s?.launch {
            runCatching { ws?.close() }
            runCatching { http?.close() }
        }
        s?.cancel()
    }

    private companion object {
        /** 连接掉线后多久重试一次 ✓（2026-09-26 加 ✓，配合 connect() 里的主动重试 ✓）。 */
        const val RETRY_MS = 2_000L

        /** 常用键条用的键名 → Android 按键码；编码交给 vendored 的 KeyHandler。 */
        val SPECIAL_KEYS = mapOf(
            "ESC" to KeyEvent.KEYCODE_ESCAPE,
            "TAB" to KeyEvent.KEYCODE_TAB,
            "ENTER" to KeyEvent.KEYCODE_ENTER,
            "UP" to KeyEvent.KEYCODE_DPAD_UP,
            "DOWN" to KeyEvent.KEYCODE_DPAD_DOWN,
            "LEFT" to KeyEvent.KEYCODE_DPAD_LEFT,
            "RIGHT" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "HOME" to KeyEvent.KEYCODE_MOVE_HOME,
            "END" to KeyEvent.KEYCODE_MOVE_END,
            "PGUP" to KeyEvent.KEYCODE_PAGE_UP,
            "PGDN" to KeyEvent.KEYCODE_PAGE_DOWN,
            "DEL" to KeyEvent.KEYCODE_FORWARD_DEL,
            "BS" to KeyEvent.KEYCODE_DEL,
            "F1" to KeyEvent.KEYCODE_F1,
            "F2" to KeyEvent.KEYCODE_F2,
            "F3" to KeyEvent.KEYCODE_F3,
            "F4" to KeyEvent.KEYCODE_F4,
        )

        const val DEFAULT_COLS = 80
        const val DEFAULT_ROWS = 24

        /**
         * 目标列数：终端里公认舒服的宽度。字号由它反推（见 [onSizeChanged]），
         * 所以这个值直接决定"一屏像不像终端"。
         * 80 是经典终端宽度，但手机上会小到看不清；40 是移动端的常用折中。
         */
        const val TARGET_COLS = 40f

        /** 字号初始值与上下限——防止极端屏幕比例把字挤没或撑爆。 */
        const val DEFAULT_TEXT_SIZE = 28f
        const val MIN_TEXT_SIZE = 16f
        const val MAX_TEXT_SIZE = 44f
        const val DEFAULT_BG = 0xFF14171A.toInt()
    }
}

/**
 * 「页面上有没有自绘浮层」这个状态要跨到 Activity 去 ✓。
 *
 * ⚠️ 为什么需要它 ✗✓（2026-09-26 修 ✓）：自绘浮层**不接管返回键** ✗ ——
 * 确认框开着时按 Back 会**穿透到 Activity ⇒ 直接退出 app** ✓（实测 ✓）。
 * Kuikly 的状态在页面侧 ✓，Activity 读不到 ✗ ⇒ 用它当中转 ✓。
 */
internal object OverlayGate {
    @Volatile
    var open: Boolean = false

    /** 是否连着机器 ✓。连着时 Back 只退后台（否则会同时断掉 /ws 与 /term ✗）。 */
    @Volatile
    var connected: Boolean = false
}
