package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `useScreenCursor`（8 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.useScreenCursor()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.client.DeviceSession
import dev.aircontrol.app.session.SessionState
import dev.aircontrol.app.store.ConnEntry
import dev.aircontrol.app.store.FLAG_SCREEN_CURSOR
import dev.aircontrol.app.store.nowMs
import dev.aircontrol.app.store.saveDeviceToken
import dev.aircontrol.app.store.saveFlag
import dev.aircontrol.app.store.withConnection
import dev.aircontrol.app.store.withoutConnection
import dev.aircontrol.app.view.DotState
import dev.aircontrol.app.view.statusOf


internal fun ConsoleCtx.useScreenCursor(on: Boolean) {
    // ⭐ 选完模式也收面板 ✓（理由同上 ✓）
    controlsOpen = false
    screenCursor = on
    saveFlag(FLAG_SCREEN_CURSOR, on)
    screenRef?.view?.setInputMode(on)
    status = if (on) {
        "光标模式：拖动 = 移动光标 · 点一下 = 左键 · 长按松手 = 右键"
    } else {
        "触摸模式：点哪点哪 · 长按松手 = 右键"
    }
}

internal fun ConsoleCtx.startNewConnection(mode: String? = null) {
    // 第一次配（没有任何历史）→ **默认走扫码**：
    // 它对新人最省事，也最不容易出错（不用抄地址、不用跟 3 分钟赛跑）。
    // 老用户则沿用上次用的方式——他已经有自己的习惯了。
    //
    // `mode` 只给"首启里点的是哪一个"用：首启已经写了「扫码连接 / 手动连接」两件事，
    // 点手动却落在扫码页上，等于骗了用户一次（2026-10-23 实测）。
    if (mode != null) connectMode = mode
    else if (connHistory.isEmpty()) connectMode = MODE_QR
    editingEntryKey = ""
    // ⚠️ **必须把表单清空** —— 原来只清了 editingEntryKey，而 host/port/pin/**fp**
    // 都还留着上一条记录的值。
    //
    // 最坏的是 `fp`：新建一条连接时会**悄悄带上上一条机器的证书指纹**，
    // 于是连新机器必然"证书不匹配"。用户看到的是"App 坏了"，
    // 而真相是他根本没填过那个指纹。
    //
    // port 回到默认 8080（不是空串）：空串会被 connect() 判成"端口不合法"，
    // 而 8080 本来就是绝大多数情况。
    host = ConsoleCtx.DEFAULT_HOST
    portText = "8080"
    pinText = ""
    fpText = ""
    newConnOpen = true
    connSectionOpen = true
    settingsOpen = true
    // ⚠️ **打开表单后必须回到顶部** ✓✓（2026-10-25，E2E 抓到的真问题 ✓）：
    //   原来只把表单展开就完事 ✗ —— 而设置页的 Scroller 会保留上一次的偏移
    //   （被键盘滚过底 / 上次停在"关于"）⇒ 这次点【手动连接】直接落在**表单底部** ✗，
    //   地址栏在视野外，用户第一眼看到的是「连接码 / 证书指纹 / 还差：地址还没填」。
    scrollFormToTop()
}

internal fun ConsoleCtx.startEditConnection(entry: ConnEntry) {
    editConnection(entry)
    connSectionOpen = true
    settingsOpen = true
}

internal fun ConsoleCtx.retryScreen() {
    screenNote = ""
    // ⚠️ **重试才清"见到过帧"** ✓✓（见 [awaitFirstFrame] 的长注释 ✓）——
    // 用户按重试的意思是"这条连接不算数、从头来" ✓，而进树不是 ✓。
    screenHasFrame = false
    awaitFirstFrame()
}

internal fun ConsoleCtx.statusOf(entry: ConnEntry): ConnStatus {
    val dev = devices.firstOrNull { it.device.id == entry.key }
    return when {
        // 通着的一律算已连接——哪怕以前失败过（失败了又连上了，就该翻篇）
        dev?.state == SessionState.READY -> ConnStatus.CONNECTED
        // ⭐ **第一次握手 ≠ 失败后重试** ✗✓（2026-09-30 分 ✓ —— 见 [ConnStatus.RETRYING]）
        dev?.state == SessionState.CONNECTING -> ConnStatus.CONNECTING
        dev?.state == SessionState.RECONNECTING -> ConnStatus.RETRYING
        // **失败过就说失败，并带上原因**。这跟"没连过/断开了"是两种处境：
        // 前者用户需要知道"为什么"，后者只是"现在没连"。
        errorOf(entry).isNotEmpty() -> ConnStatus.FAILED
        else -> ConnStatus.DISCONNECTED
    }
}

