package dev.aircontrol.daemon.agent

import dev.aircontrol.daemon.integration.AgentCatalog

/**
 * **运行时目录**（AHP `host/runtimes` 的数据源 ✓，2026-10-29 加 ✓）。
 *
 * 见 `docs/three-views-and-task-model.md` §4：手机只**展示**，探测在 Host 侧 ✓。
 *
 * ## 三条硬规矩
 *
 * 1. **只描述可接入通道的命令** ✓ —— ACP 与 PTY 都保留，不做 IDE 插件/应用清单 ✗；
 * 2. **健康必须能解释** ✓：`FAILED` 一定带 `reason`（截图里那句"运行环境检测失败"正是因为没原因 ✗）；
 * 3. **探测可注入** ✓：真实探测要起进程/查 PATH ✓，但**判定逻辑**必须能单测 ✓。
 */
data class RuntimeInfo(
    /** 稳定 id（协议里用它 ✓，不要用显示名 ✗）：`opencode` / `claude-code` / `codex` / `dsh` / `qwen-code` */
    val id: String,
    val name: String,
    /** 协议：ACP / PTY（无 ACP 的实现降级到终端视图 ✓） */
    val protocol: RuntimeProtocol,
    val health: RuntimeHealth,
    /** health = FAILED 时**必须**给原因 ✓（人话，能指向修复动作 ✓） */
    val reason: String? = null,
    val version: String? = null,
) {
    init {
        require(id.isNotBlank()) { "runtime id 不能为空" }
        require(health != RuntimeHealth.FAILED || !reason.isNullOrBlank()) {
            "FAILED 必须带 reason（不然用户只看到「检测失败」，没辙）"
        }
    }
}

enum class RuntimeProtocol { ACP, PTY }

enum class RuntimeHealth { OK, FAILED, UNKNOWN }

/**
 * 目录本身 ✓：一份**静态列表** + 一个**探测函数** ✓。
 *
 * ⚠️ 探测是 `suspend`/阻塞都行 ✓，这里用 `(id) -> RuntimeHealth?` 让调用方决定实现
 * （真实实现在 daemon 里查 PATH + 跑 `--version` ✓；测试里给个 map ✓）。
 */
object RuntimeCatalog {

    /** 内置候选 ✓（顺序就是界面上给人的顺序 ✓）。 */
    val candidates: List<Pair<String, String>> = listOf(
        "opencode" to "OpenCode",
        "claude-code" to "Claude Code",
        "codex" to "Codex",
        "dsh" to "DeepSeek Harness",
        "qwen-code" to "Qwen Code",
    )

    fun commandOf(id: String): String = when (id) {
        "opencode" -> "opencode"
        "claude-code" -> "claude"
        "codex" -> "codex"
        "dsh" -> "dsh"
        "qwen-code" -> "qwen"
        else -> id
    }

    /** 协议归属以真实适配器为准；没验证过 ACP 的运行时只能走 PTY。 */
    fun protocolOf(id: String): RuntimeProtocol =
        if (AgentCatalog.byCommand(commandOf(id))?.hasAcp == true) RuntimeProtocol.ACP else RuntimeProtocol.PTY

    /**
     * 按探测结果生成目录 ✓（纯函数 ✓，可单测 ✓）。
     *
     * @param probe 返回 `null` = **没探测到**（没装 / 不在 PATH ✓）
     */
    fun build(probe: (String) -> RuntimeHealth?): List<RuntimeInfo> =
        candidates.map { (id, name) ->
            val h = probe(id) ?: return@map notInstalled(id, name)
            when (h) {
                RuntimeHealth.OK -> RuntimeInfo(id, name, protocolOf(id), RuntimeHealth.OK)
                RuntimeHealth.UNKNOWN -> RuntimeInfo(
                    id, name, protocolOf(id), RuntimeHealth.UNKNOWN,
                    reason = "探测超时：没有在 3 秒内回应",
                )
                RuntimeHealth.FAILED -> RuntimeInfo(
                    id, name, protocolOf(id), RuntimeHealth.FAILED,
                    reason = "运行环境检测失败：命令在，但起不来（看它的 --version 输出）",
                )
            }
        }

    private fun notInstalled(id: String, name: String) = RuntimeInfo(
        id, name, protocolOf(id), RuntimeHealth.FAILED,
        reason = "没装：在电脑上装好 $name 后点「重新检测」",
    )
}
