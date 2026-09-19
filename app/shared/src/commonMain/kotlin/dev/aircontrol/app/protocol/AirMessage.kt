package dev.aircontrol.app.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Phase 0 线协议（与 daemon 对齐，判别字段 type）。
 * Phase 1 抽公共模块后由 daemon / client / app 共用。
 */
@Serializable
sealed interface AirMessage

/** 客户端→daemon 首条消息；pin 不符即断开。 */
@Serializable
@SerialName("hello")
data class Hello(val pin: String, val clientName: String) : AirMessage

/** 客户端→daemon：向 tmux 会话输入一行。 */
@Serializable
@SerialName("prompt")
data class Prompt(val text: String) : AirMessage

/** daemon→客户端：终端全量画面（含 ANSI 转义），内容变化才推送。 */
@Serializable
@SerialName("output")
data class Output(val data: String) : AirMessage

/** 客户端→daemon：请求一张屏幕截图。 */
@Serializable
@SerialName("screenshot_req")
data object ScreenshotReq : AirMessage

/** daemon→客户端：屏幕截图 PNG 的 Base64。 */
@Serializable
@SerialName("screenshot")
data class Screenshot(val dataBase64: String) : AirMessage

/** daemon→客户端：协议级错误。 */
@Serializable
@SerialName("error")
data class Error(val code: String, val message: String) : AirMessage

/** daemon→客户端：本机大脑的接入能力（认证通过后立即推送）。UI 据此适配（ADR-8）。 */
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

/** daemon→客户端：等待人工决定的批准请求，daemon 侧阻塞中。[detail] 不截断。 */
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

/** daemon→客户端：会话清单（**快照帧**，整体覆盖，不靠回放）。 */
@Serializable
@SerialName("sessions")
data class Sessions(val items: List<SessionInfo>) : AirMessage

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
data class SwitchSession(val index: Int) : AirMessage

/** daemon→客户端：本机可用的大脑清单（快照帧）。换脑的前提是先看见有哪些。 */
@Serializable
@SerialName("brains")
data class Brains(val available: List<BrainOption>, val current: String) : AirMessage

/** 一个可选的大脑。 */
@Serializable
data class BrainOption(val command: String, val label: String)

/**
 * 客户端→daemon：**打开**一个大脑——新建一个会话跑这个 CLI，**不动现有的**。
 *
 * 区别于旧版「换脑」：换脑是终止当前的再换一个（一次只能一个），
 * 打开是再开一个（可以同时多个）——这才是「一机多脑」。
 */
@Serializable
@SerialName("open_brain")
data class OpenBrain(val command: String) : AirMessage

/** daemon→客户端：大脑（AI CLI）的运行状态变化；running 由 true 变 false 即「跑完/退出」。 */
@Serializable
@SerialName("brain_state")
data class BrainState(
    val running: Boolean,
    val command: String,
    val atMs: Long,
) : AirMessage

@Serializable
@SerialName("ping")
data class Ping(val ts: Long) : AirMessage

@Serializable
@SerialName("pong")
data class Pong(val ts: Long) : AirMessage

/** 与 daemon 保持一致的 JSON 配置。 */
val airJson: Json = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/** 容错解码：坏帧 / 未知 type 一律返回 null，不得中断事件流（protocol.md 第 1 节）。 */
fun decodeMessageOrNull(text: String): AirMessage? =
    runCatching { airJson.decodeFromString(AirMessage.serializer(), text) }.getOrNull()

fun encodeMessage(message: AirMessage): String =
    airJson.encodeToString(AirMessage.serializer(), message)
