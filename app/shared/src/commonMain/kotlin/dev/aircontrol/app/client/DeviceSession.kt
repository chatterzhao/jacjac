package dev.aircontrol.app.client

import dev.aircontrol.app.notify.postApprovalNotification
import dev.aircontrol.app.notify.postBrainExitedNotification
import dev.aircontrol.app.notify.startKeepAlive
import dev.aircontrol.app.notify.stopKeepAlive
import dev.aircontrol.app.store.loadDeviceToken
import dev.aircontrol.app.store.loadOrCreateDeviceId
import dev.aircontrol.app.store.saveDeviceToken
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.AiProfileInfo
import dev.aircontrol.app.protocol.BrainOption
import dev.aircontrol.app.protocol.Capabilities
import dev.aircontrol.app.protocol.Output
import dev.aircontrol.app.protocol.SessionInfo
import dev.aircontrol.app.session.AirSession
import dev.aircontrol.app.session.SessionState
import dev.aircontrol.app.util.stripAnsi

/** 一台执行端。 */
data class Device(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val pin: String,
)

/**
 * **一台设备**的会话与状态。
 *
 * 为什么一台设备一个实例：多机器意味着多条独立连接同时活着。
 * 通知必须来自**所有**设备——A 机器上的大脑跑完了，你正在看 B 机器，
 * 也该被摇醒。这正是「多机器」相对「切来切去」的价值所在。
 */
class DeviceSession(val device: Device) {

    val session = AirSession(clientName = "aircontrol-${device.id}").apply {
        // 本机安装的稳定标识（一处生成、全局共用）
        deviceId = loadOrCreateDeviceId()
        // 载入已保存的设备令牌：**配对过的机器重连不用再输连接码**
        deviceToken = loadDeviceToken(device.id)
        // 服务端发来令牌 → 存下来
        onPaired = { _, token -> saveDeviceToken(device.id, token) }
    }

    var state: SessionState = SessionState.CLOSED
        private set
    var status: String = "未连接"
        internal set
    var capabilities: Capabilities? = null
        private set

    /** 对端自报的主机名；多机器时用来区分是哪一台。 */
    var remoteName: String = ""
        private set
    var pendingApproval: ApprovalRequest? = null
        private set
    var brainRunning: Boolean = false
        private set

    /** 会话清单（快照帧）。对用户是「会话」，不是 tmux 窗口。 */
    var sessions: List<SessionInfo> = emptyList()
        private set

    /** 本机可用的大脑（快照帧）。 */
    var brains: List<BrainOption> = emptyList()

    /**
     * 服务端上配好的 AI 档案（= 别名）。
     *
     * **只读**——写入只能在服务端本地做（见 docs/setup-and-tools.md §1.2）。
     * 移动端拿它只为了"选哪个启动"。
     */
    var aiProfiles: List<AiProfileInfo> = emptyList()
        private set
    var currentBrain: String = ""
        private set

    /** 终端画面（剥离 ANSI 后的文本，供降级显示；真终端另有字节通道）。 */
    var terminal: String = ""
        private set
    var screenshotUri: String = ""
        private set

    /**
     * 最近一次心跳往返毫秒数；null = 还没测过。
     *
     * -1 是「没测到」（超时/发不出去）——和「还没测」必须分开，
     * 否则界面没法区分「你还没点」和「点了但对面没回」。
     */
    var lastRttMs: Long? = null
        private set

    /** 正在等这一次心跳的结果（用来先把按钮变成「测量中」）。 */
    var pinging: Boolean = false
        private set

    /** 这台设备的状态变化时回调（由注册表转发给订阅者）。 */
    var onChanged: (() -> Unit)? = null

    private fun changed() {
        onChanged?.invoke()
    }

    init {
        session.onState = { next, detail ->
            state = next
            status = detail
            when (next) {
                SessionState.READY -> {
                    startKeepAlive("已连接 ${device.host}:${device.port}")
                    // 连上就取一次档案列表——用户点「+」时就不用等。
                    // 只读操作，服务端只把结果推回来，不产生任何写。
                    session.listAiProfiles()
                }
                SessionState.CLOSED -> stopKeepAlive()
                else -> Unit
            }
            changed()
        }
        session.onCapabilities = { caps ->
            capabilities = caps
            if (caps.host.isNotBlank()) remoteName = caps.host
            changed()
        }
        session.onApprovalRequest = { req ->
            // 摇醒人：手机在口袋里也该知道大脑卡住了。**任何一台设备都要能叫醒你。**
            postApprovalNotification(req.tool, req.detail)
            pendingApproval = req
            changed()
        }
        session.onBrains = { snapshot ->
            brains = snapshot.available
            currentBrain = snapshot.current
            changed()
        }
        session.onAiProfiles = { snapshot ->
            aiProfiles = snapshot.items
            changed()
        }
        session.onSessions = { snapshot ->
            sessions = snapshot.items
            changed()
        }
        session.onBrainState = { brain ->
            // 只在**由有变无**这个转换上通知。
            // daemon 首次观测必报一次状态（否则客户端不知道起点），
            // 那不是「退出」——一开始就没有大脑，不该弹通知。
            val wasRunning = brainRunning
            brainRunning = brain.running
            if (wasRunning && !brain.running) postBrainExitedNotification(brain.command)
            changed()
        }
        session.onOutput = { pane ->
            terminal = stripAnsi(pane)
            changed()
        }
        session.onScreenshot = { b64 ->
            screenshotUri = "data:image/png;base64,$b64"
            status = "截图已收到（${b64.length} 字符）"
            changed()
        }
        session.onError = { message ->
            status = message
            changed()
        }
        session.onRtt = { rtt ->
            // ⚠️ **不要写 status**：页面每次同步都会把 status 重算成
            // 「已连接」，写进去立刻被覆盖——用户只会看到闪一下然后没了，
            // 比不显示更糊涂。结果只落 lastRttMs，由「心跳」按钮自己显示。
            lastRttMs = rtt
            pinging = false
            changed()
        }
    }

    /**
     * 测一次心跳。先把状态置成「测量中」——点了要有立刻的反馈，
     * 否则用户不知道这一下点进去没有。
     */
    fun ping() {
        if (state != SessionState.READY) {
            status = "还没连上，心跳测不了。"
            changed()
            return
        }
        pinging = true
        lastRttMs = null
        changed()
        session.ping()
    }

    /**
     * 连接这台设备。
     *
     * [pinOverride] 用于「断开后重新连接」：设备对象还是原来那条，
     * 但连接码已经换过一轮了，必须用用户这次填的那个。
     */
    fun connect(pinOverride: String? = null) {
        status = "连接中 ${device.host}:${device.port} …"
        changed()
        session.connect(device.host, device.port, pinOverride ?: device.pin)
    }

    /** 用户主动断开某台设备。 */
    fun disconnect() = session.close()
}
