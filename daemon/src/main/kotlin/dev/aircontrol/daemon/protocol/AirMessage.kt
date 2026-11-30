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
 * 协议版本只在「老版本 Client客户端会解析失败」时才动。混用会让兼容判断要么过松、要么过严。
 */
const val PROTOCOL_VERSION: Int = 2

/**
 * Server服务端能接受的**最老**Client客户端协议版本。
 *
 * 为什么要有这个：两边独立升级，现场必然出现版本错配。低于这条线就别硬撑——
 * 与其让用户对着一个行为诡异的 App 猜半天，不如连上就明说「你该升级 App 了」。
 */
// 兼容窗口：**永远只落后一档**（= PROTOCOL_VERSION - 1）。
// 两端审核不同步（App Store 慢），新 Server服务端一定先于新 Client客户端出现；
// 若写成 = PROTOCOL_VERSION（旧值），协议一升到 3 就把所有 0.2.9/0.2.10 用户当场全拒。
// ⚠️ 不要手写数字：`ProtocolCompatTest` 钉着这条不变量。
const val MIN_SUPPORTED_CLIENT_PROTOCOL: Int = PROTOCOL_VERSION - 1

/**
 * Server服务端当前支持的能力位 ✓（`Ready.caps` 就发这个 ✓）。
 *
 * ⚠️ **只增不减** ✗✓：删掉一个位等于悄悄收回能力 ✓，老 Client客户端会继续按旧行为发 ✓。
 * ⚠️ 加位**必须先真的实现** ✗：声明了却做不到，客户端会走一条不存在的路 ✓。
 */
val SERVED_CAPS: List<String> = listOf("screen", "term", "files", "acp", "approval")

/**
 * Server服务端应用版本。**发版时改这里。**
 *
 * CI 会核对它与 git tag 一致，不一致直接让发布失败——防止出现
 * 「tag 是 0.2.0、程序里却报 0.1.0」这种查起来最烦的漂移。
 */
const val DAEMON_VERSION: String = "0.2.10"

/**
 * Client客户端→daemon 首条消息；pin 不符即断开。
 *
 * 两个版本字段都给了默认值，让老版本 Client客户端不带它们时**不会解析失败**（按 0 处理）。
 *
 * ⚠️ 但**默认值只保证「不炸」，不保证「放行」**——能不能连由
 * [MIN_SUPPORTED_CLIENT_PROTOCOL] 决定。把默认值当成兼容承诺是很容易犯的错：
 * 以为「反正有默认值，老版本 Client客户端没事」，实际上 `minClient > 0` 时它们照样被拒。
 */
@Serializable
@SerialName("hello")
data class Hello(
    val pin: String,
    val clientName: String,
    /** Client客户端讲的协议版本；老版本 Client客户端不带，按 0 处理。 */
    val protocol: Int = 0,
    /** Client客户端应用版本，仅用于展示与提示。 */
    val version: String = "",
    /**
     * 本机**这个 App 安装**的稳定标识（首装时随机生成一次，存本地）。
     *
     * Server服务端用它把「设备令牌」绑到具体一台手机上——令牌不能跨设备用。
     * 老版本 Client客户端不带，按空串处理（那就是纯 PIN 认证）。
     */
    val deviceId: String = "",
    /**
     * 设备令牌：**首次用连接码配对成功后**Server服务端发下来的长随机串。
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
 * Server服务端→Client客户端：**配对成功，这是你的设备令牌**。
 *
 * Client客户端存下来，下次重连直接带 [Hello.token]，不用再输连接码。
 * 「手工断开」时Client客户端应当**丢掉它**（等于撤销授权），下次要新的连接码。
 */
@Serializable
@SerialName("paired")
data class Paired(
    val deviceId: String,
    val token: String,
) : AirMessage

/**
 * Client客户端→daemon：**撤销本机的授权**（手工断开时发）。
 *
 * 语义是"我主动不要这个长期通行证了"——Server服务端删掉这台设备的令牌，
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

/** Client客户端→daemon：向 tmux 会话输入一行。 */
@Serializable
@SerialName("prompt")
data class Prompt(
    val text: String,
) : AirMessage

/** daemon→Client客户端：终端全量画面（含 ANSI 转义），内容变化才推送。 */
@Serializable
@SerialName("output")
data class Output(
    val data: String,
) : AirMessage

/** Client客户端→daemon：请求一张屏幕截图，daemon 以 Screenshot 帧回应。 */
@Serializable
@SerialName("screenshot_req")
data object ScreenshotReq : AirMessage

/** daemon→Client客户端：屏幕截图 PNG 的 Base64。 */
@Serializable
@SerialName("screenshot")
data class Screenshot(
    val dataBase64: String,
) : AirMessage

/** daemon→Client客户端：协议级错误。 */
@Serializable
@SerialName("error")
data class Error(
    val code: String,
    val message: String,
    val taskId: String? = null,
) : AirMessage

/**
 * daemon→Client客户端：本机智能体的接入能力（认证通过后立即推送）。
 *
 * Client客户端**按能力适配 UI**，而不是整体退回终端（ADR-8）：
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


    /**
     * Server服务端应用版本。
     *
     * ⚠️ **只是报给Client客户端显示**（设置页「关于」里能看到），
     * **没有任何自动更新或「有新版本」提示**——daemon 不连任何外部服务。
     * 别把「报了版本号」当成「会检查更新」。
     */
    val version: String = DAEMON_VERSION,
    /** Server服务端讲的协议版本。 */
    val protocol: Int = PROTOCOL_VERSION,
    /**
     * 本Server服务端支持的能力位（**只增不减** ✓，2026-10-29 加 ✓）。
     *
     * 为什么用能力位而不是版本号比较：新功能不必等协议 +1；
     * 老 Client客户端不认识某些位就**忽略** ✓，发送方**先看对方声明再发** ✓。
     */
    val caps: List<String> = SERVED_CAPS,
    /**
     * Server服务端要求Client客户端**至少**达到的协议版本。
     * Client客户端的协议版本低于它 → 明确提示升级 App，而不是带着错配硬跑。
     */
    val minClient: Int = MIN_SUPPORTED_CLIENT_PROTOCOL,
) : AirMessage

