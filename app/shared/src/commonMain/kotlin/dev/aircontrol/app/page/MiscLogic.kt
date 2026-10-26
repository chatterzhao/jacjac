package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `canPrompt`（1 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.canPrompt()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import com.tencent.kuikly.core.timer.setTimeout
import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.client.DeviceSession
import dev.aircontrol.app.session.SessionState
import dev.aircontrol.app.store.ConnEntry
import dev.aircontrol.app.store.loadDeviceToken
import dev.aircontrol.app.store.saveConnHistory
import dev.aircontrol.app.view.DotState


internal fun ConsoleCtx.canPrompt(): Boolean = acpState != null || lastCommandLooksLikeClaude

internal fun ConsoleCtx.showsTerminal(): Boolean = showTerminal

internal fun ConsoleCtx.showsScreen(): Boolean = showScreen

internal fun ConsoleCtx.showsTranscript(): Boolean = showTranscript

internal fun ConsoleCtx.showsShot(): Boolean = showShot

internal fun ConsoleCtx.heartbeatLabel(): String {
    if (pingingHeartbeat) return "测量中…"
    val rtt = lastRttMs ?: return "心跳"
    return if (rtt < 0) "无响应" else "${rtt}ms"
}

internal fun ConsoleCtx.layoutLabel(): String = if (stacked) "上下" else "左右"

internal fun ConsoleCtx.pushScreenInput(newText: String) {
    if (!screenCanType) return
    val old = screenTypeSent
    if (newText == old) return
    val view = screenRef?.view ?: return
    if (newText.length < old.length) {
        repeat(old.length - newText.length) { view.sendKey("backspace") }
    } else {
        val add = newText.substring(old.length.coerceAtMost(newText.length))
        if (add.isNotEmpty()) view.typeText(add, screenMods())
    }
    screenTypeSent = newText
}

internal fun ConsoleCtx.typeIntoHost() {
    val value = screenTypeDraft
    // ⚠️ **空的时候要说一句** ✓（照「读」那条规矩 —— `ConsolePage:745`
    // 「没连接时说清楚，而不是发一个注定没人收的请求」✓）。
    // 之前这里是裸 `return` ✗ ⇒ 用户点了什么都不发生、也没有提示 ✗。
    // 而它【真的会空】✓：`screenTypeDraft` 只在 `textDidChange` 里更新 ✓
    // （见 1334~1340 ✓）⇒ **系统输入法/别的输入路径塞字时它就是空的** ✓。
    if (value.isEmpty()) {
        status = "屏幕上还没字可送 —— 先在手机键盘上敲几个字。"
        return
    }
    // 带上屏幕上按着的修饰键 ✓ —— 有 CTRL 时Server服务端会按"按键组合"送 ✓（Ctrl+A / Ctrl+C ✓）
    // ⭐ **实时差分已经在发了** ✓ —— 这里只**补发还没发出去的那一段** ✓（兜底 ✓，
    // 比如 `screenCanType` 刚从 false 变 true 时输入的那几个字 ✓）。
    pushScreenInput(value)
    // ⚠️ **不再清空输入框、也不再清影子** ✗✓：现在框里就是远端的内容 ✓，
    // 清掉会让影子对不上（下一次退格就会多发 ✓）。
    // 打出去的字**落在Server服务端的焦点上**，手机这边看不见结果 —— 所以给一句回执。
    // 走 `status`（它会顺手把 notice 置上、几秒后淡出），不用另造一套。
    status = "已打进 ${value.length} 个字"
}

internal fun ConsoleCtx.askConfirm(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
) {
    pendingConfirm = PendingConfirm(title, body, confirmLabel, onConfirm)
}

internal fun ConsoleCtx.confirmYes() {
    println("[ui] 确认框：点了「${pendingConfirm?.confirmLabel ?: "?"}」")
    val c = pendingConfirm ?: return
    pendingConfirm = null
    c.onConfirm()
}

