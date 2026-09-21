// Phase 0 复制自 daemon，Phase 1 抽公共模块
package dev.aircontrol.client.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Phase 0 线协议（daemon 的镜像副本）。
 * 判别字段：type（classDiscriminator）。
 */
@Serializable
sealed interface AirMessage

/**
 * 线协议版本。**只在出现破坏性改动时 +1。**
 *
 * ⚠️ 协议有**三份副本**（daemon / client / app），必须同步改。
 * 这一份最容易漏——漏了的表现是「所有用例突然全挂，报客户端版本过旧」，
 * 因为执行端会把这个不带 protocol 的 hello 按 0 处理然后拒掉。
 */
const val CLIENT_PROTOCOL_VERSION: Int = 1

/** 客户端应用版本；测试客户端跟主版本走即可。 */
const val CLIENT_VERSION: String = "0.1.46"

/**
 * 客户端→daemon 首条消息；pin 不符即断开。
 *
 * 必须带上协议版本：执行端据此判断能不能跟这个客户端讲得通。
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

/** daemon→客户端：本机大脑的接入能力（认证通过后立即推送）。UI 据此适配。 */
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


    /** 执行端应用版本 / 它讲的协议版本 / 它要求的最低客户端协议版本。 */
    val version: String = "",
    val protocol: Int = 0,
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

/** daemon→客户端：大脑（AI CLI）的运行状态变化；running 由 true 变 false 即「跑完/退出」。 */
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

// ── 以下与 daemon 侧同步（原来 client 落后了 16 个声明）──

@Serializable
@SerialName("sessions")
data class Sessions(
    val items: List<SessionInfo>,
) : AirMessage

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
    /**
     * 这个会话**现在是否还活着**。
     *
     * false 的是**历史条目**：档案里有记录、但 tmux 里已经没了
     * （重启过机器，或者被 kill 了）。点它可以按档案重开（见 ReopenSession）。
     */
    val running: Boolean = true,
    /**
     * 能不能按档案重开。
     *
     * 只有 archive 里记过「跑什么、在哪个目录」的会话才能重开；
     * 用户自己 `tmux new -s x` 起的、我们没见过的，只能显示不能恢复。
     */
    val reopenable: Boolean = false,
    /** 兼容字段：老版本客户端按 index 切。新客户端用 name。 */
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
 * 与 [NewSession] 的区别：这个会带着档案里记的「跑什么命令、在哪个目录」，
 * 并给 CLI 加上它自己的「接着上次」参数（见 SessionRegistry.RESUME_ARGS）。
 * 所以它恢复的不只是一个空 tmux，而是**上次那件事的现场**。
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

