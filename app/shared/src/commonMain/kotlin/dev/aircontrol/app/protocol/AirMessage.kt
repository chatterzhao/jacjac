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
 * Server服务端 → Client客户端：**"我在等你点同意"** ✓✓（2026-09-30 加 ✓，用户第 1 条的正解 ✓）。
 *
 * ⚠️ 为什么需要它 ✗✓：手机侧的等待是**真的** ✓（一次性码每次都问 ✓、永久码第一次也问 ✓），
 * 而原来**协议里没有这个状态** ✗ ⇒ 手机只能一直显示"连接中…" ✓ ——
 * 用户看到的是"卡住了"，实际是**该去电脑上点一下同意** ✓。
 *
 * ⚠️ **它是配对【之前】发来的** ✓ —— 那时会话还没建成 ✓，
 * 所以它走的是**当前连接直接发**（不是广播 ✓）。
 */
@Serializable
@SerialName("awaiting_approval")
data class AwaitingApproval(
    /** 人话：去哪点、点什么 ✓。 */
    val hint: String = "",
    /** 超过这个时刻还没人点 ⇒ 自动拒绝（毫秒时间戳 ✓）。 */
    val deadlineMs: Long = 0,
) : AirMessage

/**
 * 线协议版本。**只在出现破坏性改动时 +1**，与 daemon 侧保持一致。
 *
 * 单独有它而不复用应用版本：应用版本每次发版都变，协议版本只在
 * 「老Client客户端会解析失败」时才动。混用会让兼容判断过松或过严。
 */
const val CLIENT_PROTOCOL_VERSION: Int = 2

/** Client客户端应用版本。**发版时改这里**（CI 会核对它与 tag 一致）。 */
const val CLIENT_VERSION: String = "0.2.10"

/**
 * Client客户端→daemon 首条消息；pin 不符即断开。
 *
 * 带上协议版本与应用版本：Server服务端据此判断能不能跟这个 App 讲得通。
 * **缺省值不是摆设**——老版本 App 不带这些字段也能连上（按 0 处理），
 * 不会因为Server服务端升级就突然全体失联。
 */
@Serializable
@SerialName("hello")
data class Hello(
    val pin: String,
    val clientName: String,
    val protocol: Int = CLIENT_PROTOCOL_VERSION,
    val version: String = CLIENT_VERSION,
    /** 本机这个 App 安装的稳定标识；Server服务端用它把设备令牌绑到具体一台手机。 */
    val deviceId: String = "",
    /** 设备令牌：首次配对后Server服务端发下来的长随机串，重连带它就不用再输连接码。 */
    val token: String = "",
) : AirMessage

/** Server服务端→Client客户端：配对成功，这是你的设备令牌（存下来，重连用）。 */
@Serializable
@SerialName("paired")
data class Paired(
    val deviceId: String,
    val token: String,
) : AirMessage

/** Client客户端→daemon：撤销本机授权（手工断开时发）。下次连要用新的连接码。 */
@Serializable
@SerialName("revoke_device")
data class RevokeDevice(
    val deviceId: String,
) : AirMessage

/** Client客户端→daemon：向 tmux 会话输入一行。 */
@Serializable
@SerialName("prompt")
data class Prompt(val text: String) : AirMessage

/** daemon→Client客户端：终端全量画面（含 ANSI 转义），内容变化才推送。 */
@Serializable
@SerialName("output")
data class Output(val data: String) : AirMessage

/** Client客户端→daemon：请求一张屏幕截图。 */
@Serializable
@SerialName("screenshot_req")
data object ScreenshotReq : AirMessage

/** daemon→Client客户端：屏幕截图 PNG 的 Base64。 */
@Serializable
@SerialName("screenshot")
data class Screenshot(val dataBase64: String) : AirMessage

/** daemon→Client客户端：协议级错误。 */
@Serializable
@SerialName("error")
data class Error(val code: String, val message: String, val taskId: String? = null) : AirMessage

