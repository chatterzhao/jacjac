package dev.aircontrol.app.page

import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.velse
import com.tencent.kuikly.core.directives.vfor
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.layout.FlexJustifyContent
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.design.Ds

internal fun ViewContainer<*, *>.runtimePickerContent(ctx: ConsoleCtx) {
    View {
        attr {
            flex(1f)
            backgroundColor(Ds.Color2.surface)
            padding(Ds.Space.lg)
            flexDirectionColumn()
        }
        runtimePickerHeader(ctx)
        Text {
            attr {
                text("选一个运行时创建任务；首轮对话由运行时自己的能力决定。")
                fontSize(Ds.Type.caption)
                color(Ds.Color2.textDim)
                marginTop(4f)
            }
        }
        vif({ ctx.taskHint.isNotBlank() }) {
            Text {
                attr {
                    text(ctx.taskHint)
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.action)
                    marginTop(Ds.Space.sm)
                }
            }
        }
        vif({ ctx.uiRuntimes.isEmpty() }) {
            Text {
                attr {
                    text(RUNTIME_EMPTY_HINT)
                    fontSize(Ds.Type.body)
                    color(Ds.Color2.textDim)
                    marginTop(Ds.Space.lg)
                }
            }
        }
        velse {
            Scroller {
                attr { flex(1f); marginTop(Ds.Space.md) }
                vfor({ ctx.uiRuntimes }) { runtime ->
                    runtimePickerRow(runtime, ctx)
                }
            }
        }
    }
}

private fun ViewContainer<*, *>.runtimePickerHeader(ctx: ConsoleCtx) {
    View {
        attr {
            flexDirectionRow()
            alignItemsCenter()
            justifyContent(FlexJustifyContent.SPACE_BETWEEN)
        }
        Text {
            attr { text("选择运行时"); fontSize(Ds.Type.title); color(Ds.Color2.text); flex(1f) }
        }
        View {
            attr {
                width(48f)
                height(36f)
                borderRadius(Ds.Radius.control)
                backgroundColor(Ds.Color2.surfaceHi)
                alignItemsCenter()
                justifyContentCenter()
            }
            Text { attr { text("取消"); fontSize(Ds.Type.caption); color(Ds.Color2.text) } }
            event { click { ctx.runtimePickerOpen = false } }
        }
        View {
            attr {
                width(96f)
                height(36f)
                marginLeft(Ds.Space.sm)
                borderRadius(Ds.Radius.control)
                backgroundColor(Ds.Color2.surfaceHi)
                alignItemsCenter()
                justifyContentCenter()
            }
            Text {
                attr {
                    text(if (ctx.runtimeRefreshing) "检测中…" else "重新检测")
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.text)
                }
            }
            event {
                click {
                    if (!ctx.runtimeRefreshing) ctx.refreshRuntimes()
                }
            }
        }
    }
}

private fun ViewContainer<*, *>.runtimePickerRow(runtime: UiRuntime, ctx: ConsoleCtx) {
    View {
        attr {
            flexDirectionColumn()
            padding(Ds.Space.md)
            borderRadius(Ds.Radius.control)
            backgroundColor(Ds.Color2.surfaceHi)
            marginBottom(Ds.Space.sm)
        }
        View {
            attr {
                flexDirectionRow()
                alignItemsCenter()
                justifyContent(FlexJustifyContent.SPACE_BETWEEN)
            }
            Text { attr { text(runtime.name); fontSize(Ds.Type.body); color(Ds.Color2.text) } }
            Text {
                attr {
                    text(runtime.statusLabel)
                    fontSize(Ds.Type.caption)
                    color(if (runtime.isUsable) Ds.Color2.action else Ds.Color2.textDim)
                }
            }
        }
        event {
            click {
                if (runtime.isUsable) ctx.startTaskWith(runtime.id, runtime.name)
            }
        }
        vif({ runtime.reasonLabel != null }) {
            Text {
                attr {
                    text(runtime.reasonLabel.orEmpty())
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.textFaint)
                    marginTop(2f)
                }
            }
        }
    }
}
