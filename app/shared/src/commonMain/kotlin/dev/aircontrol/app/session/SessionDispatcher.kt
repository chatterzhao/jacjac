package dev.aircontrol.app.session

import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import dev.aircontrol.app.protocol.FileChunk
import dev.aircontrol.app.protocol.FileContent
import dev.aircontrol.app.protocol.FileWrite
import dev.aircontrol.app.protocol.FileWriteResult
import dev.aircontrol.app.protocol.FileDownload
import dev.aircontrol.app.protocol.FileUploadBegin
import dev.aircontrol.app.protocol.FileUploadChunk
import dev.aircontrol.app.protocol.FileListResult
import dev.aircontrol.app.protocol.FileUploadResult
import dev.aircontrol.app.protocol.FileRead
import dev.aircontrol.app.protocol.FileSearch
import dev.aircontrol.app.protocol.FileSearchResult
import dev.aircontrol.app.protocol.AirMessage
import dev.aircontrol.app.protocol.ApprovalDecision
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.AwaitingApproval
import dev.aircontrol.app.protocol.AgentState
import dev.aircontrol.app.protocol.AiProfiles
import dev.aircontrol.app.protocol.Agents
import dev.aircontrol.app.protocol.Capabilities
import dev.aircontrol.app.protocol.OpenAgent
import dev.aircontrol.app.protocol.AcpAuth
import dev.aircontrol.app.protocol.AcpCancel
import dev.aircontrol.app.protocol.AcpEvent
import dev.aircontrol.app.protocol.AcpHistory
import dev.aircontrol.app.protocol.AcpImage
import dev.aircontrol.app.protocol.AcpPrompt
import dev.aircontrol.app.protocol.AcpState
import dev.aircontrol.app.protocol.AcpSync
import dev.aircontrol.app.protocol.AcpTurnDone
import dev.aircontrol.app.protocol.Error as ProtocolError
import dev.aircontrol.app.protocol.Hello
import dev.aircontrol.app.protocol.ListAiProfiles
import dev.aircontrol.app.protocol.Ping
import dev.aircontrol.app.protocol.Pong
import dev.aircontrol.app.protocol.Paired
import dev.aircontrol.app.protocol.Prompt
import dev.aircontrol.app.protocol.Screenshot
import dev.aircontrol.app.protocol.ScreenshotReq
import dev.aircontrol.app.protocol.RevokeDevice
import dev.aircontrol.app.protocol.Sessions
import dev.aircontrol.app.protocol.ForgetSession
import dev.aircontrol.app.protocol.NewSession
import dev.aircontrol.app.protocol.ReopenSession
import dev.aircontrol.app.protocol.SwitchSession
import dev.aircontrol.app.protocol.decodeMessageOrNull
import dev.aircontrol.app.protocol.encodeMessage
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import dev.aircontrol.app.protocol.*

/**
 * `AirSession` 的消息分发层。
 *
 * **为什么单独一个文件**：这段 `when` 是一张**路由表** —— 21 个分支里，绝大多数只是
 * `onXxx?.invoke(msg)`。它待在 `AirSession` 里的时候，和连接生命周期、重连、心跳混在一起，
 * 读者分不清"哪一段是协议、哪一段是策略"。
 *
 * **它怎么做到一个字不改**：`dispatch` 里用 `with(host) { … }` —— host 的成员进了作用域，
 * 所以那 105 行原文可以**原样**留在那里。搬家就该是这样。
 */