internal fun ConsoleCtx.confirmNo() {
    println("[ui] 确认框：点了「取消」")
    pendingConfirm = null
}

internal fun ConsoleCtx.awaitFirstFrame() {
    // ⚠️⚠️ **这里【不能】清 `screenHasFrame`** ✗✓（2026-09-30 实测定位 ✓✓，是个自我抵消的死循环 ✓）。
    //
    // 原来的写法是 `screenHasFrame = false` ✓ —— 而它的**唯一调用点之一是 `ref`** ✓，
    // 也就是**画布每次进树**都会跑 ✓。可**画布进树正是 `screenHasFrame == true` 造成的** ✗
    // ⇒ 一进树就被清零 ✓ ⇒ 等够 `FIRST_FRAME_MS` ⇒ 说明块回来 ⇒ **画布被换出树** ✗✗。
    //
    // 实测铁证（iOS 侧打的日志 ✓）：
    //     `hrv_prepareForeReuse（被回收进复用池）已收帧 38` ✓
    // —— 画布**确实显示过** ✓，收了 38 帧之后在 **8.0 秒**被换出去 ✓，
    // 与 `FIRST_FRAME_MS` 精确对上 ✓✓。
    //
    // ⇒ 进树时**保留**标志 ✓（初次进入时它本来就是 false ✓，不需要谁去清 ✓）；
    //   「重试接一次」那条路才需要"从头等起" ✓ —— 由 [retryScreen] 显式清 ✓。
    screenWaited = false
    setTimeout(pagerId, ScreenCenterHint.FIRST_FRAME_MS.toInt()) { screenWaited = true }
}

internal fun ConsoleCtx.tokenFor(host: String, port: Int): String {
    deviceTokensVersion
    return dev.aircontrol.app.store.loadDeviceToken("$host:$port")
}

internal fun ConsoleCtx.canOpenAgent(command: String): Boolean {
    val name = command.substringAfterLast('/').substringBefore(' ')
    return openingAgent.isEmpty() || openingAgent != name
}

internal fun ConsoleCtx.hasPendingApproval(): Boolean = pendingApproval != null

internal fun ConsoleCtx.accessLabel(): String = if (approvalsSupported) "可审批" else "通用终端"

internal fun ConsoleCtx.persist(next: List<ConnEntry>) {
    connHistory.clear()
    connHistory.addAll(next)
    saveConnHistory(next)
}

internal fun ConsoleCtx.detach() {
    alive = false
    AirClient.removeListener(refresh)
}

internal fun ConsoleCtx.refillAcpCommands() {
    val all = acpState?.commands.orEmpty()
    val q = acpCommandFilter.trim()
    val hit = if (q.isEmpty()) all else all.filter { it.name.contains(q, ignoreCase = true) }
    acpCommandResults.clear()
    acpCommandResults.addAll(hit)
}

/**
 * ACP 的选项是 agent 给的，不能只回 boolean：
 * 按 kind 找它自己的 optionId 原样回传；旧版没有 options 时回 null，
 * daemon 会走兼容映射。
 */
internal fun pickApprovalOptionId(
    options: List<dev.aircontrol.app.protocol.ApprovalOptionInfo>,
    allow: Boolean,
): String? {
    val wanted = if (allow) listOf("allow_once", "allow_always") else listOf("reject_once", "reject_always")
    return wanted.firstNotNullOfOrNull { kind -> options.firstOrNull { it.kind == kind }?.id }
}

internal fun ConsoleCtx.decideApprovalOption(option: dev.aircontrol.app.protocol.ApprovalOptionInfo) {
    val allow = !option.kind.startsWith("reject")
    AirClient.decideApproval(allow, option.id)
    mirror()
}

internal fun ConsoleCtx.decideApproval(allow: Boolean) {
    val optionId = pickApprovalOptionId(AirClient.active?.pendingApproval?.options.orEmpty(), allow)
    AirClient.decideApproval(allow, optionId)
    mirror()
}



