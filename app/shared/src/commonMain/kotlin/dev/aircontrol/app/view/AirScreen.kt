package dev.aircontrol.app.view

import com.tencent.kuikly.core.base.Attr
import com.tencent.kuikly.core.base.DeclarativeBaseView
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.base.event.Event
import com.tencent.kuikly.core.nvi.serialization.json.JSONObject

/**
 * 屏幕画面组件（Kuikly 自定义 View，见 docs/remote-desktop-design.md）。
 *
 * 与 [AirTerminalView] 同一个套路：**Kuikly 侧只说「放哪儿、连哪台」**，
 * 二进制帧的收发、块解码、贴图绘制全在原生侧完成——因为 Kuikly 的属性/方法通道
 * 不支持传二进制，而像素流本来就是二进制。
 *
 * 原生侧自持到 daemon `/screen` 的 WebSocket。**它不理解画面内容**：
 * 只把块贴到 (x, y)，不识别窗口、不解析文字（管道边界）。
 */
class AirScreenView : DeclarativeBaseView<AirScreenAttr, AirScreenEvent>() {

    override fun createAttr(): AirScreenAttr = AirScreenAttr()

    override fun createEvent(): AirScreenEvent = AirScreenEvent()

    override fun viewName(): String = VIEW_NAME

    /**
     * 请Server服务端重发整屏。画面错乱、从后台回来、切换设备后调用——
     * 增量帧没法自己纠错，只能重新要一张完整的。
     */
    fun requestKeyframe() {
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("keyframe", "{}")
        }
    }

    /**
     * 请Server服务端打开**能解决"点不动"的那一页系统设置**（macOS 是「辅助功能」）。
     *
     * 为什么让Server服务端开、而不是手机自己想办法：那个开关在**那台电脑**上，
     * 手机这边做什么都没用。Server服务端知道缺什么，就该由它把用户送到那一页
     * （见 `HostInput.permissionSettings`）。
     *
     * ⚠️ 界面**只在能力上报说"这一页能解决问题"时**才该显示入口 ——
     * 一个按了没用的按钮比不给按钮更糟。
     */
    fun openScreenPermissionSettings() {
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("screen-permission", "{}")
        }
    }
    fun openInputPermissionSettings() {
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("input-permission", "{}")
        }
    }

    /**
     * 把一段文字**打进Server服务端的当前焦点**（Stage B 的 `text` 事件）。
     *
     * 与点击同一条通道，但语义不同：点击是"在某个位置按一下"，打字是"往当前焦点
     * 送一串 Unicode"。所以它**不需要坐标** —— 用户得先自己点进那个输入框
     *（点哪点哪刚好负责这件事）。
     *
     * ⚠️ 走的是 `CGEventKeyboardSetUnicodeString` 那条原语，**不是模拟按键序列**：
     * 后者打不出中文、非美式键盘全错。
     */
    fun typeText(value: String, mods: List<String> = emptyList()) {
        if (value.isEmpty()) return
        performTaskWhenRenderViewDidLoad {
            // 报文形状是 `{"type":"text","text":…}`；这里只把参数包成 `{"text":…}`，
            // **转义由 [screenTypeParams] 负责**（引号/反斜杠/换行/控制字符，8 条用例钉着）。
            // 原生侧再解一次、重新拼报文（那边用 org.json）。
            renderView?.callMethod("type", screenTypeParams(value, mods))
        }
    }

    /**
     * 按一个**具名按键**到Server服务端的当前焦点（`ESC` / `TAB` / `ENTER` / `UP` / `LEFT` …）。
     *
     * 为什么不能拿文字那条路凑：方向键、ESC、回车在多数应用里**不是字符、是命令**
     * （菜单、列表选择、对话框按钮）。名字与终端键条用的是同一套，
     * Server服务端认不出就什么都不做（见 daemon 的 `macKeyCode`）。
     */
    /**
     * [mods] 是**同时按住的修饰键**（`shift` / `ctrl` / `alt` / `cmd`）。
     *
     * 为什么屏幕这条路上必须有它：`Shift+Tab` 与 `Tab` 在 TUI 里常常是**相反方向**，
     * `Ctrl+C` / `Cmd+W` 更是完全不同的操作 ✗ —— 不带修饰键发出去，
     * 对面收到的就是**另一件事**（而且不报错 ✗）。
     */
    /** ⭐ 输入模式：true = 光标模式（手指当触控板 ✓），false = 触摸模式（点哪点哪 ✓）。 */
    fun setInputMode(cursor: Boolean) {
        // ⚠️⚠️ **必须走 `performTaskWhenRenderViewDidLoad`** ✓✓（2026-09-26 修 ✓）：
        // 原来直接 `renderView?.callMethod(...)` ✗ —— **视图还不存在时，`?.` 会静默地什么都不做** ✗，
        // 而调用方（`useScreenCursor`）以为已经设好了 ✓：**面板高亮变了** ✓、**持久标志也存了** ✓，
        // **唯独原生视图一无所知** ✗。
        // ⇒ 用户"**先选光标模式、再切到屏幕视图**"时，拖动**变成滚动** ✗ ——
        //   而界面明写着「拖动 = 移动光标」✗（2026-09-26 实测：Server服务端收到的是 `/screen 滚动` 而不是 `/screen 移动` ✓）。
        //
        // 这个包装器是**本项目既有的模式** ✓（`keyframe` ✓ / `screen-permission` ✓ / `key` ✓ 都这么发 ✓）：
        // **视图已加载就立刻执行 ✓；还没加载就排队，等加载完再执行** ✓ ——
        // 正好补上"设模式时视图还没在"这个缺口 ✓。
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("inputMode", """{"cursor":$cursor}""")
        }
    }

    fun sendKey(name: String, mods: List<String> = emptyList()) {
        if (name.isEmpty()) return
        // 有修饰键就发 JSON，没有就还是**裸名字**（老形态）——
        // 兼容是双向的：Android 侧两种都认 ✓，这里也尽量不改老样子 ✓。
        val payload = screenKeyPayload(name, mods)
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("key", payload)
        }
    }

    companion object {
        /** 必须与原生侧注册名完全一致。 */
        const val VIEW_NAME = "AirScreen"
    }
}