internal fun ConsoleCtx.activeStatus(): ConnStatus {
    val dev = devices.firstOrNull { it.device.id == AirClient.activeId } ?: return ConnStatus.DISCONNECTED
    return when (dev.state) {
        SessionState.READY -> ConnStatus.CONNECTED
        SessionState.CONNECTING, SessionState.RECONNECTING -> ConnStatus.CONNECTING
        SessionState.CLOSED -> ConnStatus.DISCONNECTED
    }
}

internal fun ConsoleCtx.reconnectActive() {
    val id = AirClient.activeId ?: return
    blockedSession = ""
    reconnectDevice(id)
}

internal fun ConsoleCtx.forgetConnection(entry: ConnEntry) {
    askConfirm(
        title = "删除「${entry.label}」？",
        body = "只会删掉这条连接记录和它存的设备令牌；Server服务端那边不受影响。",
        confirmLabel = "删除",
    ) {
        // ⚠️ 文案说"和它存的设备令牌"，那就**真的删掉令牌**。
        //
        // 以前只 persist(withoutConnection(...)) —— 只删了历史那一行，
        // 而令牌存在另一处（`token:<host:port>`）。于是用户以为撤销了凭证，
        // 实际它还躺在 MODE_PRIVATE 里，下次同一 host:port 被重新加回来时
        // 会**静默地**拿它去认证。承诺了就要做到。
        saveDeviceToken(entry.key, "")
        persist(withoutConnection(connHistory.toList(), entry.key))
        noteConnectError(entry.key, "")
        status = "已删除「${entry.label}」的连接记录"
    }
}

internal fun ConsoleCtx.rememberConnection() {
    val port = portText.trim().toIntOrNull() ?: return
    val h = host.trim()
    if (h.isEmpty()) return
    // 编辑模式：先把**原来那条**摘掉再记——用户改的可能是端口或 PIN，
    // 那样 host:port 这个键就变了，不摘的话会多出一条，旧条目永远留着。
    val base = if (editingEntryKey.isNotEmpty()) {
        withoutConnection(connHistory.toList(), editingEntryKey)
    } else {
        connHistory.toList()
    }
    editingEntryKey = ""
    persist(withConnection(base, ConnEntry(h, port, pinText.trim()), nowMs()))
}

internal fun ConsoleCtx.useConnection(entry: ConnEntry) {
    host = entry.host
    portText = entry.port.toString()
    pinText = entry.pin
    historyOpen = false
}

internal fun ConsoleCtx.clearConnections() {
    askConfirm(
        title = "清空全部连接记录？",
        body = "会删掉所有连接记录和它们存的设备令牌，不可撤销。Server服务端那边不受影响。",
        confirmLabel = "清空",
    ) { doClearConnections() }
}

internal fun ConsoleCtx.doClearConnections() {
    // 同上：弹窗承诺"所有连接记录和它们存的设备令牌"都清掉，那就一并清令牌。
    // 先记下 key，再清空历史——顺序反了就拿不到要清哪些令牌了。
    connHistory.toList().forEach { saveDeviceToken(it.key, "") }
    persist(emptyList())
    historyOpen = false
}

