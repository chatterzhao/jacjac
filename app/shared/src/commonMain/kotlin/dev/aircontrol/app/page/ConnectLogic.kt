package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `connect`（114 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.connect()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import com.tencent.kuikly.core.timer.setTimeout
import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.client.Device
import dev.aircontrol.app.client.DeviceSession
import dev.aircontrol.app.store.ConnEntry
import dev.aircontrol.app.session.nowMillis


internal fun ConsoleCtx.connect() {
    // ⚠️ **重新连上就必须把自动重连打开** ✓✓（2026-09-26 补 ✓）：
    // 断开时置了 false ✓（见那个字段的注释 ✓），**只有在这里置回 true 才能恢复** ✓ ——
    // 否则**用户断过一次之后，终端就再也不会自动重连了** ✗（"只关不开"是这类补丁的典型缺口 ✓）。
    autoReconnect = true
    // 连接过程的**三步追踪**。留着不是为了调试方便，是为了**用户报"连不上"时能问出东西**：
    // "麻烦跑一次 `adb logcat | grep connect` 再点一次连接" —— 一眼就能看出
    // 是端口不合法、指纹形状不对，还是已经发出去在等Server服务端。
    //
    // 这行是踩出来的：有一次"点了没反应"，我在**没有这行日志**的情况下
    // 先猜了两次代码路径、都猜错；加上它之后一次就看清了（fpLen 少了 21 个字符）。
    println(
        "[connect] 进来：hostLen=${host.trim().length} portText=$portText " +
            "pinLen=${pinText.trim().length} fpLen=${fpText.trim().length} " +
            "fpHead=${fpText.trim().take(8)} fpTail=${fpText.trim().takeLast(8)}",
    )
    val port = portText.trim().toIntOrNull()
    if (port == null) {
        println("[connect] 停在第 1 步：端口不合法（$portText）")
        status = "端口不合法：$portText"
        return
    }
    val h = host.trim()
    val p = pinText.trim()
    // ⚠️ **提示语统一走 `connectFormHint`** ✗✓（2026-10-01 ✓）——
    // 它和按钮那一态是**同一个真源** ✓ ⇒ 按钮说"能连"就不会点下去报错 ✗（原来会 ✓）。
    // ⚠️ 上面那两条（端口 / 指纹）保留原地 ✓：它们**各自带着具体的坏值** ✓
    //（"端口不合法：abc" ✓），比这里这句泛泛的更有用 ✓。
    connectFormHint(host, portText, pinText, fpText)?.let { hint ->
        // 只把"这里还没拦过"的那几条补上 ✓（地址 / 连接码 ✓）—— 端口和指纹上面已经拦了 ✓。
        if (h.isEmpty() || p.isEmpty()) {
            println("[connect] 停在表单校验：$hint")
            status = hint
            return
        }
    }
    // ⚠️⚠️ **地址/端口的形状也要先校验** ✗✓（2026-10-26 加 ✓，E2E 实测 ✓）：
    //   实测焦点跑偏时 `192.16848099246835` 被原样拿去连 ✗，用户只看到一句
    //   "连不上。检查地址和端口对不对" —— 根本想不到是自己多打了一位 ✓。
    //   照指纹那条的规矩：形状不对就当场说清、**连都不连** ✓。
    connectHostShapeError(h)?.let { status = it; return }
    connectPortShapeError(portText)?.let { status = it; return }
    // 指纹形状**先校验再连**：形状不对的话，连上去只会得到一个 TLS 错误，
    // 而那类错误看起来跟"网络不通"一模一样 —— 不如在这里就说清。
    val fp = fpText.trim().replace(" ", "").uppercase()
    println("[connect] 第 2 步：host=$h port=$port pinLen=${p.length} fpLen=${fp.length} fpOk=${fp.isEmpty() || isFingerprintShape(fp)}")
    if (fp.isNotEmpty() && !isFingerprintShape(fp)) {
        println("[connect] 停在第 2 步：指纹形状不对")
        status = "指纹格式不对：应当是 64 位十六进制（可带冒号分隔，如 AB:CD:…）"
        return
    }
    // 目标为空时先拦下来——不然会用一个空地址去连，表现成"卡住"
    if (h.isEmpty()) {
        status = "地址不能为空"
        return
    }

    // 立刻进入「连接中」并弹出反馈。
    // 网络握手要几百毫秒到几秒，中间什么都不显示的话，用户会以为没点上而反复点。
    connectTarget = "$h:$port"
    connectError = ""
    connectPhase = ConnectPhase.CONNECTING
    connectDismissed = false      // 新一次连接 ⇒ 上一次的「取消」作废（否则新弹窗也出不来）
    status = "连接中 $connectTarget …"

    AirClient.addDevice(
        Device(
            // 同一 host:port 视为同一台设备——重复连接是幂等的
            id = "$h:$port",
            name = h,
            host = h,
            port = port,
            pin = p,
            fp = fp,
        ),
    )
    // ⚠️ **连上才落库**，不是现在。
    //
    // 早先是发起连接时就存——于是连接码填错、地址打错，历史里照样多出一条，
    // 用户回头看到一堆"从没连上过"的记录。现在先挂起，成功那一刻才写。
    println("[connect] 第 3 步：进入发送（AirClient.addDevice）")
    pendingSave = ConnEntry(h, port, p, fp = fp)
    historyOpen = false
    // settingsOpen 也不关：**连不上时用户要能继续改**，关掉等于把他踢出去


    // 看门狗：超时就明说超时，而不是一直转圈转到天荒地老。
    // 用户最需要的不是"还在试"，而是"到底行不行"。
    //
    // ⚠️⚠️ **但在等"服务端的人点同意"时，不许算超时** ✗✓（2026-10-03 用户真机点名 ✓）
    //
    // 手机点「连接」⇒ 服务端弹「有设备想接进来」⇒ **人还没点**，
    // 手机这边 **12 秒**一到就报「连接超时」✗ —— 用户得到"连不上"✓，
    // 真相是"**在等你点同意**"✓（服务端给的审批窗口 **60 秒** ✓，本来够用 ✓）。
    // ⇒ 服务端推的那句提示（`awaitingApprovalHint` ✓ =「请在 Server服务端电脑上点一下「同意连接」」✓）
    //   **刚要显示就被超时盖掉** ✗✓ —— 正是用户在真机上看到的那一幕 ✓。
    // ⚠️ 本仓早记过这一族毛病（`DeviceSession.kt:138-140`「**12 秒看门狗到点时，
    //   会把「连接超时」盖上去，把真实原因冲掉**」✓）—— 同一个根 ✓。
    //
    // 语义照用户那句 ✓：「**弹窗后先是监听弹窗是否被点，点了之后再超时**」。
    // ⚠️ 取法照本文件 `:3990`（`AirClient.devices` ✓）—— `device` 这个名字在本函数里
    //   **不存在** ✗（上一版就栽在这儿 ✓）。
    fun armConnectWatchdog() {
        setTimeout(pagerId, CONNECT_TIMEOUT_MS) {
            // ⚠️ 判据要和别处**同一份**（2026-10-05 修）：
            //   "还在等" = hint 非空 **＋ 服务端还在**（会话还在连/已连）。
            //   不加后半句的话：**服务端都没了，看门狗还会一轮一轮地"再等"** ✗
            //   ⇒ 那个"连接中"永远不结束 ✓（真机截图里正是"重连中（第 8 次 · 已试 1 分 21 秒）"✓）。
            val stillWaiting = AirClient.devices.any {
                approvalPending(it.awaitingApprovalHint, it.awaitingApprovalUntil, nowMillis())
            }
            if (connectPhase == ConnectPhase.CONNECTING && stillWaiting) {
                armConnectWatchdog()          // 还在等人点 ⇒ 再等一轮 ✓（提示留在屏幕上 ✓）
                return@setTimeout
            }
            // ⚠️ 只在**还没有具体原因**时才说"超时" ✗ ——
            //    否则会把Server服务端刚说清的那句（"连接码不对或已失效"）盖掉 ✓
            if (connectPhase == ConnectPhase.CONNECTING) {
                connectPhase = ConnectPhase.FAILED
                if (connectError.isEmpty()) {
                    // ⚠️⚠️ **不许一口咬定"超时"** ✗✓（2026-10-05 修 ✓，**用户真机点名** ✓✓）
                    //
                    // 用户原话 ✓：「还不对，**没有服务运行，它提示的是超时**，你自己看」✓
                    // 实测截图 ✓：服务端根本没跑，弹窗写着「连接超时（12 秒）」✗ ——
                    // 用户读到的意思是"网络慢，再等等" ✓，而真相是"**去把那台电脑上的服务启动起来**"✓。
                    //
                    // ⇒ 走**同一份判据**（[diagnoseConnect] ✓），而不是在这儿另写一句 ✗：
                    //   判据里 `knownGood`（这条连接在不在历史里 ✓）能把
                    //   「服务端没在跑」和「地址/网络不对」分开 ✓ —— 见那个函数的 KDoc ✓。
                    //   ⚠️ 而且**诊断和那句话必须同源** ✗✓：只设 `connectError` 不设
                    //   `connectDiagnosis` 的话，弹窗里那块诊断**根本不会画** ✓
                    //   （它由 `title.isNotEmpty()` 守着 ✓ —— 我第一版就漏了这一步，截图当场现形 ✓）。
                    val raw = "连接超时（${CONNECT_TIMEOUT_MS / 1000} 秒没等到回应）"
                    connectDiagnosis = diagnoseConnect(
                        raw = raw,
                        host = host.trim(),
                        port = portText.trim(),
                        knownGood = connHistory.any { it.key == connectTarget },
                    )
                    connectError = connectDiagnosis.title
                }
            }
        }
    }
    armConnectWatchdog()
}

