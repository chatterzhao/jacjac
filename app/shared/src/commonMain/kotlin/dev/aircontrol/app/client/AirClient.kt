package dev.aircontrol.app.client

import dev.aircontrol.app.session.SessionState

/**
 * 设备注册表：一台手机对多台Server服务端。
 *
 * 两个层次的模型，别混：
 * - **设备**（本类）：一台跑着 daemon 的电脑。多台设备**同时**保持连接——
 *   这样 A 机器上的智能体跑完了，你正在看 B 机器，照样会被通知摇醒。
 * - **会话**（[DeviceSession.sessions]）：某台设备上的一个智能体（复用同一 tmux 会话的窗口）。
 *
 * 页面只订阅「当前设备」的细节（终端、面板），但通知来自全部设备。
 *
 * 注：设备清单目前只在内存里——重启 App 会丢。持久化留给下一步
 * （Kuikly 的 SP 模块，或各平台宿主实现）。
 */
object AirClient {

    private val _devices = mutableListOf<DeviceSession>()

    /** 全部设备（含未连接/已断开的）。 */
    val devices: List<DeviceSession> get() = _devices

    /** 当前聚焦的设备 id；页面与终端都跟着它走。 */
    var activeId: String? = null
        private set

    val active: DeviceSession? get() = _devices.firstOrNull { it.device.id == activeId }

    private val listeners = mutableListOf<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    /** 任一设备有变化都会广播——页面据此刷新（它只读当前设备，但需要知道整体）。 */
    private fun changed() {
        listeners.toList().forEach { runCatching { it() } }
    }

    /**
     * 添加并连接一台设备。已在清单里就直接切过去（幂等，重复扫同一个码不会建立两条连接）。
     */
    fun addDevice(device: Device): DeviceSession {
        val existing = _devices.firstOrNull { it.device.id == device.id }
        if (existing != null) {
            setActive(device.id)
            // ⚠️ 已经不在连接状态就必须**真的去连**。
            //
            // 原来这里直接 return，于是「断开」之后再点历史里的「连接」
            // 什么都不会发生（实测）：设备对象还在清单里、只是 state 是 CLOSED，
            // 于是按钮点了等于没点。连接码按这次传进来的用——断开时授权
            // 已经撤销，旧码是失效的。
            // ⚠️⚠️ **"正在连"时绝不能再连一次** ✗✓（2026-09-30 修 ✓，**用户第 8 条的根因** ✓）
            //
            // 原来只有一句 `if (state != READY) connect()` ✗ —— 而 **`CONNECTING` 也不等于 `READY`** ✗✓
            // ⇒ 连接**还在建的时候**（等 `Paired`／等审批 ✓）任何一次 `addDevice` 都会
            // **再 `connect()` 一遍** ✗ ⇒ `generation++` ⇒ **把在途的那条打断** ✗
            // ⇒ 状态退回 `CONNECTING` ⇒ 下一次 `addDevice` 又满足条件 ⇒ **无限抖** ✗✗。
            //
            // **实测（探针原文 ✓）**：READY 之后 0.2 秒就出现 `CONNECTING`（`open()` 里的那句 ✓），
            // 1.3 秒后 `markAuthorized(already=false)` ⇒ **又是一个全新会话** ✓；
            // 而 `readLoop 收尾` 探针**一条都不打** ✓ ⇒ 旧会话是被 `gen != generation` **静默顶掉**的 ✓。
            // **界面表现**就是用户第 8 条：「**整体连接不稳定：经常停在"断开自动重连中"**」✓。
            //
            // ⇒ 判据改成"**不在连接中**才去连" ✓：
            //   · `CONNECTING` / `RECONNECTING` ⇒ **正在连，别打断** ✓（`supervise()` 自己会重连 ✓）；
            //   · `CLOSED` ⇒ **确实该连** ✓（这正是下面那段注释说的场景 ✓）；
            //   · `READY` ⇒ 已经连着 ✓。
            val busy = existing.state == SessionState.CONNECTING ||
                existing.state == SessionState.RECONNECTING
            if (existing.state != SessionState.READY && !busy) {
                existing.connect(device.pin)
            }
            changed()
            return existing
        }
        // ⚠️⚠️ **这里必须写 `this@AirClient`，不能写 `::changed`** ✗✓（2026-10-05 真机抓到 ✓✓）
        //
        // 症状：**点「连接并保存」⇒ App 当场崩**（`StackOverflowError: stack size 1037KB`），
        // 栈在 `DeviceOpsKt.changed` 和 `AirClient$addDevice$session$1$1.invoke` 之间来回打转 ✓。
        //
        // 根因：`changed()` 原来是 `DeviceSession` 的【成员函数】✓，后来被搬到顶层
        // 成了**扩展函数** `DeviceSession.changed()`（见 DeviceOps.kt ✓，`32b1dbba` 那一笔 ✓）。
        // 而 `apply { }` **会引入 `DeviceSession` 接收者** ✗ ⇒ 同一个 `::changed`
        // 从"`AirClient.changed`"**改解析成了"那个扩展函数"** ✓ ⇒
        //     `DeviceSession.changed()` → `onChanged()` → `DeviceSession.changed()` → ∞
        //
        // ⚠️ **编译器一句话都不会说** ✗：两边都合法、类型也对得上（都是 `() -> Unit`）✓。
        // ⇒ 这类"搬家之后同名引用换了目标"的坑，**只能靠【真的去点】** ——
        //   编译、单测、界面截图**全都照不出来** ✓✓（`docs/coding-standards.md` §4.5 同族）。
        val session = DeviceSession(device).apply { onChanged = { this@AirClient.changed() } }
        _devices += session
        // 新设备成为当前焦点
        activeId = device.id
        session.connect()
        changed()
        return session
    }

