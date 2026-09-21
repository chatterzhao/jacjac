package dev.aircontrol.daemon.integration

import dev.aircontrol.daemon.terminal.TmuxSession

/**
 * 接入层选择（ADR-8 / docs/integration-strategy.md §3）。
 *
 * 决策输入按序，先命中者胜：
 * 1. 显式指定（`--integration`）——排障时的逃生口，必须支持；
 * 2. 智能体探测——廉价且无副作用（只看 pane 当前命令，不真起会话、不写文件）；
 * 3. 落到 L4 兜底。
 *
 * 结果必须可解释：返回 [Selection] 带上理由，日志与界面都要能说明「为什么选了这层」。
 */
object IntegrationSelector {

    data class Selection(val integration: AgentIntegration, val reason: String)

    /** 已知支持 hooks 的 CLI（L2）。未列入的一律先按 L4 处理。 */
    private val HOOK_CAPABLE = mapOf(
        "claude" to AgentIntegration.CLAUDE_HOOKS,
    )

    /**
     * @param requested `auto` / 具体层 id；非法值回落到 auto 并记明理由
     * @param hookEvidence 是否收到过钩子调用——**比 pane 名可靠**，见下
     */
    fun select(requested: String, tmux: TmuxSession, hookEvidence: Boolean = false): Selection {
        // 1) 显式指定（排障逃生口，优先级最高）
        if (requested != "auto") {
            val explicit = AgentIntegration.entries.firstOrNull { it.id == requested }
            return if (explicit != null) {
                Selection(explicit, "显式指定 --integration=$requested")
            } else {
                Selection(AgentIntegration.PTY, "未知的 --integration=$requested，回落 L4 兜底")
            }
        }

        // 2) 自证证据：钩子被调用过，调用方必然会讲 hooks 协议。
        //    pane 名会被智能体的启动方式骗到（claude 常由 node/bun 起的二进制，
        //    pane_current_command 未必报 'claude'），所以自证证据优先于 pane 探测；
        //    否则 2s 后的重估会把刚升上去的层又打回来。
        if (hookEvidence) return Selection(AgentIntegration.CLAUDE_HOOKS, "收到过钩子调用（自证）")

        // 3) 智能体探测
        val command = runCatching { tmux.currentCommand() }.getOrNull()
            ?: return Selection(AgentIntegration.PTY, "探测不到 pane 当前命令，回落 L4 兜底")

        val probe = HOOK_CAPABLE[command.substringBeforeLast('.').lowercase()]
            ?: return Selection(AgentIntegration.PTY, "pane 当前命令 '$command' 无已知结构化接入，用 L4")

        // 4) 已验证矩阵：Phase 1 只把 Claude Code hooks 标为已验证
        return Selection(probe, "探测到智能体 '$command'，选 ${probe.id}")
    }
}