/** 屏幕属性：连哪台机器、要多大、多快。 */
class AirScreenAttr : Attr() {

    /**
     * 设备标识 + 设备令牌。
     *
     * **必须带**：连接码是**一次性**的，`/ws` 认证时就把它用掉了；
     * 这两个通道再用同一个码去连只会被拒——表现成"已连接但终端一片空白"
     * （实测踩到）。令牌是长期凭证，不受一次性影响。
     */
    fun deviceId(value: String): AirScreenAttr {
        "deviceId" with value
        return this
    }

    fun token(value: String): AirScreenAttr {
        "token" with value
        return this
    }

    fun host(value: String): AirScreenAttr {
        "host" with value
        return this
    }

    fun port(value: Int): AirScreenAttr {
        "port" with value
        return this
    }

    fun pin(value: String): AirScreenAttr {
        "pin" with value
        return this
    }

    /** 请求的最大宽度；Server服务端按此等比缩小。手机屏不需要全分辨率。 */
    fun maxWidth(value: Int): AirScreenAttr {
        "maxWidth" with value
        return this
    }

    /** 帧率上限。远程桌面用于「看清楚 + 必要时点一下」，不是看视频。 */
    fun maxFps(value: Int): AirScreenAttr {
        "maxFps" with value
        return this
    }

    /**
     * 画质档位：`low` / `normal` / `high`（Server服务端按档位调整编码质量）。
     *
     * 与 [maxWidth] / [maxFps] 一起构成省流量的三个杠杆 —— 只降分辨率与帧率的话，
     * 画质那一档的浪费一点不比它们小 ✓。
     */
    fun quality(value: String): AirScreenAttr {
        "quality" with value
        return this
    }

    /**
     * ⭐ **画面怎么放进控件** ✓✓（2026-09-30 加 ✓ —— 治"点不动" ✓，见 [ScreenFit]）。
     *
     * 走的是**既有的属性链** ✓（和 `maxFps` / `quality` 一模一样 ✓）——
     * **不另开一条通道** ✗（那样等于又多一份要同步的东西 ✓）。
     * ⚠️ 取值用 [ScreenFit.wire] ✓，**两端不许自己写字面量** ✗（见它的注释 ✓）。
     */
    fun fit(value: ScreenFit): AirScreenAttr {
        "fit" with value.wire()
        return this
    }

