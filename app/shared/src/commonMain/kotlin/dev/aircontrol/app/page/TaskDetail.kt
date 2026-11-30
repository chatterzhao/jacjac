package dev.aircontrol.app.page

import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.velse
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.layout.FlexJustifyContent
import com.tencent.kuikly.core.views.Input
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.design.Ds

internal fun ViewContainer<*, *>.taskDetailContent(ctx: ConsoleCtx) {
    View {
        attr {
            flex(1f)
            padding(Ds.Space.lg)
            flexDirectionColumn()
        }
        taskDetailHeader(ctx)
        taskDetailNotes(ctx)
        vif({ ctx.taskApproval != null }) {
            taskApprovalCard(ctx)
        }
        taskDetailMessages(ctx)
        taskDetailComposer(ctx)
    }
}

private fun ViewContainer<*, *>.taskDetailHeader(ctx: ConsoleCtx) {
    View {
        attr {
            flexDirectionRow()
            alignItemsCenter()
            justifyContent(FlexJustifyContent.SPACE_BETWEEN)
        }
        View {
            attr {
                padding(Ds.Space.sm)
                borderRadius(Ds.Radius.control)
                backgroundColor(Ds.Color2.surfaceHi)
            }
            Text { attr { text("返回"); fontSize(Ds.Type.caption); color(Ds.Color2.text) } }
            event { click { ctx.selectedTaskId = null } }
        }
        Text {
            attr {
                text(ctx.uiTasks.firstOrNull { it.id == ctx.selectedTaskId }?.title ?: "任务")
                fontSize(Ds.Type.title)
                color(Ds.Color2.text)
                flex(1f)
                marginLeft(Ds.Space.md)
            }
        }
        Text {
            attr {
                text(ctx.uiTasks.firstOrNull { it.id == ctx.selectedTaskId }?.stateLabel ?: "待开始")
                fontSize(Ds.Type.caption)
                color(
                    if (ctx.uiTasks.firstOrNull { it.id == ctx.selectedTaskId }?.isLive == true) {
                        Ds.Color2.action
                    } else {
                        Ds.Color2.textDim
                    },
                )
            }
        }
    }
}

private fun ViewContainer<*, *>.taskDetailNotes(ctx: ConsoleCtx) {
    vif({ ctx.taskNote.isNotBlank() }) {
        Text {
            attr {
                text(ctx.taskNote)
                fontSize(Ds.Type.caption)
                color(Ds.Color2.danger)
                marginTop(Ds.Space.sm)
            }
        }
    }
    vif({ ctx.taskStop.isNotBlank() }) {
        Text {
            attr {
                text("本轮结束：${ctx.taskStop}")
                fontSize(Ds.Type.caption)
                color(Ds.Color2.textDim)
                marginTop(Ds.Space.sm)
            }
        }
    }
}

private fun ViewContainer<*, *>.taskApprovalCard(ctx: ConsoleCtx) {
    View {
        attr {
            flexDirectionColumn()
            padding(Ds.Space.md)
            borderRadius(Ds.Radius.card)
            backgroundColor(Ds.Color2.surfaceHi)
            marginTop(Ds.Space.sm)
        }
        Text {
            attr {
                text(ctx.taskApproval?.tool.orEmpty().ifBlank { "工具调用需要批准" })
                fontSize(Ds.Type.body)
                color(Ds.Color2.text)
            }
        }
        Text {
            attr {
                text(ctx.taskApproval?.detail.orEmpty().ifBlank { "没有提供额外说明" })
                fontSize(Ds.Type.caption)
                color(Ds.Color2.textDim)
                marginTop(4f)
            }
        }
        vif({ ctx.taskApproval?.alwaysOnly == true }) {
            Text {
                attr {
                    text("这些选项会长期生效，请确认你信任该工具。")
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.warning)
                    marginTop(4f)
                }
            }
        }
        View {
            attr { flexDirectionRow(); marginTop(Ds.Space.sm) }
            taskApprovalButtons(ctx)
        }
    }
}

private fun ViewContainer<*, *>.taskApprovalButtons(ctx: ConsoleCtx) {
    val options = ctx.taskApproval?.options.orEmpty()
    if (options.isEmpty()) {
        actionButton("拒绝", Ds.Color2.warning) {
            ctx.taskApproval?.let { ctx.approveTask(it.id, null, false) }
        }
        actionButton("批准", Ds.Color2.action) {
            ctx.taskApproval?.let { ctx.approveTask(it.id, null, true) }
        }
        return
    }
    for (option in options) {
        val allow = option.kind.startsWith("allow")
        actionButton(
            label = { option.name.ifBlank { if (allow) "允许" else "拒绝" } },
            bg = { if (allow) Ds.Color2.action else Ds.Color2.warning },
        ) {
            ctx.taskApproval?.let { ctx.approveTask(it.id, option.id, allow) }
        }
    }
}

private fun ViewContainer<*, *>.taskDetailMessages(ctx: ConsoleCtx) {
    vif({ ctx.taskEvents.isEmpty() }) {
        View {
            attr {
                flex(1f)
                justifyContent(FlexJustifyContent.CENTER)
                alignItemsCenter()
            }
            Text {
                attr {
                    text("还没有对话。发一句话，让这个任务开始。")
                    fontSize(Ds.Type.body)
                    color(Ds.Color2.textDim)
                }
            }
        }
    }
    velse {
        Scroller {
            attr {
                flex(1f)
                minHeight(120f)
                marginTop(Ds.Space.sm)
                padding(Ds.Space.sm)
                backgroundColor(Ds.Color2.bg)
                borderRadius(Ds.Radius.control)
            }
            View {
                attr { flexDirectionColumn() }
                for (event in ctx.taskEvents) transcriptRow(event, ctx)
            }
        }
    }
}

private fun ViewContainer<*, *>.taskDetailComposer(ctx: ConsoleCtx) {
    View {
        attr { flexDirectionRow(); alignItemsCenter(); marginTop(Ds.Space.sm) }
        Input {
            attr {
                flex(1f)
                height(44f)
                backgroundColor(Ds.Color2.surface)
                borderRadius(Ds.Radius.control)
                placeholder(if (ctx.taskIsBusy()) "它还在跑…" else "给任务发一句话…")
                placeholderColor(Ds.Color2.textFaint)
                fontSize(Ds.Type.body)
                color(Ds.Color2.text)
            }
            ref {
                ctx.taskInputRef = it
                it.view?.setText(ctx.taskDraft)
            }
            event { textDidChange { ctx.taskDraft = it.text } }
        }
        vif({ ctx.taskIsBusy() }) {
            actionButton("停止", Ds.Color2.warning) { ctx.cancelTask() }
        }
        velse {
            actionButton("发送", Ds.Color2.action) { ctx.sendTaskPrompt() }
        }
    }
}
