package dev.aircontrol.app.view

import com.tencent.kuikly.core.base.Attr
import com.tencent.kuikly.core.base.DeclarativeBaseView
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.base.event.Event
import com.tencent.kuikly.core.nvi.serialization.json.JSONObject

/**
 * 真终端组件（Kuikly 自定义 View，见 docs/terminal-pipe-design.md）。
 *
 * Kuikly 侧只负责「在哪儿放一个终端」和「连哪台机器」；
 * 字节的收发、终端模拟、逐格渲染、按键翻译全在原生侧完成——
 * 因为 **Kuikly 的 View 方法不支持传二进制**，而终端流本来就是二进制。
 *
 * 原生侧自持 WebSocket（这也是 ttyd 的模型：终端组件自己管自己的 socket），
 * 连的是 daemon 的 `/term` 端点。
 */
class AirTerminalView : DeclarativeBaseView<AirTerminalAttr, AirTerminalEvent>() {

    override fun createAttr(): AirTerminalAttr = AirTerminalAttr()

    override fun createEvent(): AirTerminalEvent = AirTerminalEvent()

    override fun viewName(): String = VIEW_NAME

    /**
     * 发一个「特殊键」。软键盘打不出来的键（Esc/Tab/Ctrl/方向键）靠它——
     * 没有这一条，vim / htop 在手机上根本没法用。
     */
    fun sendKey(name: String) {
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("key", """{"name":"$name"}""")
        }
    }

    /**
     * 叫回系统输入法。
     *
     * 输入不再经过任何中间输入框——终端 View 自己实现了 `onCreateInputConnection`，
     * 点终端即可打字。这个键是给「键盘收起来之后想再叫回来」用的。
     */
    fun showKeyboard() {
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("showKeyboard", "{}")
        }
    }

    /**
     * 收走终端的输入法焦点（不是"发一个键"）。
     *
     * 为什么需要：切到「屏幕」后点屏幕输入框，Android 的 IME 仍连着终端
     * （终端 View 之前 `requestFocus()` 过）⇒ 打进去的字全进了终端，屏幕输入框的
     * `textDidChange` 一次都没触发。切屏幕时先把终端焦点/输入法收走，
     * 用户再点屏幕输入框才会真正聚焦到那个 Input。
     */
    fun hideKeyboard() {
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("hideKeyboard", "{}")
        }
    }

    /**
     * 让远端进入「历史/翻页」模式 ✓（2026-09-26 加 ✓）。
     *
     * ⚠️ 为什么需要它 ✗✓：终端跑在 **tmux** 里时，**tmux Client客户端必然占用外层终端的备用屏** ✓，
     * 而**备用屏按设计不保留回滚** ✓（真实终端也一样 ✓）⇒ app 那 1000 行回滚**在这条路径上用不上** ✗，
     * 历史其实在 **tmux 自己的 copy-mode** 里 ✓。而 app 的拖动在备用屏下发的是方向键 ✓，
     * 在 shell 提示符下**毫无作用** ✗ ⇒ 用户"翻不了历史" ✓。
     *
     * 这里发的就是 tmux 的 copy-mode 进入键 **`Ctrl-B [`** ✓（两个字节 ✓）。
     * ⚠️ **刻意不做成"拖动就自动发"** ✗：app 无法可靠判断对面是不是 tmux ✓，
     * 在普通 shell 里自动发会注入 Ctrl-B（readline 的 backward-char ✓）+ 一个方括号 ✓ ⇒
     * 用户会看到莫名其妙的行为 ✓。**交给用户按一下** ✓，风险为零 ✓。
     */
    fun enterCopyMode() {
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("enterCopyMode", "{}")
        }
    }

    /**
     * 切换粘滞修饰键。[mode] 为 `"tap"`（一次性，用过即清）或 `"lock"`（长按锁定）。
     * 状态由原生侧持有——它才是翻译按键的人。
     */
    fun setModifier(name: String, mode: String = "tap") {
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("modifier", """{"name":"$name","mode":"$mode"}""")
        }
    }

    companion object {
        /** 必须与原生侧注册名完全一致。 */
        const val VIEW_NAME = "AirTerminal"
    }
}

/** 终端属性：连哪台机器。网格尺寸由原生侧按控件大小自己算。 */
class AirTerminalAttr : Attr() {

    /**
     * 设备标识 + 设备令牌。
     *
     * **必须带**：连接码是**一次性**的，`/ws` 认证时就把它用掉了；
     * 这两个通道再用同一个码去连只会被拒——表现成"已连接但终端一片空白"
     * （实测踩到）。令牌是长期凭证，不受一次性影响。
     */
    fun deviceId(value: String): AirTerminalAttr {
        "deviceId" with value
        return this
    }