    /**
     * **画面滚到哪儿了** ✓（[ScreenFit.ORIGINAL] 那一档要用 ✓；默认 0 ✓）。
     *
     * ⚠️ **为什么要走属性链而不是"原生自己存着"** ✗✓：
     * 坐标换算在**共有层**（`ScreenTap` ✓），它**必须知道偏移** ✓ ——
     * 偏移若只存在原生视图里 ✓，共有层算出来的坐标就永远是"没滚过"的那一份 ✗✓。
     * ⇒ **状态在 Kuikly 这一侧 ✓，原生只负责"把手势收上来、把新偏移报回来"** ✓
     *（**这正是"原生只留画像素 ＋ 收事件"那条判据** ✓）。
     */
    fun offX(value: Float): AirScreenAttr {
        "offX" with value
        return this
    }

    /** 见 [offX] ✓。 */
    fun offY(value: Float): AirScreenAttr {
        "offY" with value
        return this
    }
}

/** 屏幕事件：连接状态（画面尺寸也走这条，便于界面显示当前分辨率）。 */
/**
 * 屏幕通道**状态那句话的词表** ✓✓（2026-09-30 加 ✓ —— 它治的是"**两套词**"这个病 ✗✓）。
 *
 * ## 病是什么 ✗（真机上量出来的 ✓）
 *
 * 同一件事 —— "通道连上了" —— **两端各说各的** ✗✓：
 * ```
 * Android（AirScreenRenderView.kt）  notifyStatus("屏幕已连接 $host:$port")   ← 页面认这套 ✓
 * iOS    （AirScreen.m）             p_note("通道状态：CONNECTED")            ← 页面【不认】✗
 * 页面   （ConsolePage.kt）          if (it.startsWith("屏幕已连接"))          ← 只认 Android 那套 ✗
 * ```
 * ⇒ **两个后果，都在 iOS 上** ✗：
 * 1. 页面里那句「**通道刚连上 ⇒ 等帧的计时归零**」✓（`screenWaited = false` ✓）
 *    **从来没生效过** ✗ ⇒ `screenWaited` 一直背着"进视图起 8 秒"那笔账 ✓
 *    ⇒ **说明块照常准时上位** ✗✓ —— 而这正是用户第 7 条
 *    （「屏幕视图总是连不上，点了能看到画面，过一会又断开」✓）的机制 ✓；
 * 2. `TopBarNote.isPlainConnected` ✓ 也认不出它 ✗ ⇒
 *    「通道状态：CONNECTED」被当成"**要说给用户听的话**"显示了 ✗✓
 *    （它其实是句内部状态 ✓ —— 截图里顶栏那行字就是它 ✓）。
 *
 * ## 规矩 ✓
 *
 * **跨层契约只许有一份** ✓（和本文件里 `screenKeyPayload` 同一个理由 ✓）——
 * 那句话是 Kuikly → 原生 → 页面 的契约 ✓，格式错一个字的**表现是"某条逻辑静默不生效"** ✗✓，
 * 而**没有任何报错** ✓ ⇒ 只能靠"两端调同一个函数"来保证 ✓。
 *
 * ⚠️ 它必须是**纯函数** ✓ ⇒ 能单测 ✓（见 `ScreenStatusTextTest` ✓）。
 */
object ScreenStatusText {
    /** 「屏幕已连接」这四个字是**判据的前缀** ✓ —— 改它等于改判据 ✓。 */
    const val CHANNEL_CONNECTED = "屏幕已连接"

    /** 通道**连上了**那句 ✓（Android 一直发的是这个 ✓；iOS 现在也开始发 ✓）。 */
    fun channelConnected(host: String, port: Int): String = "$CHANNEL_CONNECTED $host:$port"

