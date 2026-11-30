package dev.aircontrol.daemon.agent

/**
 * **任务模型**（AHP `host/tasks` 的数据层 ✓，2026-10-29 加 ✓）。
 *
 * 见 `docs/three-views-and-task-model.md` §2：**任务 = 会话**，而**运行时是任务的属性** ✓。
 *
 * ## 两条最容易做错的语义（都在这里用代码钉住 ✓）
 *
 * 1. **活会话不热切运行时** ✗✓：`startAttempt` 只在任务**不处于** `RUNNING` / `WAITING_APPROVAL`
 *    时允许 ✓ —— "换引擎"=**新开一轮** ✓，不是把协议状态硬套到另一个 agent 上 ✗。
 * 2. **多端审批单点生效** ✗✓：手机和桌面面板可能同时看到同一张审批卡 ✓，
 *    `approve` 必须**只有第一次**返回 true ✓（第二次是"已经被别人答了" ✓，不是错误 ✓）。
 */
data class Task(
    val id: String,
    val title: String,
    val host: String,
    val runtimeId: String,
    val model: String? = null,
    val state: TaskState = TaskState.IDLE,
    val attempts: List<TaskAttempt> = emptyList(),
    val evidence: List<String> = emptyList(),
    val createdAtMs: Long = 0,
    val updatedAtMs: Long = 0,
    val pendingApprovalRequestId: String? = null,
) {
    val currentAttempt: TaskAttempt? get() = attempts.lastOrNull()
    /** 还能不能换运行时 ✓（= 这一轮已经结束 / 还没开始 ✓）。 */
    val canSwitchRuntime: Boolean
        get() = state != TaskState.RUNNING && state != TaskState.WAITING_APPROVAL
}

enum class TaskState { IDLE, RUNNING, WAITING_APPROVAL, DONE, FAILED, CANCELLED }

data class TaskAttempt(
    val id: String,
    val runtimeId: String,
    val model: String?,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    /** 结束时的交接摘要 ✓（换运行时靠它带上文 ✓）。 */
    val summary: String = "",
)

/** 结果三态 ✓（和 `TaskState` 不是一回事：`DONE` 是"这一轮成功" ✓，`CANCELLED` 是"人停了" ✓）。 */
enum class AttemptOutcome { OK, FAILED, CANCELLED }

/**
 * 任务注册表 ✓（纯内存 + 纯函数式更新 ✓，**没有线程/IO** ✓ ⇒ 能单测 ✓）。
 *
 * ⚠️ 并发由调用方保证 ✓（Host 侧一条消息循环 ✓）；这里**故意不加锁** ✗ ——
 * 在数据层加锁会让人以为"随便从哪个线程调都行" ✓，而真正的顺序问题在消息层 ✓。
 */
class TaskRegistry(private val clock: () -> Long = { System.currentTimeMillis() }) {

    private val tasks = LinkedHashMap<String, Task>()
    private var seq = 0
    /** 每个任务已发出的审批请求 ✓ —— 用来保证"只生效一次" ✓。 */
    private val approvedRequests = mutableSetOf<String>()

    fun list(): List<Task> = tasks.values.toList()

    fun get(id: String): Task? = tasks[id]

    fun create(title: String, host: String, runtimeId: String, model: String? = null): Task {
        require(title.isNotBlank()) { "任务标题不能为空" }
        require(runtimeId.isNotBlank()) { "必须选一个运行时" }
        val id = "t" + (++seq)
        val now = clock()
        val t = Task(id, title, host, runtimeId, model, TaskState.IDLE, createdAtMs = now, updatedAtMs = now)
        tasks[id] = t
        return t
    }

    /** 是否**允许**换运行时（UI 用它决定按钮灰不灰 ✓）。 */
    fun canSwitchRuntime(id: String): Boolean = tasks[id]?.canSwitchRuntime ?: false

