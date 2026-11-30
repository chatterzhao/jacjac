package dev.aircontrol.app.page

import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.protocol.TaskApprove
import dev.aircontrol.app.protocol.TaskAttach
import dev.aircontrol.app.protocol.TaskCancel
import dev.aircontrol.app.protocol.TaskPrompt

internal fun ConsoleCtx.openTask(taskId: String) {
    selectedTaskId = taskId
    taskDraft = ""
    taskEvents.clear()
    taskState = null
    taskApproval = null
    taskNote = ""
    taskStop = ""
    dev.aircontrol.app.client.AirClient.active?.sendFrame(TaskAttach(taskId))
}

internal fun ConsoleCtx.sendTaskPrompt() {
    val taskId = selectedTaskId ?: return
    val draft = taskDraft
    if (draft.isBlank()) return
    val session = AirClient.active
    if (session == null || session.state != dev.aircontrol.app.session.SessionState.READY) {
        taskNote = "还没连上 Server服务端，消息没有发出"
        return
    }
    taskNote = ""
    taskDraft = ""
    runCatching { taskInputRef?.view?.setText("") }
    session.sendFrame(TaskPrompt(taskId, draft)) { error ->
        // 失败回滚只在"草稿仍是我们清空后的空串"时才做。
        // 用户在等待期间又打了新字、或切走再切回来，就把新内容覆盖掉——那是更糟的二次伤害。
        if (selectedTaskId == taskId && taskDraft.isEmpty()) {
            taskDraft = draft
            taskNote = "发送失败：$error"
            runCatching { taskInputRef?.view?.setText(draft) }
        }
    }
}

internal fun ConsoleCtx.cancelTask() {
    val taskId = selectedTaskId ?: return
    AirClient.active?.sendFrame(TaskCancel(taskId)) { error ->
        if (selectedTaskId == taskId) taskNote = "停止失败：$error"
    }
}

internal fun ConsoleCtx.approveTask(requestId: String, optionId: String?, allow: Boolean) {
    val taskId = selectedTaskId ?: return
    val approval = taskApproval ?: return
    if (approval.id != requestId) return
    taskApproval = null
    AirClient.active?.sendFrame(TaskApprove(taskId, requestId, allow, optionId)) { error ->
        // 只有仍是同一任务、且没有新审批到达时才回滚。
        // 工具卡可能连续请求多次权限；无条件塞回旧 approval 会让用户点到过期的 requestId。
        if (selectedTaskId == taskId && (taskApproval == null || taskApproval?.id == requestId)) {
            taskApproval = approval
            taskNote = "审批发送失败：$error"
        }
    }
}
