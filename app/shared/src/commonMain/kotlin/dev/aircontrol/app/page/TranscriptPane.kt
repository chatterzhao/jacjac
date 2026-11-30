package dev.aircontrol.app.page

// ⚠️⚠️ **这个文件是从 ConsolePage.kt 里【搬】出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：
//   「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//   「创建 goal 做好……**不是乱写成屎山**」✓
//
// ## 只搬家，不改逻辑 ✓（重构的硬规矩 ✓）
//
// 搬过来的是 `noTmuxPane` ✓。
//
// ⚠️ 除了下面两条【必要的最小改动】，函数体一个字没动 ✗：
//   ① `private` → `internal` ✓ —— 跨文件要可见 ✓
//      （新文件放在**同一个 package** 里 ✓ ⇒ 类型引用一条都不用改 ✓✓）
//   ② 把它用到的 `import` 搬过来 ✓（剪过的 ✓ —— 不用的不留 ✗）
//
// ⚠️ **不要**把别的函数顺手也挪进来 ✗ —— 一次只搬一个 ✓，一步一提交 ✓，
//    这样任何一步坏了都能单独 `git revert` ✓。
//
// ⚠️ 判据是【截图】✗ 不是「编译过」✓ —— 重构要能说出「界面一个字不变」✓。

import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vfor
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.protocol.AcpEvent


/**
 * 「这台Server服务端没有 tmux」的说明面板。
 *
 * 跟 [noDesktopPane] 一样：**说清是什么、影响什么、不影响什么、怎么办**。
 *
 * ⚠️ 措辞上刻意不用"终端用不了" —— 连接是好的、命令也能发，
 * 缺的只是**会话管理**。说成"终端坏了"会把人吓跑。
 */
internal fun ViewContainer<*, *>.noTmuxPane(ctx: ConsoleCtx, gapRight: Boolean) {
    View {
        attr {
            flex(1f)
            marginTop(Ds.Space.sm)
            marginRight(if (gapRight) 6f else 0f)
            borderRadius(Ds.Radius.control)
            backgroundColor(Ds.Color2.surface)
            justifyContentCenter()
            padding(Ds.Space.md)
        }
        Text {
            attr {
                text("没有会话可显示")
                fontSize(Ds.Type.body)
                color(Ds.Color2.text)
            }
        }
        Text {
            attr {
                text(if (ctx.executorHostName.isNotEmpty()) ctx.executorHostName else "Server服务端")
                fontSize(Ds.Type.caption)
                color(Ds.Color2.textFaint)
                marginTop(Ds.Space.xs)
            }
        }
        Text {
            attr {
                text("这台机器没装 tmux，会话管理用不了")
                fontSize(Ds.Type.caption)
                color(Ds.Color2.textDim)
                marginTop(Ds.Space.md)
            }
        }
        Text {
            attr {
                text("连上、命令、审批都不受影响")
                fontSize(Ds.Type.caption)
                color(Ds.Color2.textDim)
                marginTop(Ds.Space.xs)
            }
        }
        Text {
            attr {
                // ⚠️ **别在这里写死某一条安装命令。**
                //
                // 原来写的是 `apt install tmux` —— 而**在真 Windows 上连过来**时
                //（2026-09-22 实测），手机屏幕上就显示着这一行：
                //    想用会话：apt install tmux
                // 而 Windows 上根本没有 apt ✗。**给一条敲不通的命令，比不说更糟** ——
                // 用户会照着敲、拿到"不是内部或外部命令"，然后怀疑整套东西坏了。
                //
                // 正确的做法是**让Server服务端说**：它启动横幅里那段「环境自检」本来就是
                // **按平台**给的（macOS brew / Debian apt / Windows 走 WSL，见 Preflight.kt）。
                // 手机这边只说"去哪看"，不替对面猜它是哪个系统。
                text("想用会话：在这台机器上装 tmux")
                fontSize(Ds.Type.micro)
                color(Ds.Color2.link)
                marginTop(Ds.Space.md)
            }
        }
    }
}


// ══════════════════════════════════════════════════════════
// ★ 同簇的另外几个也搬过来了 ✓（2026-10-04 ✓）
//
// 为什么是【一簇】而不是一个一个搬 ✗✓：
//   `screenPane` 单独搬不走 ✗ —— 它依赖这几个 ✓。
//   而它们**本来就属于同一个功能**（屏幕 ✓）⇒ 一起搬才叫【高内聚】✓✓；
//   硬拆开只会得到「两个文件互相依赖」✗，比不拆更糟 ✓。
//
// ⚠️ 同样只改了 `private` → `internal` ✓，函数体一个字没动 ✗。
// ══════════════════════════════════════════════════════════

/**
 * 转录视图：结构化（ACP）会话。
 *
 * ## 这块为什么与终端分开
 *
 * 终端那条路是"CLI 原样的界面 + 按键注入"；这条是"事件流 + 可点的审批 +
 * 多媒体输入"。同一个 CLI 只能走其中一条 —— ACP 的进程是我们按协议
 * 自己起的，根本不在 tmux 里。
 *
 * ## 为什么没打开时不能只画一块空白
 *
 * 空白看起来就是"坏了"。所以这里**直接给出可点的入口**（只列标了 ✦ 的
 * 那些）+ 一句为什么。用户不需要回到别处去找怎么开。
 */
