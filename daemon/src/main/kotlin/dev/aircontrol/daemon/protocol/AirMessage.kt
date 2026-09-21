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

/**
 * 线协议版本。**只在出现破坏性改动时 +1。**
 *
 * 为什么不复用应用版本号：应用版本每次发版都变（改句文案也算），
 * 协议版本只在「老客户端会解析失败」时才动。混用会让兼容判断要么过松、要么过严。
 */
const val PROTOCOL_VERSION: Int = 1

/**
 * 执行端能接受的**最老**客户端协议版本。
 *
 * 为什么要有这个：两端独立升级，现场必然出现版本错配。低于这条线就别硬撑——
 * 与其让用户对着一个行为诡异的 App 猜半天，不如连上就明说「你该升级 App 了」。
 */
const val MIN_SUPPORTED_CLIENT_PROTOCOL: Int = 1

/**
 * 执行端应用版本。**发版时改这里。**
 *
 * CI 会核对它与 git tag 一致，不一致直接让发布失败——防止出现
 * 「tag 是 0.2.0、程序里却报 0.1.0」这种查起来最烦的漂移。
 */
const val DAEMON_VERSION: String = "0.1.46"

/**
 * 客户端→daemon 首条消息；pin 不符即断开。
 *
 * 两个版本字段都给了默认值，让老客户端不带它们时**不会解析失败**（按 0 处理）。
 *
 * ⚠️ 但**默认值只保证「不炸」，不保证「放行」**——能不能连由
 * [MIN_SUPPORTED_CLIENT_PROTOCOL] 决定。把默认值当成兼容承诺是很容易犯的错：
 * 以为「反正有默认值，老客户端没事」，实际上 `minClient > 0` 时它们照样被拒。
 */
@Serializable
@SerialName("hello")
data class Hello(
    val pin: String,
    val clientName: String,
    /** 客户端讲的协议版本；老客户端不带，按 0 处理。 */
    val protocol: Int = 0,
    /** 客户端应用版本，仅用于展示与提示。 */
    val version: String = "",
    /**
     * 本机**这个 App 安装**的稳定标识（首装时随机生成一次，存本地）。
     *
     * 服务端用它把「设备令牌」绑到具体一台手机上——令牌不能跨设备用。
     * 老客户端不带，按空串处理（那就是纯 PIN 认证）。
     */
    val deviceId: String = "",
    /**
     * 设备令牌：**首次用连接码配对成功后**服务端发下来的长随机串。
     *
     * 之后重连带它就不用再输连接码——网络抖动导致的重连对用户完全无感。
     * 它和 4 位连接码是**两种东西**：
     *   - 连接码：短、限时、一次性 → 只用来**首次配对**
     *   - 令牌：长随机（不可枚举）、长期有效 → 用来**日常重连**
     * 短码只有 1 万种可能，当长期凭证等于没设防。
     */
    val token: String = "",
) : AirMessage

/**
 * 服务端→客户端：**配对成功，这是你的设备令牌**。
 *
 * 客户端存下来，下次重连直接带 [Hello.token]，不用再输连接码。
 * 「手工断开」时客户端应当**丢掉它**（等于撤销授权），下次要新的连接码。
 */
@Serializable
@SerialName("paired")
data class Paired(
    val deviceId: String,
    val token: String,
) : AirMessage

/**
 * 客户端→daemon：**撤销本机的授权**（手工断开时发）。
 *
 * 语义是"我主动不要这个长期通行证了"——服务端删掉这台设备的令牌，
 * 下次连必须用新的连接码。
 *
 * 为什么手工断开要撤销、而网络抖动不撤销：
 *   - 网络抖动：用户没表达意图，连上了就该继续用 → 令牌留着，无感重连
 *   - 手工断开：用户明确说"不连了" → 令牌作废，下次要走一遍配对
 * 分不清这两者的话，要么重连很烦，要么"断开"形同虚设。
 */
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


    /**
     * 执行端应用版本。
     *
     * ⚠️ **只是报给客户端显示**（设置页「关于」里能看到），
     * **没有任何自动更新或「有新版本」提示**——daemon 不连任何外部服务。
     * 别把「报了版本号」当成「会检查更新」。
     */
    val version: String = DAEMON_VERSION,
    /** 执行端讲的协议版本。 */
    val protocol: Int = PROTOCOL_VERSION,
    /**
     * 执行端要求客户端**至少**达到的协议版本。
     * 客户端的协议版本低于它 → 明确提示升级 App，而不是带着错配硬跑。
     */
    val minClient: Int = MIN_SUPPORTED_CLIENT_PROTOCOL,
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
