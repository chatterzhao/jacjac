package dev.aircontrol.daemon.integration

/**
 * 一个已知 AI CLI 的**接入规格**。
 *
 * ## 为什么要有这个目录
 *
 * 「一机多智能体」要求我们先知道**这台机器上有什么**。但只知道"有 gemini"
 * 是不够的 —— 同一个 CLI 可以用两种完全不同的方式驱动：
 *
 * | 方式 | 得到什么 | 失去什么 |
 * |---|---|---|
 * | **ACP**（[acpArgs] 非空） | 结构化事件流、可点的审批、多媒体输入 | 看不到 CLI 自己的 TUI |
 * | **终端**（[acpArgs] 为空） | CLI 原样的界面，任意 CLI 都能用 | 审批只能注入按键，事件是字节流 |
 *
 * 所以每个 CLI 都要回答一个具体的问题：**它有没有已验证的 ACP 启动方式？**
 *
 * ## `acpArgs` 为空 = 没有已验证的接入，不是"大概不支持"
 *
 * 这个字段的语义是「**我亲手握过手**」，不是「文档里好像写了」。
 * 把猜的启动参数写进来，现场表现是**点了没反应** —— 用户看到的是
 * 一个坏掉的功能，而不是一个不支持的功能，两者该给的反馈完全不同。
 *
 * 所以 [evidence] 是硬要求：没有实测证据的条目**不许**填 [acpArgs]。
 * 这条由 [AgentCatalogTest] 强制，不是靠自觉。
 *
 * @param command 可执行文件名（PATH 里探测用）
 * @param label 给人看的名字
 * @param acpArgs 已验证的 ACP 启动参数；`null` = 没有已验证的 ACP 接入
 * @param promptImage agent 报的 `promptCapabilities.image` —— **按它报的来**，不按协议支持来
 * @param promptAudio 同上，`audio`
 * @param loadSession agent 报的 `agentCapabilities.loadSession`（能不能恢复旧会话）
 * @param evidence 实测证据：什么版本、什么日期、观测到什么
 */
data class AgentSpec(
    val command: String,
    val label: String,
    val acpArgs: List<String>? = null,
    /**
     * 已验证的 **codex `app-server`** 参数（L2 的另一条路）。
     *
     * 与 [acpArgs] 一样：**填了就得有实测证据**（下面 [evidence] 里写清楚），
     * 因为"协议支持"和"这个版本的 CLI 真能握手"是两件事。
     */
    val appServerArgs: List<String>? = null,
    val promptImage: Boolean = false,
    val promptAudio: Boolean = false,
    val loadSession: Boolean = false,
    val evidence: String = "",
    /**
     * 起这个 CLI 时要**额外**给它加的环境变量 ✓（在继承来的环境之上追加 ✓，见 `AgentProcess` ✓）。
     *
     * 用途有两类 ✓：① 有些 CLI 靠环境变量开关行为（测试夹具就是这么驱动假 agent 的 ✓）；
     * ② 用户想让某个 CLI 读不同的配置目录时，不必去改全局环境 ✓。
     * 默认空表 ✓ —— 不填就是"原样继承"，行为一点不变 ✓。
     */
    val env: Map<String, String> = emptyMap(),
) {
    /** 有没有已验证的 **ACP** 接入。 */
    val hasAcp: Boolean get() = acpArgs != null

    /** 有没有已验证的 **codex app-server** 接入。 */
    val hasAppServer: Boolean get() = appServerArgs != null

    /**
     * 有没有**已验证的结构化接入**（两条路任一条）。界面据此决定开转录视图还是终端。
     *
     * 为什么要合成一个：对界面来说"能不能开转录视图"才是问题，
     * 底下走 ACP 还是 app-server 是**Server服务端的实现细节** —— 手机不该知道，
     * 也不该因此长出一套分支来。
     */
    val hasStructured: Boolean get() = hasAcp || hasAppServer

    /** 完整启动命令（可执行文件 + ACP 参数）。 */
    fun acpCommand(): List<String>? = acpArgs?.let { listOf(command) + it }

    /** 完整启动命令（可执行文件 + app-server 参数）。 */
    fun appServerCommand(): List<String>? = appServerArgs?.let { listOf(command) + it }
}

/**
 * 已知 AI CLI 的目录（`docs/structured-agent.md` §3 的实测矩阵）。
 *
 * ## 只放**实测过**的条目
 *
 * 每一行的 [AgentSpec.acpArgs] 都对应一次真的 `initialize` 握手，证据记在
 * [AgentSpec.evidence] 里。加新条目时**先测再写**：
 *
 * ```
 * # 手工验一条（拿协议版本与 agent 自报的能力）
 * printf '%s\n' '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":1,"clientCapabilities":{"fs":{"readTextFile":false,"writeTextFile":false}}}}' \
 *   | <agent> <acp 参数>
 * ```
 *
 * ## 探测是只读的
 *
 * [detect] 只查可执行文件在不在 PATH 上，**不启动它们、不改任何配置** ——
 * 「管道不碰用户环境」的延伸。
 */
object AgentCatalog {

    /** 实测日期。矩阵变了就更新它 —— 免得把一年前的结论当今天的事实。 */
    const val VERIFIED_ON = "2026-09-21"

