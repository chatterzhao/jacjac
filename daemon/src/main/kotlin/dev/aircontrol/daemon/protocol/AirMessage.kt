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
const val MIN_SUPPORTED_CLIENT_PROTOCOL: Int = 2

/**
 * Server服务端应用版本。**发版时改这里。**
 *
 * CI 会核对它与 git tag 一致，不一致直接让发布失败——防止出现
 * 「tag 是 0.2.0、程序里却报 0.1.0」这种查起来最烦的漂移。
 */
const val DAEMON_VERSION: String = "0.2.7"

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
@SerialName("approval_request")
data class ApprovalRequest(
    val id: String,
    val tool: String,
    val detail: String,
    val deadlineMs: Long,
    /**
     * 这一批选项里**只有"以后都允许 / 以后都拒绝"**（没有"仅此一次"）。
     *
     * 为什么要报给界面：手机的批准按钮只有"允许 / 拒绝"两个，用户以为
     * 这是一次性决定，而实际后果是**永久的**。界面必须在卡片上写明
     * ——盲批等于安全漏洞（见 `ApprovalRequest` 的 `detail` 注释）。
     */
    val alwaysOnly: Boolean = false,
) : AirMessage

/** Client客户端→daemon：对某个批准请求的决定。 */
@Serializable
@SerialName("approval_decision")
data class ApprovalDecision(
    val id: String,
    val allow: Boolean,
) : AirMessage

/**
 * daemon→Client客户端：会话清单（**快照帧**）。
 *
 * 按 protocol.md 第 2 节，快照帧整体覆盖本地状态、**不进事件日志**——
 * 所以它每次都是全量，Client客户端重连后拿到最新的即可，不靠回放。
 *
 * 对用户的说法是「会话」（= 一个在跑的智能体），不是 tmux 窗口。
 */
@Serializable
@SerialName("sessions")
data class Sessions(
    val items: List<SessionInfo>,
) : AirMessage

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
    /** 兼容字段：老版本Client客户端按 index 切。新Client客户端用 name。 */
    val index: Int = -1,
)