    /**
     * **换运行时 = 新开一轮** ✓。
     *
     * @return null = 现在不能换（任务在跑 / 在等审批 ✓）；否则返回更新后的任务 ✓
     */
    fun switchRuntime(id: String, runtimeId: String, model: String?): Task? {
        val t = tasks[id] ?: return null
        if (!t.canSwitchRuntime) return null
        val updated = t.copy(runtimeId = runtimeId, model = model, updatedAtMs = clock())
        tasks[id] = updated
        return updated
    }

    fun startAttempt(id: String, runtimeId: String, model: String?): Task? {
        val t = tasks[id] ?: return null
        if (!t.canSwitchRuntime || runtimeId.isBlank()) return null
        val now = clock()
        val attempt = TaskAttempt("a" + (t.attempts.size + 1), runtimeId, model, now)
        val updated = t.copy(
            runtimeId = runtimeId,
            model = model,
            state = TaskState.RUNNING,
            attempts = t.attempts + attempt,
            updatedAtMs = now,
            pendingApprovalRequestId = null,
        )
        tasks[id] = updated
        return updated
    }

    /** agent 发起了需要人批的动作 ⇒ 任务进入 `WAITING_APPROVAL` ✓。 */
    fun askApproval(id: String, requestId: String): Task? {
        val t = tasks[id] ?: return null
        if (t.state != TaskState.RUNNING || requestId.isBlank() || t.pendingApprovalRequestId != null) return null
        val updated = t.copy(
            state = TaskState.WAITING_APPROVAL,
            updatedAtMs = clock(),
            pendingApprovalRequestId = requestId,
        )
        tasks[id] = updated
        return updated
    }

    /**
     * 审批回复 ✓。**只有第一次生效** ✓（多端同时点只算一次 ✓）。
     *
     * @return true = 这次回复**真的**生效了；false = 已经有人答过 / 请求不存在 ✓
     */
    fun approve(id: String, requestId: String, allow: Boolean): Boolean {
        val t = tasks[id] ?: return false
        if (t.state != TaskState.WAITING_APPROVAL || t.pendingApprovalRequestId != requestId) return false
        val key = id + "/" + requestId
        if (!approvedRequests.add(key)) return false
        val now = clock()
        tasks[id] = if (allow) {
            t.copy(state = TaskState.RUNNING, updatedAtMs = now, pendingApprovalRequestId = null)
        } else {
            val attempt = t.currentAttempt?.copy(endedAtMs = now, summary = "用户拒绝审批")
            t.copy(
                state = TaskState.CANCELLED,
                attempts = if (attempt == null) t.attempts else t.attempts.dropLast(1) + attempt,
                updatedAtMs = now,
                pendingApprovalRequestId = null,
            )
        }
        return true
    }

    /** 审批超时收尾；只有当前 pending 请求仍匹配时才能取消这一轮。 */
    fun timeoutApproval(id: String, requestId: String): Task? {
        val t = tasks[id] ?: return null
        if (t.state != TaskState.WAITING_APPROVAL || t.pendingApprovalRequestId != requestId) return null
        return finishAttempt(id, AttemptOutcome.CANCELLED, "审批超时")
    }

    fun finishAttempt(id: String, outcome: AttemptOutcome, summary: String = ""): Task? {
        val t = tasks[id] ?: return null
        val cur = t.currentAttempt ?: return null
        if (t.state != TaskState.RUNNING && t.state != TaskState.WAITING_APPROVAL) return null
        val now = clock()
        val done = cur.copy(endedAtMs = now, summary = summary)
        val newState = when (outcome) {
            AttemptOutcome.OK -> TaskState.DONE
            AttemptOutcome.FAILED -> TaskState.FAILED
            AttemptOutcome.CANCELLED -> TaskState.CANCELLED
        }
        val updated = t.copy(
            state = newState,
            attempts = t.attempts.dropLast(1) + done,
            updatedAtMs = now,
            pendingApprovalRequestId = null,
        )
        tasks[id] = updated
        return updated
    }

    /** 证据链（工具卡上的「看终端 / 看屏幕」✓）。 */
    fun addEvidence(id: String, ref: String): Task? {
        val t = tasks[id] ?: return null
        val updated = t.copy(evidence = t.evidence + ref, updatedAtMs = clock())
        tasks[id] = updated
        return updated
    }
}
