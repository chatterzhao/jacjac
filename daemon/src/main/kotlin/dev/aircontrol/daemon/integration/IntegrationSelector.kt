package dev.aircontrol.daemon.integration

import dev.aircontrol.daemon.terminal.TmuxSession

/**
 * 接入层选择（ADR-8 / docs/integration-strategy.md §3）。
 *
 * 决策输入按序，先命中者胜：
 * 1. 显式指定（`--integration`）——排障时的逃生口，必须支持；
 * 2. 大脑探测——廉价且无副作用（只看 pane 当前命令，不真起会话、不写文件）；
 * 3. 落到 L4 兜底。
 *
 * 结果必须可解释：返回 [Selection] 带上理由，日志与界面都要能说明「为什么选了这层」。
 */
object IntegrationSelector {

    data class Selection(val integration: BrainIntegration, val reason: String)

    /** 已知支持 hooks 的 CLI（L2）。未列入的一律先按 L4 处理。 */
    private val HOOK_CAPABLE = mapOf(
        "claude" to BrainIntegration.CLAUDE_HOOKS,
    )

    /**
     * @param requested `auto` / 具体层 id；非法值回落到 auto 并记明理由
     */
    fun select(requested: String, tmux: TmuxSession): Selection {
        // 1) 显式指定
        if (requested != "auto") {
            val explicit = BrainIntegration.entries.firstOrNull { it.id == requested }
            return if (explicit != null) {
                Selection(explicit, "显式指定 --integration=$requested")
            } else {
                Selection(BrainIntegration.PTY, "未知的 --integration=$requested，回落 L4 兜底")
            }
        }

        // 2) 大脑探测
        val command = runCatching { tmux.currentCommand() }.getOrNull()
            ?: return Selection(BrainIntegration.PTY, "探测不到 pane 当前命令，回落 L4 兜底")

        val probe = HOOK_CAPABLE[command.substringBeforeLast('.').lowercase()]
            ?: return Selection(BrainIntegration.PTY, "pane 当前命令 '$command' 无已知结构化接入，用 L4")

        // 3) 已验证矩阵：Phase 1 只把 Claude Code hooks 标为已验证
        return Selection(probe, "探测到大脑 '$command'，选 ${probe.id}")
    }
}