internal interface SessionHost {
    var onHostRuntimes: ((dev.aircontrol.app.protocol.HostRuntimes) -> Unit)?
    var onHostTasks: ((dev.aircontrol.app.protocol.HostTasks) -> Unit)?
    var onAcpEvent: ((AcpEvent) -> Unit)?
    var onAcpHistory: ((AcpHistory) -> Unit)?
    var onAcpState: ((AcpState) -> Unit)?
    var onAcpTurnDone: ((AcpTurnDone) -> Unit)?
    var onAgentState: ((AgentState) -> Unit)?
    var onAgents: ((Agents) -> Unit)?
    var onAiProfiles: ((AiProfiles) -> Unit)?
    var onApprovalRequest: ((ApprovalRequest) -> Unit)?
    var onAwaitingApproval: ((AwaitingApproval) -> Unit)?
    var onCapabilities: ((Capabilities) -> Unit)?
    var onFileChunk: ((FileChunk) -> Unit)?
    var onFileContent: ((FileContent) -> Unit)?
    var onFileListResult: ((FileListResult) -> Unit)?
    var onFileSearchResult: ((FileSearchResult) -> Unit)?
    var onFileWriteResult: ((FileWriteResult) -> Unit)?
    var onPaired: ((String, String) -> Unit)?
    var onProtocolError: ((String, String) -> Unit)?
    var onTaskError: ((String, String) -> Unit)?
    var onRtt: ((Long) -> Unit)?
    var onScreenStats: ((Int, String, Int) -> Unit)?
    var onSessions: ((Sessions) -> Unit)?
    var onTraffic: ((Long, Long, Long) -> Unit)?
    var onUploadResult: ((FileUploadResult) -> Unit)?
    fun markAuthorized(why: String)
    fun notifyError(message: String)
    fun notifyOutput(data: String)
    fun notifyState(state: SessionState, detail: String)
    var authOutcome: kotlinx.coroutines.CompletableDeferred<Unit>
    var deviceToken: String
    var lastPingAt: Long
    var pendingScreenshot: CompletableDeferred<String?>?
    var terminated: Boolean
    val ws: DefaultClientWebSocketSession?
}