    /**
     * 这句话是不是"通道连上了" ✓。
     *
     * ⚠️ **必须用 `startsWith` 判前缀** ✗✓：
     * iOS 那边还有一套给日志看的 `通道状态：CONNECTED` / `…DISCONNECTED` ✓ ——
     * 后者**也含 "CONNECTED"** ✗ ⇒ 用 `contains` 会把"断开了"认成"连上了" ✓。
     */
    fun isChannelConnected(s: String): Boolean = s.startsWith(CHANNEL_CONNECTED)
}

/**
 * **一次拖动** ✓✓（2026-09-30 加 ✓ —— 只有 `ORIGINAL` 那一档会来 ✓）。
 *
 * ⚠️ **它同时带着"控件多大"** ✗✓ —— 因为**边界要由共有层算** ✓
 *（`clampScreenOffset` ✓），而**控件尺寸只有原生知道** ✓。
 * ⇒ **原生只报数（位移 ＋ 自己的尺寸）✓，算和存都在 Kuikly 这一侧** ✓ ——
 * **这正是"原生只留画像素 ＋ 收事件"那条判据** ✓。
 *
 * ⚠️ **位移是"这一下"的增量，不是绝对位置** ✗✓ † 原生不知道边界 ✓，
 * "能到哪儿"必须由收方决定 ✓。
 */
data class ScreenPan(
    /** 控件尺寸（像素 ✓）—— 边界要用它 ✓。 */
    val viewW: Int,
    val viewH: Int,
    /**
     * **当前帧多大**（来自帧头 ✓）—— 边界也要用它 ✓。
     *
     * ⚠️ **为什么由原生报、而不是页面自己存** ✗✓：**帧尺寸本来就只活在原生视图里** ✓
     *（**画图要用它** ✓），页面从来没收到过它 ✓ —— 与其为此新增一份状态 ✓
     *（**多一份就要多同步一处** ✗），不如**让报位移的那条消息顺手带上它** ✓。
     * **判据不破** ✓：原生**只报数** ✓，**边界仍然由共有的 [clampScreenOffset] 算** ✓。
     */
    val frameW: Int,
    val frameH: Int,
    /** **这一下**拖了多少（像素 ✓，正数 = 画面往左/往上走 ✓）。 */
    val dx: Float,
    val dy: Float,
)

class AirScreenEvent : Event() {

    /** 事件回调的参数必须是 JSONObject（Kuikly 的事件通道会按 JSON 解析）。 */
    fun status(handler: (String) -> Unit) {
        register(EVENT_STATUS) {
            handler((it as? JSONObject)?.optString("text") ?: "")
        }
    }

    /**
     * ⭐ **画面被拖动了** ✓✓（2026-09-30 加 ✓ —— 滚动那条路的最后一段 ✓）。
     *
     * ## 为什么走事件通道，而不是让原生自己存 ✗✓
     *
     * **坐标换算在共有层**（`ScreenTap` ✓），**它必须知道偏移** ✓ ——
     * 偏移若只存在原生视图里 ✓，**共有层算出来的坐标就永远是"没滚过"的那一份** ✗✓。
     * ⇒ **原生只负责"把手指的位移报上来"** ✓，**存和钳都在 Kuikly 这一侧** ✓
     *（**这正是"原生只留画像素 ＋ 收事件"那条判据** ✓）。
     *
     * ⚠️ **报的是【这一下的位移】，不是绝对位置** ✗✓ ——
     * 原生不知道边界（**边界在共有的 [clampScreenOffset] 里** ✓），
     * 所以"存哪儿、能到哪儿"必须由收方决定 ✓。
     */
    fun screenPan(handler: (ScreenPan) -> Unit) {
        // ⚠️⚠️ **名字叫 `screenPan` 而不是 `pan`** ✗✓（2026-09-30 实测撞车 ✓）：
        //   Kuikly 的 `Event` 基类**本来就内置了 `pan`** ✓（本仓也在用 `longPress` ✓）——
        //   我一开始就叫 `pan` ✓，编译期直接报 **"Accidental override"** ✓。
        //
        // ⚠️ **而内置那个 `pan` 不够用** ✗✓：它只给位移 ✓，而我们的**边界要用"控件多大"** ✓
        //   （`clampScreenOffset` ✓），**控件尺寸只有原生知道** ✓ ⇒ 载荷得带它 ✓。
        //   ⇒ **不是不用官方机制** ✗ —— **事件通道、`register`、`JSONObject` 全是官方的** ✓，
        //   只是**多带两个字段** ✓（**和 `status` / `input` 完全同一条路** ✓）。
        register(EVENT_PAN) {
            val o = it as? JSONObject
            fun f(k: String) = (o?.optString(k) ?: "0").toFloatOrNull() ?: 0f
            fun i(k: String) = (o?.optString(k) ?: "0").toIntOrNull() ?: 0
            handler(
                ScreenPan(
                    viewW = i("viewW"),
                    viewH = i("viewH"),
                    frameW = i("frameW"),
                    frameH = i("frameH"),
                    dx = f("dx"),
                    dy = f("dy"),
                ),
            )
        }
    }