internal fun ViewContainer<*, *>.transcriptPane(ctx: ConsoleCtx) {
    val st = ctx.acpState

    // ── 还没打开结构化会话 ────────────────────────────────────────────────
    vif({ !ctx.canPrompt() }) {
        View {
            attr {
                flex(1f)
                // ⚠️⚠️ **给空态一个最小高度** ✗✓（2026-10-26 加 ✓，由 E2E 抓到 ✓）：
                //   三视图同开（终端＋截图＋屏幕）时，这一格只剩约 130pt ✗ ⇒
                //   **CLI 列表被裁掉、条目点不动** ⇒ 结构化会话根本起不来 ✓
                //   （`acp/approval` 就是被这一步挡住的 ✓）。
                //   `flex(1f)` 保留（独占视图时仍填满 ✓），只在空间不够时由它托底 ✓；
                //   内容总高超出页面时，外层 Scroller 负责滚 ✓。
                minHeight(280f)
                flexDirectionColumn()
                marginTop(Ds.Space.sm)
                padding(Ds.Space.md)
                backgroundColor(Ds.Color2.surface)
                borderRadius(Ds.Radius.card)
            }
            Text {
                attr {
                    text("还没有结构化会话")
                    fontSize(Ds.Type.body)
                    color(Ds.Color2.text)
                    marginBottom(Ds.Space.xs)
                }
            }
            Text {
                attr {
                    text(
                        "结构化会话走事件流：它的输出一块一块地来，批准也能直接点，" +
                            "不用在终端里找提示。" +
                            "下面这些 CLI 已验证支持（带 ✦），点一下就开：",
                    )
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.textDim)
                }
            }
            View {
                attr { flexDirectionColumn(); marginTop(Ds.Space.sm) }
                // ⚠️ **必须 `vfor`，不能 `for`** ✗✓（2026-10-23 真机）：
                //   `agents` 是握手**之后**才到的 observableList；构建期 `for`
                //   在空列表上算一次就完了 ⇒ 数据到了芯片也不出来。
                // 只列**已验证支持结构化**的 —— 列一个点了会回落到终端的，
                // 用户会以为这个视图坏了（而其实是"这个 CLI 不支持"）。
                // ⚠️ 过滤必须放在 `vfor` 的 creator 外面：creator 内每个 item
                // 必须且只能产出一个孩子节点，放 `if` 会直接崩（2026-10-23 实测）。
                vfor({ ctx.agents }) { agent ->
                    // creator 必须**恰好一个**孩子 ⇒ 外面包一层 View；
                    // 不支持结构化的那种给 0 高，不占位置。
                    View {
                        attr { if (!agent.acp) height(0f) }
                        vif({ agent.acp }) { structuredChip(agent, ctx) }
                    }
                }
                // 一个都没有：说清"这台机器上还没有已验证的"，而不是留一片空
                vif({ ctx.agents.none { it.acp } }) {
                    Text {
                        attr {
                            text(
                                "这台机器上还没有已验证支持结构化的 CLI。" +
                                    "用「打开」里的其它 CLI 会走终端 —— 一样能用。",
                            )
                            fontSize(Ds.Type.caption)
                            color(Ds.Color2.textFaint)
                        }
                    }
                }
            }
        }
    }

    // ── 有会话 ────────────────────────────────────────────────────────────
    vif({ ctx.canPrompt() }) {
        View {
            // 同一条理由：有会话时这一格也可能被压到几十 pt ⇒ 给个下限 ✓
            attr { flex(1f); minHeight(240f); flexDirectionColumn(); marginTop(Ds.Space.sm) }

            // ⚠️ **这段说明必须待在这个 `flex(1f)` 容器**里面**。**
            //
            // 我第一版把它写成了这个 View 的**兄弟节点**（在 vif 里、View 之前）——
            // 而原来这个分支里**只有这个 View**。父容器是 `flexDirectionRow`，
            // 多出来的那个兄弟 Text 会**挤掉 View 的空间**，于是状态条/转录/输入框
            // **整块都不见了**，只有说明那行还在。
            // 教训：往一个已经排好的 flex 容器里"加一行说明"，
            // 要加在**容器内**，不是容器外 —— 否则动的是布局，不是内容。
            vif({ ctx.acpState == null }) {
                Text {
                    attr {
                        text(
                            "Claude 没有结构化会话，走的是它官方的一次性问答（只读）：" +
                                "可以问、可以看回答与这一轮花了多少；" +
                                "工具审批不在这条路上 —— 要审批请用支持结构化的 CLI。",
                        )
                        fontSize(Ds.Type.caption)
                        color(Ds.Color2.textDim)
                        marginBottom(Ds.Space.sm)
                    }
                }
            }

            // ① 状态条：这是"会话现在是什么样"，不是"某条消息"
            acpStatusBar(ctx, st)

            // ①.5 命令面板：agent 自己声明的斜杠命令
            acpCommandPalette(ctx)

            // ①.6 计划清单：agent 说它打算做几步、现在做到哪
            acpPlanList(ctx)

            // ② 转录：一块一块滚上去
            transcriptStream(ctx)

            // ③ 输入区
            acpComposer(ctx, st)
        }
    }
}