    /** 切到某台设备：**只切换焦点，不断开其它设备**——它们是活的通知来源。 */
    /**
     * 重新连接某台设备：先摘掉再挂上。
     *
     * 「重新连接」的语义就是**把这条连接重建一遍**——可能只是网断了，
     * 也可能Server服务端重启了。保留同一个 id，所以对用户还是"那一台"。
     */
    fun reconnectDevice(id: String) {
        val existing = _devices.firstOrNull { it.device.id == id } ?: return
        val device = existing.device
        removeDevice(id)
        addDevice(device)
    }

    fun setActive(id: String) {
        if (activeId == id) return
        activeId = id
        changed()
    }

    /**
     * ⭐ **停止重试** ✓✓（2026-09-30 加 ✓ —— 用户那个"一直显示连接中"问出来的 ✓）。
     *
     * ## 它和另外两个的区别（**别接错** ✗✓）
     *
     * | 动作 | 会话 | 设备留在清单 | 令牌 | 语义 |
     * |---|---|---|---|---|
     * | [reconnectDevice] | 重开 | 是 | 留 | "再试一次"✓ |
     * | [disconnectAndRevoke] | 关 | 否 | **清掉** | "**我不连了**"（= 撤销授权 ✓）|
     * | **这个** | 关 | **是** | **留** | "**别再试了**" ✓ |
     *
     * ## 为什么必须有它 ✗✓
     *
     * `AirSession.maxReconnectAttempts` 是 `Int.MAX_VALUE` ✓（**为弱网故意不放弃** ✓，方向对的 ✓）
     * ⇒ **它永远不会自己停** ✗✓。而在此之前，用户唯一能按的是「重新连接」✓
     * —— **那正好是"再试一次"** ✗ ⇒ **想停也停不下来** ✓✓。
     *
     * ⚠️ **不能拿 [disconnectAndRevoke] 顶替** ✗：那会把令牌清掉 ✓ ⇒
     * **用户只是想歇一会儿，结果下次要重新去那台电脑上抄连接码** ✗✓ —— 代价完全不对等 ✓。
     */
    fun stopRetrying(id: String) {
        // 关会话就够了：`supervise()` 的循环条件是 `!terminated` ✓ ⇒ 它自己会退出来 ✓。
        _devices.firstOrNull { it.device.id == id }?.session?.close()
        changed()
    }