    /**
     * 输入注入能力（Server服务端 attach 时推过来的那条 `{"type":"input"}`）。
     *
     * 界面据此决定那块提示是"点哪点哪"还是"只能看，点不动 —— 缺什么"，
     * 以及要不要给「去开权限」。
     */
    fun input(handler: (ScreenInput) -> Unit) {
        register(EVENT_INPUT) {
            val o = it as? JSONObject
            // ⚠️⚠️ **键名曾经对不上，这里必须读【嵌套】的** ✓✓（2026-09-26 修 ✓）：
            // Server服务端发的是 `{"click":{"available":…,"reason":…,"openSettings":…},
            // "text":{…},"screen":{…}}` ✓（见 `screenStateFrame` ✓，字段名有单测钉着 ✓），
            // 而这里原来读的是【扁平键】`canClick` / `clickReason` / `canType` … ✗ ——
            // Server服务端【从不发】这些键 ✓ ⇒ `optBoolean` 全部落到默认值 ✓
            // ⇒ 界面永远认为"点不动、打不了"✗。
            // 实测症状（round 349 复现 ✓）：屏幕区底下那行写着「只能看，点不动 ——」✗，
            // 而**原生侧其实点得动** ✓（`AirScreenRenderView` 按嵌套读 ✓）⇒ 坏的只是那句话 ✓。
            // 现在：**先读嵌套 ✓，读不到再退回扁平 ✓**（兼容历史发送方 ✓）。
            val click = o?.optJSONObject("click")
            val text = o?.optJSONObject("text")
            val screen = o?.optJSONObject("screen")
            handler(
                ScreenInput(
                    canClick = click?.optBoolean("available") ?: (o?.optBoolean("canClick") ?: false),
                    clickReason = click?.optString("reason") ?: (o?.optString("clickReason") ?: ""),
                    canOpenSettings = click?.optBoolean("openSettings")
                        ?: (o?.optBoolean("canOpenSettings") ?: false),
                    canType = text?.optBoolean("available") ?: (o?.optBoolean("canType") ?: false),
                    typeReason = text?.optString("reason") ?: (o?.optString("typeReason") ?: ""),
                    canCapture = screen?.optBoolean("available") ?: (o?.optBoolean("canCapture") ?: true),
                    captureReason = screen?.optString("reason") ?: (o?.optString("captureReason") ?: ""),
                    canOpenScreenSettings = screen?.optBoolean("openSettings")
                        ?: (o?.optBoolean("canOpenScreenSettings") ?: false),
                    // 顶层标量 ✓（Server服务端 `screenStateFrame` 里 `put("foreground", …)` ✓）。
                    // 读不到就是空串 ⇒ 界面不显示那一句 ✓（不猜、也不撒谎 ✓）。
                    foreground = o?.optString("foreground") ?: "",
                ),
            )
        }
    }

