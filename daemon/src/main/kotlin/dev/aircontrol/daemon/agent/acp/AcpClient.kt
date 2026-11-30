package dev.aircontrol.daemon.agent.acp

import dev.aircontrol.daemon.integration.AgentSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** 转录里的一条。手机断线重连后靠它把上面的区域补回来。 */
/**
 * 把一条事件并进转录列表 —— **纯函数，与 app 侧 `DeviceSession.mergeAcpEvent` 同一条规则**。
 *
 * 抽成纯函数有两个理由：
 * 1. **可测**：不需要起一个真会话就能把规则钉住；
 * 2. **只有一处**：这条规则曾经在 daemon 与 app 里各写一遍并漂移过，
 *    症状是"界面上的条数和原始条数对不上"，而那种疑问很难查。
 *
 * 规则（三处"保留首条"都是为了不让卡片在界面上跳）：
 * · `kind` 保留首条的 —— 卡片始终是工具卡片，不中途换身份；
 * · `text` **只在更新真的带了标题时才换**（更新报文常常不带 title，
 *   直接覆盖会把标题抹成空）；
 * · `atMs` 保留首条的 —— 那是这张卡片**开始**的时间。
 */
internal fun mergeTranscript(
    list: List<AcpTranscriptEntry>,
    event: AcpTranscriptEntry,
    limit: Int,
): List<AcpTranscriptEntry> {
    val id = event.toolCallId
    if (id != null) {
        val idx = list.indexOfLast { it.toolCallId == id }
        if (idx >= 0) {
            val old = list[idx]
            return list.toMutableList().also {
                it[idx] = old.copy(
                    text = event.text ?: old.text,
                    status = event.status ?: old.status,
                )
            }
        }
    }
    return (list + event).takeLast(limit)
}

data class AcpTranscriptEntry(
    val kind: String,
    val text: String?,
    /** 同一张工具卡片的多次更新靠它配对（`tool_call` → `tool_call_update`）。 */
    val toolCallId: String?,
    /** 仅工具卡片：官方 `ToolCallStatus`（跑着呢/跑完了/失败了）。 */
    val status: String?,
    val atMs: Long,
)

/**
 * 会话级状态 —— 界面要**一直显示**的那些，不是滚过去的那些。
 *
 * 成本条、命令面板、能力按钮都属于这一类：它们不是"某一条消息"，
 * 而是"这个会话现在是什么样"。手机重连后要先拿到它才能正确渲染。
 */
data class AcpClientState(
    val agent: String,
    val label: String,
    val sessionId: String?,
    val agentSummary: String?,
    /** agent 自报的能力 —— **界面按它来**（决定图片/音频按钮是否可用）。 */
    val promptImage: Boolean,
    val promptAudio: Boolean,
    val usage: AcpUsage?,
    val commands: List<AcpCommand>,
    /** agent 的**当前**计划（整份快照）。空＝它还没给过计划。 */
    val plan: List<AcpPlanEntry>,
    val busy: Boolean,
    /**
     * 非空 = 卡在登录上。带上 agent 自己报的登录方式，
     * 界面才能给出一条可走的路（`terminal` 型的要开终端窗口）。
     */
    val authRequired: List<AcpAuthMethod>,
)

/**
 * 一輪还没跑完就又想发一条。
 *
 * 为什么是**报错**而不是排队：ACP 的一个会话同时只有一轮
 *（`session/cancel` 的语义就是"取消**那个**正在跑的轮次"）。
 * 排队的话，用户连敲三条会按他没想到的顺序执行，而他以为只是"发得快了点" ——
 * 这跟 `ApprovalBroker` 拒绝第二条待批是同一条原则：
 * **分辨不清的次序比明确的拒绝更危险**。
 */
class AcpBusyException(message: String) : Exception(message)

