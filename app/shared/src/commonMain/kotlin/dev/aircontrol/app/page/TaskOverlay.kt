package dev.aircontrol.app.page

import com.tencent.kuikly.core.base.Border
import com.tencent.kuikly.core.base.BorderStyle
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.velse
import com.tencent.kuikly.core.directives.vfor
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.layout.FlexJustifyContent
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.view.SafeAreaPadding

/**
 * **任务视图**（2026-10-29 加 ✓，规范见 `docs/design/ui-ux-spec.md` §3.1/§3.3）。
 *
 * ## 为什么先做成"浮层"而不是第四个 pane ✗✓
 *
 * 现在是三视图（终端 / 屏幕 / 转录）✓，第四个 pane 要动 `body()` 的布局与所有尺寸分支 ✗ ——
 * 而这一屏**还没有数据链路**（AHP 帧刚接上 ✓，客户端还没接线 ✗）。
 * ⇒ 先做成**整页浮层** ✓：结构独立 ✓、能单独截屏评 ✓、接线时只换数据源 ✓。
 *
 * ## 这一屏只回答一件事 ✓
 *
 * 「**有哪些任务、我要不要动手**」✓ —— 所以每张卡只有：标题 / `runtime · model` / 状态 chip ✓，
 * 没有按钮堆 ✗（点进去才动手 ✓）。
 */