    companion object {
        const val EVENT_STATUS = "status"
        /**
         * ⭐ **画面被拖动了** ✓✓（2026-09-30 加 ✓ —— 只有 `ORIGINAL` 那一档会发 ✓）。
         *
         * ⚠️ 参数必须是 JSONObject ✗✓（Kuikly 的事件通道按 JSON 解析 ✓）——
         * 和 [EVENT_STATUS] 同一条规矩 ✓；位移装在 `dx` / `dy` 里 ✓。
         */
        const val EVENT_PAN = "pan"
        const val EVENT_INPUT = "input"

        /**
         * **"这一条连接收到第一帧了"** 的信号 ✓✓（2026-09-29 加 ✓）。
         *
         * 为什么要在状态通道上加一条**不像给人看的话**的字符串 ✗✓：
         * 界面那边需要知道"到底有没有画面" ✓，而这个事实**只有原生渲染器知道** ✗
         * （帧是它收的 ✓，Kuikly 侧看不到 ✓）。已有的 `status` 通道是现成的 ✓、
         * 一起走不用新开一条事件 ✓ ⇒ 就用它当信号 ✓。
         *
         * ⚠️ **它不该显示给用户** ✗：用户要的是画面 ✓，不是"画面已到"四个字 ✓ ——
         * 共享侧收到它只置一个布尔（`ConsoleCtx.screenHasFrame` ✓），**不写进 `screenNote`** ✓。
         *
         * ⚠️ 这条信号存在的理由（用户 2026-09-29 报的洞 ✓）：
         * 「**终端连上了，但屏幕视图没有画面**」而**一句解释都没有** ✗ ——
         * Server服务端的看门狗只在**见过帧之后**才会说话 ✗（`lastFrameAtMs > 0` ✓）
         * ⇒ 一帧都没来过的情况，前端只能**靠等**来判断 ✓（见 `ScreenCenterHint.FIRST_FRAME_MS` ✓）。
         *
         * ⚠️⚠️ **不能再用"首字符 `\u0001`"那种不可见控制符的做法了** ✗✓（2026-09-30 实测推翻 ✓）。
         *
         * 原来的想法是：万一哪条旧路径把它当普通状态显示出来，控制符在界面上**看不见** ✓，
         * 总比冒出一句莫名其妙的"第一帧"强 ✓。
         *
         * **但它过不了 iOS 那条路** ✗✗：iOS 原生侧把这条信号当**事件回调的参数**回传 ✓，
         * 参数要走一遍 **JSON** ✓，而那个控制符**在途中就丢了** ✗ ——
         * 于是页面上 `it == FRAME_ARRIVED` **永远不成立** ✗ ⇒ 落进 `else` ⇒
         * 「画面还没来」永远不消失 ✓，屏幕上反而**真的冒出了"第一帧"那三个字** ✓✓
         *（实测：iOS 顶栏就是这么显示的 ✓ —— **本来想避免的尴尬，恰恰被这个设计造出来了** ✓）。
         *
         * ⇒ 改成**普通可读文字** ✓：JSON 一定保得住 ✓；万一哪天真泄漏到界面上 ✓，
         * 它也是一句**说得通**的话 ✓（而不是控制符或黑话 ✓）。
         * ⚠️ 换掉它**不影响 Android** ✓：Android 侧传的就是**这个常量本身** ✓
         *（`notifyStatus(AirScreenEvent.FRAME_ARRIVED)` ✓）⇒ 两边永远同一条比较 ✓。
         */
        const val FRAME_ARRIVED = "画面已到"
    }
}

/**
 * `/screen` 通道上报的**输入注入能力**。
 *
 * ## 为什么这东西必须一路传到界面
 *
 * 屏幕视图最难受的状态是"**看得见、点不动**" ✗ —— 如果只是静默不响应，
 * 用户会以为功能坏了。所以：能不能点、不能的话缺什么、以及
 * **有没有一个"打开设置就能解决"的页面**，三件事都要到界面上
 * （`integration-strategy.md` §4「能力必须可见」）。
 *
 * 默认值一律是"不能点"：解析失败时**不假装能点** —— 让用户点一下没反应，
 * 比让他看到"这里点不动，因为……"糟糕得多。
 */