/** daemon→Client客户端：本机智能体的接入能力（认证通过后立即推送）。UI 据此适配（ADR-8）。 */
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
     * Server服务端**有没有图形界面**。
     *
     * 服务器（Linux 无桌面）上是 false —— 那种机器上截图/屏幕画面**拿不到**，
     * Client客户端要据此显示"当前Server服务端没有桌面"，而不是给一块空白或一直转圈。
     *
     * 没有这个字段的话，手机只能靠"请求超时"去猜 —— 而用户看到的是
     * **一个坏掉的功能**，不是**一个不存在的功能**，这两者该给的反馈完全不同。
     */
    val desktop: Boolean = true,
    /**
     * 有桌面，但**采到的帧是整幅同色**（典型：Server服务端跑在 Windows 的服务/SSH 会话里）。
     *
     * Client客户端据此把「屏幕」视图换成一句解释，而不是给用户一块纯黑。
     * 老Server服务端没有这个字段 → 默认 false（行为与从前一致）。
     */
    val screenBlank: Boolean = false,
    /**
     * ⭐ **采不到画面的【原因】** ✓✓（2026-10-01 加 ✓，**与 `screenBlank` 配套** ✓）。
     *
     * ## 为什么布尔不够 ✗✓
     *
     * 原来只有 [screenBlank] 一个布尔 ✓ ⇒ **界面上那句话只能靠猜** ✓ ——
     * 而它猜的是「多半跑在服务/SSH 会话里」✓。⚠️ **实测打脸** ✓（2026-10-01 ✓）：
     * 那台机器**根本没跑在 SSH 里** ✓，**是屏幕锁着** ✓ ⇒ **用户被带去查 SSH** ✗，
     * **而解锁就好了** ✓。⇒ **得把原因说准** ✓。
     *
     * ## 取值（**线上约定** ✓，两端都得认 ✓）
     *
     *   · `""`           —— 没这个问题（或还没探出来 ✓）
     *   · `"locked"`     —— **屏幕锁着** ✓ ⇒ **解锁就能看** ✓
     *   · `"no-session"` —— **没有图形会话** ✓（SSH / 服务里跑的 ✓）
     *   · `"unknown"`    —— **采到纯色但说不清** ✓ ⇒ **客户端【不许硬猜】✗**，
     *                      只说"看不到画面" ✓（**不知道就承认不知道** ✓）
     *
     * 老Server服务端没有这个字段 → 默认 `""` ✓（行为与从前一致 ✓）。
     */
    val screenBlankReason: String = "",
    /**
     * Server服务端有没有 tmux —— 也就是**有没有会话管理**。
     *
     * 没有时：连接、命令、审批都能用，但**终端是空白的**（没有会话可显示），
     * 「新建/切换会话」「打开一个智能体」会报 E004。
     *
     * Client客户端据此显示一句说明，而不是给一块空白 ——
     * 用户看到空白会以为"还没加载出来"然后一直等 ✗
     */
    val tmux: Boolean = true,


    /** Server服务端应用版本；**仅在设置页展示**，没有拿它去比对新版本。 */
    val version: String = "",
    /** Server服务端讲的协议版本。 */
    val protocol: Int = 0,
    /**
     * Server服务端要求Client客户端**至少**达到的协议版本。
     * 本 App 的 [CLIENT_PROTOCOL_VERSION] 低于它 → 必须提示升级 App。
     */
    val minClient: Int = 0,
    /**
     * Server服务端支持的能力位（2026-10-29 加 ✓）。老Server服务端不带 ⇒ 空 = 什么都不敢假设 ✓。
     * 用 `hasCap("screen")` 判断，别比版本号 ✗。
     */
    val caps: List<String> = emptyList(),
) : AirMessage

/** daemon→Client客户端：等待人工决定的批准请求，daemon 侧阻塞中。[detail] 不截断。 */
@Serializable
data class ApprovalOptionInfo(
    val id: String,
    val name: String,
    /** ACP `PermissionOptionKind`：allow_once / allow_always / reject_once / reject_always / 私有 kind。 */
    val kind: String = "",
)