internal fun ViewContainer<*, *>.taskOverlay(ctx: ConsoleCtx, pageW: Float, pageH: Float) {
    vif({ ctx.tasksOpen }) {
        View {
            attr {
                absolutePosition(0f, 0f)
                size(pageW, pageH)
                backgroundColor(Ds.Color2.bg)
                flexDirectionColumn()
                // ⚠️⚠️ **必须让开系统界面** ✗✓（2026-10-30 截图抓到的 ✓）：
                //   第一版没加安全区 ⇒ 标题「任务」**压在状态栏时间上** ✓、
                //   「关闭」压着电池图标 ✓（截图 `/tmp/t4.png` ✓）。抽屉那边早就这么做了 ✓。
                val ins = pagerData.safeAreaInsets
                val pad = SafeAreaPadding.around(0f, ins.top, ins.left, ins.bottom, ins.right)
                padding(top = pad[0], left = pad[1], bottom = pad[2], right = pad[3])
            }
            // ── 顶部：标题 + 关闭 ────────────────────────────────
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
            // ── 列表 / 空态 ─────────────────────────────────────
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
                        vfor({ ctx.uiTasks }) { t ->
                            View {
                                attr {
                                    flexDirectionColumn()
                                    padding(Ds.Space.lg)
                                    borderRadius(Ds.Radius.card)
                                    backgroundColor(Ds.Color2.surface)
                                    marginBottom(Ds.Space.md)
                                }
                                Text {
                                    attr { text(t.title); fontSize(Ds.Type.title); color(Ds.Color2.text) }
                                }
                                Text {
                                    attr {
                                        text(t.meta)
                                        fontSize(Ds.Type.caption)
                                        color(Ds.Color2.textDim)
                                        marginTop(2f)
                                    }
                                }
                                Text {
                                    attr {
                                        text(t.stateLabel)
                                        fontSize(Ds.Type.caption)
                                        color(if (t.isLive) Ds.Color2.action else Ds.Color2.textDim)
                                        marginTop(6f)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // ── 底部主行动 ─────────────────────────────────────
            View {
                attr {
                    padding(Ds.Space.md, Ds.Space.lg, Ds.Space.xl, Ds.Space.lg)
                }
                // ⚠️ **行内提示** ✗✓（2026-10-30 加 ✓，截图发现的 ✓）：
                //   原来只写 `status` ✓ ⇒ 那条渲染在键行/横幅里 ✓，**被浮层盖住** ✗ ⇒
                //   用户点「+ 新建任务」以为没反应 ✓。提示必须出现在**他正在看的这一层** ✓。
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
                            color(com.tencent.kuikly.core.base.Color.WHITE)
                        }
                    }
                    // ⚠️ 还没有运行时目录时**不要假装能建** ✗：先去"选择运行时"。
                    event { click { ctx.openRuntimePicker() } }
                }
            }
        }
        runtimePickerOverlay(ctx, pageW, pageH)
    }
}

/**
 * **选择运行时**（ui-ux-spec §3.3）—— 2026-10-30 加 ✓。
 *
 * 只列 AHP 已经报上来的（`uiRuntimes` ✓）；**一个都没有时不画假列表** ✗，
 * 直接说"还没探测到" + 该干什么 ✓（和列表页的空态同一条规矩 ✓）。
 */
internal fun ViewContainer<*, *>.runtimePickerOverlay(ctx: ConsoleCtx, pageW: Float, pageH: Float) {
    vif({ ctx.runtimePickerOpen }) {
        View {
            // ⚠️⚠️ **别再用 `pageH - 420` 算位置** ✗✓（2026-10-30 改 ✓，实测 ✓）：
            //   这一层是挂在**带安全区内边距的浮层**里的 ✓ ⇒ 绝对坐标从"内边距之后"算起 ✓，
            //   `pageH - 420` 就落到**屏幕下方看不见**的地方 ✗（我这一轮就是这样：点了没反应 ✓）。
            //   ⇒ 改成**布局**而不是坐标 ✓：整页铺满 + 内容**底部对齐**（`FLEX_END`）✓，
            //   尺寸由常量 420 给 ✓ —— 跟安全区怎么变都成立 ✓。
            attr {
                absolutePosition(0f, 0f)
                size(pageW, pageH)
                backgroundColor(Ds.Color2.tint(Ds.Color2.bg, 0.6f))
                flexDirectionColumn()
                justifyContent(FlexJustifyContent.FLEX_END)
            }
            event { click { ctx.runtimePickerOpen = false } }
            View {
                attr {
                    size(pageW, 420f)
                    backgroundColor(Ds.Color2.surface)
                    borderRadius(Ds.Radius.card)
                    padding(Ds.Space.lg)
                    flexDirectionColumn()
                }
                Text {
                    attr { text("选择运行时"); fontSize(Ds.Type.title); color(Ds.Color2.text) }
                }
                Text {
                    attr {
                        text("换运行时会在这个任务里新开一轮，保留上一轮的上下文摘要。")
                        fontSize(Ds.Type.caption)
                        color(Ds.Color2.textDim)
                        marginTop(4f)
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
                        vfor({ ctx.uiRuntimes }) { r ->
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
                                    Text {
                                        attr { text(r.name); fontSize(Ds.Type.body); color(Ds.Color2.text) }
                                    }
                                    Text {
                                        attr {
                                            text(r.statusLabel)
                                            fontSize(Ds.Type.caption)
                                            color(if (r.isUsable) Ds.Color2.action else Ds.Color2.textDim)
                                        }
                                    }
                                }
                                // ⚠️ **可用的那个要能点** ✗✓（2026-10-30 加 ✓）：
                                //   之前只有"看得见"，点下去什么都不会发生 ✗ ⇒ 永远建不出任务 ✗。
                                //   这里一行只做一件事 ✓：**可用 ⇒ 用它建任务** ✓（不可用的点了没意义 ✗）。
                                if (r.isUsable) {
                                    event {
                                        click {
                                            ctx.startTaskWith(r.id, r.name)
                                        }
                                    }
                                }
                                vif({ r.reasonLabel != null }) {
                                    Text {
                                        attr {
                                            text(r.reasonLabel.orEmpty())
                                            fontSize(Ds.Type.caption)
                                            color(Ds.Color2.textFaint)
                                            marginTop(2f)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 副标题：`2 个运行中 · 1 个等你批` ✓（ui-ux-spec §3.1 的第一行信息）。 */
internal fun ConsoleCtx.taskSubtitle(): String {
    val live = uiTasks.count { it.isLive }
    val waiting = uiTasks.count { it.state == "waiting_approval" }
    if (uiTasks.isEmpty()) return "还没有任务"
    return if (waiting > 0) "$live 个运行中 · $waiting 个等你批" else "$live 个运行中"
}

/**
 * 任务视图需要的**状态**（2026-10-29 加 ✓）—— 挂在 [ConsoleCtx] 上（同一套 observable 机制 ✓）。
 *
 * ⚠️ 数据源是 AHP 帧（`host_tasks` / `host_runtimes` ✓）；**接线在下一步** ✗ ——
 * 这一轮只把界面与状态准备好 ✓，接线之前列表就是空态 ✓（不造假数据 ✗）。
 */
/**
 * 任务视图读**哪一份**运行时目录 ✓（2026-10-30 定 ✓）。
 *
 * ⚠️⚠️ 这里踩过一次 ✗✓：AHP 帧被我写进了 `DeviceSession.hostRuntimes` ✓，
 * 而浮层读的是 `ctx.uiRuntimes` ✗ —— **两个列表、两条路** ✗ ⇒ 服务端日志明明
 * `推 host_runtimes：5 项` ✓，界面上还是"没探测到"✗。
 * ⇒ 现在**只认一份**：会话里那份 ✓（帧到哪就读哪 ✓），ctx 只做兜底 ✓。
 */
internal val ConsoleCtx.runtimesNow: List<UiRuntime>
    get() = dev.aircontrol.app.client.AirClient.active?.hostRuntimes ?: uiRuntimes

/**
 * **用某个运行时建一个任务** ✓（2026-10-30 加 ✓）。
 *
 * 现在只做到"把帧发出去 + 把面板切到任务列表" ✓；
 * 真正的对话在 ACP 那一层 ✓（这条任务视图只负责"看得见、点得动" ✓）。
 *
 * ⚠️ 标题先按运行时的名字生成 ✓（"OpenCode 任务"✓）—— 等输入框做好再让用户起名 ✓。
 */
internal fun ConsoleCtx.startTaskWith(runtimeId: String, runtimeName: String) {
    val title = runtimeName.trim().ifBlank { runtimeId }
    runtimePickerOpen = false
    dev.aircontrol.app.client.AirClient.active?.sendFrame(newTaskFrame(title, runtimeId))
    taskHint = "已发出：新建任务「$title」"
}

internal fun ConsoleCtx.openRuntimePicker() {
    // ⚠️ 还没有运行时目录时**不要假装能建任务** ✗：
    //   先把"没有可用运行时"这句给出来 ✓，等 AHP 接线后这里换成选择器 ✓。
    // ⚠️ **只有"一个都没探测到"才拦** ✗✓：
    //   有列表但全不可用时，**要让人看见原因** ✓（"没装 / 起不来 / 超时"✓）——
    //   拦在门外只会得到"点了没反应" ✗（这正是上一轮修的那个问题 ✓）。
    if (runtimesNow.isEmpty()) {
        taskHint = RUNTIME_EMPTY_HINT
        return
    }
    taskHint = ""
    runtimePickerOpen = true
}
