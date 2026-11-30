package dev.aircontrol.app.page

import dev.aircontrol.app.protocol.HostRuntimes
import dev.aircontrol.app.protocol.HostTasks
import dev.aircontrol.app.protocol.TaskApprove
import dev.aircontrol.app.protocol.TaskAttach
import dev.aircontrol.app.protocol.TaskDto
import dev.aircontrol.app.protocol.TaskNew

/**
 * **任务视图的纯逻辑层**（2026-10-29 加 ✓，见 `docs/three-views-and-task-model.md` §5）。
 *
 * 界面要用的三样东西都在这儿算好 ✓：**显示什么字**、**能不能点**、**发什么帧** ——
 * 这样界面层只剩"摆在哪里" ✓，而这几条都能单测 ✓。
 */
data class UiRuntime(
    val id: String,
    val name: String,
    val protocol: String,
    val health: String,
    val reason: String?,
) {
    val isUsable: Boolean get() = health == "ok" && protocol == "acp"
    /** 右侧那行状态字 ✓（**失败必须带原因** ✓，见 ui-ux-spec §3.3）。 */
    val statusLabel: String
        get() = when {
            health == "ok" && protocol != "acp" -> "仅终端"
            health == "ok" -> "可用"
            health == "unknown" -> "检测超时"
            else -> "不可用"
        }
    /** 失败或只能走终端时的第二行 ✓；可执行任务时为 null。 */
    val reasonLabel: String?
        get() = reason?.takeIf { it.isNotBlank() }
            ?: "可在终端视图使用，暂不支持任务执行".takeIf { health == "ok" && protocol != "acp" }
}

data class UiTask(
    val id: String,
    val title: String,
    val runtimeId: String,
    val model: String?,
    val state: String,
    val attempts: Int,
    val canSwitchRuntime: Boolean,
    val pendingApprovalRequestId: String? = null,
) {
    /** 状态 chip 的中文 ✓（四态 + 取消 ✓）。 */
    val stateLabel: String
        get() = when (state) {
            "running" -> "运行中"
            "waiting_approval" -> "等审批"
            "done" -> "已完成"
            "failed" -> "失败"
            "cancelled" -> "已取消"
            else -> "待开始"
        }

    val isLive: Boolean get() = state == "running" || state == "waiting_approval"
    /** 副标题：`runtime · model` ✓（模型可能没有 ✓）。 */
    val meta: String
        get() = listOfNotNull(runtimeId.ifBlank { null }, model?.takeIf { it.isNotBlank() }).joinToString(" · ")
}

fun toUiRuntimes(frame: HostRuntimes): List<UiRuntime> =
    frame.items.map { UiRuntime(it.id, it.name, it.protocol, it.health, it.reason) }

fun toUiTasks(frame: HostTasks): List<UiTask> =
    frame.items.map {
        UiTask(it.id, it.title, it.runtimeId, it.model, it.state, it.attempts, it.canSwitchRuntime, it.pendingApprovalRequestId)
    }

/** 重连后只需补发有过 attempt 的任务；idle 任务没有会话历史。 */
fun taskAttachTargets(tasks: List<TaskDto>): List<TaskAttach> =
    tasks.filter { it.attempts > 0 }.map { TaskAttach(it.id) }

/** 列表排序：**在跑的置顶** ✓（ui-ux-spec §3.1 的第一条）。 */
fun sortForList(tasks: List<UiTask>): List<UiTask> =
    tasks.sortedWith(compareByDescending<UiTask> { it.isLive }.thenBy { it.id })

/** 「+ 新建任务」发什么 ✓。 */
fun newTaskFrame(title: String, runtimeId: String, model: String? = null): TaskNew =
    TaskNew(title = title.trim(), host = "", runtimeId = runtimeId, model = model)

/** 审批回什么 ✓（`requestId` 由服务端给 ✓）。 */
fun approveFrame(taskId: String, requestId: String, allow: Boolean): TaskApprove =
    TaskApprove(taskId = taskId, requestId = requestId, allow = allow)

internal fun ConsoleCtx.taskIsBusy(): Boolean =
    taskState?.busy == true || uiTasks.any { it.id == selectedTaskId && it.isLive }

/** 空态文案 ✓（ui-ux-spec §6：一句话 + 主行动）。 */
const val TASK_EMPTY_HINT: String = "还没有任务。选一个运行时，先建一个任务。"

/** 没有可用运行时时的空态 ✓（比"列表空着"有用 ✓）。 */
const val RUNTIME_EMPTY_HINT: String = "这台电脑上还没探测到可用的 agent 运行时。装好后点「重新检测」。"