/**
 * daemon→Client客户端：**"我在等你点同意"** ✓✓（2026-09-30 加 ✓，用户第 1 条的正解 ✓）。
 *
 * ## 为什么要有它 ✗✓
 *
 * 手机侧那个"转圈"是**真的** ✓ —— `PermApproval.permNeedsApproval` 写着
 * `isOneTime || approvedCode != currentCode` ✓（**一次性码每次都问** ✓、
 * **永久码的第一次也问** ✓，是用户 2026-09-29 定的策略 ✓）。
 * 而**协议里原来没有这个状态** ✗ ⇒ 手机**无从得知** ✓，只能一直显示"连接中…" ✓ ——
 * 用户看到的就是"卡住了"，而他其实**该去电脑上点同意** ✓（原话：
 * 「正常应该是连接转圈并提示请去Server服务端点弹窗的同意」✓）。
 *
 * ⚠️ **必须在阻塞等待【之前】发** ✗✓（见 `Main.kt` 里 `gate.requestApproval` 的调用点 ✓）——
 * 发晚了就等于没说 ✓。
 * ⚠️ **用当前会话直接发** ✓，不能用 `pushToClient` ✗ ——
 * 这一刻**配对还没完成** ✓，Client客户端**还没进 `clients`** ✓，广播根本发不到它 ✓。
 */
@Serializable
@SerialName("awaiting_approval")
data class AwaitingApproval(
    /** 人话：去哪点、点什么 ✓。 */
    val hint: String,
    /** 超过这个时刻还没人点 ⇒ 自动拒绝（毫秒时间戳 ✓）。 */
    val deadlineMs: Long,
) : AirMessage

/**
 * daemon→Client客户端：一个等待人工决定的批准请求，daemon 侧**阻塞**中。
 * [detail] 必须是完整的命令/改动文本，不截断——盲批等于安全漏洞。
 */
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


/**
 * daemon→Client客户端：本机**可用的智能体**清单（快照帧）。
 *
 * 「切换智能体」的前提——先让用户看见这台机器上装了哪些 AI CLI。
 * 探测方式是查可执行文件，不改动任何配置。
 */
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
data class Agents(
    val available: List<AgentOption>,
    val current: String,
) : AirMessage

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
 * Client客户端→daemon：**打开**一个智能体——新建一个会话（tmux 窗口）跑这个 CLI。
 *
 * 与旧版「切换智能体」（`switch_agent`）的区别，是语义上的：
 * - **切换智能体**：终止当前的，在**同一个会话里**换成另一个 → 一次只能有一个智能体；
 * - **打开**：**再开一个**，互不影响 → 可以同时跑多个，这才是「一机多智能体」的本意。
 *
 * 名字改成「打开」是因为前者要解释才知道指什么，后者是人话。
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

/**
 * daemon→Client客户端：智能体（AI CLI）的运行状态变化。
 *
 * 信号源是 tmux pane 的进程观测（ADR-6）：pane 里跑的是 shell 就没有智能体，
 * 跑别的就有。[running] 由 true 变 false 即「跑完或异常退出」——
 * 管道只报告事实，不判断成功失败（那是智能体的事）。
 */
@Serializable
@SerialName("agent_state")
data class AgentState(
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
    /**
     * Server服务端**从手机**收了多少字节（按键、控制指令…）。
     *
     * 搭心跳的车带回来：心跳本来就有，不用为统计再加一个定时器。
     * 口径是 **WebSocket 帧的载荷**，不含 TLS/HTTP 头 ——
     * 所以是"搬了多少内容"，不是"网卡上跑了多少"。
     */
    val upBytes: Long = 0,
    /** Server服务端**发给手机**多少字节（终端输出、状态推送、**屏幕帧**）。 */
    val downBytes: Long = 0,
    /** 上面 [downBytes] 里**屏幕帧**占的部分 —— 通常是大头，单独列出来才解释得清"流量为什么这么大"。 */
    val screenBytes: Long = 0,
    /**
     * 屏幕流**现在实际跑几帧/秒**（自适应之后的值 ✓；没在看屏幕时是 0）。
     *
     * 为什么要把这个数发给手机：自适应是**Server服务端自己**做的决定 ✓ ——
     * 不做声的话，用户只会觉得"画面怎么变卡了" ✗，而不知道**是我们主动降的、
     * 因为链路慢** ✓（甚至可能以为是 App 坏了 ✗）。
     * 这类"我们做了什么"必须让用户看得见 ✓。
     */
    val screenFps: Int = 0,
    /** 屏幕流现在用的画质档（`low` / `normal` / `high`；没在看屏幕时是空串）。 */
    val screenQuality: String = "",
    /** 发一帧大约花多少毫秒（驱动自适应的那个数 ✓）—— 用户问"为什么降"时，这就是答案。 */
    val screenSendMs: Int = 0,
) : AirMessage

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