    /** 全量条目，含未装的和未验证的。 */
    val ALL: List<AgentSpec> = listOf(
        // ── 已验证 ACP ──────────────────────────────────────────────────────
        AgentSpec(
            command = "gemini",
            label = "Gemini CLI",
            acpArgs = listOf("--experimental-acp"),
            promptImage = true,
            promptAudio = true,
            loadSession = false,
            evidence = "gemini 0.8.2 / $VERIFIED_ON：initialize 回 protocolVersion=1，" +
                "promptCapabilities{image:true,audio:true,embeddedContext:true}，authMethods=oauth-personal+gemini-api-key",
        ),
        AgentSpec(
            command = "qwen",
            label = "Qwen Code",
            acpArgs = listOf("--experimental-acp"),
            promptImage = true,
            promptAudio = true,
            loadSession = false,
            // 如实记下来：qwen 报的 authMethods 里出现了 gemini 的环境变量名。
            // 它是 gemini-cli 的分支，登录方式沿用上游 —— 排障时这条很省时间。
            evidence = "qwen 0.0.13 / $VERIFIED_ON：initialize 回 protocolVersion=1，能力与 gemini 一致" +
                "（authMethods 里报的是 gemini-api-key —— 它是 gemini-cli 的分支）",
        ),
        AgentSpec(
            command = "opencode",
            label = "OpenCode",
            acpArgs = listOf("acp"),
            promptImage = true,
            // 它**没有**报 audio：不能因为协议支持就当成能用
            promptAudio = false,
            loadSession = true,
            evidence = "opencode 1.18.31 / $VERIFIED_ON：初始化回 protocolVersion=1，" +
                "loadSession=true，sessionCapabilities{close,fork,list,resume}，promptCapabilities{image:true,embeddedContext:true}（**无 audio**）",
        ),
        AgentSpec(
            command = "cline",
            label = "Cline",
            acpArgs = listOf("--acp"),
            promptImage = true,
            promptAudio = false,
            loadSession = true,
            evidence = "cline 3.0.29 / $VERIFIED_ON：initialize 回 protocolVersion=1，" +
                "loadSession=true，promptCapabilities{image:true,audio:false,embeddedContext:false}",
        ),

        // ── 有别的结构化接入（L2），或只有终端 ──────────────────────────────
        //
        // 这些**故意**不给 acpArgs：宁可走已经验证过的那条路，也不试一个
        // 没握过手的参数。claude 走 hooks（已实现），codex 走 app-server。
        AgentSpec(
            command = "claude",
            label = "Claude Code",
            evidence = "claude 2.1.278 / $VERIFIED_ON：`claude --acp` 退出码 1，**没有原生 ACP**。" +
                "它走 L2 hooks（已实现，结构化审批）；ACP 需要第三方 adapter（`@zed-industries/claude-code-acp`），未验证",
        ),
        AgentSpec(
            command = "codex",
            label = "Codex",
            // 参数与证据是**真握过手**才填的：2026-09-23 实测
            // `codex app-server` 能 initialize / thread/start / turn/start，
            // 通知流正常（见 CodexLiveTest 的带外输出）。
            appServerArgs = listOf("app-server"),
            evidence = "codex-cli 0.153.4 / $VERIFIED_ON：有 `app-server`（L2，JSON-RPC 形状但**省略 jsonrpc 字段**），" +
                "无 ACP；走 L2（**已实现**：结构化审批 + 事件流）",
        ),
        AgentSpec(command = "aider", label = "Aider", evidence = "未验证：没有已验证的结构化接入，走终端 L4"),
        AgentSpec(command = "amp", label = "Amp", evidence = "amp 0.0.1774936733 / $VERIFIED_ON：`--help` 无 ACP 相关参数"),
        AgentSpec(command = "goose", label = "Goose", evidence = "未验证：没有已验证的结构化接入，走终端 L4"),
    )

    /** 按命令名查一条。查不到返回 `null`（= 未知 CLI，只能走终端）。 */
    fun byCommand(command: String): AgentSpec? = ALL.firstOrNull { it.command == command }

    /**
     * 这台机器上装了哪些（只查可执行文件，不启动它们）。
     *
     * @param which 存在性判定，注入是为了能测 —— 测试不该依赖本机装了什么。
     */
    fun detect(which: (String) -> Boolean): List<AgentSpec> = ALL.filter { which(it.command) }
}

/**
 * 目录的**可注入外壳**。
 *
 * 默认就是真实目录（[AgentCatalog]）。留这层缝是为了 **E2E 测试能指向假 agent** ——
 * 测试不该依赖本机装了什么 AI CLI（装没装、登录没有、版本会不会变都不由我们控制）。
 *
 * 之所以是"可注入"而不是"读环境变量"：环境变量会把测试专用路径带进生产代码，
 * 而这个决定（哪个命令用结构化起）本来就是策略，策略该能被替换。
 */
open class AgentProvider(
    private val all: List<AgentSpec> = AgentCatalog.ALL,
) {
    /** 这台机器上装了哪些（[which] 由调用方注入，便于测试）。 */
    open fun available(which: (String) -> Boolean): List<AgentSpec> = all.filter { which(it.command) }

    /** 按命令名查一条；查不到返回 `null`（未知 CLI 只能走终端）。 */
    open fun byCommand(command: String): AgentSpec? = all.firstOrNull { it.command == command }
}