internal class SessionDispatcher(private val host: SessionHost) {
    suspend fun dispatch(text: String) {
        with(host) {
        // ↓↓↓ 以下 105 行从 `AirSession.dispatch` 原样搬来 ↓↓↓
        when (val msg = decodeMessageOrNull(text)) {
            // 容错：未知 type / 坏帧直接忽略
            null -> {
                // ⚠️ 不能静默：解不出来就什么都不说，现场只表现为"某个东西不亮"，
                // 而这跟"没收到"长得一模一样（实测为此查了很久）。
                println("[acp] 丢弃帧（解不出来）：${text.take(200)}")
            }
            is ProtocolError -> {
                if (msg.taskId != null) {
                    onTaskError?.invoke(msg.taskId, msg.message)
                } else {
                    onProtocolError?.invoke(msg.code, msg.message)
                    if (msg.code == "E_AUTH") {
                        // 认证失败是永久错误：终止会话，不重连
                        terminated = true
                        authOutcome.completeExceptionally(IllegalStateException("auth failed: ${msg.message}"))
                        notifyError("认证失败：${msg.message}")
                        notifyState(SessionState.CLOSED, "认证失败：${msg.message}")
                        runCatching { ws?.close(CloseReason(CloseReason.Codes.NORMAL, "auth failed")) }
                    } else {
                        pendingScreenshot?.complete(null)
                        // ⚠️ 2026-09-29 ③：以前这里是 `"${msg.code}: ${msg.message}"` ✗ ——
                        // 用户看到的是**一串机器码**（`E_NOT_TRUSTED: …` ✓），而那句真正有用的话
                        //（"去那台电脑上点同意 / 没桌面就在终端按 y 回车" ✓）**从来没被显示过** ✗。
                        // 现在换成给人看的那句 ✓（判据在 `ConnectErrorTextTest` ✓）。
                        notifyError(connectErrorText(msg.code, msg.message))
                    }
                }
            }
            is Screenshot -> pendingScreenshot?.complete(msg.dataBase64)
            is Pong -> {
                // 收到了就不必再等超时。rtt 用**回传的 ts** 算：
                // 那是本机发出去的时刻，不依赖两边时钟同步。
                lastPingAt = -1L
                onRtt?.invoke(nowMillis() - msg.ts)
                onTraffic?.invoke(msg.upBytes, msg.downBytes, msg.screenBytes)
                onScreenStats?.invoke(msg.screenFps, msg.screenQuality, msg.screenSendMs)
            }
            // Server服务端发来设备令牌 → 存下来，之后重连免连接码
            is Paired -> {
                // ★ **Server服务端明说"你被授权了"** ✓✓ —— 最权威的那一个 ✓
                markAuthorized("已授权")
                deviceToken = msg.token
                println("[session] Paired: tokenLen=${msg.token.length}")
                onPaired?.invoke(msg.deviceId, msg.token)
            }
            is Capabilities -> {
                // ⚠️ **凭令牌重连那条路不发 `Paired`** ✗✓（见 `byToken` 分支 ✓）
                //   ⇒ 用"收到第一条真实数据"补上这个信号 ✓，否则那条路会**永远转圈** ✗。
                markAuthorized("已连上")
                onCapabilities?.invoke(msg)
            }
            // ── AHP 任务层（2026-10-30 加 ✓）──
            is dev.aircontrol.app.protocol.HostRuntimes -> onHostRuntimes?.invoke(msg)
            is dev.aircontrol.app.protocol.HostTasks -> onHostTasks?.invoke(msg)
            is ApprovalRequest -> onApprovalRequest?.invoke(msg)
            is AwaitingApproval -> {
                // ⚠️⚠️ **这里【绝不能】置 READY** ✗✓ —— 它恰恰说明"还没被批准" ✓。
                //   状态继续停在 CONNECTING ✓ ⇒ 界面转圈 ✓，
                //   同时把"在等 Server服务端同意"显示出来 ✓✓（这才是用户要的那句话 ✓）。
                onAwaitingApproval?.invoke(msg)
            }
            // ⚠️⚠️ **每一条"真数据"都要补上 READY 的信号** ✗✓（2026-09-30 修 ✓，用户第 1 条的根因之一 ✓）
            //
            // **原来只有 `Capabilities` 那一处调 `markAuthorized`** ✗ ——
            // 而它上面那句注释**明明承诺**的是"用**第一条真实数据**补上这个信号" ✓。
            // 实测（探针原文 ✓）：连上 0.7 秒后**自动重连** ✗，
            // 重连走**令牌**那条路 ⇒ Server服务端**既不发 `Paired` 也不发 `Capabilities`** ✗，
            // 只发 `agent_state` / `pong` ✓ ⇒ **`markAuthorized` 再也不触发** ✗
            // ⇒ **界面永远停在「连接中…」** ✗✗（正是用户第 1 条说的那个现象 ✓）。
            //
            // ⇒ 凡是"Server服务端主动推来的真东西"，都足以证明**它认我们、并且在对我们说话** ✓
            //   ⇒ 都可以当 READY 的证据 ✓（`markAuthorized` 幂等 ✓，多调无害 ✓）。
            is AgentState -> { markAuthorized("已连上"); onAgentState?.invoke(msg) }
            is Sessions -> { markAuthorized("已连上"); onSessions?.invoke(msg) }
            is Agents -> { markAuthorized("已连上"); onAgents?.invoke(msg) }
            is AiProfiles -> { markAuthorized("已连上"); onAiProfiles?.invoke(msg) }
            is AcpState -> {
                println("[acp] <- state busy=${msg.busy} events 由 history/event 累计")
                markAuthorized("已连上")   // ⚠️ 同上：真数据 ⇒ 也是"被认了"的证据 ✓
                onAcpState?.invoke(msg)
            }
            is AcpHistory -> {
                println("[acp] <- history ${msg.events.size} 条")
                onAcpHistory?.invoke(msg)
            }
            is AcpEvent -> {
                println("[acp] <- event ${msg.kind}")
                onAcpEvent?.invoke(msg)
            }
            is FileChunk -> onFileChunk?.invoke(msg)
            is FileWriteResult -> onFileWriteResult?.invoke(msg)
            is FileListResult -> {
                onFileListResult?.invoke(msg)
            }
            is FileUploadResult -> {
                onUploadResult?.invoke(msg)
            }
            is FileContent -> {
                println("[file] <- content ${msg.path} ${msg.text.length} 字符")
                onFileContent?.invoke(msg)
            }
            is FileSearchResult -> {
                println("[acp] <- file search ${msg.query} → ${msg.paths.size} 条")
                onFileSearchResult?.invoke(msg)
            }
            is AcpTurnDone -> {
                println("[acp] <- turn done ${msg.stopReason}")
                onAcpTurnDone?.invoke(msg)
            }
            is dev.aircontrol.app.protocol.Output -> notifyOutput(msg.data)
            else -> Unit
        }
        }
    }
}