internal fun ConsoleCtx.dismissConnect() {
    println("[ui] 连接失败浮层：点了「取消」")
    // 诊断：点「取消」到底有没有进到这里 ✓（"点不到" vs "点了没效果" 只能靠这行分）
    println("[connect] 取消：dismissConnect()（view=${connectViewNow.kind}）")
    connectPhase = ConnectPhase.IDLE
    connectError = ""
    // ⚠️⚠️ **光清 `connectPhase` 没用** ✗✓（2026-10-05 修 ✓，**用户实测报的** ✓✓）
    //
    // 用户原话 ✓：「另外**弹窗的取消按钮点击无效**」✗
    //
    // 根因 ✓：弹窗现在认的是 `connectViewNow` ✓ —— 它**看到"在等同意"就显示** ✓，
    // **压根不看 `connectPhase`** ✗ ⇒ 清它等于没清 ✓。
    // ⇒ "取消"要有**自己的**记号 ✓：不是"这次连接算成功"✗、也不是"删掉那台设备"✗，
    //   而是「**这一幕别再烦我**」✓。
    connectDismissed = true
    // ⚠️⚠️ **还要把"自动重试"停掉** ✗✓（2026-10-30 修 ✓，实测 ✓）：
    //   只立记号没用 ✗ —— 后台的重试循环下一次失败又会把这一幕设回 FAILED ✓
    //   ⇒ 框刚关掉又回来了 ✓（我这一轮就是这么复现的 ✓：设备行已变成"已断开连接"✓，
    //     而框还在 ✓ —— 就是被重试重新点亮的 ✓）。
    //   用户点「取消」的意思就是"**这一段别再试了**" ✓ ⇒ 停重试 ✓，要再连他自己会点「重新连接」✓。
    // ⚠️ 把所有"正在重试"的设备都停掉 ✓（通常是当前这一台 ✓）；
    //   用 id 列表而不是"当前设备"✗ —— 取消的意思是"别再试了" ✓，不是只停某一台 ✓。
    devices.map { it.device.id }.forEach { stopRetrying(it) }
    // ⚠️⚠️ **改完状态必须立刻重算那一幕** ✗✓（2026-10-05 修 ✓✓，用户点名两次 ✓）
    //
    // 我上一版只立了记号 ✗ —— 而 `connectViewNow` 是**在 `mirror()` 里算的** ✓，
    // `dismissConnect()` 不叫它 ⇒ **画面还是老样子** ✓ ⇒ 用户看到的就是
    // 「**取消按钮还是无效**」✓✓。
    mirror()
}

internal fun ConsoleCtx.retryConnect() {
    println("[ui] 连接失败浮层：点了「重试」")
    connectPhase = ConnectPhase.IDLE
    connectDismissed = false          // 点了「重试」= 新一次 ⇒ 上次那个「取消」作废
    connect()
}

internal fun ConsoleCtx.editConnection(entry: ConnEntry) {
    host = entry.host
    portText = entry.port.toString()
    pinText = entry.pin
    // ⚠️ **这一行原来漏了**：编辑一条加密连接再保存，指纹会被清空 ——
    // 而后果是**静默退回明文**（连得上，但不再校验Server服务端是谁）。
    // 同一个字段我一共漏了三处读写，这是第二处。
    fpText = entry.fp
    editingEntryKey = entry.key
    connectMode = MODE_IP
    // 也要进"表单视图"——表单是 newConnOpen 控制的，
    // 只开设置不开表单的话，点了「修改」看到的还是一张空白表单（实测会这样）
    newConnOpen = true
    settingsOpen = true
    status = "正在修改「${entry.label}」"
}

internal fun ConsoleCtx.disconnect() {
    val id = AirClient.activeId ?: return
    AirClient.removeDevice(id)
    showTerminal = true
    showScreen = false
    showShot = false
    stacked = false
    shotFullscreen = false
}

internal fun ConsoleCtx.selectDevice(id: String) = AirClient.setActive(id)

internal fun ConsoleCtx.removeDevice(id: String) = AirClient.removeDevice(id)

internal fun ConsoleCtx.stopRetrying(id: String) = AirClient.stopRetrying(id)

internal fun ConsoleCtx.screenMods(): List<String> = dev.aircontrol.app.view.screenModsOf(
    shift = screenShiftOn,
    ctrl = screenCtrlOn,
    alt = screenAltOn,
)

internal fun ConsoleCtx.activeDot(): DotState = statusOf(
    pendingApproval = hasPendingApproval(),
    running = agentRunning,
    connected = connected,
)

internal fun ConsoleCtx.dotOf(device: DeviceSession): DotState = statusOf(
    pendingApproval = device.pendingApproval != null,
    running = device.agentRunning,
    connected = device.state == SessionState.READY,
)
