package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `mirror`（369 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.mirror()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import dev.aircontrol.app.session.nowMillis
import com.tencent.kuikly.core.annotations.Page
import com.tencent.kuikly.core.module.Module
import dev.aircontrol.app.notify.NotifyModule
import dev.aircontrol.app.notify.notificationModule
import com.tencent.kuikly.core.base.Border
import com.tencent.kuikly.core.base.BorderStyle
import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewBuilder
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.base.ViewRef
import com.tencent.kuikly.core.directives.velse
import com.tencent.kuikly.core.directives.velseif
import com.tencent.kuikly.core.layout.FlexJustifyContent
import com.tencent.kuikly.core.directives.vfor
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.pager.Pager
import com.tencent.kuikly.core.reactive.handler.observable
import com.tencent.kuikly.core.reactive.handler.observableList
import com.tencent.kuikly.core.timer.setTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.tencent.kuikly.core.views.Image
import com.tencent.kuikly.core.views.Input
import com.tencent.kuikly.core.views.InputView
import com.tencent.kuikly.core.views.KeyboardParams
import com.tencent.kuikly.core.base.Animation
import com.tencent.kuikly.core.base.Translate
import com.tencent.kuikly.core.views.TextArea
import com.tencent.kuikly.core.views.TextAreaView
import com.tencent.kuikly.core.utils.PlatformUtils
import com.tencent.kuikly.core.views.ActivityIndicator
import com.tencent.kuikly.core.base.Scale
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.ScrollerView
import com.tencent.kuikly.core.views.compose.Button
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.pairing.parseConnectUri
import dev.aircontrol.app.client.Device
import dev.aircontrol.app.client.DeviceSession
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.AiProfileInfo
import dev.aircontrol.app.protocol.AcpCommandInfo
import dev.aircontrol.app.image.ImageBridge
import dev.aircontrol.app.image.startImagePick
import dev.aircontrol.app.notify.isNotifyAllowed
import dev.aircontrol.app.notify.openNotifySettings
import dev.aircontrol.app.protocol.AcpEvent
import dev.aircontrol.app.protocol.AcpImage
import dev.aircontrol.app.protocol.AcpPlanEntryInfo
import dev.aircontrol.app.protocol.AcpState
import dev.aircontrol.app.protocol.AgentOption
import dev.aircontrol.app.protocol.Capabilities
import dev.aircontrol.app.protocol.CLIENT_PROTOCOL_VERSION
import dev.aircontrol.app.protocol.CLIENT_VERSION
import dev.aircontrol.app.protocol.SessionInfo
import dev.aircontrol.app.clip.ClipboardModule
import dev.aircontrol.app.clip.clipboardModule
import dev.aircontrol.app.update.GITEE_PAGE
import dev.aircontrol.app.session.SessionState
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.design.IconMenu
import dev.aircontrol.app.design.IconMore
import dev.aircontrol.app.design.IconKeyboard
import dev.aircontrol.app.deeplink.DeepLink
import dev.aircontrol.app.deeplink.DeepLinkAction
import dev.aircontrol.app.deeplink.parseDeepLink
import dev.aircontrol.app.scan.ScanBridge
import dev.aircontrol.app.scan.startQrScan
import dev.aircontrol.app.store.loadDeviceToken
import dev.aircontrol.app.store.loadOrCreateDeviceId
import dev.aircontrol.app.store.ConnEntry
import dev.aircontrol.app.update.DOWNLOAD_PAGE
import dev.aircontrol.app.update.UpdateResult
import dev.aircontrol.app.update.DownloadSource
import dev.aircontrol.app.update.checkForUpdate
import dev.aircontrol.app.update.probeSources
import dev.aircontrol.app.update.compareVersions
import dev.aircontrol.app.update.openUrl
import dev.aircontrol.app.store.loadConnHistory
import dev.aircontrol.app.store.needsNewCode
import dev.aircontrol.app.store.nowMs
import dev.aircontrol.app.store.saveConnHistory
import dev.aircontrol.app.store.saveDeviceToken
import dev.aircontrol.app.store.loadString
import dev.aircontrol.app.store.loadFlag
import dev.aircontrol.app.store.saveString
import dev.aircontrol.app.store.saveFlag
import dev.aircontrol.app.store.FLAG_SCREEN_CURSOR
import dev.aircontrol.app.store.FLAG_SCREEN_FILL
import dev.aircontrol.app.store.FLAG_SCREEN_QUALITY
import dev.aircontrol.app.store.FLAG_SCREEN_ORIGINAL
import dev.aircontrol.app.store.FLAG_SCREEN_THRIFT
import dev.aircontrol.app.store.withConnection
import dev.aircontrol.app.store.withoutConnection
import dev.aircontrol.app.view.AirScreen
import dev.aircontrol.app.view.SafeAreaPadding
import dev.aircontrol.app.view.ScreenBlankPane
import dev.aircontrol.app.view.screenBlankNotice
import dev.aircontrol.app.view.ScreenFit
import dev.aircontrol.app.view.clampScreenOffset
import dev.aircontrol.app.view.AirScreenView
import dev.aircontrol.app.view.DotState
import dev.aircontrol.app.view.StatusDot
import dev.aircontrol.app.view.statusOf
import dev.aircontrol.app.view.AirTerminal
import dev.aircontrol.app.view.AirTerminalView


