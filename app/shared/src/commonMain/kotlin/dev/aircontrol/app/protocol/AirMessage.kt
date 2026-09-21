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

/**
 * 线协议版本。**只在出现破坏性改动时 +1**，与 daemon 侧保持一致。
 *
 * 单独有它而不复用应用版本：应用版本每次发版都变，协议版本只在
 * 「老客户端会解析失败」时才动。混用会让兼容判断过松或过严。
 */
const val CLIENT_PROTOCOL_VERSION: Int = 1

/** 控制端应用版本。**发版时改这里**（CI 会核对它与 tag 一致）。 */
const val CLIENT_VERSION: String = "0.1.46"

/**
 * 客户端→daemon 首条消息；pin 不符即断开。
 *
 * 带上协议版本与应用版本：执行端据此判断能不能跟这个 App 讲得通。
 * **缺省值不是摆设**——老版本 App 不带这些字段也能连上（按 0 处理），
 * 不会因为执行端升级就突然全体失联。
 */
@Serializable
@SerialName("hello")
data class Hello(
    val pin: String,
    val clientName: String,
    val protocol: Int = CLIENT_PROTOCOL_VERSION,
    val version: String = CLIENT_VERSION,
    /** 本机这个 App 安装的稳定标识；服务端用它把设备令牌绑到具体一台手机。 */
    val deviceId: String = "",
    /** 设备令牌：首次配对后服务端发下来的长随机串，重连带它就不用再输连接码。 */
    val token: String = "",
) : AirMessage

/** 服务端→客户端：配对成功，这是你的设备令牌（存下来，重连用）。 */
@Serializable
@SerialName("paired")
data class Paired(
    val deviceId: String,
    val token: String,
) : AirMessage

/** 客户端→daemon：撤销本机授权（手工断开时发）。下次连要用新的连接码。 */
@Serializable
@SerialName("revoke_device")
data class RevokeDevice(
    val deviceId: String,
) : AirMessage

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
    /**
     * 执行端**有没有图形界面**。
     *
     * 服务器（Linux 无桌面）上是 false —— 那种机器上截图/屏幕画面**拿不到**，
     * 手机端要据此显示"当前执行端没有桌面"，而不是给一块空白或一直转圈。
     *
     * 没有这个字段的话，手机只能靠"请求超时"去猜 —— 而用户看到的是
     * **一个坏掉的功能**，不是**一个不存在的功能**，这两者该给的反馈完全不同。
     */
    val desktop: Boolean = true,
    /**
     * 执行端有没有 tmux —— 也就是**有没有会话管理**。
     *
     * 没有时：连接、命令、审批都能用，但**终端是空白的**（没有会话可显示），
     * 「新建/切换会话」「打开一个大脑」会报 E004。
     *
     * 手机端据此显示一句说明，而不是给一块空白 ——
     * 用户看到空白会以为"还没加载出来"然后一直等 ✗
     */
    val tmux: Boolean = true,


    /** 执行端应用版本；**仅在设置页展示**，没有拿它去比对新版本。 */
    val version: String = "",
    /** 执行端讲的协议版本。 */
    val protocol: Int = 0,
    /**
     * 执行端要求客户端**至少**达到的协议版本。
     * 本 App 的 [CLIENT_PROTOCOL_VERSION] 低于它 → 必须提示升级 App。
     */
    val minClient: Int = 0,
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
    /** 会话名（tmux 会话名）。切会话用它，不用 index。 */
    val name: String,
    /** 这个会话里跑的命令；不知道就空串。 */
    val command: String = "",
    /** 是不是当前挂接的那个。 */
    val active: Boolean = false,
    /** 窗口数——会话内部还有几个大脑。 */
    val windows: Int = 1,
    /** 还活着吗。false 的是**历史条目**：档案里有、tmux 里已经没了，可重开。 */
    val running: Boolean = true,
    /** 能不能按档案重开（只有记过「跑什么、在哪个目录」的才能）。 */
    val reopenable: Boolean = false,
    /** 兼容字段：老版本客户端按 index 切。 */
    val index: Int = -1,
)