/** Client客户端→daemon：切换到某个会话（一机多智能体的切换）。 */
@Serializable
@SerialName("switch_session")
data class SwitchSession(
    /** 老版本 Client客户端按序号切；新Client客户端按名字切。两个都给也能用，name 优先。 */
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
 * 与 [NewSession] 的区别：这个会带着档案里记的「跑什么命令、在哪个目录」，
 * 并给 CLI 加上它自己的「接着上次」参数（见 SessionRegistry.RESUME_ARGS）。
 * 所以它恢复的不只是一个空 tmux，而是**上次那件事的现场**。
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
/**
 * Client客户端→daemon：**把内容写回一个已有的文本文件**（手机上的"改一下"）。
 *
 * ## 为什么先不让人"新建文件"
 *
 * 写盘是**没有撤销键**的操作 ✗。第一版刻意保守：
 * **只改已经存在的普通文本文件** —— 新建、覆盖目录、写二进制一律拒绝。
 * "新建一个文件"将来可以加，但那要先有"在哪个目录、叫什么名字、要不要覆盖"的一套确认，
 * 不该顺手塞进这个入口。
 *
 * ## Server服务端必须做两件事（都在 daemon 侧，不靠界面自觉）
 *
 * 1. **先备份**：原文写到同目录的 `<名字>.aircontrol-bak` —— 用户改错了能自己找回来 ✓；
 * 2. **原子替换**：先写临时文件再 rename —— 中途崩了也不会留下**半个文件** ✗
 *   （那比"没改成"糟得多：文件还在，只是内容一半新一半旧）。
 */
@Serializable
@SerialName("file_write")
data class FileWrite(val path: String, val text: String) : AirMessage

/**
 * daemon→Client客户端：写回的结果。
 *
 * [backupPath] 是要**显示给用户看**的："改错了去哪找"是这一步唯一需要他知道的事。
 */
@Serializable
@SerialName("file_write_result")
data class FileWriteResult(
    val path: String,
    val bytesWritten: Long,
    /** 备份文件的路径（Server服务端一定会留一份 ✓）。 */
    val backupPath: String = "",
) : AirMessage

@Serializable
@SerialName("file_download")
data class FileDownload(
    val path: String,
    /**
     * 从**第几块**开始发（默认 0 = 从头 ✓）。
     *
     * 为什么要有它：大文件传到一半断了（网抖、切后台、进程被杀 ✓），
     * 原来只能**从头再来** ✗ —— 而Server服务端本来就是**按固定偏移读块**的 ✓
     *（`FileReader.readChunk(file, index)` ✓），所以"接着传"只差**告诉它从哪开始** ✓。
     *
     * 带默认值 ✓ → 老版本 Client客户端发的报文照样能解 ✓（协议两侧都不用改就能兼容 ✓）。
     */
    val fromChunk: Int = 0,
) : AirMessage

/**
 * daemon→Client客户端：文件的一块。
 *
 * 分块是必须的：一条 WS 帧塞几 MB 会造成**长帧阻塞**（同一连接上的心跳、审批、
 * 屏幕帧全排队等它）✗。所以按固定大小切片、顺序发，最后一块 [eof] 为 true。
 *
 * [totalBytes] 每块都带 —— 手机据此显示进度，而不是"转圈到天荒地老"。
 */
@Serializable
@SerialName("file_chunk")
data class FileChunk(
    val path: String,
    val index: Int,
    val totalBytes: Long,
    val dataBase64: String,
    val eof: Boolean = false,
) : AirMessage

@Serializable
@SerialName("file_read")
data class FileRead(val path: String) : AirMessage

/**
 * daemon→Client客户端：文件内容（**文本**）。
 *
 * [text] 为空是合法的（空文件）；**读不成不发这个**，发 `Error` ——
 * "空文件"和"读不到"混起来，用户会以为那文件是空的 ✗。
 */
@Serializable
@SerialName("file_content")
data class FileContent(
    val path: String,
    val text: String = "",
    /** 文件真实大小（字节）。截断时界面靠它告诉用户"还有多少没显示"。 */
    val sizeBytes: Long = 0,
    /** 非空 = 因为太大被截断了，这里写清楚截到多少。 */
    val truncatedNote: String? = null,
) : AirMessage

@Serializable
@SerialName("file_search")
data class FileSearch(val query: String) : AirMessage

/**
 * daemon→Client客户端：搜索结果。
 *
 * [paths] 与 [names] **一一对应**：`paths` 是能直接插进输入框的（**已拼好 root**，
 * 因为协议给的是相对 root 的路径），`names` 是列表上显示的短名。
 *
 * 搜不成（比如当前会话不支持）**不发这个**，而是发 `Error` ——
 * "没有结果"和"不支持"是两件事，混在一起用户会以为"这台机器上没有这个文件" ✗。
 */
@Serializable
@SerialName("file_search_result")
data class FileSearchResult(
    val query: String,
    val paths: List<String> = emptyList(),
    val names: List<String> = emptyList(),
) : AirMessage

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

/**
 * Client客户端→daemon：**把结构化会话的现状再给我一份**。
 *
 * ## 为什么需要它
 *
 * 结构化会话的状态（转录、用量、命令表）**全在 daemon 的内存里** ✓，
 * 而推送是**纯推**的 ✗ —— 打开会话时推一次 ✓，之后靠增量 ✓。
 * ⇒ **Client客户端重连后，没人给它推** ✗ ⇒ 转录是空的 ✓（离线/切后台/重开 app 都会踩到 ✓）。
 *
 * ## 它做两件事（都在 daemon 那侧 ✓）
 *
 * 1. **有会话** ⇒ 回 [AcpState] ＋ [AcpHistory] ✓（都是已有消息，不新增回包 ✓）
 * 2. **没会话** ⇒ 回一个**空 [AcpState]** ✓ —— 让界面知道"这边没了" ✓，
 *    而不是**干等**（干等和"正在恢复"长得一模一样 ✗✓）
 *
 * ## 它【不做】什么
 *
 * **不重建会话** ✗ —— 那需要 `sessionId` 落盘，是另一件事 ✓（见 `docs/testing.md` §108 ✓）。
 * 这里只解决"daemon 还活着、Client客户端断了又回来"这个最常见的情况 ✓。
 */
@Serializable
@SerialName("acp_sync")
object AcpSync : AirMessage

/** daemon→Client客户端：AI 档案列表。 */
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


// ─────────────────────────────────────────────────────────────────────────────
// 结构化（ACP）会话
//
// 这一组对应「转录视图」：上面那块像终端一样滚动的区域，下面是多媒体输入框。
// 与终端视图的分工是**能力级**的，不是产品级：同一个 CLI，能结构化就用结构化，
// 不能就回落到终端，**能力都不减**（docs/integration-strategy.md §3）。
// ─────────────────────────────────────────────────────────────────────────────

/** Client客户端→daemon：在结构化会话里跑一轮。 */
@Serializable
@SerialName("acp_prompt")
data class AcpPrompt(
    val text: String,
    /**
     * 随这条消息一起发出去的图片。
     *
     * 图片**在手机侧就已经缩过**（见 `ImageBridge`）：相册原图动辄 3–8MB，
     * base64 之后更长，而 daemon 的入站帧上限是 16MB ——
     * 不缩的话一条消息就可能把上限顶穿。
     *
     * agent 不支持图片时界面**不会给这个入口**（`AcpState.promptImage` 为 false），
     * 但那只是界面层；daemon 侧还有一道校验（见 handleAcpPrompt）。
     */
    val images: List<AcpImage> = emptyList(),
) : AirMessage

/** 一条随 prompt 发出去的图片。 */
@Serializable
data class AcpImage(
    /** 原始字节的 base64（不含 data URI 前缀）。 */
    val dataBase64: String,
    /** 如 `image/jpeg`。ACP 的 image ContentBlock 要它。 */
    val mimeType: String,
)

/**
 * Client客户端→daemon：停下**当前这一轮**。
 *
 * ACP 的一个会话同时只有一轮（`session/cancel` 的语义就是"取消**那个**
 * 正在跑的轮次"），所以不需要带 id。
 */
@Serializable
@SerialName("acp_cancel")
object AcpCancel : AirMessage

/**
 * Client客户端→daemon：走 agent 自己的登录流程。
 *
 * `terminal` 型的登录方式**不走这里** —— 规范要求Client客户端另起一个交互式进程
 * （我们这边就是开一个终端窗口），所以那种会由界面引导到终端视图。
 */
@Serializable
@SerialName("acp_auth")
data class AcpAuth(
    val methodId: String,
) : AirMessage

/**
 * daemon→Client客户端：结构化会话的**会话级状态**。
 *
 * ⚠️ 它承载的不是"某一条消息"，而是"这个会话现在是什么样"：
 * 成本条、上下文占用、命令面板、能力按钮都靠它。
 * 手机重连后**先拿到它**才能正确渲染，所以它在打开/重连/状态变化时都发。
 */
@Serializable
@SerialName("acp_state")
data class AcpState(
    val agent: String,
    val label: String,
    val sessionId: String? = null,
    /** agent 自报能力的摘要（一句话，给用户看）。 */
    val agentSummary: String? = null,
    val promptImage: Boolean = false,
    val promptAudio: Boolean = false,
    /** 上下文里已用的 token。**拿不到就是 null**，不显示 0。 */
    val usedTokens: Long? = null,
    val contextSize: Long? = null,
    /** 累计成本。拿不到就是 null —— **显示 0 等于撒谎**。 */
    val costAmount: Double? = null,
    val costCurrency: String? = null,
    val commands: List<AcpCommandInfo> = emptyList(),
    /**
     * agent 的**当前**计划（整份快照）。
     *
     * 它是**会话级状态**不是转录内容：agent 每次推的是全量，而且计划要一直看得见
     *（正在做第几步）—— 塞进滚动流里只会看到一串过期计划。
     */
    val plan: List<AcpPlanEntryInfo> = emptyList(),
    /** 正在跑一轮。界面据此把输入框变成"取消"。 */
    val busy: Boolean = false,
    /**
     * 非空 = 卡在登录上。带上 agent 自己报的登录方式，
     * 界面才能给出一条可走的路（而不是让用户对着一个失败的会话发呆）。
     */
    val authMethods: List<AcpAuthMethodInfo> = emptyList(),
) : AirMessage

/**
 * daemon→Client客户端：**一条**转录事件（增量，边来边推）。
 *
 * 这就是"像终端一样滚动渲染"的来源：不是等一轮跑完才给结果，
 * 而是每来一块就推一块。
 */
@Serializable
@SerialName("acp_event")
data class AcpEvent(
    /** 官方 v1 的 11 个 `session/update` 变体之一。 */
    val kind: String,
    val text: String? = null,
    /**
     * 工具卡片的身份。同一张卡片的后续更新靠它配对 ——
     * Client客户端要**就地更新**，不能追加成第二张卡。
     */
    val toolCallId: String? = null,
    /** 官方 `ToolCallStatus`：pending / in_progress / completed / failed。 */
    val status: String? = null,
    val atMs: Long,
) : AirMessage

/**
 * daemon→Client客户端：转录**快照**，只在打开会话或手机重连时发一次。
 *
 * 之后靠 [AcpEvent] 增量。分开两个消息是因为状态帧会被频繁重发
 * （每来一条事件都要更新成本条），把整段转录塞进去就浪费了。
 */
@Serializable
@SerialName("acp_history")
data class AcpHistory(
    val agent: String,
    val events: List<AcpEvent>,
) : AirMessage

/** 计划里的一步。`status`：pending / in_progress / completed。 */
@Serializable
data class AcpPlanEntryInfo(
    val content: String,
    /** high / medium / low —— 目前只用来排序显示，不额外强调。 */
    val priority: String = "",
    val status: String = "",
)

/** agent 报的一个斜杠命令（`available_commands_update`）。 */
@Serializable
data class AcpCommandInfo(
    val name: String,
    val description: String = "",
)

/** agent 报的一种登录方式。 */
@Serializable
data class AcpAuthMethodInfo(
    val id: String,
    val name: String,
    /**
     * `true` = `terminal` 类型：**必须另起一个交互式进程**跑登录 TUI
     * （我们这边就是开一个终端窗口）。规范**禁止**把它传给 `authenticate`。
     */
    val terminal: Boolean = false,
)

/**
 * daemon→Client客户端：**一轮跑完了**。
 *
 * ⚠️ [stopReason] 是**Client客户端说的**，不是我们判断的 ——
 * `refusal` / `max_tokens` / `cancelled` / `end_turn` 是不同的事，
 * 界面上该给的反馈也不同（"它拒绝了"和"它说完了"完全不是一回事）。
 * 管道只转述，不替它下结论。
 */
@Serializable
@SerialName("acp_turn_done")
data class AcpTurnDone(
    val stopReason: String,
) : AirMessage

// ── 上传（手机 → 这台机器）──────────────────────────────────────────────────
//
// 为什么要有它：下载（这台机器 → 手机）早就通了 ✓ 且验到**逐字节相同** ✓，
// 而反过来一直缺 ✗ —— 手机想把一张照片/一个日志丢到电脑上，没有任何办法 ✗。
// "手机当操作端"这件事里，**两个方向都该通** ✓。
//
// 形状刻意与下载对称 ✓（分块、带 index/totalBytes ✓），但**方向相反**：
// 下载的块是 daemon→Client客户端 ✓，上传的块是Client客户端→daemon ✓。

/** Client客户端→daemon：我要往 [path] 传一个文件，一共 [totalBytes] 字节。 */
@Serializable
@SerialName("file_upload_begin")
data class FileUploadBegin(
    val path: String,
    val totalBytes: Long,
) : AirMessage

/**
 * Client客户端→daemon：一块内容。
 *
 * 与下载同样分块（长帧会阻塞同一连接上的心跳/审批/屏幕帧 ✗）。
 * [eof] 为 true 的那块是最后一块 —— Server服务端**只有到这时才落盘**（先写 .part 再改名 ✓），
 * 所以"传了一半断了"在目标机器上**不会留下一个看起来完整的文件** ✓。
 */
@Serializable
@SerialName("file_upload_chunk")
data class FileUploadChunk(
    val path: String,
    val index: Int,
    val dataBase64: String,
    val eof: Boolean = false,
) : AirMessage

/**
 * daemon→Client客户端：上传收尾（成功或失败都在这里说清）。
 *
 * [bytesWritten] 是**真的落到盘上的字节数**（不是"我收到了多少" ✓）——
 * 两个数不一样就说明写坏了 ✓，界面照着这个说。
 */
@Serializable
@SerialName("file_upload_result")
data class FileUploadResult(
    val path: String,
    val ok: Boolean,
    val bytesWritten: Long = 0,
    /** ok=false 时的人话原因。 */
    val reason: String = "",
    /**
     * **真的落到哪儿了**（绝对路径 ✓）。
     *
     * 为什么要有：用户在手机上点"上传"，最想知道的是"东西到哪去了" ✓ ——
     * 只回一个相对路径（甚至什么都没有）会让他去翻半天 ✗。
     * 测试也靠它：Server服务端的工作目录是它自己定的 ✓，断言不该去猜那个目录 ✗。
     */
    val savedPath: String = "",
) : AirMessage

// ── 列目录（"这底下有什么"）──────────────────────────────────────────────────
//
// 为什么要有：文件面板上那个按钮叫「看文件」✓，但它其实只能**读一个文件** ✗ ——
// 用户想"看看 build 里有什么"时，没有任何办法 ✓（只能靠猜路径一个个试 ✗）。
// 远程文件管理里，"看"本来就该包含"列" ✓。

/** Client客户端→daemon：列一下 [path] 这个目录里有什么。 */
@Serializable
@SerialName("file_list")
data class FileList(val path: String) : AirMessage

/** 目录里的一项。 */
@Serializable
data class FileEntry(
    val name: String,
    val dir: Boolean,
    val sizeBytes: Long = 0,
)

/**
 * daemon→Client客户端：目录内容。
 *
 * [truncated] 为 true 表示**只给了前一批** ✓（几千个文件的目录不能一次全塞给手机 ✗）。
 * 界面上要说清"还有更多" ✓ —— 不说的话用户会以为"就这么多" ✗。
 */
@Serializable
@SerialName("file_list_result")
data class FileListResult(
    val path: String,
    val entries: List<FileEntry> = emptyList(),
    val truncated: Boolean = false,
) : AirMessage