@Serializable
@SerialName("approval_request")
data class ApprovalRequest(
    val id: String,
    val tool: String,
    val detail: String,
    val deadlineMs: Long,
    /** 对应 ACP 的 toolCallId；旧版/Claude hook 可为空。 */
    val toolCallId: String = "",
    /** ACP 的真实选项；为空时界面回退到“拒绝/批准”两键。 */
    val options: List<ApprovalOptionInfo> = emptyList(),
    /**
     * 这一批选项里**只有"以后都允许 / 以后都拒绝"**（没有"仅此一次"）。
     *
     * 为什么要报给界面：手机的批准按钮只有"允许 / 拒绝"两个，用户以为
     * 这是一次性决定，而实际后果是**永久的**。界面必须在卡片上写明
     * ——盲批等于安全漏洞（见 `ApprovalRequest` 的 `detail` 注释）。
     */
    val alwaysOnly: Boolean = false,
    val taskId: String? = null,
) : AirMessage

/** Client客户端→daemon：对某个批准请求的决定。 */
@Serializable
@SerialName("approval_decision")
data class ApprovalDecision(
    val id: String,
    val allow: Boolean,
    /** ACP 的原始 optionId；为空时按 allow 走旧映射（Claude/旧客户端）。 */
    val optionId: String? = null,
) : AirMessage

/** daemon→Client客户端：会话清单（**快照帧**，整体覆盖，不靠回放）。 */
@Serializable
@SerialName("sessions")
data class Sessions(val items: List<SessionInfo>) : AirMessage

/** 一个会话（一个智能体）。 */
@Serializable
data class SessionInfo(
    /** 会话名（tmux 会话名）。切会话用它，不用 index。 */
    val name: String,
    /** 这个会话里跑的命令；不知道就空串。 */
    val command: String = "",
    /** 是不是当前挂接的那个。 */
    val active: Boolean = false,
    /** 窗口数——会话内部还有几个智能体。 */
    val windows: Int = 1,
    /** 还活着吗。false 的是**历史条目**：档案里有、tmux 里已经没了，可重开。 */
    val running: Boolean = true,
    /** 能不能按档案重开（只有记过「跑什么、在哪个目录」的才能）。 */
    val reopenable: Boolean = false,
    /** 兼容字段：老版本Client客户端按 index 切。 */
    val index: Int = -1,
)

/** Client客户端→daemon：切换到某个会话（一机多智能体的切换）。 */
@Serializable
@SerialName("switch_session")
data class SwitchSession(
    /** 老Client客户端按序号切；新Client客户端按名字切。两个都给也能用，name 优先。 */
    val index: Int = -1,
    val name: String = "",
) : AirMessage

/** Client客户端→daemon：**新建**一个会话。[name] 留空则由 tmux 自己编号。 */
@Serializable
@SerialName("new_session")
data class NewSession(
    val name: String = "",
) : AirMessage

/**
 * Client客户端→daemon：按**档案**重开一个已经不在的会话。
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

/** Client客户端→daemon：忘掉一条会话档案。 */
@Serializable
@SerialName("forget_session")
data class ForgetSession(
    val name: String,
) : AirMessage

/** daemon→Client客户端：本机可用的智能体清单（快照帧）。「打开」的前提是先看见有哪些。 */
/**
 * Client客户端→daemon：**模糊找文件**（手机上的 `@` 补全）。
 *
 * 为什么值得做：让 AI 干活时，"指哪个文件"是最常说不清的一件事 ——
 * 在手机上把路径打全几乎不可能 ✗。而**Server服务端本来就有一份全量的文件索引**
 * （codex 的 `fuzzyFileSearch` 就是拿它搜），我们只要接线。
 */
