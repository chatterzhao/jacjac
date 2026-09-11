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

    companion object {
        /** 必须与原生侧注册名完全一致。 */
        const val VIEW_NAME = "AirTerminal"
    }
}

/** 终端属性：连哪台机器。网格尺寸由原生侧按控件大小自己算。 */
class AirTerminalAttr : Attr() {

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
}

/** 终端事件：目前只上报连接状态，供页面显示。 */
class AirTerminalEvent : Event() {

    /** 事件回调的参数必须是 JSONObject（Kuikly 的事件通道会按 JSON 解析）。 */
    fun status(handler: (String) -> Unit) {
        register(EVENT_STATUS) {
            handler((it as? JSONObject)?.optString("text") ?: "")
        }
    }

    companion object {
        const val EVENT_STATUS = "status"
    }
}

/** 声明式用法：`AirTerminal { attr { size(w, h); host(...) } }` */
fun ViewContainer<*, *>.AirTerminal(init: AirTerminalView.() -> Unit) {
    addChild(AirTerminalView(), init)
}
