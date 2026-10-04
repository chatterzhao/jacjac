package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import dev.aircontrol.daemon.agent.codex.CodexEvent
import dev.aircontrol.daemon.protocol.AcpEvent
import dev.aircontrol.daemon.protocol.AcpTurnDone
import dev.aircontrol.daemon.protocol.Error


internal suspend fun DaemonServer.pushCodexEvent(event: CodexEvent) {
    val now = System.currentTimeMillis()
    when (event) {
        is CodexEvent.AgentText -> pushAcpWire(
            AcpEvent(kind = "agent_message_chunk", text = event.text, atMs = now),
        )
        is CodexEvent.CommandStarted -> {
            // 一条命令 = 一张工具卡；输出靠同一个 toolCallId 就地更新
            codexCommandId = "codex-cmd-${now}"
            pushAcpWire(
                AcpEvent(
                    kind = "tool_call",
                    text = event.command,
                    toolCallId = codexCommandId,
                    status = "in_progress",
                    atMs = now,
                ),
            )
        }
        is CodexEvent.CommandOutput -> pushAcpWire(
            AcpEvent(
                kind = "tool_call_update",
                text = event.text,
                toolCallId = codexCommandId,
                status = "in_progress",
                atMs = now,
            ),
        )
        is CodexEvent.Error -> {
            // 错误**照实说**（401 之类就是得让用户看见），不吞
            println("[daemon] codex 报错：${event.message.take(120)}")
            pushAcpWire(AcpEvent(kind = "agent_message_chunk", text = "⚠️ ${event.message}", atMs = now))
        }
        is CodexEvent.Usage -> {
            // 用量是**会话级状态**不是转录内容 → 更新状态帧（手机上的上下文占用条靠它）
            val prev = codexState
            if (prev != null) {
                val next = prev.copy(
                    usedTokens = event.usedTokens,
                    contextSize = event.contextSize,
                )
                codexState = next
                pushToClient(next)
                println(
                    "[daemon] codex 用量：上下文 ${event.usedTokens ?: "?"}/${event.contextSize ?: "?"}" +
                        "（会话累计 ${event.sessionTotalTokens ?: "?"}）",
                )
            }
        }
        is CodexEvent.TurnFinished -> {
            pushAcpWire(
                AcpEvent(
                    kind = "tool_call_update",
                    text = null,
                    toolCallId = codexCommandId,
                    status = if (event.status == "completed") "completed" else "failed",
                    atMs = now,
                ),
            )
            pushToClient(AcpTurnDone(event.error?.let { "failed" } ?: event.status))
        }
    }
}
