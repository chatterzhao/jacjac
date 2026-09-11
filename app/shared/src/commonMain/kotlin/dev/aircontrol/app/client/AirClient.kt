package dev.aircontrol.app.client

import dev.aircontrol.app.notify.postApprovalNotification
import dev.aircontrol.app.notify.postBrainExitedNotification
import dev.aircontrol.app.notify.startKeepAlive
import dev.aircontrol.app.notify.stopKeepAlive
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.BrainOption
import dev.aircontrol.app.protocol.Brains
import dev.aircontrol.app.protocol.Capabilities
import dev.aircontrol.app.protocol.Output
import dev.aircontrol.app.protocol.SessionInfo
import dev.aircontrol.app.session.AirSession
import dev.aircontrol.app.session.SessionState
import dev.aircontrol.app.util.stripAnsi

/**
 * 应用级会话持有者。
 *
 * **为什么不能放在页面里**：Android 可以销毁 Activity 而保留进程
 * （前台服务还在跑）。会话若归页面所有，用户切后台再回来就会发现连接没了——
 * 面板重建、终端清空、待批的审批消失。保活的实质就是这个：
 * **连接的生命周期属于应用，不属于某个页面**。
 *
 * 页面只是订阅者：创建时 [addListener] 并拉一次快照，销毁时 [removeListener]，
 * 但**不关闭会话**。
 *
 * 通知也从这里发——页面不在时，通知是唯一的通道。
 */
object AirClient {

    val session = AirSession()

    var state: SessionState = SessionState.CLOSED
        private set
    var status: String = "未连接"
        private set
    var capabilities: Capabilities? = null
        private set
    var pendingApproval: ApprovalRequest? = null
        private set
    var brainRunning: Boolean = false
        private set

    /** 会话清单（快照帧，整体覆盖）。对用户是「会话」，不是 tmux 窗口。 */
    var sessions: List<SessionInfo> = emptyList()
        private set

    /** 本机可用的大脑清单（快照帧）。 */
    var brains: List<BrainOption> = emptyList()
        private set
    var currentBrain: String = ""
        private set
    var terminal: String = ""
        private set
    var screenshotUri: String = ""
        private set

    private val listeners = mutableListOf<() -> Unit>()

    /** 页面订阅变化；返回的 lambda 用于退订。 */
    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun changed() {
        listeners.toList().forEach { runCatching { it() } }
    }

    init {
        session.onState = { next, detail ->
            state = next
            status = detail
            when (next) {
                SessionState.READY -> startKeepAlive("已连接 $host:$port")
                SessionState.CLOSED -> stopKeepAlive()
                else -> Unit
            }
            changed()
        }
        session.onCapabilities = { caps ->
            capabilities = caps
            changed()
        }
        session.onApprovalRequest = { req ->
            // 摇醒人：手机在口袋里也该知道大脑卡住了
            postApprovalNotification(req.tool, req.detail)
            pendingApproval = req
            changed()
        }
        session.onBrains = { snapshot ->
            brains = snapshot.available
            currentBrain = snapshot.current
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
        // daemon 推的是带 ANSI 的全量画面；等宽 Text 显示前先剥掉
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
    }

    private var host: String = ""
    private var port: Int = 0

    fun connect(host: String, port: Int, pin: String) {
        this.host = host
        this.port = port
        status = "连接中 $host:$port …"
        changed()
        session.connect(host, port, pin)
    }

    fun sendPrompt(text: String) = session.sendPrompt(text)

    fun requestScreenshot() = session.requestScreenshot()

    fun ping() = session.ping()

    /** 换脑：终止当前 CLI，在同一会话里换上另一个。 */
    fun switchBrain(command: String) {
        status = "换脑中：$command …"
        changed()
        session.switchBrain(command)
    }

    /** 切到某个会话。 */
    fun switchSession(index: Int) = session.switchSession(index)

    fun decideApproval(allow: Boolean) {
        val req = pendingApproval ?: return
        session.decideApproval(req.id, allow)
        status = if (allow) "已批准，大脑继续" else "已拒绝"
        pendingApproval = null
        changed()
    }

    /** 只在用户明确断开时调用；页面销毁**不应**调这个。 */
    fun disconnect() {
        session.close()
    }
}