/**
 * **把一次 ACP 会话接到我们的通道上。**
 *
 * [AcpSession] 只管协议；这个类管会话的**生命期与状态**：
 *
 * | 管什么 | 为什么不能省 |
 * |---|---|
 * | 转录缓冲（[transcript]） | 终端视图靠 tmux 保住重连体验，结构化视图得自己保住 |
 * | 轮次串行化 | 一个会话同时只有一轮；排队会让用户敲的三条按意外顺序跑 |
 * | 会话级状态（[state]） | 成本条/命令面板不是"某条消息"，重连后要先拿到它 |
 * | 登录失败 → 可读状态 | 未登录是实测里最常见的拦路虎，不能让它表现成"卡住" |
 *
 * ## 审批：直接复用**已有**那条通道的语义
 *
 * [onApproval] 返回**用户选中的原始 optionId**（`null` = 没人决定/超时/
 * 没手机在线）—— `null` 翻成 ACP 的 `cancelled`，交回 agent 自己的策略。
 * **选项是 agent 给的，管道不替水源裁决。**
 */
class AcpClient(
    val spec: AgentSpec,
    private val cwd: String,
    private val scope: CoroutineScope,
    private val onApproval: suspend (AcpApproval) -> String?,
    // 这两条都是 `suspend`：消费端要把事件**推给手机**（网络写），
    // 那本身就是挂起操作。写成同步的话调用方只能自己再 launch 一层，
    // 顺序就没保证了 —— 而"边来边按顺序渲染"正是这个视图的全部意义。
    private val onEvent: suspend (AcpTranscriptEntry) -> Unit = {},
    private val onState: suspend (AcpClientState) -> Unit = {},
    private val bufferLimit: Int = DEFAULT_BUFFER_LIMIT,
) : AutoCloseable {

    private var session: AcpSession? = null

    /** 转录缓冲（有上限）。断线重连时先把它补回界面。 */
    private val buffer = ArrayDeque<AcpTranscriptEntry>()

    /** 轮次锁：`tryLock` 失败就明确报错，不排队。 */
    private val turnLock = Mutex()

    @Volatile
    private var busy = false

    @Volatile
    private var authRequired: List<AcpAuthMethod> = emptyList()

    @Volatile
    private var usage: AcpUsage? = null

    @Volatile
    private var commands: List<AcpCommand> = emptyList()

    /** 当前计划。agent 每次推的是**全量**，所以这里整体替换。 */
    @Volatile
    private var plan: List<AcpPlanEntry> = emptyList()

    @Volatile
    private var agentSummary: String? = null

    @Volatile
    private var promptImage = false

    @Volatile
    private var promptAudio = false

    @Volatile
    private var closed = false

    /** 现在的会话级状态快照。 */
    fun state(): AcpClientState = AcpClientState(
        agent = spec.command,
        label = spec.label,
        sessionId = session?.sessionId,
        agentSummary = agentSummary,
        promptImage = promptImage,
        promptAudio = promptAudio,
        usage = usage,
        commands = commands,
        plan = plan,
        busy = busy,
        authRequired = authRequired,
    )

    /** 转录快照（重连补屏用）。 */
    fun transcript(): List<AcpTranscriptEntry> = synchronized(buffer) { buffer.toList() }

    /**
     * 起 agent、握手、开会话。
     *
     * 登录没完成时**不抛**：把 [AcpClientState.authRequired] 填上，让界面给出
     * 一条可走的路。抛异常的话调用方只剩"报错"这一种表达方式，而用户需要的是
     * "用哪种方式登录"。
     */
    suspend fun open(
        env: Map<String, String> = emptyMap(),
        /** 要接着哪一轮（`null` = 开新的）。见 [AcpSession.open] 的 `resumeSessionId`。 */
        resumeSessionId: String? = null,
    ) {
        val command = spec.acpCommand()
            ?: error("${spec.command} 没有已验证的 ACP 启动参数 —— 它只能走终端")
        // ⚠️ **分步日志** ✓✓（2026-09-27 加 ✓）—— 起因：这个类【一句 println 都没有】✗，
        // 于是"起了进程却不回话"变成了一团黑箱 ✓（实测卡在下面那句 AcpSession.open 里，
        // 而日志里【看不出来】✗）。现在进去/出来各留一句：**卡在哪一步，就是日志的最后一行** ✓。
        println("[acp] 开始建会话：${command.joinToString(" ")}（cwd=$cwd）")
        val created = try {
            AcpSession.open(
                command = command,
                cwd = cwd,
                scope = scope,
                onApproval = onApproval,
                onUpdate = { update -> handleUpdate(update) },
                env = env,
                resumeSessionId = resumeSessionId,
            )
        } catch (e: AcpAuthRequiredException) {
            println("[acp] 需要登录，没建起会话：${e.methods.map { it.id }}")
            authRequired = e.methods
            // 会话没建成，但状态要报出去 —— 界面据此显示"去登录"
            agentSummary = "需要登录：${e.methods.joinToString { it.name }}"
            emitState()
            return
        }
        println("[acp] 会话建好了：${created.agent.summary()}")
        session = created
        agentSummary = created.agent.summary()
        promptImage = created.agent.promptImage
        promptAudio = created.agent.promptAudio
        emitState()
    }

    private suspend fun handleUpdate(update: AcpUpdate) {
        // 会话级状态先更新（成本条/命令面板要立刻亮），再决定要不要进转录
        update.usage?.let { usage = it }
        if (update.commands.isNotEmpty()) commands = update.commands
        // 计划是**整体替换**：agent 每次推全量，追加会看到一串过期计划
        if (update.plan.isNotEmpty()) plan = update.plan

        val event = AcpTranscriptEntry(
            kind = update.kind,
            text = update.text,
            toolCallId = update.toolCallId,
            status = update.status,
            atMs = System.currentTimeMillis(),
        )
        synchronized(buffer) { appendOrReplace(event) }
        onEvent(event)
        emitState()
    }

    /**
     * 同一张工具卡片**就地更新**，不要再追加一条。
     *
     * agent 发的是 `tool_call`（开始）然后若干 `tool_call_update`（进度）。
     * 追加的话手机上会刷出一串几乎一样的卡片，而它们其实是**同一件事**。
     */
    private fun appendOrReplace(event: AcpTranscriptEntry) {
        // ⚠️ 规则**只写在 [mergeTranscript] 那一处**，这里只负责把它套到缓冲区上。
        // 以前这段逻辑内联在这儿，于是"同一份规则"在 daemon 与 app 里各写了一遍
        //（app 侧是 `DeviceSession.mergeAcpEvent`），两份漂移过一次 ——
        // 症状是"界面条数和原始条数对不上"，很难查。现在抽成纯函数，
        // 两边的**同一张用例表**（AcpMergeRuleTest / AcpMergeTest）都盯着它。
        val merged = mergeTranscript(buffer.toList(), event, bufferLimit)
        buffer.clear()
        buffer.addAll(merged)
    }

    /**
     * 发一轮。[AcpBusyException] = 上一轮还在跑（**不排队**，见类注释）。
     */
    suspend fun send(
        text: String,
        images: List<AcpPromptImage> = emptyList(),
        canSend: () -> Boolean = { true },
    ): AcpTurnResult {
        val s = session ?: throw IllegalStateException(
            if (authRequired.isNotEmpty()) "还没登录，先把登录走完" else "会话还没打开",
        )
        if (!turnLock.tryLock()) {
            throw AcpBusyException("这一轮还在跑 —— 先取消，或者等它结束再发")
        }
        try {
            busy = true
            emitState()
            return s.prompt(text, images, canSend = canSend)
        } finally {
            busy = false
            turnLock.unlock()
            // ⚠️ 收尾时必须 `NonCancellable`：协程若正在被取消，裸调挂起函数
            // 会在 `finally` 里再抛一次 CancellationException，把**真正的**取消原因
            // 盖掉（而且它更容易漏成"未捕获异常"，在测试里会算到下一条用例头上）。
            withContext(NonCancellable) { emitState() }
        }
    }

    /** 请求停下当前这一轮（`session/cancel`）。 */
    fun cancelTurn() {
        session?.cancelTurn()
    }

    /**
     * 走 agent 自己的登录流程（`terminal` 型的会被 [AcpSession] 拦掉 ——
     * 那种要另开一个终端窗口）。成功后重新 [open]。
     */
    suspend fun authenticate(methodId: String) {
        session?.authenticate(methodId)
        // 登录是在**建会话之前**失败的，所以登录成功后必须重新开会话
        if (authRequired.isNotEmpty()) {
            authRequired = emptyList()
            open()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { session?.close() }
        session = null
    }

    private suspend fun emitState() {
        onState(state())
    }

    companion object {
        /** 转录缓冲上限。手机屏幕上看不到那么多，留太多只是吃内存。 */
        const val DEFAULT_BUFFER_LIMIT = 500
    }
}
