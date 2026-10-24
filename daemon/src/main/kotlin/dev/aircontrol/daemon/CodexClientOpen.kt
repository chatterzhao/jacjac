package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import dev.aircontrol.daemon.integration.AgentSpec
import dev.aircontrol.daemon.agent.codex.CodexSession
import dev.aircontrol.daemon.protocol.AcpHistory
import dev.aircontrol.daemon.protocol.AcpState
import io.ktor.websocket.close


internal suspend fun DaemonServer.openCodexClient(spec: AgentSpec) {
    val command = spec.appServerCommand()
        ?: throw IllegalStateException("${spec.command} 没有已验证的 app-server 参数")
    // 同一时刻只留一个结构化会话
    acp?.let { runCatching { it.close() } }
    codex?.let { runCatching { it.close() } }
    println("[daemon] 打开 -> ${spec.command}（结构化 / codex app-server）")

    acpEventLogCount = 0
    val session = CodexSession.open(
        command = command,
        cwd = agentCwd(),
        scope = agentScope,
        onApproval = { approval -> bridgeBooleanApproval(approval) },
        onEvent = { event -> pushCodexEvent(event) },
    )
    codex = session
    installAgentShutdownHook()
    val info = session.info
    println("[daemon] codex 会话就绪：thread=${info?.threadId} model=${info?.model}")
    val state = AcpState(
        agent = spec.command,
        label = spec.label,
        sessionId = info?.threadId,
        agentSummary = "codex app-server（结构化审批 + 事件流）· 模型 ${info?.model ?: "?"}",
        // 我们**不替用户**开危险政策：审批一律走卡片（见 CodexSession 的注释）
        promptImage = false,
        promptAudio = false,
    )
    codexState = state
    pushToClient(state)
    pushToClient(AcpHistory(agent = spec.command, events = emptyList()))
}