    /** 移除一台设备：断连并从清单里删掉。 */
    /**
     * 手工断开：**并撤销本机在那台Server服务端上的授权**。
     *
     * 和"网络抖动自动重连"要区分开：
     *   - 抖动：用户没表达意图 → 令牌留着，重连无感（这条路径不经过这里）
     *   - 手工断开：用户明确不连了 → 令牌作废，下次要Server服务端上的新连接码
     * 分不清这两者，要么重连很烦，要么"断开"形同虚设。
     *
     * 顺序：先让会话把撤销请求发出去（还连着才发得出去），再摘设备。
     */
    fun disconnectAndRevoke(id: String) {
        val ds = _devices.firstOrNull { it.device.id == id } ?: return
        dev.aircontrol.app.store.saveDeviceToken(id, "")
        // 先发撤销帧，**等它飞出去**再关 socket（回调里再摘设备）。
        // 原来注释写了“给一点时间”，但代码是立刻 removeDevice ✗ ——
        // 真机上服务端 devices.tsv 的令牌根本没被删。
        ds.session.revokeDeviceToken {
            dev.aircontrol.app.util.postToKuikly { removeDevice(id) }
        }
    }

    fun removeDevice(id: String) {
        val target = _devices.firstOrNull { it.device.id == id } ?: return
        target.disconnect()
        _devices.remove(target)
        if (activeId == id) activeId = _devices.firstOrNull()?.device?.id
        changed()
    }

    // ---- 当前设备的便捷入口（页面用）----

    fun sendPrompt(text: String) = active?.session?.sendPrompt(text)

    fun requestScreenshot() = active?.session?.requestScreenshot()

    // 走 DeviceSession 而不是直接走 session：结果要落到设备状态上，
    // 页面才有东西可显示（直接走 session.ping() 的话结果没人接）。
    fun ping() = active?.ping()

    /** 切换智能体：终止当前 CLI，在同一会话里换上另一个。 */
    /**
     * 请求Server服务端把**配好的 AI 档案列表**推过来。
     *
     * 只读操作。Client客户端不提供"新增/删除档案"——那类写入权限太敏感，
     * 只能在Server服务端本地做（见 docs/setup-and-tools.md §1.2）。
     */
    fun listAiProfiles() = active?.session?.listAiProfiles()

    /** 要一份结构化会话的现状（见 AirSession.acpSync 的注释）。 */
    fun acpSync() = active?.session?.acpSync()

    fun openAgent(command: String) {
        active?.let {
            it.status = "打开中：$command …"
            changed()
            // ⚠️ **要走 DeviceSession 的 wrapper，不要 `it.session.openAgent(…)`。**
            // 实测踩到：穿过 wrapper 直接调内层 AirSession，于是 DeviceSession 里
            // 那个"记住最近打开的 CLI"的钩子**永远不会执行** ——
            // 界面因此判定"用不了一次性问答"，输入框永远不出现，
            // 而 daemon 侧一切正常（它确实收到了 OpenAgent）。
            it.openAgent(command)
        }
    }

    /** 切到某个会话（tmux 会话，按名字）。 */
    fun switchSession(name: String) = active?.session?.switchSession(name)

    /** 新建一个会话。 */
    fun newSession(name: String = "") {
        active?.let { it.status = "新建会话中…"; changed(); it.session.newSession(name) }
    }

    /** 按档案重开一个已经不在的会话。 */
    fun reopenSession(name: String) {
        active?.let { it.status = "重开「$name」…"; changed(); it.session.reopenSession(name) }
    }

    /** 忘掉一条会话档案。 */
    fun forgetSession(name: String) = active?.session?.forgetSession(name)

    /** 模糊找文件（`@` 补全）。 */
    fun fileSearch(query: String) = active?.fileSearch(query)

    fun decideApproval(allow: Boolean, optionId: String? = null) {
        val target = active ?: return
        val req = target.pendingApproval ?: return
        target.session.decideApproval(req.id, allow, optionId)
        // ⚠️ **决定之后就收掉卡片。**
        //
        // 不收的话它会永远挂着：状态点一直说「待你处理」、卡片显示那条**已经不再待批**
        // 的命令（实测就撞到了 —— daemon 侧那一轮早就 `end_turn` 了）。
        //
        // 这一步是**乐观**的：万一决定没送达，卡片会消失而 daemon 还在等它的
        // 45 秒超时。但那种情况的结果与"用户没作答"完全一致（超时即 cancelled，
        // 交回 CLI 自己的策略），所以乐观地收掉是安全的；留着一个假的"待处理"才真的有害。
        target.clearPendingApproval()
        changed()
    }
}