internal fun ConsoleCtx.disconnectDevice(id: String) {
    // **断开是不可逆的**：它会撤销这台机器的授权，之后必须回Server服务端
    // 终端取一个新连接码。所以先问一句——误触一下就得跑一趟电脑，代价太大。
    askConfirm(
        title = "断开连接？",
        // ⚠️ 措辞与下面 `status` 那句【同一口径】✓（2026-09-26 修 ✓）：
        // Server服务端用 `--pin` 启动时给的是**永久码** ✓（不过期、不轮换 ✓）⇒
        // 断开撤销的是【设备授权】，码本身没变 ✓ ⇒ 不能无条件说"去取一个新码" ✗
        //（那句只对临时码成立 ✓）。同一个事件的两句话，别只改一句 ✓。
        body = "断开后本机的授权会被撤销——下次连接需要重新确认；" +
            "如果用的是临时码，还要回Server服务端那个终端窗口取一个新的。" +
            "（如果只是想重连，点「重新连接」就好，那个不影响授权。）",
        // ⚠️ **按钮保持 2 字** ✓（2026-09-26 改回来 ✓）——
        // 曾按"确认按钮要重述动作和对象"那条规则改成「断开连接」✓，
        // **而按钮宽度是固定值**（`Ds.Size.actionBtnW = 56f` ✓，见 Ds.kt:235 ✓）
        // ⇒ **四字在真机上被折成两行** ✗（§62 有实拍 ✓）。
        // 另外六处确认按钮**全是 2 字**（删除／清空／连接／忘掉 ✓）⇒ 这才是本项目的惯例 ✓。
        // ⇒ 那条规则的本意是"**别用 OK／Yes／Confirm 这种没信息的词**" ✓，
        //   而「断开」**有信息** ✓，**对象由标题「断开连接？」承担** ✓（就在它正上方 ✓）。
        confirmLabel = "断开",
    ) {
        autoReconnect = false      // ⚠️ 先关掉自动重连，否则终端会自己连回来 ✗（见该字段注释 ✓）
        // ⚠️⚠️ **常驻状态必须有人负责清除** ✓✓（2026-09-26 修 ✓）：
        // 断开后界面一度【自相矛盾】✗ —— 一边写「已断开，并撤销了本机授权」✓，
        // 一边还挂着「终端已连接 10.0.2.2:18080」✗（那是终端/屏幕视图早先报上来的 ✓，
        // 而**没有任何人在断开时清它** ✗ ⇒ 它就永远挂着 ✓）。
        // ⚠️ 这与 round 146"看门狗消息不复位"是**同一类错误** ✗ ——
        // **凡是常驻显示的状态，都要在这里点名"谁负责清除"** ✓。
        screenNote = ""
        terminalStatus = ""
        AirClient.disconnectAndRevoke(id)
        if (connectTarget == id) connectPhase = ConnectPhase.IDLE
        // ⚠️⚠️ **这句原来只对【临时码】成立** ✗（2026-09-26 修 ✓）：
        // 原文是「…下次连接要用Server服务端上的新连接码。」✗ —— 可Server服务端用 `--pin` 启动时
        // 给的是**永久码** ✓（不过期、不轮换 ✓）⇒ **断开撤销的是【设备授权】，码本身没变** ✓。
        // 实测：断开后用【同一个码】重连，直接「已授权设备」连上了 ✓ ⇒ 那句会误导用户
        //（他会以为码变了、跑去Server服务端找新码 ✗）。
        // ⇒ 改成**两种模式都成立**的说法 ✓（与 round 344 Client客户端那句同一个处理 ✓）。
        // 顶栏只放短句；长解释交给 notice，避免把控制/设置按钮挤穿。
        status = "已断开，授权已撤销"
        notice = "下次连接需要重新确认；如果用的是临时码，还要回Server服务端取一个新的。"
    }
}