/** 客户端→daemon：切换到某个会话（一机多脑的切换）。 */
@Serializable
@SerialName("switch_session")
data class SwitchSession(
    /** 老客户端按序号切；新客户端按名字切。两个都给也能用，name 优先。 */
    val index: Int = -1,
    val name: String = "",
) : AirMessage

/** 客户端→daemon：**新建**一个会话。[name] 留空则由 tmux 自己编号。 */
@Serializable
@SerialName("new_session")
data class NewSession(
    val name: String = "",
) : AirMessage

/**
 * 客户端→daemon：按**档案**重开一个已经不在的会话。
 *
 * 与 NewSession 的区别：这个会带着档案里记的「跑什么命令、在哪个目录」，
 * 并给 CLI 加上它自己的「接着上次」参数。所以恢复的不只是空 tmux，
 * 而是**上次那件事的现场**。
 */
@Serializable
@SerialName("reopen_session")
data class ReopenSession(
    val name: String,
) : AirMessage

/** 客户端→daemon：忘掉一条会话档案。 */
@Serializable
@SerialName("forget_session")
data class ForgetSession(
    val name: String,
) : AirMessage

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

// ── 安装与工具管理（Phase A）────────────────────────────────────────────────

/**
 * 客户端→daemon：**这台机器上有哪些 shell 终端**。
 *
 * 给 App 的配置表单用——表单第一个字段就是它（多选）。
 * 判据是"配置文件存在"，不是"可执行文件在 PATH 里"（见 ShellConfig.detectShells）。
 */
@Serializable
@SerialName("list_terminals")
object ListTerminals : AirMessage

/** daemon→客户端：可用的终端列表。 */
@Serializable
@SerialName("terminals")
data class Terminals(
    val items: List<TerminalInfo> = emptyList(),
) : AirMessage

@Serializable
data class TerminalInfo(
    /** 稳定 id：zsh / bash / fish / pwsh / cmd */
    val id: String,
    val displayName: String,
    /** 配置文件的绝对路径（cmd 之类没有配置文件时为空）。 */
    val configPath: String = "",
)

/** 客户端→daemon：列出已配置好的 AI 档案。 */
@Serializable
@SerialName("list_ai_profiles")
object ListAiProfiles : AirMessage

/** daemon→客户端：AI 档案列表。 */
@Serializable
@SerialName("ai_profiles")
data class AiProfiles(
    val items: List<AiProfileInfo> = emptyList(),
) : AirMessage

@Serializable
data class AiProfileInfo(
    val name: String,
    /** claude / codex / opencode / cline / dsh */
    val tool: String,
    val provider: String,
    val model: String,
    /** ask / auto */
    val permission: String,
    /** 生成好的别名行，界面上可以直接展示给用户看 */
    val alias: String = "",
)

/**
 * 客户端→daemon：创建或更新一个 AI 档案。
 *
 * **配置由 App 生成、不由用户手写**——这是这个功能存在的全部理由：
 * 用户不会写 `settings.json`，也不该知道它长什么样。
 *
 * [apiKey] 只写进该 CLI 自己的配置文件：**不落我们的日志、不回显**。
 */
@Serializable
@SerialName("save_ai_profile")
data class SaveAiProfile(
    /** 留空则按五段式自动生成。 */
    val name: String = "",
    val tool: String,
    val provider: String,
    val model: String,
    val permission: String = "ask",
    val baseUrl: String = "",
    val apiKey: String = "",
    /**
     * 要写进哪些终端（多选）。**勾几个就写几处**——
     * 用户换 shell 也能用，这才是多选的意义。
     */
    val shells: List<String> = emptyList(),
) : AirMessage

/** 客户端→daemon：删掉一个档案（同时把它的别名从各终端配置里摘掉）。 */
@Serializable
@SerialName("delete_ai_profile")
data class DeleteAiProfile(
    val name: String,
    /** 从哪些终端配置里摘掉。留空则按当前检测到的全部处理。 */
    val shells: List<String> = emptyList(),
) : AirMessage
