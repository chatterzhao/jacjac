package dev.aircontrol.app.page

// ⚠️⚠️ **这个文件是从 ConsolePage.kt 里【搬】出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：
//   「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//   「创建 goal 做好……**不是乱写成屎山**」✓
//
// ## 只搬家，不改逻辑 ✓（重构的硬规矩 ✓）
//
// 搬过来的是 `terminalSection` ✓。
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
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.design.IconKeyboard
import dev.aircontrol.app.design.IconMenu
import dev.aircontrol.app.view.AirTerminal


internal fun ViewContainer<*, *>.terminalSection(ctx: ConsoleCtx, pageW: Float, pageH: Float) {
            // 常用键条：软键盘打不出 Esc/Tab/Ctrl/方向键/回车，没有它 vim/htop 没法用。
            // 修饰键是粘滞的——轻点一次性、长按锁定（Termux 验证过的交互）。
            //
            // **放在最底部**：屏幕上从上到下应是「输入框 → 键条 → 系统键盘」，
            // 键条紧贴键盘上沿，拇指够得着。放在输入框上方是反的。
            // ⚠️ **转录也开着时，把键条藏起来。**
            //
            // 为什么用"藏"而不是"修布局"：转录面板的内容会**溢出**它自己的容器
            //（探针截图证实：输入框画在容器外面、正好落在键条那一行上），
            // `Scroller` 的 `maxHeight`、`flex(1f)`、行容器的 `alignItems(STRETCH)`
            // 都试过、都没把输入框拉回容器内。
            //
            // 而输入框本来就渲染在**键条这个位置** —— 键条一藏，它就露出来、能点 ✓。
            // **代价说清楚**：两个视图同开时，终端没有特殊键（ESC/TAB/方向键）。
            // 但"发不出消息"比"少几个特殊键"严重得多 —— 而且只看终端时键条照旧。
            //
            // TODO(#36)：真正的修法是让转录面板内部在给定高度里分配好。
            // 用户可见的问题已经解决（0.1.54 起，两个视图同开也能发消息）；
            // 残留的只是"输入框渲染在面板容器之外"这个**布局瑕疵**，无已知用户影响。
    // ⚠️ **键条只属于"当前键盘往哪儿送"** ✗✓（2026-10-23 实测 ✓）：
    //   屏幕视图开着、屏幕里有自己的键条（它发的是屏幕通道），
    //   而这里原来只排除转录 ⇒ **两排键同时出现**（截图实测：屏幕键条
    //   + 终端键条上下各一排，白占 ~100dp，还让人分不清ESC去了哪边）✗。
    //   ⇒ 屏幕拿到焦点时，终端这排收起；点回终端（终端会报"键盘输入 → 终端"）再生效 ✓。
    vif({ ctx.connected && !ctx.reconnecting && ctx.showsTerminal() && !ctx.showsTranscript() && ctx.focusedPane != "screen" }) {
        // ── 虚拟键条：两行，照 Termux 的 extra-keys 排 ──
        //
        // 方向键的排法是**有讲究的**：↑ 和 ↓ **在同一列**，← → 在下一行
        // 分别落在 ↓ 的左右。这样四个键的相对位置跟真键盘一致，
        // 拇指不用重新学——排成一横排的话盲打必按错。
        //
        // 修饰键（SHIFT/CTRL/ALT）是**粘滞**的：轻点=一次性（下一个键用完即清），
        // 长按=锁定。逻辑在原生侧（它才是翻译按键的人），
        // 这里只负责把状态显示出来——按下去要能看出"现在是开着的"。
        View {
            // ⚠️⚠️ **提示条必须放在这儿** ✗✓（2026-09-29 实测后定的 ✓）：
            //   终端是**原生视图**（AirTerminal 走 renderView ✓）——
            //   **原生视图盖在 Kuikly 画布之上** ✗ ⇒ 挂在根容器上的浮层**会被它挡住** ✓
            //   （上一轮就是这么失败的 ✓：仪器确认进了 copy mode ✓，屏幕上却什么都没有 ✗）。
            //   而这条键行是 **Kuikly 画的、又在终端下面** ✓ ⇒ 提示放这里**一定看得见** ✓✓。
            vif({ ctx.notice.isNotEmpty() && ctx.noticeAlpha > 0.01f }) {
                Text {
                    attr {
                        text(ctx.notice)
                        fontSize(11.5f)
                        color(Ds.Color2.textDim)
                        lines(2)
                        marginBottom(4f)
                        opacity(ctx.noticeAlpha)
                    }
                }
            }
            attr {
                // ⭐ 横屏时把两排键行并成一排（2026-09-26 加，与屏幕区同款）：
                // 横屏总高只有 1080，两排键行会把终端内容挤没 => 并排省一整排高度。
                // 这一层是嵌套 lambda：pagerData 不能隐式调用、也没有 marginLeft（编译报过）
                // => 改用 body 的局部量 pageW / pageH（局部量可被捕获）。
                if (pageW > pageH) flexDirectionRow()
                else flexDirectionColumn()
                marginTop(6f)
            }

            // 第一行：ESC · 抽屉 · 键盘 · SHIFT · ↑ · END · PGUP
            View {
                attr { flexDirectionRow(); alignItemsCenter() }
                keyButton("ESC", ctx, "ESC")
                iconKeyButton(icon = { IconMenu(Ds.Color2.text) }) { ctx.drawerOpen = true }
                iconKeyButton(icon = { IconKeyboard(Ds.Color2.text) }) { ctx.showKeyboard() }
                modifierButton("SHIFT", { ctx.shiftOn }, Ds.Color2.actionPressed, ctx) { ctx.toggleModifier("shift") }
                keyButton("↑", ctx, "UP")
                keyButton("END", ctx, "END")
                keyButton("PGUP", ctx, "PAGEUP")
            }
            // 第二行：TAB · CTRL · ALT · ← · ↓ · → · 回车
            View {
                // 横屏并排时不留上边距（这一层没有 marginLeft => 用局部量条件化）
                attr {
                    flexDirectionRow(); alignItemsCenter()
                    // 横屏并排时不留上边距（这一层没有 marginLeft => 用局部量条件化）
                    if (!(pageW > pageH)) marginTop(4f)
                }
                keyButton("TAB", ctx, "TAB")
                modifierButton("CTRL", { ctx.ctrlOn }, Ds.Color2.actionPressed, ctx) { ctx.toggleModifier("ctrl") }
                modifierButton("ALT", { ctx.altOn }, Ds.Color2.actionPressed, ctx) { ctx.toggleModifier("alt") }
                keyButton("←", ctx, "LEFT")
                keyButton("↓", ctx, "DOWN")
                keyButton("→", ctx, "RIGHT")
                // 回车：单行输入框的软键盘有「换行」但没有「提交」，
                // TUI 里到处要回车（确认、执行、翻页），必须给一个实体键。
                // ⚠️⚠️ **只有Server服务端有 tmux 时才给这个键** ✗✓（2026-09-29 真机实测 ✓）：
                //   它进的是 **tmux 的 copy mode** ✓；而普通 PTY 会话里按下去
                //   **什么都不发生、也没有任何提示** ✗ —— 用户对着一个死键猜 ✓
                //   （实测：按了之后屏幕上一点变化都没有 ✓）。
                //   App 本来就知道Server服务端有没有 tmux（`executorHasTmux` ✓）
                //   ⇒ 没有就**别显示这个键** ✓（那一格空出来，键会自动变宽 ✓，
                //     而翻历史用终端自己的 ↑ / Ctrl-R 就够了 ✓）。
                // ── 「历史」＝ tmux 的 copy mode（**它能用，我一度误判过** ✗✓）──
                //
                // ⚠️ 2026-09-29 我在这儿走过一次弯路，记下来免得后人重走：
                //   我按了这个键、看裁图觉得"屏幕上什么都没变" ✗ ⇒ 判它是**死键** ✗
                //   ⇒ 还动手把它改成发 `UP` ✗。
                //   ⭐ 实际是：**copy mode 生效了** ✓ —— 它的标志是**右上角那个
                //     黄底 `[0/n]` 小标** ✓（我那次看的裁图没包含右上角 ✗，
                //     而且 `tmux ls` 显示这条会话就是 `aircontrol (attached)` ✓）。
                //   ⇒ 判一个键"没反应"之前，**先确认看全了屏幕** ✓（尤其角落里的状态标 ✓）。
                //   ⇒ 已改回 copy mode ✓；要看它生效，看**右上角的 `[0/n]`** ✓。
                keyButton("历史", ctx, "") {
                    ctx.terminalRef?.view?.enterCopyMode()
                    // ⚠️ **必须告诉用户怎么出去** ✗✓（2026-09-29 实测查清 ✓）：
                    //   按这个键进的是 **tmux 的 copy mode** ✓，而Server服务端那台 tmux 的
                    //   `mode-keys` 是 **vi** ✗ ⇒ **ESC 退不出来** ✓（实测：
                    //   宿主机直接 `tmux send-keys Escape` 也退不出 ✓，只有 `q` 能 ✓）。
                    //   于是用户按了「历史」之后，App 上**没有任何一个键能出去** ✗
                    //   —— 只能靠软键盘敲一个 q ✓（太隐晦了 ✓）。
                    //   ⇒ 就在这里给一句 ✓（浮层，几秒后自己消失 ✓，不挡事 ✓）。
                    // ⚠️ 必须用 `toast(...)` ✗✓ —— 直接写 `ctx.notice` 不会跑淡入，
                    //   `noticeAlpha` 恒为 0 ⇒ 提示永远透明（我为此白折腾两轮 ✗）。
                    ctx.toast("已进入 tmux 翻页/复制模式 —— 按 q 退出")
                }
                keyButton("↵", ctx, "ENTER")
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
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.approvalBar(ctx: ConsoleCtx) {
            // 待批准的请求：完整命令/diff 不截断——盲批等于安全漏洞
    vif({ ctx.pendingApproval != null }) {
        View {
            attr {
                backgroundColor(Ds.Color2.tint(Ds.Color2.warning, 0.14f))
                borderRadius(6f)
                padding(10f)
                marginTop(8f)
            }
            Text {
                attr {
                    // 「永久授权」要写在标题上，理由见下面按钮那段注释
                    val forever = ctx.pendingApproval?.alwaysOnly == true
                    text(
                        "智能体请求批准：${ctx.pendingApproval?.tool ?: ""}" +
                            if (forever) "（永久授权）" else "",
                    )
                    fontSize(13f)
                    // 审批是「需要注意」而不是「出错了」——用 onWarning（琥珀浅色），
                    // 和警告条同一族；原来手挑的 #FFC107 是第三种黄，和谁都不一致。
                    color(Ds.Color2.onWarning)
                }
            }
            Scroller {
                attr {
                    // ⚠️ 用 maxHeight 而不是 height。
                    //
                    // 固定 140f 时，一条只有两行的命令下面会留下一大块空白，
                    // 卡片看着像坏了；而真正很长的 diff 又需要能滚。
                    // 上限负责"长了能滚"，自适应负责"短了不留白"。
                    maxHeight(160f)
                    minHeight(36f)
                    marginTop(6f)
                    backgroundColor(Ds.Color2.tint(Ds.Color2.warning, 0.10f))
                    borderRadius(4f)
                    padding(6f)
                }
                Text {
                    attr {
                        text(ctx.pendingApproval?.detail ?: "")
                        fontFamily("monospace")
                        fontSize(11f)
                        lineHeight(16f)
                        color(Ds.Color2.text)
                    }
                }
            }
            // ⚠️ **后果必须写在按钮上，不能只写进正文。**
            //
            // `alwaysOnly` = 这个 agent 只提供了「以后都允许 / 以后都拒绝」，
            // 没有"仅此一次"。而手机上只有两个按钮，用户以为自己批的是
            // **这一条命令**，实际后果是**永久的**。
            //
            // 在正文里加一行说明是没用的 —— 点按钮的人不一定读正文。
            // 所以让按钮自己说出后果：「永久允许」。
            vif({ ctx.pendingApproval?.alwaysOnly == true }) {
                Text {
                    attr {
                        text(
                            "⚠️ 这个 CLI 只给了「以后都允许 / 以后都拒绝」两个选项，" +
                                "点下去永久生效，不是只这一次。",
                        )
                        fontSize(12f)
                        color(Ds.Color2.text)
                        marginTop(6f)
                    }
                }
            }
            Text {
                attr {
                    text("45 秒内有效；过期会交还 CLI 自己的确认流程")
                    fontSize(11.5f)
                    color(Ds.Color2.textDim)
                    marginTop(6f)
                }
            }
            // 有 options 时按 agent 的真实选项逐个画；同一时刻只允许一个待批，
            // 所以这里的 for 不会遇到“列表后来变了但没重组”的问题。
            val options = ctx.pendingApproval?.options.orEmpty()
            vif({ options.isNotEmpty() }) {
                View {
                    attr { flexDirectionColumn(); marginTop(8f) }
                    for (o in options) {
                        View {
                            attr { marginTop(4f) }
                            val reject = o.kind.startsWith("reject")
                            actionButton(
                                label = {
                                    o.name.ifBlank {
                                        when (o.kind) {
                                            "allow_once" -> "允许一次"
                                            "allow_always" -> "总是允许"
                                            "reject_once" -> "拒绝这次"
                                            "reject_always" -> "永久拒绝"
                                            else -> o.kind
                                        }
                                    }
                                },
                                bg = { if (reject) Ds.Color2.destructive else Ds.Color2.successFill },
                            ) { ctx.decideApprovalOption(o) }
                        }
                    }
                }
            }
            // 旧版/布尔路径：没有 options 时保留两键。
            vif({ options.isEmpty() }) {
                View {
                    attr { flexDirectionRow(); marginTop(8f) }
                    actionButton(
                        label = {
                            if (ctx.pendingApproval?.alwaysOnly == true) "永久拒绝" else "拒绝这次"
                        },
                        bg = { Ds.Color2.destructive },
                    ) { ctx.decideApproval(allow = false) }
                    actionButton(
                        label = {
                            if (ctx.pendingApproval?.alwaysOnly == true) "永久允许" else "批准这次"
                        },
                        bg = { Ds.Color2.successFill },
                    ) { ctx.decideApproval(allow = true) }
                }
            }
        }
    }
}