internal fun ConsoleCtx.liveNoteOf(entry: ConnEntry): String =
    // 过一道 [friendlyLiveNote] —— 上游 `AirSession` 那句里带的是**原始异常** ✓
    // （`连接断开（Connection refused），重连中（第 6 次）…`）✗ ⇒ 不翻的话
    // 连接历史那一行会当场漏出英文 ✓（用户实测报的就是这个 ✓）。
    friendlyLiveNote(
        devices.firstOrNull { it.device.id == entry.key }
            ?.takeIf { it.state == SessionState.RECONNECTING }
            ?.status.orEmpty(),
    )

/**
 * **现在有设备在等"电脑上点一下同意"吗** ✓✓（2026-10-05 加 ✓，**用户点名** ✓）。
 *
 * 用户原话 ✓：
 * > 「应该是**连接后弹窗同意没点** ✓。应该显示**请点同意连接** ✓，
 * >   之后超时说是**没有点同意连接** ✓。」
 *
 * @return 那句提示 ＋ 截止时刻（毫秒）✓；没人在等 ⇒ null ✓。
 *
 * ⚠️ **服务端早就在推这句话了** ✗✓（`AwaitingApproval.hint` ✓ =
 *   「请在 Server服务端电脑上点一下「同意连接」」✓）—— 客户端也**存下来了** ✓
 *   （`DeviceSession.awaitingApprovalHint` ✓），只是**只有状态行那一处在读** ✗
 *   ⇒ 那个"转圈"的大弹窗**一个字都不提** ✓，而用户正盯着它看 ✓✓。
 */
internal fun ConsoleCtx.awaitingApprovalNow(): Pair<String, Long>? =
    // ⚠️⚠️ **读 ctx 的 observable，不读设备上那个普通 `var`** ✗✓（2026-10-05 修 ✓✓）
    //
    // ## 为什么（这一条是真机日志逐行逼出来的 ✓，最值钱的一个教训 ✓）
    //
    // 症状 ✓：服务端**发了** ✓、电脑端**弹框了** ✓、客户端**收到了也存下了** ✓
    //（诊断日志：「收到 AwaitingApproval」＋「存下了」两行都在 ✓）——
    // **而弹窗一直卡在「正在连接」** ✗✗。
    //
    // 根因 ✓：Kuikly 的 `vif` **只在它读到的 `observable` 变了**时才重新求值 ✓；
    //   而 `DeviceSession.awaitingApprovalHint` 是个**普通 `var`** ✗、
    //   `AirClient.devices` 是个**普通 `List`** ✗ ⇒ **Kuikly 看不见** ✗。
    //   那个 `vif` 的依赖只有 `connectPhase` ✓，而它**没变** ⇒ **永不重算** ✗。
    //
    // ⇒ 正解就是本仓 `mirror()` 一直在做的事 ✓：**把设备状态抄进 ctx 的 `observable`** ✓
    //   （见 `connectApprovalHint` ✓）—— **我跳过了那一步** ✗✓。
    //   教训：**跨层的东西要在 `mirror()` 里过一道** ✓；直接在渲染里读"外面那个对象"是不响应的 ✗。
    if (connectApprovalHint.isEmpty()) null
    else connectApprovalHint to connectApprovalUntil

internal fun ConsoleCtx.keyRowVisible(): Boolean =
    (connected && !reconnecting && showsTerminal() && !showsTranscript()) || screenCanClick

internal fun ConsoleCtx.showsNone(): Boolean =
    !showsTerminal() && !showsScreen() && !showsShot() && !showsTranscript()

internal fun ConsoleCtx.visiblePaneCount(): Int =
    (if (showsTerminal()) 1 else 0) + (if (showsScreen()) 1 else 0) +
        (if (showsShot()) 1 else 0) + (if (showsTranscript()) 1 else 0)

internal fun ConsoleCtx.errorOf(entry: ConnEntry): String =
    connectErrors.firstOrNull { it.key == entry.key }?.reason.orEmpty()
