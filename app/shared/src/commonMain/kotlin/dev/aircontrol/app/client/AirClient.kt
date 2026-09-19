package dev.aircontrol.app.client

/**
 * 设备注册表：一台手机对多台执行端。
 *
 * 两个层次的模型，别混：
 * - **设备**（本类）：一台跑着 daemon 的电脑。多台设备**同时**保持连接——
 *   这样 A 机器上的大脑跑完了，你正在看 B 机器，照样会被通知摇醒。
 * - **会话**（[DeviceSession.sessions]）：某台设备上的一个大脑（复用同一 tmux 会话的窗口）。
 *
 * 页面只订阅「当前设备」的细节（终端、面板），但通知来自全部设备。
 *
 * 注：设备清单目前只在内存里——重启 App 会丢。持久化留给下一步
 * （Kuikly 的 SP 模块，或各端宿主实现）。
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
            return existing
        }
        val session = DeviceSession(device).apply { onChanged = ::changed }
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
     * 也可能对端重启了。保留同一个 id，所以对用户还是"那一台"。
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

    /** 移除一台设备：断连并从清单里删掉。 */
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

    fun ping() = active?.session?.ping()

    /** 换脑：终止当前 CLI，在同一会话里换上另一个。 */
    fun openBrain(command: String) {
        active?.let {
            it.status = "打开中：$command …"
            changed()
            it.session.openBrain(command)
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

    fun decideApproval(allow: Boolean) {
        val target = active ?: return
        val req = target.pendingApproval ?: return
        target.session.decideApproval(req.id, allow)
        changed()
    }
}
