package dev.aircontrol.app.protocol

// 从 AirMessage.kt 里【整块搬出来】的（2026-10-05）。
// 这是【拆文件】：声明本来就按主题连续排好，所以照着主题边界剪。
// 这一份是 ACP ／ AI 档案 ／ 上传 ／ 文件列表 那一段。
// airJson ／ decodeMessageOrNull ／ encodeMessage 留在 AirMessage.kt（共用入口）。

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable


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
    val taskId: String? = null,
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
    val taskId: String? = null,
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
    val taskId: String? = null,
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
 * ⚠️ [stopReason] 是**Server服务端说的**，不是我们判断的 ——
 * `refusal` / `max_tokens` / `cancelled` / `end_turn` 是不同的事，
 * 界面上该给的反馈也不同（"它拒绝了"和"它说完了"完全不是一回事）。
 * 管道只转述，不替它下结论。
 */
@Serializable
@SerialName("acp_turn_done")
data class AcpTurnDone(
    val stopReason: String,
    val taskId: String? = null,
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