    fun token(value: String): AirTerminalAttr {
        "token" with value
        return this
    }

    fun host(value: String): AirTerminalAttr {
        "host" with value
        return this
    }

    fun port(value: Int): AirTerminalAttr {
        "port" with value
        return this
    }

    fun pin(value: String): AirTerminalAttr {
        "pin" with value
        return this
    }

    /**
     * 页面上**有没有自绘浮层**（确认框）盖着 ✓。
     *
     * ⚠️ 为什么要把它报给原生侧 ✗✓（2026-09-26 修 ✓）：**自绘浮层不接管返回键** ✗ ——
     * 用户在确认框上按 Back，**不会取消对话框**，而是**穿透到 Activity ⇒ 直接退出 app** ✓
     * （实测：退到 Android 桌面 ✓，还顺带把终端连接也拆了 ✓）。
     * Activity 读不到 Kuikly 的状态 ✗，所以借这个**无条件存在**的视图把状态带出去 ✓
     * （app 本来就用 `setProp` 给原生视图传值 ✓，不必新建桥 ✓）。
     */
    /**
     * 当前**是否连着机器** ✓（`/ws` 那条连接 ✓）。
     *
     * ⚠️ 为什么要报给原生侧 ✗✓（2026-09-26 加 ✓）：**连着的时候，Back 不该直接退出** ✗ ——
     * 退出会**同时断掉 `/ws` 与 `/term`** ✓，而用户往往只是想"先干点别的" ✓
     * ⇒ 这时应该**退到后台**（连接留着 ✓）。**没连着时保持惯例** ✓（主界面返回即退出 ✓）。
     * Activity 读不到 Kuikly 的状态 ✗，所以和 [overlayOpen] 一样借这个常驻视图带出去 ✓。
     */
    /**
     * 是否**允许自动重连** ✓（2026-09-26 加 ✓）。
     *
     * ⚠️ 为什么需要它 ✗✓：终端视图里有一条"掉线后 2 秒自动重试" ✓ ——
     * 它是为"**Server服务端重启/网络抖动**"加的 ✓（修"终端永不恢复"那个 bug ✓）。
     * 但它**无条件**重连 ✗ ⇒ **用户主动按「断开」之后，终端过一会儿又自己连回来了** ✗✗
     * （实测：`/term detach` 之后 32 秒又 `/term attach` ✓）。
     * ⇒ 主动断开时必须把它关掉 ✓，重新连接时再打开 ✓。
     */
    fun autoReconnect(value: Boolean): AirTerminalAttr {
        "autoReconnect" with value
        return this
    }

    fun connected(value: Boolean): AirTerminalAttr {
        "connected" with value
        return this
    }

    /** 重连期间禁止把按键/中文写进死 socket。 */
    fun inputEnabled(value: Boolean): AirTerminalAttr {
        "inputEnabled" with value
        return this
    }

    fun overlayOpen(value: Boolean): AirTerminalAttr {
        "overlayOpen" with value
        return this
    }
}

/** 终端事件：连接状态 + 粘滞修饰键状态。 */
class AirTerminalEvent : Event() {

    /** 事件回调的参数必须是 JSONObject（Kuikly 的事件通道会按 JSON 解析）。 */
    fun status(handler: (String) -> Unit) {
        register(EVENT_STATUS) {
            handler((it as? JSONObject)?.optString("text") ?: "")
        }
    }

    /** 粘滞修饰键状态变化（原生侧是权威，页面据此高亮）。 */
    fun modifiers(handler: (ModifierState) -> Unit) {
        register(EVENT_MODIFIERS) {
            val obj = it as? JSONObject
            handler(
                ModifierState(
                    ctrl = obj?.optBoolean("ctrl") ?: false,
                    alt = obj?.optBoolean("alt") ?: false,
                    shift = obj?.optBoolean("shift") ?: false,
                ),
            )
        }
    }

    companion object {
        const val EVENT_STATUS = "status"
        const val EVENT_MODIFIERS = "modifiers"
    }
}

/** 粘滞修饰键的当前状态。 */
data class ModifierState(val ctrl: Boolean, val alt: Boolean, val shift: Boolean) {
    val any: Boolean get() = ctrl || alt || shift
}

/** 声明式用法：`AirTerminal { attr { size(w, h); host(...) } }` */
fun ViewContainer<*, *>.AirTerminal(init: AirTerminalView.() -> Unit) {
    addChild(AirTerminalView(), init)
}
