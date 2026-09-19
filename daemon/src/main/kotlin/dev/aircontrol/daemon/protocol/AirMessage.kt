package dev.aircontrol.daemon.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Phase 0 线协议（单一定义源）。
 * client 模块经复制使用；Phase 1 抽公共模块。
 * 判别字段：type（classDiscriminator）。
 */
@Serializable
sealed interface AirMessage

/** 客户端→daemon 首条消息；pin 不符即断开。 */
@Serializable
@SerialName("hello")
data class Hello(
    val pin: String,
    val clientName: String,
) : AirMessage

/** 客户端→daemon：向 tmux 会话输入一行。 */
@Serializable
@SerialName("prompt")
data class Prompt(
    val text: String,
) : AirMessage

/** daemon→客户端：终端全量画面（含 ANSI 转义），内容变化才推送。 */
@Serializable
@SerialName("output")
data class Output(
    val data: String,
) : AirMessage

/** 客户端→daemon：请求一张屏幕截图，daemon 以 Screenshot 帧回应。 */
@Serializable
@SerialName("screenshot_req")
data object ScreenshotReq : AirMessage

/** daemon→客户端：屏幕截图 PNG 的 Base64。 */
@Serializable
@SerialName("screenshot")
data class Screenshot(
    val dataBase64: String,
) : AirMessage

/** daemon→客户端：协议级错误。 */
@Serializable
@SerialName("error")
data class Error(
    val code: String,
    val message: String,
) : AirMessage

/**
 * daemon→客户端：本机大脑的接入能力（认证通过后立即推送）。
 *
 * 手机端**按能力适配 UI**，而不是整体退回终端（ADR-8）：
 * `approvals == "structured"` 才显示批准按钮，`cost == "none"` 就不显示成本区。
 * 接入模式必须对用户可见，否则「批准按钮怎么没了」无法自解。
 */
@Serializable
@SerialName("capabilities")
data class Capabilities(
    val integration: String,
    val verified: Boolean,
    val approvals: String,
    val cost: String,
    /** 本机名——多机器时用来区分是哪一台。 */
    val host: String = "",
) : AirMessage

/**
 * daemon→客户端：一个等待人工决定的批准请求，daemon 侧**阻塞**中。
 * [detail] 必须是完整的命令/改动文本，不截断——盲批等于安全漏洞。
 */
@Serializable
@SerialName("approval_request")
data class ApprovalRequest(
    val id: String,
    val tool: String,
    val detail: String,
    val deadlineMs: Long,
) : AirMessage

/** 客户端→daemon：对某个批准请求的决定。 */
@Serializable
@SerialName("approval_decision")
data class ApprovalDecision(
    val id: String,
    val allow: Boolean,
) : AirMessage

/**
 * daemon→客户端：会话清单（**快照帧**）。
 *
 * 按 protocol.md 第 2 节，快照帧整体覆盖本地状态、**不进事件日志**——
 * 所以它每次都是全量，客户端重连后拿到最新的即可，不靠回放。
 *
 * 对用户的说法是「会话」（= 一个在跑的大脑），不是 tmux 窗口。
 */
@Serializable
@SerialName("sessions")
data class Sessions(
    val items: List<SessionInfo>,
) : AirMessage

/** 一个会话（一个大脑）。 */
@Serializable
data class SessionInfo(
    val index: Int,
    val name: String,
    val command: String,
    val active: Boolean,
)

/** 客户端→daemon：切换到某个会话（一机多脑的切换）。 */
@Serializable
@SerialName("switch_session")
data class SwitchSession(
    val index: Int,
) : AirMessage

/**
 * daemon→客户端：本机**可用的大脑**清单（快照帧）。
 *
 * 「换脑」的前提——先让用户看见这台机器上装了哪些 AI CLI。
 * 探测方式是查可执行文件，不改动任何配置。
 */
@Serializable
@SerialName("brains")
data class Brains(
    val available: List<BrainOption>,
    val current: String,
) : AirMessage

/** 一个可选的大脑。 */
@Serializable
data class BrainOption(
    val command: String,
    val label: String,
)

/**
 * 客户端→daemon：**打开**一个大脑——新建一个会话（tmux 窗口）跑这个 CLI。
 *
 * 与旧版「换脑」（`switch_brain`）的区别，是语义上的：
 * - **换脑**：终止当前的，在**同一个会话里**换成另一个 → 一次只能有一个大脑；
 * - **打开**：**再开一个**，互不影响 → 可以同时跑多个，这才是「一机多脑」的本意。
 *
 * 名字改成「打开」是因为前者要解释才知道指什么，后者是人话。
 */
@Serializable
@SerialName("open_brain")
data class OpenBrain(
    val command: String,
) : AirMessage

/**
 * daemon→客户端：大脑（AI CLI）的运行状态变化。
 *
 * 信号源是 tmux pane 的进程观测（ADR-6）：pane 里跑的是 shell 就没有大脑，
 * 跑别的就有。[running] 由 true 变 false 即「跑完或异常退出」——
 * 管道只报告事实，不判断成功失败（那是大脑的事）。
 */
@Serializable
@SerialName("brain_state")
data class BrainState(
    val running: Boolean,
    val command: String,
    val atMs: Long,
) : AirMessage

/** 双向心跳。 */
@Serializable
@SerialName("ping")
data class Ping(
    val ts: Long,
) : AirMessage

@Serializable
@SerialName("pong")
data class Pong(
    val ts: Long,
) : AirMessage
