package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import dev.aircontrol.daemon.approval.ApprovalBroker
import dev.aircontrol.daemon.agent.acp.AcpApproval
import dev.aircontrol.daemon.agent.acp.AcpSession
import dev.aircontrol.daemon.protocol.AirMessage
import dev.aircontrol.daemon.protocol.ApprovalRequest
import dev.aircontrol.daemon.protocol.encodeMessage
import io.ktor.websocket.Frame
import dev.aircontrol.daemon.agent.acp.AcpTranscriptEntry
import dev.aircontrol.daemon.protocol.AcpEvent
import dev.aircontrol.daemon.agent.acp.AcpClientState


internal suspend fun DaemonServer.pushToClient(message: AirMessage): Boolean {
    if (clients.isEmpty()) {
        // ⚠️ **必须说一声。** 原来这里静默 return false ——
        // 于是"推了但一台手机都没连"和"推成功了"在日志里长得一样，
        // 而现场表现是"手机不动了"，查起来只能靠猜。
        println("[daemon] 推送 ${message::class.simpleName}：没有在线手机")
        return false
    }
    val text = Frame.Text(encodeMessage(message))
    var any = false
    var lastError: String? = null
    for (ws in clients.toList()) {
        // 每台单独兜：一台坏掉不该影响其它台
        runCatching { ws.send(text) }
            .onSuccess { any = true }
            .onFailure { lastError = "${it::class.simpleName}: ${it.message}" }
    }
    if (!any) {
        // 全发失败 = 通道其实已经坏了。**不能静默**：
        // 否则"事件推不出去"表现成"手机一言不发"，极难定位。
        println(
            "[daemon] 推送 ${message::class.simpleName} 全失败（${clients.size} 台）：$lastError",
        )
    }
    return any
}


internal suspend fun DaemonServer.bridgeAcpApproval(approval: AcpApproval): String? {
    // 没手机在线就**立刻**说"没意见"，别让 agent 白等一个超时 ——
    // 与钩子桥同一条规则。空等 45 秒在界面上就是"卡住了"。
    if (clients.isEmpty()) {
        println("[daemon] ACP 审批：没有手机在线，交还 CLI 自己处理（${approval.tool}）")
        return null
    }
    println("[daemon] ACP 审批：${approval.tool}（选项 ${approval.options.map { it.kind }}）")
    val id = "acp-${System.nanoTime()}"
    // 一个"仅此一次"都没有 → 用户按下去后果是**永久的**，界面必须在卡上写明
    val hasOnce = approval.options.any {
        it.kind == "allow_once" || it.kind == "reject_once"
    }
    val answer = broker.awaitDecision(id) {
        pushToClient(
            ApprovalRequest(
                id = id,
                tool = approval.tool,
                detail = approval.detail,
                deadlineMs = ApprovalBroker.DEFAULT_TIMEOUT_MS,
                toolCallId = approval.toolCallId,
                options = approval.options.map {
                    dev.aircontrol.daemon.protocol.ApprovalOptionInfo(it.id, it.name, it.kind)
                },
                alwaysOnly = approval.options.isNotEmpty() && !hasOnce,
            ),
        )
    }
    // 旧客户端只回 allow：按 kind 兜底映射；新客户端回原始 optionId。
    return answer?.let { a ->
        a.optionId?.takeIf { id -> approval.options.any { it.id == id } }
            ?: AcpSession.pickOptionId(approval.options, a.allow)
    }
}

/** Claude hook / Codex 仍只需要 allow/reject 布尔。 */
internal suspend fun DaemonServer.bridgeBooleanApproval(approval: AcpApproval): Boolean? {
    if (clients.isEmpty()) return null
    println("[daemon] 审批：${approval.tool}（布尔路径）")
    val id = "bool-${System.nanoTime()}"
    val answer = broker.awaitDecision(id) {
        pushToClient(
            ApprovalRequest(
                id = id,
                tool = approval.tool,
                detail = approval.detail,
                deadlineMs = ApprovalBroker.DEFAULT_TIMEOUT_MS,
                toolCallId = approval.toolCallId,
                options = approval.options.map {
                    dev.aircontrol.daemon.protocol.ApprovalOptionInfo(it.id, it.name, it.kind)
                },
                alwaysOnly = approval.options.isNotEmpty() &&
                    approval.options.none { it.kind == "allow_once" || it.kind == "reject_once" },
            ),
        )
    }
    return answer?.allow
}


internal suspend fun DaemonServer.pushAcpEvent(entry: AcpTranscriptEntry) {
    // 只打前若干条：事件是"边来边推"的，全打会把日志刷掉，
    // 但**一条都不打**的话现场只能靠猜（这次就是这么卡住的）
    if (acpEventLogCount < ACP_EVENT_LOG_LIMIT) {
        acpEventLogCount++
        println("[daemon] ACP 事件 ${entry.kind}：${entry.text?.take(60) ?: ""}")
    }
    pushToClient(entry.toWire())
}


internal suspend fun DaemonServer.pushAcpWire(event: AcpEvent) {
    if (acpEventLogCount < ACP_EVENT_LOG_LIMIT) {
        acpEventLogCount++
        println("[daemon] 结构化事件 ${event.kind}：${event.text?.take(60) ?: ""}")
    }
    pushToClient(event)
}


internal suspend fun DaemonServer.pushAcpState(state: AcpClientState) {
    pushToClient(state.toWire())
}
