package dev.aircontrol.app.page

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.velse
import com.tencent.kuikly.core.directives.vfor
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.layout.FlexJustifyContent
import com.tencent.kuikly.core.timer.setTimeout
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.protocol.TaskNew
import dev.aircontrol.app.view.SafeAreaPadding

internal fun ViewContainer<*, *>.taskOverlay(ctx: ConsoleCtx, pageW: Float, pageH: Float) {
    vif({ ctx.tasksOpen }) {
        View {
            attr {
                absolutePosition(0f, 0f)
                size(pageW, pageH)
                backgroundColor(Ds.Color2.bg)
                flexDirectionColumn()
                val ins = pagerData.safeAreaInsets
                val pad = SafeAreaPadding.around(0f, ins.top, ins.left, ins.bottom, ins.right)
                padding(top = pad[0], left = pad[1], bottom = pad[2], right = pad[3])
            }
            taskOverlayHeader(ctx)
            vif({ ctx.runtimePickerOpen }) {
                runtimePickerContent(ctx)
            }
            velse {
                vif({ ctx.selectedTaskId != null }) {
                    taskDetailContent(ctx)
                }
                velse {
                    taskListContent(ctx)
                    taskCreateAction(ctx)
                }
            }
        }
    }
}

private fun ViewContainer<*, *>.taskOverlayHeader(ctx: ConsoleCtx) {
    View {
        attr {
            flexDirectionRow()
            alignItemsCenter()
            justifyContent(FlexJustifyContent.SPACE_BETWEEN)
            padding(Ds.Space.lg)
        }
        View {
            attr { flexDirectionColumn() }
            Text {
                attr {
                    text("任务")
                    fontSize(22f)
                    color(Ds.Color2.text)
                }
            }
            Text {
                attr {
                    text(ctx.taskSubtitle())
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.textDim)
                    marginTop(2f)
                }
            }
        }
        View {
            attr {
                padding(Ds.Space.sm)
                borderRadius(Ds.Radius.control)
                backgroundColor(Ds.Color2.surfaceHi)
            }
            Text {
                attr { text("关闭"); fontSize(Ds.Type.body); color(Ds.Color2.text) }
            }
            event { click { ctx.tasksOpen = false } }
        }
    }
}

private fun ViewContainer<*, *>.taskListContent(ctx: ConsoleCtx) {
    vif({ ctx.uiTasks.isEmpty() }) {
        View {
            attr {
                flex(1f)
                justifyContent(FlexJustifyContent.CENTER)
                alignItemsCenter()
            }
            Text {
                attr {
                    text(TASK_EMPTY_HINT)
                    fontSize(Ds.Type.body)
                    color(Ds.Color2.textDim)
                }
            }
        }
    }
    velse {
        Scroller {
            attr { flex(1f) }
            View {
                attr { flexDirectionColumn(); padding(Ds.Space.lg) }
                vfor({ ctx.uiTasks }) { task ->
                    View {
                        attr {
                            flexDirectionColumn()
                            padding(Ds.Space.lg)
                            borderRadius(Ds.Radius.card)
                            backgroundColor(Ds.Color2.surface)
                            marginBottom(Ds.Space.md)
                        }
                        Text {
                            attr { text(task.title); fontSize(Ds.Type.title); color(Ds.Color2.text) }
                        }
                        Text {
                            attr {
                                text(task.meta)
                                fontSize(Ds.Type.caption)
                                color(Ds.Color2.textDim)
                                marginTop(2f)
                            }
                        }
                        Text {
                            attr {
                                text(task.stateLabel)
                                fontSize(Ds.Type.caption)
                                color(if (task.isLive) Ds.Color2.action else Ds.Color2.textDim)
                                marginTop(6f)
                            }
                        }
                        event { click { ctx.openTask(task.id) } }
                    }
                }
            }
        }
    }
}

private fun ViewContainer<*, *>.taskCreateAction(ctx: ConsoleCtx) {
    View {
        attr { padding(Ds.Space.md, Ds.Space.lg, Ds.Space.xl, Ds.Space.lg) }
        vif({ ctx.taskHint.isNotBlank() }) {
            Text {
                attr {
                    text(ctx.taskHint)
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.textDim)
                    marginBottom(Ds.Space.sm)
                }
            }
        }
        View {
            attr {
                height(52f)
                borderRadius(Ds.Radius.card)
                backgroundColor(Ds.Color2.action)
                alignItemsCenter()
                justifyContentCenter()
            }
            Text {
                attr {
                    text("+ 新建任务")
                    fontSize(Ds.Type.title)
                    color(Color.WHITE)
                }
            }
            event { click { ctx.openRuntimePicker() } }
        }
    }
}

internal fun ConsoleCtx.taskSubtitle(): String {
    val live = uiTasks.count { it.isLive }
    val waiting = uiTasks.count { it.state == "waiting_approval" }
    if (uiTasks.isEmpty()) return "还没有任务"
    return if (waiting > 0) "$live 个运行中 · $waiting 个等你批" else "$live 个运行中"
}

internal fun ConsoleCtx.startTaskWith(runtimeId: String, runtimeName: String) {
    val title = runtimeName.trim().ifBlank { runtimeId }
    val session = dev.aircontrol.app.client.AirClient.active
    if (session == null || session.state != dev.aircontrol.app.session.SessionState.READY) {
        taskHint = "还没连上 Server服务端，先连接再新建任务"
        return
    }
    runtimePickerOpen = false
    session.clearTaskError()
    session.sendFrame(newTaskFrame(title, runtimeId))
    taskHint = "正在新建任务「$title」…"
    val seq = ++taskCreateSeq
    setTimeout(pagerId, 10_000) {
        if (seq == taskCreateSeq && taskHint.startsWith("正在新建任务")) {
            taskHint = "任务创建超时，请检查连接后重试"
        }
    }
}

internal fun ConsoleCtx.refreshRuntimes() {
    val session = dev.aircontrol.app.client.AirClient.active
    if (session == null || session.state != dev.aircontrol.app.session.SessionState.READY) {
        taskHint = "还没连上 Server服务端，暂时不能重新检测"
        return
    }
    runtimeRefreshing = true
    session.clearTaskError()
    taskHint = "正在重新检测运行时…"
    session.refreshRuntimes()
    val seq = ++runtimeRefreshSeq
    setTimeout(pagerId, 20_000) {
        if (seq == runtimeRefreshSeq && runtimeRefreshing) {
            runtimeRefreshing = false
            taskHint = "检测超时：Server服务端没有返回，请重试"
        }
    }
}

internal fun ConsoleCtx.openRuntimePicker() {
    taskHint = ""
    dev.aircontrol.app.client.AirClient.active?.clearTaskError()
    runtimePickerOpen = true
}
