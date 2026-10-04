package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import dev.aircontrol.daemon.integration.AgentSpec
import dev.aircontrol.daemon.agent.acp.AcpClient
import dev.aircontrol.daemon.protocol.AcpHistory
import io.ktor.websocket.close


internal suspend fun DaemonServer.openAcpClient(spec: AgentSpec) {
    // 同一时刻只留一个结构化会话（见 acp 字段的注释）
    acp?.let { runCatching { it.close() } }
    codex?.let { runCatching { it.close() } }
    codex = null
    println("[daemon] 打开 -> ${spec.command}（结构化 / ACP）")

    val agent = AcpClient(
        spec = spec,
        cwd = agentCwd(),
        scope = agentScope,
        onApproval = { approval -> bridgeAcpApproval(approval) },
        onEvent = { entry -> pushAcpEvent(entry) },
        onState = { st -> pushAcpState(st) },
    )
    acp = agent
    // 每个会话重新开始记日志：不重置的话第一轮就把额度打满，
    // 之后"这一轮到底有没有事件"就完全看不见了（实测踩到）
    acpEventLogCount = 0
    installAgentShutdownHook()

    // ⚠️ **先看能不能接上上一轮** ✓✓（2026-09-27 加 ✓）——
    // Server服务端重启后 `sessionId` 本来会丢 ✓（只在内存里 ✗），
    // 而它**跨进程有效** ✓（前置验证 §113 ✓）⇒ 存下来就能接着聊 ✓。
    //
    // 三个条件都要满足才试 ✓（**少一个都可能接到别人的会话上** ✗）：
    //   ① 存过 ✓  ② 【同一个 command】✓（换个 CLI 就是另一个 agent 的会话 ✗）
    //   ③ 【同一个 cwd】✓（换目录等于换上下文 ✗）
    // 而 agent 到底支不支持，交给 `session/load` 自己去失败 ✓（§114 那条兜底 ✓）。
    val remembered = sessionStore.load()
    val resume = remembered?.takeIf {
        it.command == spec.command && it.cwd == agentCwd()
    }?.sessionId
    if (resume != null) println("[acp] 存过一次会话，试试接上：$resume")
    else if (remembered != null) println("[acp] 存过会话，但 command/cwd 不一样 ⇒ 忽略 ✓")

    // 登录没走完时 open() 不抛：它把状态填好，界面据此给出可走的路
    agent.open(spec.env, resumeSessionId = resume)
    val opened = agent.state()
    // ⚠️ **建好/接上之后立刻记住** ✓（2026-09-27 加 ✓）——
    // 接上了也要重记一次 ✓：id 可能被 agent 换掉（它有权这么做 ✓）。
    opened.sessionId?.let { sid ->
        sessionStore.remember(
            dev.aircontrol.daemon.agent.acp.AcpSessionStore.Entry(
                command = spec.command, sessionId = sid, cwd = agentCwd(),
            ),
        )
    }
    println(
        "[daemon] ACP 会话就绪：id=${opened.sessionId ?: "（没建起来）"}" +
            " cwd=${agentCwd()}" +
            if (opened.authRequired.isEmpty()) "" else " 需要登录=${opened.authRequired.map { it.id }}",
    )

    pushAcpState(agent.state())
    // 转录快照只在打开时发一次，之后靠增量（见 AcpHistory 的注释）
    pushToClient(
        AcpHistory(agent.spec.command, agent.transcript().map { it.toWire() }),
    )
    pushToClient(agentSnapshot())
}
