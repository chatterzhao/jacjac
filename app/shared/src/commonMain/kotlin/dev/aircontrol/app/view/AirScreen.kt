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

    /**
     * 请执行端打开**能解决"点不动"的那一页系统设置**（macOS 是「辅助功能」）。
     *
     * 为什么让执行端开、而不是手机自己想办法：那个开关在**那台电脑**上，
     * 手机这边做什么都没用。执行端知道缺什么，就该由它把用户送到那一页
     * （见 `HostInput.permissionSettings`）。
     *
     * ⚠️ 界面**只在能力上报说"这一页能解决问题"时**才该显示入口 ——
     * 一个按了没用的按钮比不给按钮更糟。
     */
    fun openInputPermissionSettings() {
        performTaskWhenRenderViewDidLoad {
            renderView?.callMethod("input-permission", "{}")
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

    /**
     * 输入注入能力（执行端 attach 时推过来的那条 `{"type":"input"}`）。
     *
     * 界面据此决定那块提示是"点哪点哪"还是"只能看，点不动 —— 缺什么"，
     * 以及要不要给「去开权限」。
     */
    fun input(handler: (ScreenInput) -> Unit) {
        register(EVENT_INPUT) {
            val o = it as? JSONObject
            handler(
                ScreenInput(
                    canClick = o?.optBoolean("canClick") ?: false,
                    clickReason = o?.optString("clickReason") ?: "",
                    canOpenSettings = o?.optBoolean("canOpenSettings") ?: false,
                ),
            )
        }
    }

    companion object {
        const val EVENT_STATUS = "status"
        const val EVENT_INPUT = "input"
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
     * **只有执行端说"那一页真能解决"时才是 true** ——
     * 别的失败原因（没有图形界面、这个平台还没做注入）给它一个按钮，
     * 等于让用户白跑一趟。
     */
    val canOpenSettings: Boolean = false,
)

/** 声明式用法：`AirScreen { attr { size(w, h); host(...) } }` */
fun ViewContainer<*, *>.AirScreen(init: AirScreenView.() -> Unit) {
    addChild(AirScreenView(), init)
}
