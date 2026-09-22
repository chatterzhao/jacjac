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
     * 请服务端重发整屏。画面错乱、从后台回来、切换设备后调用——
     * 增量帧没法自己纠错，只能重新要一张完整的。
     */
    fun requestKeyframe() {
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("keyframe", "{}")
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

    /**
     * 画面旋转 90°。
     *
     * 手机竖着看一台横屏的桌面时，画面按竖框缩进去会变得很小 —— 转过来看能大一倍。
     */
    fun rotate(value: Boolean): AirScreenAttr {
        "rotate" with value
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

    /** 请求的最大宽度；服务端按此等比缩小。手机屏不需要全分辨率。 */
    fun maxWidth(value: Int): AirScreenAttr {
        "maxWidth" with value
        return this
    }

    /** 帧率上限。远程桌面用于「看清楚 + 必要时点一下」，不是看视频。 */
    fun maxFps(value: Int): AirScreenAttr {
        "maxFps" with value
        return this
    }
}

/** 屏幕事件：连接状态（画面尺寸也走这条，便于界面显示当前分辨率）。 */
class AirScreenEvent : Event() {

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

/** 声明式用法：`AirScreen { attr { size(w, h); host(...) } }` */
fun ViewContainer<*, *>.AirScreen(init: AirScreenView.() -> Unit) {
    addChild(AirScreenView(), init)
}
