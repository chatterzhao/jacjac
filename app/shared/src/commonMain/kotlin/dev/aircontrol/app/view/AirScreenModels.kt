package dev.aircontrol.app.view

// 从 AirScreen.kt 里【整块搬出来】的（2026-10-05）。
// 这是【拆文件】：这几个声明本来就不属于那个 View —— 它们是模型/工具。
// 同包 ⇒ 调用点一字不改。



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