internal fun ConsoleCtx.reconnectDevice(id: String) {
    // ⚠️ **重新连上就必须把自动重连打开** ✓✓（2026-09-26 补 ✓）：
    // 断开时置了 false ✓（见那个字段的注释 ✓），**只有在这里置回 true 才能恢复** ✓ ——
    // 否则**用户断过一次之后，终端就再也不会自动重连了** ✗（"只关不开"是这类补丁的典型缺口 ✓）。
    autoReconnect = true
    AirClient.reconnectDevice(id)
    connectTarget = id
    connectError = ""
    connectPhase = ConnectPhase.CONNECTING
    status = "重新连接 $id …"
    fun armReconnectWatchdog() {
        setTimeout(pagerId, CONNECT_TIMEOUT_MS) {
            val stillWaiting = AirClient.devices.any {
                approvalPending(it.awaitingApprovalHint, it.awaitingApprovalUntil, nowMillis())
            }
            if (connectPhase == ConnectPhase.CONNECTING && stillWaiting) {
                armReconnectWatchdog()
                return@setTimeout
            }
            if (connectPhase == ConnectPhase.CONNECTING) {
                connectPhase = ConnectPhase.FAILED
                connectError = "重新连接超时（${CONNECT_TIMEOUT_MS / 1000} 秒）"
            }
        }
    }
    armReconnectWatchdog()
}
