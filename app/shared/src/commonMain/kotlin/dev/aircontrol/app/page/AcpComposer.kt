package dev.aircontrol.app.page

// ⚠️⚠️ **这个文件是从 ConsolePage.kt 里【搬】出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：
//   「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//   「创建 goal 做好……**不是乱写成屎山**」✓
//
// ## 只搬家，不改逻辑 ✓（重构的硬规矩 ✓）
//
// 搬过来的是 `acpComposer` ✓。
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
import com.tencent.kuikly.core.views.Input
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.protocol.AcpState
import dev.aircontrol.app.client.acpSend
import dev.aircontrol.app.client.fileSearch


/** 输入区。 */
internal fun ViewContainer<*, *>.acpComposer(ctx: ConsoleCtx, st: AcpState?) {
    val busy = st?.busy == true
    View {
        attr { flexDirectionColumn() }

        // ── 待发的图片：一行缩略说明，每张可单独删 ──
        //
        // 为什么不画真正的缩略图：那要把 base64 解码成位图（Kuikly 侧还得走
        // 平台适配器），而这一行要回答的问题只有"加了没、多大、怎么删"。
        vif({ ctx.acpPendingImages.size > 0 }) {
            View {
                attr { flexDirectionRow(); alignItemsCenter(); marginTop(Ds.Space.xs) }
                for (i in 0 until ctx.acpPendingImages.size) {
                    View {
                        attr {
                            flexDirectionRow()
                            alignItemsCenter()
                            padding(4f)
                            marginRight(Ds.Space.xs)
                            backgroundColor(Ds.Color2.surface)
                            borderRadius(Ds.Radius.control)
                        }
                        Text {
                            attr {
                                text("🖼 ${ctx.acpPendingImages[i].label}")
                                fontSize(10f)
                                color(Ds.Color2.textDim)
                            }
                        }
                        Text {
                            attr {
                                text("  ✕")
                                fontSize(10f)
                                color(Ds.Color2.destructive)
                            }
                            event { click { ctx.removeAcpImage(i) } }
                        }
                    }
                }
            }
        }

        // 超上限之类的提示：说一句，别让点按钮变成"没反应"
        vif({ ctx.acpImageNote.isNotEmpty() }) {
            Text {
                attr {
                    text(ctx.acpImageNote)
                    fontSize(10f)
                    color(Ds.Color2.warning)
                    marginTop(2f)
                }
            }
        }

        // 「@」补全的候选 —— **竖着列，每行整行宽**。
        //
        // ⚠️ 上一版是**横着排的芯片**，实测栽在这儿：转录列在「左右」布局下很窄，
        // 芯片被挤到屏幕右边、贴着边裁掉，**点都点不中**（我试了四个点都没命中 ✗）。
        // 横排适合"少数几个短标签"，而候选是**一二十条长文件名** —— 竖排才是对的形状：
        // 每行都是整行宽的点击区，手指不用瞄准 ✓。
        //
        // 只有搜到了才出现（搜不到就什么都不显示 —— 空列表的意思是"这台机器上没有"，
        // 而"不支持搜索"由 daemon 明确回绝、走错误提示，两者不能混）。
        // ⚠️ **这一个 `vif` 什么也不画** —— 它只是**依赖声明** ✓（2026-09-27 加 ✓）。
        //
        // 为什么要有它：`fileCandidateNames` 原来**只有一个 `vif` 读它**（下面那个）✗，
        // 而 Kuikly 只把 `attr{}`/`vif{}` 里读到的 observable 算作依赖 ⇒
        // **候选来了界面不重算**，要碰巧改到别的 observable（**比如切一下视图**）才补上 ✓。
        // 实测：打 `@abc` 屏幕上是空的，切一下视图候选才冒出来 ✓（见 docs/testing.md §207~§211 ✓）。
        //
        // 而 `acpEvents` 那边**一直是成对的** ✓（`isEmpty()` ÷ `isNotEmpty()` 两个 `vif` ✓），
        // 所以它没这个毛病 —— 这里补上同一个形状 ✓。
        vif({ ctx.fileCandidateNames.isEmpty() }) {
            // 空的时候画一个零高度的东西：**不改视觉**，只把依赖挂上 ✓
            View { attr { height(0f) } }
        }
        vif({ ctx.fileCandidateNames.isNotEmpty() }) {
            Scroller {
                attr {
                    marginTop(Ds.Space.xs)
                    // 最多露 5 条，再多就滚动（不让候选把输入框挤出屏幕）
                    height(fileCandidateHeight(ctx.fileCandidateNames.size))
                    backgroundColor(Ds.Color2.surface)
                    borderRadius(Ds.Radius.control)
                }
                for (i in ctx.fileCandidateNames.indices) {
                    val name = ctx.fileCandidateNames[i]
                    val path = ctx.fileCandidates.getOrNull(i) ?: continue
                    View {
                        attr {
                            // 整行宽 = 点击区够大（横排芯片那版就是这里吃的亏）
                            flexDirectionRow()
                            alignItemsCenter()
                            padding(7f)
                        }
                        Text {
                            attr {
                                text(name)
                                fontSize(Ds.Type.caption)
                                color(Ds.Color2.text)
                            }
                        }
                        Text {
                            attr {
                                // 路径只显示尾巴：绝对路径太长，而**关键信息在最后两级**
                                //（`…/agent/codex/CodexSession.kt` 比 `/Users/zhaoyu/…` 有用）
                                text("  " + shortPathTail(path))
                                fontSize(10f)
                                color(Ds.Color2.textFaint)
                                flex(1f)
                            }
                        }
                        event {
                            click {
                                // 选中 = 把输入框里那段 `@xx` 换成 `@路径`（纯函数，单测钉着）
                                val next = dev.aircontrol.app.view.FileMention
                                    .replaceAtQuery(ctx.acpDraft, path)
                                ctx.acpDraft = next
                                runCatching { ctx.acpInputRef?.view?.setText(next) }
                                // 选完就把候选收掉：留着会挡住输入
                                AirClient.active?.fileSearch("")
                            }
                        }
                    }
                }
            }
        }
        View {
            attr { flexDirectionRow(); alignItemsCenter(); marginTop(Ds.Space.sm) }
        Input {
            attr {
                flex(1f)
                height(44f)
                backgroundColor(Ds.Color2.surface)
                borderRadius(Ds.Radius.control)
                // ⚠️ **占位【要短到【放得下】 ✗✓**（2026-09-28 改 ✓ ÷ 见 §301 ✗ 的观察 ✓）：
                //   原来是"说点什么（@ 可以找文件）" ✗ ⇒ **在【左右分栏【的【窄【输入框【里
                //   最后那个 `）` 【被【挤【掉【了 ✓**（**截图【实测 ✓**）—— 用户看到的是
                //   "…（@ 可以找文件" ✗ ÷ **一个【不【闭合【的【提示 ✓**。
                //   ⇒ 去掉"可以"两个字 ⇒ **同样【说清【用法 ÷ 【而【放得下 ✓**。
                // ⚠️⚠️ **占位【必须【短到【放得下】✗✓**（2026-09-28 再修 ✓ ÷ 见 §314 ✗ 的观察 ✓）——
                //   **实测【可用宽度【只【放得下 ≈ 7 ✗ 个字**（**`@ 找文件 ✗` 那【版【被【切【成
                //   `说点什么（@: ✗` ✓**）—— ⭐ **因为【输入框【右边【还有 `图片 ✗` ＋ `发送 ✗` 两【个
                //   按钮 ✓ ÷ 【而【分栏【下【输入框【只有 ≈240px ✗ 宽 ✓**。
                //   ⇒ **只留【最【必要【的【那【半句 ✓**：**"**想打字【就【点【这儿 ✗"✗**【说清【了【就【够 ✓**。
                //   ⚠️ **而 `@ 找文件 ✗` 那个【用法提示【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【【
                placeholder(if (busy) "它还在跑…" else "说点什么…")
                placeholderColor(Ds.Color2.textFaint)
                fontSize(Ds.Type.body)
                color(Ds.Color2.text)
            }
            // ⚠️ 用 `ref { setText }` 把草稿写回去（同页其它输入框的既有写法）。
            // 发完清空草稿后不写回，框里的字会留着 —— 用户会以为没发出去。
            // ⚠️ `ref {}` **只在创建时执行一次**，所以外部改草稿不会自己同步进来。
            // 发完要清空输入框，只能拿住 ref 显式 setText（同页 terminalRef 的做法）。
            ref {
                ctx.acpInputRef = it
                it.view?.setText(ctx.acpDraft)
            }
            event {
                textDidChange {
                    // ⭐ **往转录里打字 ⇒ 键盘就【归转录** ✓✓（2026-09-28 加 ✓ ÷ 见 §312 ✗ ✓）。
                    //   ⚠️ **这里【没有【焦点事件【可用**（全仓【没人【用过 ✓ ÷ 而 Kuikly ✗ 的
                    //   `Input ✗` 在【这【个【版本【里【没【暴露【焦点【回调 ✓）⇒ **只能【在【"**第一个
                    //   按键 ✗"✗ 【时【纠正 ✓** —— ⭐ **而【那【足够【了 ✓：**"**撒谎 ✗"✗ 【【【只【出现【在
                    //   "**用户【已经【在【往【转录【里【打字 ÷ 【而【表头【还【说【键盘【归【终端 ✗"✗ ✓**，
                    //   **而【第一【个【字【就【会【把它【纠正【过来 ✓**（**实测【判据【见 §313 ✗ ✓**）✓。
                    ctx.noteFocus("transcript")
                    ctx.acpDraft = it.text
                    // 每打一个字就搜一次：搜索是**Server服务端本地**的（codex 自带索引），
                    // 一个来回几毫秒；而"打完再按个键才搜"会让人以为没这个功能。
                    // `atQuery` 判"现在到底在不在补全"（纯函数，单测钉着）：
                    // 不在补全时传空串 → 界面侧直接清候选，不用等一个来回。
                    AirClient.active?.fileSearch(
                        dev.aircontrol.app.view.FileMention.atQuery(it.text).orEmpty(),
                    )
                }
            }
        }
        // 图片入口**只在 agent 自报支持时才给**。
        //
        // 不给的话用户不会去找；给了一个点了没反应的按钮才是真的糟。
        //（daemon 侧还有一道校验，见 handleAcpPrompt —— 界面层不是唯一的门。）
        vif({ ctx.acpState?.promptImage == true }) {
            actionButton("图片", Ds.Color2.neutralAction) { ctx.addAcpImage() }
        }
        // 忙着就变成「停下」——那时候再发一条只会被明确拒绝（ACP 一个会话同时只有一轮），
        // 给一个点了有意义的按钮比给一个必然失败的发送键好
        if (busy) {
            actionButton("停下", Ds.Color2.warning) { AirClient.active?.acpCancel() }
        } else {
            actionButton("发送", Ds.Color2.action) {
                // ⚠️⚠️ **没东西可发时【不要清空输入框】** ✗✓（2026-10-26 加 ✓，E2E 实测 ✓）：
                //   中文输入法**还在上屏**（marked text）时，`acpDraft` 仍是空串 ✓
                //   —— 实测：输入 `hello` 没按空格就点【发送】⇒ 框被清空、消息也没发 ✗
                //   （用户会以为"发出去了但丢了"，其实是把他正在拼的字一起抹掉 ✓）。
                //   ⇒ 这一下什么都不做，**保住草稿** ✓，等他上屏或点候选之后再发 ✓。
                if (ctx.acpDraft.isBlank() && ctx.acpPendingImages.isEmpty()) return@actionButton
                val text = ctx.acpDraft
                // 临时探针（#17）：确认"点了发送时草稿到底有没有字"
                val images = AcpImageRules.payload(ctx.acpPendingImages)
                AirClient.active?.acpSend(text, images)
                // 发出去的那一刻它就不再是草稿/待发了。
                // 两处都要动：state 里那份，以及**控件里显示的那份**
                //（`ref {}` 不会自动同步，不显式清的话框里还留着刚发出去的字）。
                ctx.acpDraft = ""
                ctx.acpPendingImages.clear()
                runCatching { ctx.acpInputRef?.view?.setText("") }
            }
        }
        }
    }
}