data class ScreenInput(
    val canClick: Boolean = false,
    val clickReason: String = "",
    /**
     * 「去开权限」该不该出现。
     *
     * **只有Server服务端说"那一页真能解决"时才是 true** ——
     * 别的失败原因（没有图形界面、这个平台还没做注入）给它一个按钮，
     * 等于让用户白跑一趟。
     */
    val canOpenSettings: Boolean = false,
    /**
     * 能不能打字（`CGEventKeyboardSetUnicodeString` 那条路）。
     *
     * 和 [canClick] 是**两项独立的能力**：界面上"点不动"和"打不了字"该分开说
     *（前者是点画面，后者是往焦点送字）。它们通常同源（都要辅助功能权限），
     * 但**不假设** —— 平台以后可能只实现一半。
     */
    val canType: Boolean = false,
    /** 不能打字时缺什么（Server服务端给的原话）。 */
    val typeReason: String = "",
    /**
     * 能不能**采集画面** ✓（2026-09-25 加）。
     *
     * 缺「屏幕录制」权限时是 false ✓ —— 而那时屏幕上**什么都没有** ✓，
     * 用户看到的是"连上了但黑屏" ✗，以前**连原因都看不到** ✗。
     */
    val canCapture: Boolean = true,
    /** 不能采集时缺什么（Server服务端给的原话 ✓，里面就有"系统设置 → 隐私与安全性 → 屏幕录制" ✓）。 */
    val captureReason: String = "",
    /**
     * 「去开权限（屏幕录制）」该不该出现 ✓。
     *
     * 和 [canOpenSettings] 同一条规矩 ✓：**只有Server服务端说"那一页真能解决"时才是 true** ✓ ——
     * 非 macOS 上没有那一页 ✓，给它一个按钮等于让用户白跑一趟 ✗。
     */
    val canOpenScreenSettings: Boolean = false,
    /**
     * **此刻宿主的前台窗口是谁**（Server服务端推的原话 ✓，2026-09-26 加）。
     *
     * 为什么必须有它 ✗：`text` / `key` 的落点**由系统前台决定** ✗ ——
     * 实测（`docs/testing.md` §27）：前台是终端 ⇒ 字真的进了终端 ✓；
     * 前台是浏览器 ⇒ **同一段代码把那串命令打进了浏览器** ✗。
     * 而用户以为"字会进我在屏幕上看到的那个终端" ✓ ——
     * 不说清楚，界面就在**替Server服务端猜** ✗，而那正是这个文件反复吃过的亏 ✓
     *（见 [canClick] 那条注释：扁平键读错 ⇒ 界面永远说"点不动"✗）。
     *
     * 空串 = Server服务端拿不到（Wayland / 没装 x11-utils / 无图形会话 / 还没 attach ✓）
     * ⇒ **界面就不显示这一句** ✓（不猜、也不撒谎 ✓）。
     */
    val foreground: String = "",
)

/** 声明式用法：`AirScreen { attr { size(w, h); host(...) } }` */
fun ViewContainer<*, *>.AirScreen(init: AirScreenView.() -> Unit) {
    addChild(AirScreenView(), init)
}

/**
 * 屏幕按键发给原生侧的那段载荷。
 *
 * **两种形态**（Android 侧两种都认 ✓）：
 * · 没有修饰键 → **裸名字**（`"TAB"`）—— 老形态，保持不变；
 * · 有修饰键 → `{"name":"TAB","mods":["shift"]}` ✓。
 *
 * 抽成纯函数是为了**能单测**：这份字符串是跨层契约（Kuikly → 原生 → Server服务端），
 * 格式错一个引号的表现是"按键没反应"，而原因在三层之外的某一层 ✗。
 */
fun screenKeyPayload(name: String, mods: List<String>): String =
    if (mods.isEmpty()) {
        name
    } else {
        val escaped = name.replace("\\", "\\\\").replace("\"", "\\\"")
        """{"name":"$escaped","mods":[${mods.joinToString(",") { "\"$it\"" }}]}"""
    }

/**
 * 屏幕上**当前按住的修饰键**收成一份列表（发每一帧时带上）。
 *
 * ⚠️ 这条**不在发送时清空** ✓ —— 也就是"按一次 SHIFT，接下来连着按几个键都带 SHIFT" ✓
 * （发布说明里就是这么对用户承诺的 ✓）。抽成纯函数是为了能单测：
 * "连按几次"这条承诺，光靠读代码不算证据 ✗。
 */
fun screenModsOf(shift: Boolean, ctrl: Boolean, alt: Boolean): List<String> = buildList {
    if (shift) add("shift")
    if (ctrl) add("ctrl")
    if (alt) add("alt")
}