/**
 * Client客户端→daemon：**读一个文本文件**（手机上的"看文件"）。
 *
 * ## 为什么先做"读"
 *
 * Phase D 的「远程文件管理」里，最常用的一步是"**把那台机器上那个文件打开看看**"
 * （日志、配置、报错、AI 刚写的代码）。而"下载到手机 / 在线编辑"要碰手机的文件系统
 * 与分享面板，是**另一半**的事 —— 先做读，是因为它**不需要任何平台代码**就能真的有用。
 *
 * ## 安全边界（都在Server服务端那一侧定）
 *
 * - 只读**普通文件**（不是目录、不是设备）；
 * - 有**大小上限**，超了就截断并**如实说截断了**（不能让用户以为看到的是全文 ✗）；
 * - 检测到二进制内容就**明确回绝**（把二进制当文本渲染出来是纯粹的噪音 ✗）。
 */
/**
 * Client客户端→daemon：**把那个文件发到手机上**（下载）。
 *
 * 与 [FileRead] 的分工：`file_read` 只给**文本**、上限很小（64KB，看日志足够）；
 * 下载是**任意文件**、上限大得多 —— 因为它要传的是"整份东西"（图片、压缩包、日志全文），
 * 而手机上唯一能真的用起来的形态就是**存成手机上的一个文件**。
 */

@Serializable
@SerialName("agents")
data class Agents(val available: List<AgentOption>, val current: String) : AirMessage

/** 一个可选的智能体。 */
@Serializable
data class AgentOption(
    val command: String,
    val label: String,
    /**
     * 这个 CLI 有没有**已验证**的结构化接入（ACP）。
     *
     * `true` → 手机开**转录视图**（像终端一样滚动 + 多媒体输入框）；
     * `false` → 开**终端视图**（CLI 原样的 TUI）。
     *
     * 由 daemon 判定，因为"验证过没有"是Server服务端的事实 ——
     * 手机不该自己猜某个 CLI 支不支持 ACP。
     */
    val acp: Boolean = false,
    /** agent 自报的图片输入能力（决定输入框里图片按钮是否可用）。 */
    val promptImage: Boolean = false,
    /** agent 自报的音频输入能力。 */
    val promptAudio: Boolean = false,
)

/**
 * Client客户端→daemon：**打开**一个智能体——新建一个会话跑这个 CLI，**不动现有的**。
 *
 * 区别于旧版「切换」：那个是终止当前的再换一个（一次只能一个），
 * 打开是再开一个（可以同时多个）——这才是「一机多智能体」。
 */
@Serializable
@SerialName("open_agent")
data class OpenAgent(
    val command: String,
    /**
     * `true` = **就算这个 CLI 支持结构化，也照样开终端**。
     *
     * 有些人就是想看 CLI 自己的 TUI（它有我们没做的交互）。
     * 默认走能力最强的那个，但**别替用户决定**。
     */
    val forceTerminal: Boolean = false,
) : AirMessage

/** daemon→Client客户端：智能体（AI CLI）的运行状态变化；running 由 true 变 false 即「跑完/退出」。 */
@Serializable
@SerialName("agent_state")
data class AgentState(
    val running: Boolean,
    val command: String,
    val atMs: Long,
) : AirMessage

@Serializable
@SerialName("ping")
data class Ping(val ts: Long) : AirMessage

@Serializable
@SerialName("pong")
data class Pong(
    val ts: Long,
    /** Server服务端从手机收了多少字节。口径是 WebSocket 帧载荷，不含 TLS/HTTP 头。 */
    val upBytes: Long = 0,
    /** Server服务端发给手机多少字节（终端输出、状态推送、屏幕帧）。 */
    val downBytes: Long = 0,
    /** downBytes 里屏幕帧占的部分 —— 通常是大头。 */
    val screenBytes: Long = 0,
    /**
     * 屏幕流**现在实际跑几帧/秒**（自适应之后的值 ✓；没在看屏幕时是 0）。
     *
     * 自适应是**Server服务端自己**做的决定 ✓ —— 不做声的话，用户只会觉得"画面怎么变卡了" ✗，
     * 而不知道是**我们主动降的、因为链路慢** ✓。这类"我们做了什么"必须让用户看得见 ✓。
     */
    val screenFps: Int = 0,
    /** 屏幕流现在用的画质档（`low` / `normal` / `high`；没在看屏幕时是空串）。 */
    val screenQuality: String = "",
    /** 发一帧大约花多少毫秒（驱动自适应的那个数 ✓）。 */
    val screenSendMs: Int = 0,
) : AirMessage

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
 * Client客户端→daemon：**这台机器上有哪些 shell 终端**。
 *
 * 给 App 的配置表单用——表单第一个字段就是它（多选）。
 * 判据是"配置文件存在"，不是"可执行文件在 PATH 里"（见 ShellConfig.detectShells）。
 */
