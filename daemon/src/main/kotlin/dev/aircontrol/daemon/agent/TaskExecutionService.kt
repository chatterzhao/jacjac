package dev.aircontrol.daemon.agent

import dev.aircontrol.daemon.agent.acp.AcpApproval
import dev.aircontrol.daemon.agent.acp.AcpBusyException
import dev.aircontrol.daemon.agent.acp.AcpClient
import dev.aircontrol.daemon.agent.acp.AcpOption
import dev.aircontrol.daemon.agent.acp.AcpPromptImage
import dev.aircontrol.daemon.agent.acp.AcpSession
import dev.aircontrol.daemon.integration.AgentSpec
import dev.aircontrol.daemon.toWire
import dev.aircontrol.daemon.protocol.AcpHistory
import dev.aircontrol.daemon.protocol.AcpTurnDone
import dev.aircontrol.daemon.protocol.AirMessage
import dev.aircontrol.daemon.protocol.ApprovalOptionInfo
import dev.aircontrol.daemon.protocol.ApprovalRequest
import dev.aircontrol.daemon.protocol.TaskApprove
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class TaskExecutionService(
    private val hostTasks: HostTaskService,
    private val specForRuntime: (String) -> AgentSpec?,
    private val cwd: () -> String,
    private val scope: CoroutineScope,
    private val emit: suspend (AirMessage) -> Unit,
    private val hasClients: () -> Boolean = { true },
) {
    private class ActiveTurn {
        val cancelled = AtomicBoolean(false)
    }

    private data class PendingApproval(
        val taskId: String,
        val options: List<AcpOption>,
        val request: ApprovalRequest,
        val answer: CompletableDeferred<String?>,
    )

    private val sessions = ConcurrentHashMap<String, AcpClient>()
    private val approvals = ConcurrentHashMap<String, PendingApproval>()
    private val promptLocks = ConcurrentHashMap<String, Mutex>()
    private val activeTurns = ConcurrentHashMap<String, ActiveTurn>()
    /** 会话最近使用次序（nanoTime）——只留最近若干个 agent 子进程，避免任务多了无限堆积。 */
    private val sessionLastUsed = ConcurrentHashMap<String, Long>()

    /**
     * 退休一个任务的 agent 会话：关子进程 + 清掉所有按任务索引的状态。
     * 注意 attach 依赖 transcript，所以只在"最近会话之外"或任务取消时调，
     * 不带 taskId 的历史在 [attach] 里仍能拿到。
     */
    private fun retireSession(taskId: String) {
        sessions.remove(taskId)?.let { runCatching { it.close() } }
        sessionLastUsed.remove(taskId)
        activeTurns.remove(taskId)
        approvals.values.filter { it.taskId == taskId }.forEach { approvals.remove(it.request.id) }
    }

    /** 保住最近 MAX_SESSIONS 个会话，其余按最久未用关掉（有在跑/等审批的不动）。 */
    private fun trimSessions(keepTaskId: String) {
        val excess = sessions.size - MAX_SESSIONS
        if (excess <= 0) return
        val busy = activeTurns.keys + approvals.values.map { it.taskId }
        sessionLastUsed.entries
            .filter { it.key != keepTaskId && it.key !in busy }
            .sortedBy { it.value }
            .take(excess)
            .forEach { retireSession(it.key) }
    }

    suspend fun prompt(taskId: String, text: String, images: List<dev.aircontrol.daemon.protocol.AcpImage>) {
        if (text.isBlank() && images.isEmpty()) throw IllegalArgumentException("任务内容不能为空")
        val lock = promptLocks.computeIfAbsent(taskId) { Mutex() }
        if (!lock.tryLock()) throw AcpBusyException("这一轮还在跑")
        try {
            val task = hostTasks.task(taskId) ?: throw IllegalArgumentException("任务不存在：$taskId")
            if (!hostTasks.startAttempt(taskId, task.runtimeId, task.model)) throw AcpBusyException("这一轮还在跑")
            val active = ActiveTurn()
            activeTurns[taskId] = active
            emit(hostTasks.tasksFrame())
            try {
                val agent = ensureSession(taskId, task.runtimeId)
                if (agent.state().authRequired.isNotEmpty()) {
                    throw IllegalStateException("运行时需要先登录：${agent.state().authRequired.joinToString { it.name }}")
                }
                if (images.isNotEmpty() && !agent.state().promptImage) {
                    throw IllegalArgumentException("这个运行时没报图片输入能力，图片没有发出去")
                }
                val turn = agent.send(
                    text,
                    images.map { AcpPromptImage(it.dataBase64, it.mimeType) },
                    canSend = { !active.cancelled.get() && hostTasks.task(taskId)?.state == TaskState.RUNNING },
                )
                val stopReason = if (active.cancelled.get() || hostTasks.task(taskId)?.state == TaskState.CANCELLED) {
                    "cancelled"
                } else {
                    turn.stopReason
                }
                val outcome = when (stopReason) {
                    "end_turn" -> AttemptOutcome.OK
                    "cancelled" -> AttemptOutcome.CANCELLED
                    else -> AttemptOutcome.FAILED
                }
                hostTasks.finish(taskId, outcome, stopReason)
                emit(AcpTurnDone(stopReason, taskId))
            } catch (e: Exception) {
                if (active.cancelled.get() || hostTasks.task(taskId)?.state == TaskState.CANCELLED) {
                    hostTasks.finish(taskId, AttemptOutcome.CANCELLED, "用户取消")
                    emit(AcpTurnDone("cancelled", taskId))
                } else {
                    // 快照里已经带 failed 状态；不再 throw，避免外层再推一条 Error 造成双重通知。
                    // AcpBusyException / IllegalArgumentException 是调用方的"快速拒绝"，仍上抛。
                    hostTasks.finish(taskId, AttemptOutcome.FAILED, e.message ?: "任务执行失败")
                    emit(AcpTurnDone("failed", taskId))
                    if (e is AcpBusyException || e is IllegalArgumentException) throw e
                }
            } finally {
                activeTurns.remove(taskId, active)
                emit(hostTasks.tasksFrame())
            }
        } finally {
            lock.unlock()
        }
    }

    suspend fun cancel(taskId: String) {
        activeTurns[taskId]?.cancelled?.set(true)
        sessions[taskId]?.cancelTurn()
        approvals.values.filter { it.taskId == taskId }.forEach {
            approvals.remove(it.request.id)
            it.answer.complete(null)
        }
        hostTasks.finish(taskId, AttemptOutcome.CANCELLED, "用户取消")
        emitSnapshot(taskId)
    }

    suspend fun approve(taskId: String, requestId: String, allow: Boolean, optionId: String?): Boolean {
        val pending = approvals[requestId] ?: return false
        if (pending.taskId != taskId) return false
        val optionKindAllows: (String) -> Boolean? = { kind ->
            when {
                kind.startsWith("allow") -> true
                kind.startsWith("reject") -> false
                else -> null
            }
        }
        val selected = if (optionId == null) {
            // 挑出来的选项必须与 allow 同向：兜底"第一个"可能是 reject，却被当成 allow 送出去。
            val picked = AcpSession.pickOptionId(pending.options, allow) ?: return false
            val pickedOption = pending.options.firstOrNull { it.id == picked } ?: return false
            val pickedAllows = optionKindAllows(pickedOption.kind)
            if (pickedAllows != null && pickedAllows != allow) return false
            picked
        } else {
            val option = pending.options.firstOrNull { it.id == optionId } ?: return false
            val optionAllows = optionKindAllows(option.kind)
            if (optionAllows != null && optionAllows != allow) return false
            option.id
        }
        if (!hostTasks.approveOnce(TaskApprove(taskId, requestId, allow, optionId))) return false
        approvals.remove(requestId)
        if (!allow) {
            activeTurns[taskId]?.cancelled?.set(true)
            sessions[taskId]?.cancelTurn()
        }
        pending.answer.complete(selected)
        emitSnapshot(taskId)
        return true
    }

    suspend fun attach(taskId: String) {
        val agent = sessions[taskId] ?: return
        emit(agent.state().toWire().copy(taskId = taskId))
        emit(AcpHistory(agent.spec.command, agent.transcript().map { it.toWire().copy(taskId = taskId) }, taskId))
        approvals.values.filter { it.taskId == taskId }.forEach { emit(it.request) }
    }

    fun close() {
        sessions.values.forEach { runCatching { it.close() } }
        sessions.clear()
        approvals.values.forEach { it.answer.complete(null) }
        approvals.clear()
        activeTurns.values.forEach { it.cancelled.set(true) }
        activeTurns.clear()
        promptLocks.clear()
    }

    private suspend fun ensureSession(taskId: String, runtimeId: String): AcpClient {
        sessions[taskId]?.let {
            sessionLastUsed[taskId] = System.nanoTime()
            return it
        }
        val spec = specForRuntime(runtimeId) ?: throw IllegalArgumentException("运行时不支持 ACP：$runtimeId")
        if (!spec.hasAcp) throw IllegalArgumentException("${spec.label} 当前没有已验证的 ACP 接入")
        val agent = AcpClient(
            spec = spec,
            cwd = cwd(),
            scope = scope,
            onApproval = { requestApproval(taskId, it) },
            onEvent = { emit(it.toWire().copy(taskId = taskId)) },
            onState = { emit(it.toWire().copy(taskId = taskId)) },
        )
        sessions[taskId] = agent
        sessionLastUsed[taskId] = System.nanoTime()
        trimSessions(keepTaskId = taskId)
        return try {
            agent.open(spec.env)
            if (agent.state().authRequired.isNotEmpty()) {
                throw IllegalStateException("运行时需要先登录：${agent.state().authRequired.joinToString { it.name }}")
            }
            emit(agent.state().toWire().copy(taskId = taskId))
            emit(AcpHistory(spec.command, emptyList(), taskId))
            agent
        } catch (e: Exception) {
            sessions.remove(taskId, agent)
            runCatching { agent.close() }
            throw e
        }
    }

    private suspend fun requestApproval(taskId: String, approval: AcpApproval): String? {
        if (!hasClients()) {
            activeTurns[taskId]?.cancelled?.set(true)
            sessions[taskId]?.cancelTurn()
            return null
        }
        val requestId = "task-${taskId}-${System.nanoTime()}"
        if (!hostTasks.askApproval(taskId, requestId)) {
            activeTurns[taskId]?.cancelled?.set(true)
            sessions[taskId]?.cancelTurn()
            return null
        }
        val answer = CompletableDeferred<String?>()
        val request = ApprovalRequest(
            id = requestId,
            tool = approval.tool,
            detail = approval.detail,
            deadlineMs = APPROVAL_TIMEOUT_MS,
            toolCallId = approval.toolCallId,
            options = approval.options.map { ApprovalOptionInfo(it.id, it.name, it.kind) },
            alwaysOnly = approval.options.isNotEmpty() && approval.options.none {
                it.kind == "allow_once" || it.kind == "reject_once"
            },
            taskId = taskId,
        )
        approvals[requestId] = PendingApproval(taskId, approval.options, request, answer)
        emit(hostTasks.tasksFrame())
        emit(request)
        val decision = withTimeoutOrNull(APPROVAL_TIMEOUT_MS) { answer.await() }
        if (decision == null) {
            // 超时与 approve/cancel 竞争：只有"仍是 pending 所有者"的一方收尾，
            // 否则会把手机已经批准的一轮误判成超时并 cancelTurn（winner 竞态）。
            val stillPending = approvals.remove(requestId)
            if (stillPending != null && hostTasks.timeoutApproval(taskId, requestId)) {
                activeTurns[taskId]?.cancelled?.set(true)
                sessions[taskId]?.cancelTurn()
                emit(hostTasks.tasksFrame())
            }
        }
        return decision
    }

    private suspend fun emitSnapshot(taskId: String) {
        emit(hostTasks.tasksFrame())
        attach(taskId)
    }

    private companion object {
        const val APPROVAL_TIMEOUT_MS = 45_000L
        /** 最多保留多少个任务的 agent 会话（含 transcript，供 attach 回放）。 */
        const val MAX_SESSIONS = 8
    }
}
