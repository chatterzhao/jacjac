package dev.aircontrol.daemon.agent

import dev.aircontrol.daemon.protocol.HostRuntimes
import dev.aircontrol.daemon.protocol.HostTasks
import dev.aircontrol.daemon.protocol.RuntimeDto
import dev.aircontrol.daemon.protocol.TaskApprove
import dev.aircontrol.daemon.protocol.TaskDto
import dev.aircontrol.daemon.protocol.TaskNew

/**
 * **AHP 任务层**：把帧翻译成 [TaskRegistry] / [RuntimeCatalog] 的动作 ✓（2026-10-29 加 ✓）。
 *
 * ## 为什么单独一层（而不是塞进 DaemonServer 的 when 里）
 *
 * `DaemonServer` 那条 `when (msg)` 已经很长了 ✓；而这一层**完全可以离线测** ✓：
 * 给一个 probe ✓、喂几条帧 ✓、断言回什么 ✓ —— 不需要 socket、不需要 GUI ✓。
 *
 * ⚠️ **这里不碰网络** ✗：回包由调用方 `sendJson` ✓（见 DaemonServer ✓）。
 * ⚠️ **运行时探测是注入的** ✓：真实实现去查 PATH ✓；测试给 map ✓。
 */
class HostTaskService(
    private val registry: TaskRegistry = TaskRegistry(),
    // ⚠️ 默认就是**真的去探** ✓（2026-10-30 改 ✓）——以前是 `{ null }` ✗ ⇒ 界面永远"全不可用" ✗
    private val probe: (String) -> RuntimeHealth? = RuntimeProbe::probe,
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    fun runtimesFrame(): HostRuntimes = HostRuntimes(
        RuntimeCatalog.build(probe).map {
            RuntimeDto(
                id = it.id,
                name = it.name,
                protocol = it.protocol.name.lowercase(),
                health = it.health.name.lowercase(),
                reason = it.reason,
                version = it.version,
            )
        },
    )

    fun tasksFrame(): HostTasks = HostTasks(registry.list().map(::toDto))

    /** 建任务并**立刻开第一轮** ✓（用户的动作是"发第一条"，不是"建个空壳" ✓）。 */
    fun newTask(msg: TaskNew): HostTasks {
        val t = registry.create(msg.title, msg.host, msg.runtimeId, msg.model)
        registry.startAttempt(t.id, msg.runtimeId, msg.model)
        return tasksFrame()
    }

    /** 审批 ✓：`requestId` 保证多端只生效一次 ✓（`TaskRegistry.approve` 的去重 ✓）。 */
    fun approve(msg: TaskApprove): HostTasks {
        registry.approve(msg.taskId, msg.requestId, msg.allow)
        return tasksFrame()
    }

    /** 供上层（ACP 侧）通知状态变化 ✓；返回是否真的转了 ✓。 */
    fun askApproval(taskId: String, requestId: String): Boolean =
        registry.askApproval(taskId, requestId) != null

    fun finish(taskId: String, outcome: AttemptOutcome, summary: String = ""): Boolean =
        registry.finishAttempt(taskId, outcome, summary) != null

    fun registryForTests(): TaskRegistry = registry

    private fun toDto(t: Task) = TaskDto(
        id = t.id,
        title = t.title,
        host = t.host,
        runtimeId = t.runtimeId,
        model = t.model,
        state = t.state.name.lowercase(),
        attempts = t.attempts.size,
        canSwitchRuntime = t.canSwitchRuntime,
        evidence = t.evidence,
    )
}
