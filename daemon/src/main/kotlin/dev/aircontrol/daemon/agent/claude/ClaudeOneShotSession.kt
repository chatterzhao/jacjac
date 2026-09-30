package dev.aircontrol.daemon.agent.claude

import dev.aircontrol.daemon.agent.acp.AcpClientState
import dev.aircontrol.daemon.agent.acp.AcpTranscriptEntry
import dev.aircontrol.daemon.agent.acp.AcpUsage
import java.io.File

/**
 * 把 Claude 的**一次性问答**接进"转录"那套事件里（L3 只读那半的Client客户端）。
 *
 * ## 为什么复用 ACP 的事件形状
 *
 * 转录视图（滚动渲染 + 成本条 + 输入框）是照着 ACP 的 `session/update` 建的。
 * Claude 没有 ACP，但它的一次性输出能**填进同一套形状** ——
 * 于是**界面一行都不用改**就多了一个可用的 CLI。
 * 造第二套事件形状等于把同一件事写两遍（这个项目已经因为"两处各写一遍"吃过大亏）。
 *
 * ## 这条通道**只读**，说到做到
 *
 * 没有工具审批通道：claude 的一次性模式本来就不问（我们也没给它 `--dangerously-*`）。
 * 所以 `promptImage` / `promptAudio` 一律 false，状态里也注明是只读 ——
 * **不假装我们有审批能力**。
 */
object ClaudeOneShotSession {

    /** 复用 ACP 的变体名：界面按这个 kind 渲染成一段回答文本。 */
    const val KIND_AGENT_MESSAGE: String = "agent_message_chunk"

    const val LABEL: String = "Claude（一次性·只读）"

    /**
     * 当前跑着的这个 CLI 是不是 Claude？
     *
     * 判据是**命令名/路径里含 `claude`** —— 宽松但有据：用户打开的可能是一个别名
     *（`airctl-claude-…`）或直接 `claude`。宁可漏判成"用不了 L3"（回落到原来的
     * `E_NO_ACP` 提示），也不要错判成"是 Claude"而对着别的 CLI 跑 claude。
     */
    fun isClaude(command: String): Boolean =
        command.substringAfterLast('/').substringBefore(' ').contains("claude", ignoreCase = true) ||
            command.contains("claude", ignoreCase = true)

    /**
     * 用哪个可执行文件。
     *
     * `AIRCONTROL_CLAUDE_BIN` 是给**测试与设备验证**用的逃生口：
     * 真 claude 没登录时，用假脚本把整条链路走通（见 `ClaudeOnceTest` 与验证手册）。
     */
    fun executable(): String =
        System.getenv("AIRCONTROL_CLAUDE_BIN")?.takeIf { it.isNotBlank() } ?: "claude"

    /** 会话状态。**拿不到的东西一律 null，不填 0**（填 0 等于撒谎）。 */
    fun state(
        busy: Boolean,
        costUsd: Double? = null,
        inputTokens: Long? = null,
        outputTokens: Long? = null,
        summary: String? = null,
    ): AcpClientState = AcpClientState(
        agent = "claude",
        label = LABEL,
        sessionId = null,
        agentSummary = summary,
        // 只读：没有图片/音频输入，也没有审批通道。别把界面上的按钮点亮成假的。
        promptImage = false,
        promptAudio = false,
        usage = if (costUsd == null && inputTokens == null) {
            null
        } else {
            AcpUsage(
                // ⚠️ `used` 在 ACP 里是"上下文里已用的 token"，而一次性模式只有**这一轮**的
                // 输入/输出量 —— 语义不同。所以**不塞进 used**（那会让上下文条显示一个假数），
                // 只在成本那栏报钱。这是刻意留白，不是漏了。
                used = null,
                size = null,
                costAmount = costUsd,
                costCurrency = if (costUsd == null) null else "USD",
            )
        },
        commands = emptyList(),
        plan = emptyList(),
        busy = busy,
        authRequired = emptyList(),
    )

    /**
     * 一次问答该推给手机的事件。
     *
     * 失败时**也推一条文本**，内容是 claude 自己给的那句话
     *（实测是 `Not logged in · Please run /login`）——
     * 让用户直接在转录里看到"该怎么办"，而不是对着一个空会话发呆。
     */
    fun entries(outcome: ClaudeOnce.Outcome, atMs: Long): List<AcpTranscriptEntry> {
        val body = when {
            outcome.text.isNotBlank() -> outcome.text
            outcome.result?.isError == true -> "⚠️ ${outcome.result.text}"
            else -> "⚠️ ${outcome.summary()}"
        }
        return listOf(
            AcpTranscriptEntry(
                kind = KIND_AGENT_MESSAGE,
                text = body,
                toolCallId = null,
                status = null,
                atMs = atMs,
            ),
        )
    }

    /** 找得到可执行文件吗（找不到就别假装能用，让上层回落到原来的提示）。 */
    fun available(): Boolean {
        val exe = executable()
        if (exe.contains('/')) return File(exe).canExecute()
        val path = System.getenv("PATH").orEmpty()
        return path.split(File.pathSeparator).any { File(it, exe).canExecute() }
    }
}