@Serializable
@SerialName("list_terminals")
object ListTerminals : AirMessage

/** daemon→Client客户端：可用的终端列表。 */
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

/** Client客户端→daemon：列出已配置好的 AI 档案。 */
@Serializable
@SerialName("list_ai_profiles")
object ListAiProfiles : AirMessage

// ── AHP：任务视图（2026-10-29 加 ✓，设计见 docs/three-views-and-task-model.md §3）──────────
//
// ⚠️ 这一组是**任务层**（AHP ✓），不是 agent 那一层（ACP ✓）：
//   · Host 才会聚合"有多台/多运行时"的信息 ✓；
//   · 客户端**不认识**任何具体 CLI ✗，只认 runtimeId ✓。

/** daemon→Client客户端：运行时目录 ✓（`health` 失败时 `reason` 必有 ✓）。 */
@Serializable
@SerialName("host_runtimes_refresh")
object HostRuntimesRefresh : AirMessage

@Serializable
@SerialName("host_runtimes")
data class HostRuntimes(
    val items: List<RuntimeDto> = emptyList(),
) : AirMessage

@Serializable
data class RuntimeDto(
    val id: String,
    val name: String,
    /** `acp` / `pty`（老客户端不认识就按 pty 处理 ✓） */
    val protocol: String = "pty",
    /** `ok` / `failed` / `unknown` */
    val health: String = "unknown",
    val reason: String? = null,
    val version: String? = null,
)

/** daemon→Client客户端：任务列表 ✓（多端同步的"快照"那一半 ✓）。 */
@Serializable
@SerialName("host_tasks")
data class HostTasks(
    val items: List<TaskDto> = emptyList(),
) : AirMessage

@Serializable
data class TaskDto(
    val id: String,
    val title: String,
    val host: String = "",
    val runtimeId: String = "",
    val model: String? = null,
    /** `idle` / `running` / `waiting_approval` / `done` / `failed` / `cancelled` */
    val state: String = "idle",
    val attempts: Int = 0,
    /** 能不能换运行时（UI 用 ✓，等于"这一轮结束了" ✓） */
    val canSwitchRuntime: Boolean = true,
    val evidence: List<String> = emptyList(),
    val pendingApprovalRequestId: String? = null,
) : AirMessage

/** Client客户端→daemon：建任务 ✓。 */
@Serializable
@SerialName("task_new")
data class TaskNew(
    val title: String,
    val host: String = "",
    val runtimeId: String,
    val model: String? = null,
) : AirMessage

/** Client客户端→daemon：订阅/刷新某个任务 ✓（之后走 ACP 的流 ✓）。 */
@Serializable
@SerialName("task_attach")
data class TaskAttach(val taskId: String) : AirMessage

/** Client客户端→daemon：给任务发一轮 prompt。 */
@Serializable
@SerialName("task_prompt")
data class TaskPrompt(
    val taskId: String,
    val text: String,
    val images: List<AcpImage> = emptyList(),
) : AirMessage

/** Client客户端→daemon：停止任务当前这一轮。 */
@Serializable
@SerialName("task_cancel")
data class TaskCancel(val taskId: String) : AirMessage

/** Client客户端→daemon：审批 ✓（**多端只生效一次** ✓，见 TaskRegistry.approve ✓）。 */
@Serializable
@SerialName("task_approve")
data class TaskApprove(
    val taskId: String,
    val requestId: String,
    val allow: Boolean,
    val optionId: String? = null,
) : AirMessage