/**
 * 转录区：一块一块滚上去。
 *
 * 用 `Scroller` + `maxHeight` 而不是 `flex(1f)` —— Kuikly 的 `flex(1f)` 只
 * grow 不 shrink，Scroller 会按**内容高度**撑开，比页面还高就滚不动了
 *（这个坑在 `sessionDrawer` / `settingsOverlay` 里都踩过，注释还在）。
 */
internal fun ViewContainer<*, *>.transcriptStream(ctx: ConsoleCtx) {

    // Server服务端明确说“还没有结构化会话 / 这一轮失败”时，**必须显示**。
    // 以前它只在 onProtocolError 里被丢掉，用户看到的是“发了没反应”。
    vif({ ctx.acpNote.isNotBlank() }) {
        Text {
            attr {
                text(ctx.acpNote)
                fontSize(Ds.Type.caption)
                color(Ds.Color2.warning)
                marginTop(Ds.Space.sm)
            }
        }
    }

    vif({ ctx.acpEvents.isEmpty() && ctx.acpNote.isBlank() }) {
        Text {
            attr {
                text("正在等它开口…（上面输入框发一句；@ 可以找文件）")
                fontSize(Ds.Type.caption)
                color(Ds.Color2.textFaint)
                marginTop(Ds.Space.sm)
            }
        }
    }

    vif({ ctx.acpEvents.isNotEmpty() }) {
        Scroller {
            ref { ctx.acpScrollerRef = it }
            attr {
                // 上限负责"长了能滚"，内容少时不留一大块白
                maxHeight(430f)
                minHeight(120f)
                marginTop(Ds.Space.sm)
                padding(Ds.Space.sm)
                backgroundColor(Ds.Color2.bg)
                borderRadius(Ds.Radius.control)
            }
            View {
                attr { flexDirectionColumn() }
                // 直接从 DeviceSession 读，**不走局部变量** ——
                // Kuikly 只把 attr{}/vif{} 里的读取算作依赖，用普通参数传进来
                // 列表不会随新事件重组（`tabButton` 的文案踩过同一个坑）。
                for (e in ctx.acpEvents) {
                    transcriptRow(e, ctx)
                }
            }
        }
    }
}

/**
 * 一条转录事件。
 *
 * **按类型分开渲染**，不混成一段：思考、正文、工具卡片在界面上是三种东西，
 * 混在一起用户分不清"哪句是它在想、哪句是它给我的结论"。
 * 官方 v1 的 11 个变体在 [acpEventStyle] 里统一处置。
 */
internal fun ViewContainer<*, *>.transcriptRow(e: AcpEvent, ctx: ConsoleCtx) {
    val style = acpEventStyle(e.kind)
    val isTool = e.kind == "tool_call" || e.kind == "tool_call_update"
    vif({ style.visible }) {
        View {
            attr {
                flexDirectionColumn()
                marginBottom(4f)
                // ⚠️ 底色和 padding 必须加在**外层 View** 上：
                // Kuikly 的 `Text` 没有 `padding`（编译期就报 Unresolved）。
                // 有了这层底，工具卡片一眼能看出"这是个动作"而不是"一段话"。
                if (isTool) {
                    backgroundColor(Ds.Color2.surface)
                    padding(4f)
                    borderRadius(4f)
                }
            }
            Text {
                attr {
                    text(style.prefix)
                    fontSize(10f)
                    color(style.color)
                }
            }
            Text {
                attr {
                    text(if (e.text.isNullOrEmpty()) "…" else e.text!!)
                    fontSize(if (e.kind == "agent_thought_chunk") 11f else Ds.Type.caption)
                    color(style.color)
                }
            }
            // 工具卡片的状态：跑着呢 / 跑完了 / 失败了
            vif({ !e.status.isNullOrEmpty() && (e.kind == "tool_call" || e.kind == "tool_call_update") }) {
                Text {
                    attr {
                        val p = if (e.taskId != null) ctx.taskApproval else ctx.pendingApproval
                        // ACP 各 agent 对 toolCallId 的填法不完全一致（opencode 有时
                        // 只给在 permission.toolCall 里，旧版甚至没有）。id 对不上时
                        // 用“当前只有一条待批 + 同一工具文本”兜底，避免把“等批准”误报成“跑着呢”。
                        val waiting = e.status == "in_progress" && p != null &&
                            (p.toolCallId.isNotBlank() && p.toolCallId == e.toolCallId ||
                                p.toolCallId.isBlank() ||
                                (e.text?.contains(p.tool) == true))
                        text(acpToolStatusLabel(e.status ?: "", waiting))
                        fontSize(10f)
                        color(if (waiting) Ds.Color2.warning else acpStatusColor(e.status ?: ""))
                    }
                }
            }
        }
    }
}