internal fun ConsoleCtx.mirror() {
    devices.clear()
    devices.addAll(AirClient.devices)
    // 令牌一存下就自增版本号 ✓ → 终端/屏幕两个 attr 块重跑 ✓ → 它们改用令牌重连 ✓
    // （少了这一句，"用连接码连上"这条路上那两条通道永远是空的 ✗，见 deviceTokensVersion 的注释 ✓）
    AirClient.devices.forEach { s ->
        s.onTokenSaved = {
            deviceTokensVersion++
            // ⭐⭐ **令牌落盘了，内存里那份历史的 `deviceToken` 也要补上** ✗✓（2026-09-30 修 ✓）
            //
            // ## 不补会怎样 ✗（这条是会【一直挂在屏幕上】的那种 ✓）
            //
            // `connHistory` 是 **`init` 里从磁盘读一次** ✓（`:3403` ✓），之后再没重读过 ✗。
            // 而 `needsNewCode(entry)` 的判据是 ✓：
            //     `if (entry.deviceToken.isNotBlank()) return false`
            //     `return entry.pin.length != 6`      // 6 位＝永久码；4 位＝临时码
            // ⇒ **首次配对那一趟**：`init` 跑的时候**还没有令牌** ✗ ⇒ 内存里那条 `deviceToken` 是空串 ✓
            //   ⇒ `needsNewCode` = **true** ✗ ⇒ 列表里那一行写
            //   「**连接码已失效，请修改后连接**」✓、按钮是「**填新码**」✓。
            //   而配对**明明成功了** ✓（Server服务端那边：`已授权设备` ✓）、令牌**也确实落盘了** ✓
            //   （实测：plist 里 `token:127.0.0.1:18088` 在 ✓）——
            //   **只有内存里那份不知道** ✗ ⇒ **这一整趟会话里那行字都不对** ✓，
            //   **下次启动才自愈** ✗✓（因为它会重新读一次盘 ✓）。
            //
            // ⚠️ **这正是用户第 8 条那个画面的另一半** ✗✓：屏幕上同时写着
            //   「**重连中…**」和「**连接码已失效，请修改后连接**」✓ ——
            //   而Server服务端那边**连接好好的** ✓（0 次关闭、Ping 每 10 秒准点 ✓、还回了 Pong ✓）。
            //   ⇒ 用户看到的是**两句自相矛盾的假话** ✓。
            syncHistoryTokens()
        }
    }

    val device = AirClient.active
    if (device == null) {
        connected = false
        reconnecting = false
        hadSession = false
        sessionKey = ""
        return
    }
    // 终端控件跟着当前设备走：换了设备就换一条终端连接
    activeHost = device.device.host
    activePort = device.device.port
    activePin = device.device.pin

    // ⚠️ **不要把会话的原始状态直接塞到顶栏**。
    //
    // `device.status` 里可能是 `Failed to parse HTTP response: the server
    // prematurely closed the connection` 这种——又长又看不懂，
    // 而且**它其实是某一条连接的事**，不该占着全屏的状态位。
    // 失败原因归到对应的连接历史行里（`连接失败：…`），
    // 顶栏只说**当前处于什么状态**，一句话。
    // ⚠️⚠️ **这里必须写 `statusRaw`（安静那条），不能写 `status`** ✗✓
    //   （2026-09-28 实测第三次才找准 ✓）：`status` 的 setter **会顺手把同一句话
    //   也塞进 `notice`**（那条会淡入淡出），于是：
    //     · 连上时 ⇒ 顶栏说「已连接 · 通用终端」，下面又淡入一条「已连接」✗
    //     · 断线重连时同理 ⇒ 同一句话说两遍 ✓
    //   ⭐ 而那个 setter 自己的注释就把规矩写清了：**环境状态（未连接/已连接）归主屏那行管**，
    //     `notice` 只留给"**刚刚发生的一件事**"（"已复制 x 地址" / "端口不合法"）✓
    //   ⇒ 这里是**周期性同步环境状态**，不是"宣布一件事" ⇒ 用安静那条 ✓。
    statusRaw = when {
        // ★★ **"在等 Server服务端点同意"** ✓✓（2026-09-30 加，用户第 1 条的正解 ✓）——
        // 这一条要排在**最前面** ✓：它比下面那句笼统的"连接中…"**具体得多** ✓，
        // 而且它描述的正是用户此刻**唯一该做的动作** ✓（去电脑上点一下 ✓）。
        // ⚠️ 只在**还没连上**时显示 ✓ —— 连上之后它就该消失 ✓（不然会自相矛盾 ✓）。
        // ⚠️⚠️ **判据里【不能】有 `state != READY`** ✗✓（2026-09-30 修 ✓，我第一版就错在这儿 ✓）：
        //   Client客户端的 `READY` 是"发了 Hello 且**宽限期内没收到 E_AUTH**" ✓ ——
        //   而Server服务端对**正确的连接码是静默的** ✗ ⇒ 它在**还等着人点同意**的时候，
        //   Client客户端**早就 READY 了** ✓✓ ⇒ 加上那个条件，这句提示**永远不会显示** ✗。
        //   ⇒ 提示的生命周期改由**权威事件**收口 ✓：收到 `Paired`（Server服务端说"你被授权了" ✓）
        //     或者报错 ✓ —— 见下面 mirror 里清它的那两处 ✓。
        // ⚠️⚠️ **顶栏这句也要同一份判据** ✗✓（2026-10-05 修 ✓✓，**真机截图抓到的** ✓）
        //
        // 截图拍到：**服务端已经死了** ✓、那一行写着「重连中（第 8 次…）」✓ ——
        // 而顶栏还在说「请在 Server服务端电脑上点一下「同意连接」」✗✓。
        // ⇒ 服务端都没了，还让人去点同意，是**指着空气** ✓。
        //
        // 根因：我把"服务端还在不在"那条判据**只加在了弹窗那一份** ✗ ——
        // 这一行读的还是原来的 `device.awaitingApprovalHint` ✗。
        // ⇒ **同一个坑第四遍** ✓（换判据时漏改引用点 ✓）：这次两处一起改 ✓。
        // ⚠️⚠️ 这一轮审批**已经没戏了** ⇒ 顶栏要说"没人点"，别再说"断线了" ✗✓（2026-10-26 ✓）
        //   实测：停掉重试之后 state 变 CLOSED、hint 还在 ⇒ 撞到下面那一支
        //   ⇒ 顶栏写「Server服务端断线了」✗，而服务端明明还在、只是没人点同意 ✗。
        approvalExpired(connectApprovalHint, connectApprovalFirstUntil, nowMillis()) ->
            "连接没成：审批没人点（超时）。去电脑上看那个框，再按「重新连接」。"
        device.awaitingApprovalHint.isNotEmpty() &&
            (device.state == SessionState.CONNECTING || device.state == SessionState.READY) ->
            device.awaitingApprovalHint
        // 有过"在等同意"、而**服务端已经不在了** ⇒ 说清是哪一种处境 ✓
        //（不是把话撤掉 ✗ —— 撤掉用户会以为"没事了" ✓）
        device.awaitingApprovalHint.isNotEmpty() -> "Server服务端断线了"
        // ⭐ Server服务端明确说"码不对 / 不认这个设备"时**不许再说"重连中"** ✗ ——
        //   那会让用户以为"再等等就好了"，而实际是必须有新码才行（实测 2026-09-28：
        //   弹窗已经说"连接失败"，顶栏还在"重连中…"，两处自相矛盾）。
        device.lastAuthError.isNotEmpty() && device.state != SessionState.READY ->
            "未连接（连接码失效）"
        device.state == SessionState.READY -> "已连接"
        device.state == SessionState.CONNECTING -> "连接中…"
        device.state == SessionState.RECONNECTING -> "重连中…"
        device.state == SessionState.CLOSED ->
            if (connectPhase == ConnectPhase.CONNECTING) "连接中…" else "未连接"
        else -> "未连接"
    }
    // ── 慢连接提示：等久了才给一句"该去检查什么" ──
    // ⚠️ **判据要用 `device.state`，不是 `connectPhase`** ✓✓
    //
    // 踩过两轮：第一轮位置错（加在用户看不到的卡片上 ✓），
    // 第二轮改成"只判 `connectPhase == CONNECTING`"—— 截图证明**断线重连时它不成立** ✓。
    //
    // 原因：页面里的 `ConnectPhase` **只有 `{ IDLE, CONNECTING, FAILED }`** ✓
    // （`RECONNECTING` 是**另一个** `ConnectPhase`，别的文件里的 —— 我那次 grep 把两者混了 ✓）。
    // 它描述的是"**我发起的那一次**连接"；而**设备自己**在断线后的重试，
    // 落在 `SessionState.RECONNECTING` ✓（状态行「重连中…」就是它映射出来的 ✓）。
    //
    // 所以：**用设备状态**，也就是"用户看到转圈时"的那个真实条件 ✓。
    val tryingNow = device.state == SessionState.CONNECTING ||
        device.state == SessionState.RECONNECTING
    if (tryingNow) {
        if (!slowConnectArmed) {
            slowConnectArmed = true
            slowConnectGen += 1
            val gen = slowConnectGen
            setTimeout(pagerId, SLOW_CONNECT_MS) {
                val still = device.state == SessionState.CONNECTING ||
                    device.state == SessionState.RECONNECTING
                // ⚠️ **世代号也要一致** —— 否则那是**上一次尝试**排下的计时 ✓。
                if (still && gen == slowConnectGen) connectSlow = true
            }
        }
    } else if (slowConnectArmed || connectSlow) {
        slowConnectArmed = false
        slowConnectGen += 1        // 让还挂着的那次计时作废 ✓
        connectSlow = false
    }
    // ⚠️ **自动重连的开关，放在"变成已连接"的这【一个】收口处，而且是【边沿触发】**
    // ✓✓（2026-09-26 修 ✓）：
    // 我先前把它放在 `fun connect()` / `fun reconnectDevice()` 里 ✗ —— 探针实测
    // **`收到 autoReconnect=true` 零次** ✗✗（"要连"的真实路径没走那两个函数 ✓），
    // 于是视图停在上一次断开留下的 `false` ✗ ⇒ **掉线再也不会自愈** ✓。
    // ⚠️ 但不能写成"只要已连接就置 true" ✗：`mirror()` 会反复跑 ✓，
    // 那样会在用户主动断开之后**立刻把闸门又打开** ✗✗（等于断开无效 ✓）。
    // ⇒ **只在 false→true 的那一次置位** ✓。
    val nowConnected = device.state == SessionState.READY
    // 认证/证书/版本这类“重试也不会变对”的失败 ⇒ 必须收页面、说清原因；
    // 网络断/服务端退出才是“保留原页面、等重连”。
    val hardFailed = device.lastAuthError.isNotEmpty() ||
        device.status.contains("证书") || device.status.contains("E_CERT")
    val key = "${device.device.host}:${device.device.port}"
    if (key != sessionKey) {
        sessionKey = key
        hadSession = false
    }
    if (hardFailed) hadSession = false
    if (nowConnected) hadSession = true
    // 会话已经建立过 ⇒ 重连期间**保留原页面**；只有认证失败才收掉。
    // 初次连接（从没 READY 过）仍然走连接页，不显示空面板。
    val keepPanes = hadSession && !hardFailed
    // ★ **"等同意"的提示由【权威事件】收口** ✓✓（2026-09-30 修 ✓）：
    //   ⚠️ **不能拿 `nowConnected` 当判据** ✗✓ —— 它（`READY`）在"还等着人点同意"时**就已经是 true** ✓
    //   （见上面状态行那段注释 ✓）⇒ 那样写会把提示**一上来就清掉** ✗。
    //   真正的"你被授权了"是Server服务端发来的 `Paired` ✓（它只会在批准之后发 ✓）
    //   ⇒ 那一路由 [DeviceSession] 的 `onPaired` 清 ✓；这里只管**报错**那条 ✓。
    if (device.lastAuthError.isNotEmpty()) device.awaitingApprovalHint = ""
    val wasReconnecting = reconnecting
    if (nowConnected && !connected) autoReconnect = true
    connected = keepPanes
    reconnecting = keepPanes && !nowConnected
    // 主连接从“重连中”回到 READY：屏幕通道不会自己回来（它只在凭据变化时重试），
    // 在这里**只触发一次**，避免 ScreenConnection 自己退避和 attr 重绘打架。
    if (nowConnected && wasReconnecting) {
        runCatching { screenRef?.view?.reconnectNow() }
    }
    // **第一次连上之后**才问通知权限 —— 见 `askNotificationPermissionIfNeeded` 的注释：
    // 一启动就问会被大多数人拒掉，而 Android 拒两次就不再问了，能力**永久丢失**。
    //
    // ⚠️ **这一小段必须包住，而且位置很要紧**：它**下面**每一行都在把Server服务端的
    // 状态镜像到页面（`terminal` / `pendingApproval` / ACP 那一大段…）。
    // 要权限是**锦上添花** ✓，可它一旦抛出来，**后面全部跳过** ✗ ——
    // 现象就是"状态行写着「已连接」、终端面板一片空白"：
    // 一个看起来连上了、却什么都没显示的界面（实测踩到过 ✗）。
    // 所以：**侧路绝不允许打断主路**；失败了把"问过了"退回，下次还能再问。
    if (nowConnected && !notifyAskedOnce) {
        notifyAskedOnce = true
        // ⚠️⚠️ **走页面的回调，不在这儿自己取模块** ✗✓（2026-10-01 改 ✓）。
        //
        // 原来这一句是 `askNotificationPermissionIfNeeded()` ✓，
        // 底下是「`expect/actual` ＋ 自创的桥 ＋ 宿主手动注册」✓ ——
        // **`kuikly-architecture` 第四节点名的就是那种写法** ✓。
        //
        // ⇒ 现在按官方来 ✓：**Kuikly 侧 `Module` ✓、在 `createExternalModules` 注册 ✓、
        //   Native 侧靠【同名】接上 ✓**；**取模块那一步在页面里做** ✓
        //   （**必须在一个 `Pager` 上** ✗✓ —— 这里是 `ConsoleCtx` ✓，取不了 ✓）。
        //
        // ⚠️ **侧路不许打断主路** ✓：回调默认空 ✓、外面再包一层 ✓。
        runCatching { askNotify() }
            .onFailure { notifyAskedOnce = false }
    }
    deviceConnected = connected
    // 断开就把屏幕的输入能力**清回"不能点"**：那是**上一台机器**的答案，
    // 留着它会让下一个Server服务端的选择在 attach 之前显示成别人的结论。
    if (!connected) {
        screenCanClick = false
        screenClickReason = ""
        screenCanOpenSettings = false
        screenCanCapture = true
        screenCaptureReason = ""
        screenCanOpenScreenSettings = false
        screenCanType = false
        screenTypeReason = ""
        // 同一条规矩 ✓：**"键盘会注进哪"是上一台机器的答案** ✗ ——
        // 留着它，下一个Server服务端在 attach 之前就会显示成【别人的结论】✗。
        screenForeground = ""
        // ⭐⭐ **审批【卡片【【【也是【同一条【规矩】✗✓**（2026-09-28 加 ✓ ÷ 见 §324 ✗）——
        //   **为什么必须**：daemon ✗ 在【断开【时【会 `ApprovalBroker.cancelAll() ✗`
        //   （**在途【审批【统统【作废 ✓ ÷ 【注释【写【的【是【"**不【当作【拒绝 ✗"✗ ✓**）⇒
        //   **而【卡片【还【挂【着 ⇒ 【用户【点【"**批准 ✗"✗ 【会【静默【变成 `E_APPROVAL_STALE ✗`
        //     ⇒ **他【看到【的【是【"**我【批准【了 ÷ 而【它【失败【了 ✗"✗ ✓ ÷
        //        **而【真相【是【"**你【批准【的【时候 ÷ 这个【审批【早【就【失效【了 ✗"✗**
        //        （**实测【撞到【过 ✓ ÷ 而【工具【卡片【上【只【写【"**失败了 ✗"✗ ÷ 【不【说【为什么 ✓**）✗✗
        //   ⇒ ⭐ **"**卡片【只能【在【"**这个【审批【还【活着 ✗"✗ 【的【时候【显示 ✗"✗** ✓** ✓
        pendingApproval = null
    }
    terminal = device.terminal
    screenshotUri = device.screenshotUri
    pendingApproval = device.pendingApproval
    agentRunning = device.agentRunning
    // 一旦收到Server服务端的状态回报，「正在打开」这段就结束——
    // 不管它报的是 running 还是 not running（都算"有回音了"）。
    if (openingAgent.isNotEmpty()) {
        status = if (device.agentRunning) "已打开 ${openingAgent}（新窗口）" else "已切到 ${openingAgent}"
        openingAgent = ""
    }
    sessions.clear()
    sessions.addAll(device.sessions)
    agents.clear()
    agents.addAll(device.agents)
    aiProfiles.clear()
    aiProfiles.addAll(device.aiProfiles)
    currentAgent = device.currentAgent
    integration = device.capabilities?.integration ?: ""
    executorHasDesktop = device.capabilities?.desktop ?: true
    executorScreenBlank = device.capabilities?.screenBlank ?: false
    // ⭐ 配上"为什么" ✓（2026-10-01 ✓）—— 空串 = 老Server服务端 / 没这个问题 ✓。
    executorScreenBlankReason = device.capabilities?.screenBlankReason.orEmpty()
    executorHostName = device.capabilities?.host.orEmpty()
    executorHasTmux = device.capabilities?.tmux ?: true
    // ── ACP：镜像成 observable，视图才会跟着变 ──
    //
    // ⚠️ 判据是**列表实例**变了没有，不是"条数变了没有"。
    //
    // 原来用的是"条数不同 **或** 最后一条不同"，那漏掉了最常见的一种更新：
    // **工具卡片就地替换** —— 条数不变，而且被替换的往往不是最后一条，
    // 于是条件为假、整帧跳过，手机上就一直留着那张卡片的**旧状态**
    //（真机实测：卡片停在「等着开始」，而它其实早跑完了）。
    //
    // `DeviceSession` 每次事件都产生**新的 List 实例**（合并也是），
    // 所以比实例身份既准确又便宜。
    // 「看文件」的结果：整份替换（不是增量）
    if (device.fileContent !== mirroredFileContent) {
        mirroredFileContent = device.fileContent
        fileContentText = device.fileContent?.text.orEmpty()
        fileContentMeta = device.fileContent?.let { c ->
            buildString {
                append(humanBytes(c.sizeBytes))
                // ⚠️ **截断了必须说**：不说的话用户会把半截日志当成全文 ✗
                if (!c.truncatedNote.isNullOrBlank()) append(" · ").append(c.truncatedNote)
            }
        }.orEmpty()
        if (device.fileContent != null) {
            showFileRead = true
            // ⚠️ 只在**没在编辑**时把草稿填上：否则用户改到一半、对面又推来一份
            //（比如他刚点过「读」），正在写的字就被悄悄覆盖了 ✗
            if (!fileEditOpen) fileEditText = device.fileContent?.text.orEmpty()
        }
    }
    if (device.downloadNote != mirroredDownloadNote) {
        mirroredDownloadNote = device.downloadNote
        downloadNote = device.downloadNote
    }
    if (device.fileWriteNote != mirroredWriteNote) {
        mirroredWriteNote = device.fileWriteNote
        fileWriteNote = device.fileWriteNote
    }
    if (device.fileReadError.isNotEmpty()) {
        fileContentMeta = device.fileReadError
        showFileRead = true
    }
    if (device.filePaths !== mirroredFilePaths) {
        mirroredFilePaths = device.filePaths
        fileCandidates.clear()
        fileCandidates.addAll(device.filePaths)
        fileCandidateNames.clear()
        fileCandidateNames.addAll(device.fileNames)
    }
    if (device.acpEvents !== mirroredAcpEvents) {
        mirroredAcpEvents = device.acpEvents
        acpEvents.clear()
        acpEvents.addAll(device.acpEvents)
        // 有新内容就跟着滚 —— 见 acpScrollerRef 的注释
        scrollTranscriptToBottom()
    }
    acpState = device.acpState
    acpNote = device.acpNote
    lastCommandLooksLikeClaude =
        device.lastOpenedCommand.substringAfterLast('/').substringBefore(' ')
            .contains("claude", ignoreCase = true)
    acpLastStop = device.acpLastStop
    // 流量搭心跳的车回来；没心跳过就是空（界面据此不显示，而不是显示 0）
    trafficNote = device.traffic?.let { (up, down, screen) ->
        "↓${humanBytes(down)} ↑${humanBytes(up)}" +
            if (screen > 0) "（屏幕 ${humanBytes(screen)}）" else ""
    } ?: ""
    // 屏幕流状态（心跳带回来 ✓）：**自适应是Server服务端自己做的决定** ✓，
    // 不说出来用户只会觉得"怎么变卡了" ✗ —— 所以这行字是"我们做了什么"的交代 ✓
    screenNote = device.screenStatus
    uploadNote = device.uploadNote
    fileListNote = device.fileListNote
    fileListPath = device.fileListPath
    if (fileEntries.size != device.fileEntries.size ||
        fileEntries.lastOrNull()?.name != device.fileEntries.lastOrNull()?.name
    ) {
        fileEntries.clear()
        fileEntries.addAll(device.fileEntries)
    }
    // 计划是整份快照：整体替换，不做增量
    if (acpPlan.size != device.acpPlan.size ||
        (device.acpPlan.isNotEmpty() && acpPlan.lastOrNull() != device.acpPlan.last())
    ) {
        acpPlan.clear()
        acpPlan.addAll(device.acpPlan)
    }
    // 命令表变了就重填（`refillAcpCommands` 只在筛选词或来源变化时才该跑，
    // 用"来源条数 + 筛选词"当签名，避免每帧都重排 89 条）
    val cmdSig = "${device.acpState?.commands?.size ?: 0}|$acpCommandFilter"
    if (cmdSig != acpCommandSig) {
        acpCommandSig = cmdSig
        refillAcpCommands()
    }
    lastRttMs = device.lastRttMs
    pingingHeartbeat = device.pinging
    approvalsSupported = device.capabilities?.approvals == "structured"
    // 连上了就把「连接中 / 连接失败」那个弹窗收掉 —— 它就是给"还没连上"这段时间用的。
    //
    // ⚠️⚠️ **不能只收 CONNECTING 那一种** ✗✓（2026-09-28 实测抓到）：
    //   原来条件是 `connectPhase == CONNECTING`，所以**先失败过一次、后来又连上**时
    //   （很常见：第一次码被限速锁了、隔一会儿重试成功），phase 停在 `FAILED` ⇒
    //   那个「连接失败」弹窗**永远收不掉** ✗ ——
    //   实测截图：页面顶部已经写着「已连接」、底部写着「Server服务端：0.1.83 · 协议 2」，
    //   而中间还压着一个"连接码不对或已失效"的失败弹窗，按钮还是灰的 ✓。
    //   ⇒ 只要**当前是连上的**，就把这个弹窗收掉（不管之前是什么 phase）✓。
    if (connected && connectPhase != ConnectPhase.IDLE) {
        connectPhase = ConnectPhase.IDLE
        connectError = ""
        // 同上：**别把地址和 integration 拼进 status**，
        // 渲染时会再拼一次 → "已连接 · host:port · pty"。一个值只在一处拼。
        // ⚠️ 这里必须用"安静"那条 ✗✓（2026-09-28 实测）：`status = "已连接"`
        //   会**顺手弹一条 notice**，而顶栏同一时刻已经在说「已连接 · 通用终端」
        //   ⇒ 屏幕上同一句话说两遍 ✗。连通这件事由顶栏宣布就够了 ✓。
        statusRaw = "已连接"
        // 连上了就清掉这台之前的失败记录——失败了又连上了，就该翻篇
        noteConnectError(connectTarget, "")

        // **成功这一刻才落库**，并关掉新建/修改视图。
        // 失败路径不碰这两件事——用户要能接着改（实测要求）。
        pendingSave?.let { fresh ->
            // 修改模式：先把**原来那条**摘掉再写，否则改了端口/PIN 会多出一条
            val base = if (editingEntryKey.isNotEmpty()) {
                withoutConnection(connHistory.toList(), editingEntryKey)
            } else {
                connHistory.toList()
            }
            val edited = editingEntryKey.isNotEmpty()
            // ⚠️⚠️ **落库时要把设备令牌一起带上** ✗✓（2026-10-23 实测抓到的）
            //
            // 顺序问题：`Paired`（令牌落盘）**可能早于**"connected 变真、这里才 persist"。
            // 而 `onTokenSaved` 那次 `syncHistoryTokens()` 跑的时候，这条历史**还不存在**。
            // ⇒ 结果：历史里躺着一条 `deviceToken` 为空的记录 ⇒ 界面永远写
            //   「连接码已失效，请修改后连接」—— 而实际上刚才已经配对成功、终端都通了。
            //   （复现：连上 → kill -9 daemon → 历史行立刻变成"码已失效"。）
            // ⇒ 成功这一刻直接从磁盘取一次令牌，跟记录一起写。
            val token = loadDeviceToken(fresh.key)
            persist(withConnection(base, fresh.copy(deviceToken = token), nowMs()))
            editingEntryKey = ""
            pendingSave = null
            newConnOpen = false          // 成功了才关
            settingsOpen = false
            status = if (edited) "已更新「${fresh.label}」" else "已保存「${fresh.label}」"
        }
    }
    // **失败了也要立刻说**，而且要说真实原因。
    //
    // 原来是：会话已经带着「认证失败：pin mismatch」CLOSED 了，弹窗却还在转圈，
    // 一直到自己那 12 秒看门狗到点，才统一报「连接超时」——
    // **把人往网络问题上引**。而真实原因是连接码不对/过期/用过了。
    // （实测被这么误导过：拿着过期的码连，看到的是"连接超时"。）
    // ⭐ **Server服务端明确说了原因，就先用它**（2026-09-28 加）——
    //   它比"连接超时"有用得多，而且**跟状态时序无关**（见 DeviceSession.lastAuthError）。
    // ⚠️⚠️ **诊断不能只在"用户手点连接"那条路上算** ✗✓
    //（2026-10-05 修 ✓✓，**用户点名**：「**检测不到服务端没有运行吗？就转圈，不说问题**」✗）
    //
    // 原来写的是 `if (connectPhase == CONNECTING && lastAuthError.isNotEmpty())` ✗ ——
    // 而**自动重连 / 点「重新连接」**那两条路上 `connectPhase` 一直是 `IDLE` ✗
    // ⇒ `connectDiagnosis` **从来没被算过** ✓ ⇒ 弹窗那一幕拿到的是**空的诊断**
    // ⇒ 界面只剩一个转圈 ✓✓（而列表那一行是**另一套逻辑**出的字 ✓，
    //   所以出现"行里说服务端没在跑、弹窗却在转圈"这种自相矛盾 ✓）。
    //
    // ⇒ 判据改成：**只要有失败原因，就算诊断** ✓ —— 跟"谁发起的那次连接"无关 ✓。
    if (device.lastAuthError.isNotEmpty()) {
        if (connectPhase == ConnectPhase.CONNECTING) connectPhase = ConnectPhase.FAILED
        connectError = friendlyConnectError(device.lastAuthError)
        // ⚠️ **诊断要和那句话【同源同处】** ✗✓ —— 写在别处迟早会漂 ✓
        //（本仓那条"两处实现必然漂"✓）。
        connectDiagnosis = diagnoseConnect(
            raw = device.lastAuthError,
            host = device.device.host,
            port = device.device.port.toString(),
            // "以前连成功过吗" 用**这条连接在不在历史里**判 ✓（存过 = 配对成功过 ✓）。
            // ⚠️ 有它才分得开「服务端没在跑」和「端口填错」✓ —— 见 diagnoseConnect 的 KDoc ✓。
            knownGood = connHistory.any { it.key == connectTarget },
        )
        noteConnectError(connectTarget, connectError)
    }
    // ⭐ **认证失败之后不许再自动重拨**（2026-09-28 加）——
    //   它不是"网络抖一下"：重试一万次也不会变对，只会**一直打Server服务端**
    //   （实测：一次点击之后Server服务端那边的"认证失败"计数从 2 涨到 4 ✗），
    //   而且界面永远停在"重连中"，用户看不出已经没救了 ✓。
    //   关掉这个闸门 = 停下来等用户**重新输入连接码**；
    //   用户点「连接」/「重新连接」时会自己把它打开 ✓（见那两处 `autoReconnect = true`）。
    // 服务端断线、但**没有认证错误**：给一个"暂时性"诊断，
    // 让弹窗走「正在重连」而不是被上一条陈旧错误/空诊断带成「连接失败」。
    if (device.state == SessionState.RECONNECTING && device.lastAuthError.isEmpty()) {
        connectDiagnosis = ConnectDiagnosis(
            fault = ConnectFault.SERVER_DOWN,
            title = "Server服务端断线了",
            meaning = "连接断了，Client客户端正在自动重试。",
            steps = listOf(
                "看那台电脑上 Server服务端还在不在跑。",
                "Server服务端回来后会自动连上；也可以点「停止重试」再手动连。",
            ),
        )
    }
    if (device.lastAuthError.isNotEmpty() && autoReconnect) {
        autoReconnect = false
    }
    // 它没说原因、只是断了 ⇒ 才退回按状态判断
    if (connectPhase == ConnectPhase.CONNECTING && device.state == SessionState.CLOSED) {
        connectPhase = ConnectPhase.FAILED
        connectError = friendlyConnectError(device.status)
        connectDiagnosis = diagnoseConnect(
            raw = device.status,
            host = device.device.host,
            port = device.device.port.toString(),
            knownGood = connHistory.any { it.key == connectTarget },
        )
        // 按**这条连接**记下来：列表里那一行才会标红并说明原因
        noteConnectError(connectTarget, connectError)
    }
    serverVersion = device.capabilities?.version ?: ""
    serverProtocol = device.capabilities?.protocol ?: 0
    // ⚠️⚠️ **"在等同意"必须抄进 observable** ✗✓（2026-10-05 加 ✓，**真机日志逼出来的** ✓✓）
    //
    // 不抄的话：服务端发了 ✓、客户端也存了 ✓，**而弹窗永远不重算** ✗ ——
    // 因为 Kuikly 的 `vif` 只认 `observable` ✓，而设备上那个是**普通 var** ✗。
    //（完整推理见 `ConsoleCtx.connectApprovalHint` 的 KDoc ✓。）
    //
    // ⚠️ 取**任意一台**在等的设备 ✓（不一定是我正在连的那台 ✓）——
    //   弹窗问的是"此刻有没有人在等我点同意" ✓，全局只有一个答案 ✓。
    // ⚠️ 赋同样的值不会触发刷新 ✓（Kuikly 自己会判 ✓）⇒ 这里不用担心每帧都刷 ✓。
    run {
        val now = nowMillis()
        // 服务端给的那 60 秒过了 ⇒ 它那边早就自动拒绝了，这句提示**作废**。
        // ⚠️ 三个条件缺一不可（都是真机上抓出来的）：
        //   · hint 非空          ⇒ 服务端确实在等
        //   · 没过截止           ⇒ 它还没自动拒绝
        //   · ★ **会话还在连/已连** ⇒ 服务端**还在** —— 用户实测报的：
        //     「我把 server 端服务进程停了，**弹窗没发现，还是提醒点同意连接**」✗
        //     服务端都没了还让人去点同意，是**指着空气** ✓。
        //     ⚠️ 判据要**反过来写**（不是 CONNECTING/READY 就作废）：
        //     我第一版写的是 `== CLOSED` ✗ —— 而服务端被杀时客户端进的是
        //     **RECONNECTING**（1 秒、2 秒、4 秒地重试）✗ ⇒ 那个条件**永远不成立** ✓。
        // ⚠️⚠️ **别再"断了就清掉"** ✗✓（2026-10-05 用户点名 ✓✓）：
        //   我上一版就是这么写的 ✗ ⇒ 弹窗**直接消失** ✓ ——
        //   用户看到弹窗没了会以为"没事了" ✓，而真相是**服务端不在了** ✓✓。
        //   ⇒ 正解是**留着它、换内容** ✓（见 `ConnectView.Kind.SERVER_GONE` ✓）。
        val cand = AirClient.devices.firstOrNull {
            it.awaitingApprovalHint.isNotEmpty() &&
                (it.awaitingApprovalUntil <= 0 || it.awaitingApprovalUntil > now)
        }
        // 只有"还在连 / 已连上"才算**服务端还在** ✓；否则就是断了 ✓
        //（⚠️ 判据要按 CONNECTING/READY 反过来认：服务端被杀时进的是 RECONNECTING ✓）
        val dropped = cand != null &&
            cand.state != SessionState.CONNECTING && cand.state != SessionState.READY
        val waiting = cand
        connectApprovalHint = waiting?.awaitingApprovalHint.orEmpty()
        connectApprovalUntil = waiting?.awaitingApprovalUntil ?: 0L
        connectApprovalFirstUntil = waiting?.approvalFirstUntil ?: 0L
        // 新的一轮审批（或没有审批了）⇒ 撤掉"收起"标志 ✓
        if (connectApprovalHint.isEmpty() || connectApprovalFirstUntil == 0L) {
            approvalOverlaySuppressed = false
        }
        // 倒计时得有人**每秒踢一下**才会跳 —— 页面本来没有周期性 tick，
        // 只靠 changed() 的话秒数会在那儿冻着（用户实测报的"秒数不正常跳"）。
        // 自己续自己：在等的时候每秒叫一次 changed()，不等了就自然停。
        if (waiting != null) {
            setTimeout(pagerId, 1000) { this@mirror.mirror() }
        }
        // ⚠️ **"该显示哪一幕"也在这里算一次** ✗✓（2026-10-05 ✓）——
        //   弹窗里直接调 `currentConnectView()` 的话，真机上画出来是**一个空框** ✗
        //（框在、字没有 ✓，截图拍到了 ✓）。理由见 `connectViewNow` 的 KDoc ✓。
        // 用户点了「取消」⇒ 这一幕整个藏掉（下次真再连时会被清 ✓）
        // ⚠️⚠️ **取消了就得【一直】不再冒出来** ✗✓（2026-10-05 ✓，用户点名 ✓）
        //   用户原话：「**屏幕弹窗关闭后，还有个空白弹窗**」✗
        //   成因：`mirror()` 每隔一小会儿就跑一次（我自己为倒计时加的每秒自踢 ✓），
        //   每一次都会**重新算**这一幕 ✓ ⇒ 只要 `sessionActive` 还是真（自动重连可能持续几分钟 ✓），
        //   弹窗就会**反复自己冒回来** ✓ —— 而用户刚点过取消 ✓，看到的就是
        //   "关不掉 / 关了又出来一个空的" ✓✓。
        //   ⇒ `connectDismissed` 这一道闸必须挡在**所有**分支前面 ✓（现在就是 ✓）。
        connectViewNow = if (connectDismissed) {
            ConnectView(ConnectView.Kind.HIDDEN, "", "", emptyList(), 0)
        } else {
            run {
                // 弹窗要认准【正在尝试的那一台】（2026-10-05 修，真机截图逼出来的）。
                //
                // 症状：列表里明明写着「连接失败：服务端没在跑」，
                // 而弹窗只说「正在连接」—— 一个字的原因都没有。
                //
                // 根因：sessionActive 用的是 devices.any { … }（任意一台在连就算真），
                // 而诊断是按 device（当前聚焦的那一台）算的
                // ⇒ 两者可以是两台不同的设备：
                //   聚焦的那台没在连 ⇒ 诊断是空的；
                //   另一台在退避重试 ⇒ sessionActive 是真
                //   ⇒ 判据先撞上"正在连接"那一支 ⇒ 原因被吞掉。
                //
                // ⇒ 正解：先挑出"该被展示的那一台"，诊断和"在不在连"都拿它算。
                //   优先级：有失败原因的 > 只是在连的 > 没有 ⇒ 没问题就不显示
                //   （用户最需要看到的是为什么连不上，不是"正在连"）。
                val busy = AirClient.devices.firstOrNull {
                    (it.state == SessionState.CONNECTING || it.state == SessionState.RECONNECTING) &&
                        it.lastAuthError.isNotEmpty()
                } ?: AirClient.devices.firstOrNull {
                    it.state == SessionState.CONNECTING || it.state == SessionState.RECONNECTING
                }
                if (busy != null && busy.lastAuthError.isNotEmpty()) {
                    // ⚠️ 弹窗标题、诊断、逐条查必须认**同一台**。
                    // 原来标题用 `connectTarget`（用户刚填的表单），诊断用 `busy` 设备；
                    // 两台不同时就会出现“标题 18132、步骤却让你去 18131 抄码”。
                    connectTarget = "${busy.device.host}:${busy.device.port}"
                    // 这一台的诊断当场算（不能复用上面那份按聚焦设备算的）
                    connectDiagnosis = diagnoseConnect(
                        raw = busy.lastAuthError,
                        host = busy.device.host,
                        port = busy.device.port.toString(),
                        knownGood = connHistory.any { it.key == connectTarget },
                    )
                }
                currentConnectView(
                    serverDropped = dropped,
                    sessionActive = busy != null,
                )
            }
        }
    }
    // ⚠️⚠️ **这一轮审批没戏了 ⇒ 整块收起 + 只停一次重试** ✓✓（2026-10-26 ✓，E2E 实测 ✓）
    //
    // 实测：不停的话请求数一路 +2 以上（电脑前每 60 秒被弹一次框 ✗）；
    // 停一次之后请求只 +1 ✓。而**只把内容换成失败页会留一个空框** ✗（原生视图层的底色还在 ✓）
    // ⇒ 这里同时把 `approvalOverlaySuppressed` 立起来，让外层 `vif` **整块**不画 ✓。
    run {
        val firstUntil = connectApprovalFirstUntil
        if (approvalExpired(connectApprovalHint, firstUntil, nowMillis())) {
            if (approvalStopMark != firstUntil) {
                approvalStopMark = firstUntil
                approvalOverlaySuppressed = true
                val target = AirClient.devices.firstOrNull {
                    connectTarget.isNotBlank() && connectTarget == "${it.device.host}:${it.device.port}"
                } ?: AirClient.devices.firstOrNull()
                if (target != null) {
                    println("[connect] 这一轮审批没戏了 ⇒ 收起浮层 + 停一次重试（${target.device.host}:${target.device.port}）")
                    AirClient.stopRetrying(target.device.id)
                    status = "连接没成：审批没人点（超时）。" +
                        "去电脑上看那个「有设备想接进来」的框（还在就点同意），再按「重新连接」。"
                }
            }
        } else if (approvalStopMark != 0L) {
            approvalStopMark = 0L
        }
    }
    compatNote = compatOf(device.capabilities)
}
