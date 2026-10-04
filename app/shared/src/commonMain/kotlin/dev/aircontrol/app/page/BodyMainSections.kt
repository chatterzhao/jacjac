package dev.aircontrol.app.page

// ⚠️ **这个文件是从 ConsolePage.kt 的 `body()` 里抽出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// ⚠️ 每一节的函数体都是**原封不动的块** ✓ —— 只做了整体缩进平移 ✗。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓：结构变了，界面必须一个字不变 ✓。

import com.tencent.kuikly.core.annotations.Page
import com.tencent.kuikly.core.module.Module
import dev.aircontrol.app.notify.NotifyModule
import dev.aircontrol.app.notify.notificationModule
import com.tencent.kuikly.core.base.Border
import com.tencent.kuikly.core.base.BorderStyle
import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewBuilder
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.base.ViewRef
import com.tencent.kuikly.core.directives.velse
import com.tencent.kuikly.core.directives.velseif
import com.tencent.kuikly.core.layout.FlexJustifyContent
import com.tencent.kuikly.core.directives.vfor
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.pager.Pager
import com.tencent.kuikly.core.reactive.handler.observable
import com.tencent.kuikly.core.reactive.handler.observableList
import com.tencent.kuikly.core.timer.setTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.tencent.kuikly.core.views.Image
import com.tencent.kuikly.core.views.Input
import com.tencent.kuikly.core.views.InputView
import com.tencent.kuikly.core.views.KeyboardParams
import com.tencent.kuikly.core.base.Animation
import com.tencent.kuikly.core.base.Translate
import com.tencent.kuikly.core.views.TextArea
import com.tencent.kuikly.core.views.TextAreaView
import com.tencent.kuikly.core.utils.PlatformUtils
import com.tencent.kuikly.core.views.ActivityIndicator
import com.tencent.kuikly.core.base.Scale
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.ScrollerView
import com.tencent.kuikly.core.views.compose.Button
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.pairing.parseConnectUri
import dev.aircontrol.app.client.Device
import dev.aircontrol.app.client.DeviceSession
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.AiProfileInfo
import dev.aircontrol.app.protocol.AcpCommandInfo
import dev.aircontrol.app.image.ImageBridge
import dev.aircontrol.app.image.startImagePick
import dev.aircontrol.app.notify.isNotifyAllowed
import dev.aircontrol.app.notify.openNotifySettings
import dev.aircontrol.app.protocol.AcpEvent
import dev.aircontrol.app.protocol.AcpImage
import dev.aircontrol.app.protocol.AcpPlanEntryInfo
import dev.aircontrol.app.protocol.AcpState
import dev.aircontrol.app.protocol.AgentOption
import dev.aircontrol.app.protocol.Capabilities
import dev.aircontrol.app.protocol.CLIENT_PROTOCOL_VERSION
import dev.aircontrol.app.protocol.CLIENT_VERSION
import dev.aircontrol.app.protocol.SessionInfo
import dev.aircontrol.app.clip.ClipboardModule
import dev.aircontrol.app.clip.clipboardModule
import dev.aircontrol.app.update.GITEE_PAGE
import dev.aircontrol.app.session.SessionState
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.design.IconMenu
import dev.aircontrol.app.design.IconMore
import dev.aircontrol.app.design.IconKeyboard
import dev.aircontrol.app.deeplink.DeepLink
import dev.aircontrol.app.deeplink.DeepLinkAction
import dev.aircontrol.app.deeplink.parseDeepLink
import dev.aircontrol.app.scan.ScanBridge
import dev.aircontrol.app.scan.startQrScan
import dev.aircontrol.app.store.loadDeviceToken
import dev.aircontrol.app.store.loadOrCreateDeviceId
import dev.aircontrol.app.store.ConnEntry
import dev.aircontrol.app.update.DOWNLOAD_PAGE
import dev.aircontrol.app.update.UpdateResult
import dev.aircontrol.app.update.DownloadSource
import dev.aircontrol.app.update.checkForUpdate
import dev.aircontrol.app.update.probeSources
import dev.aircontrol.app.update.compareVersions
import dev.aircontrol.app.update.openUrl
import dev.aircontrol.app.store.loadConnHistory
import dev.aircontrol.app.store.needsNewCode
import dev.aircontrol.app.store.nowMs
import dev.aircontrol.app.store.saveConnHistory
import dev.aircontrol.app.store.saveDeviceToken
import dev.aircontrol.app.store.loadString
import dev.aircontrol.app.store.loadFlag
import dev.aircontrol.app.store.saveString
import dev.aircontrol.app.store.saveFlag
import dev.aircontrol.app.store.FLAG_SCREEN_CURSOR
import dev.aircontrol.app.store.FLAG_SCREEN_FILL
import dev.aircontrol.app.store.FLAG_SCREEN_QUALITY
import dev.aircontrol.app.store.FLAG_SCREEN_ORIGINAL
import dev.aircontrol.app.store.FLAG_SCREEN_THRIFT
import dev.aircontrol.app.store.withConnection
import dev.aircontrol.app.store.withoutConnection
import dev.aircontrol.app.view.AirScreen
import dev.aircontrol.app.view.SafeAreaPadding
import dev.aircontrol.app.view.ScreenBlankPane
import dev.aircontrol.app.view.screenBlankNotice
import dev.aircontrol.app.view.ScreenFit
import dev.aircontrol.app.view.clampScreenOffset
import dev.aircontrol.app.view.AirScreenView
import dev.aircontrol.app.view.DotState
import dev.aircontrol.app.view.StatusDot
import dev.aircontrol.app.view.statusOf
import dev.aircontrol.app.view.AirTerminal
import dev.aircontrol.app.view.AirTerminalView


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.notifyDeniedBar(ctx: ConsoleCtx) {
            // 通知被关了要**明说**。
            //
            // 通知发出去、被系统丢掉 —— 界面上看不出任何差别，而「智能体卡住了
            // 叫醒你」这件事就静默失效了。那正是本产品最痛的"看不见"。
            //
            // ⚠️ **放在这里（状态行下面）而不是转录面板里**：一开始我放进转录面板，
            // 结果只有切到转录视图才看得见 —— 一个"你叫不醒自己"的警告不该藏起来。
            // 这里哪个视图都看得见。
            // 只在实际连着的时候提：没连的时候提它没意义，只会变成噪音。
    vif({ ctx.connected && !ctx.notifyAllowed && !ctx.notifyHintDismissed }) {
        View {
            attr {
                flexDirectionColumn()
                marginTop(6f)
                padding(Ds.Space.sm)
                backgroundColor(Ds.Color2.agentActive)
                borderRadius(Ds.Radius.control)
            }
            Text {
                attr {
                    text("通知被关了 —— 智能体卡住时叫不醒你")
                    fontSize(11f)
                    color(Ds.Color2.agentActiveText)
                }
            }
            View {
                attr { flexDirectionRow(); alignItemsCenter(); marginTop(Ds.Space.xs) }
                // ⚠️ **大按钮，不是小按钮。**
                //
                // 上一版这里是两个等宽小按钮，我用自动化量着坐标都点不中
                //（同一张卡片的「知道了」却点得动），真实用户的手指只会更难。
                // 一个"你叫不醒自己"的修复入口，本来就该显眼好点。
                // 所以：主操作撑满整行，「知道了」缩到右边。
                Button {
                    attr {
                        flex(1f)
                        padding(10f)
                        borderRadius(6f)
                        backgroundColor(Ds.Color2.warning)
                        highlightBackgroundColor(dim(Ds.Color2.warning))
                        titleAttr {
                            text("去开启通知")
                            fontSize(14f)
                            color(Color.WHITE)
                        }
                    }
                    event { click { openNotifySettings() } }
                }
                Button {
                    attr {
                        marginLeft(6f)
                        padding(10f)
                        borderRadius(6f)
                        backgroundColor(Ds.Color2.neutralAction)
                        highlightBackgroundColor(dim(Ds.Color2.neutralAction))
                        titleAttr {
                            text("知道了")
                            fontSize(14f)
                            color(Color.WHITE)
                        }
                    }
                    event { click { ctx.notifyHintDismissed = true } }
                }
            }
        }
    }
}


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.topBarSection(ctx: ConsoleCtx) {
            // 状态行：接入层对用户可见（ADR-8）
            //
            // ⚠️ **不要直接印接入层的 id**（`pty` / `claude-hooks`）——那是内部枚举，
            // 用户看不懂，而且它也不是用户真正关心的东西。
            //
            // 用户唯一在意的是：**批准前能不能在手机上看到完整命令**。
            // 那由 `approvals` 决定（structured = 能，keystroke = 只能注入按键），
            // 所以这里翻成人话，而不是把内部标识摆上去。
            // ── 顶栏：**压成一行** ✓（2026-09-28 按用户要求改 ✓）──
            //
            // 用户：「**当连上某个Server服务端，页面就应该是上面全部是画布**」✓
            // 原来是**两行**（状态一行 ÷ 按钮一行）✗ —— 并成一行**给画布让出 ~90px** ✓
            //（2400px 竖屏上约 4% ✓ —— 而用户那句话的由头正是
            //  「**移动工作页面应该足够大**」✓）。
            //
            // ⚠️ 而**中间那几块（设备状态 ÷ notice ÷ 通知提示）留在行【外面**】✓：
            // 它们在 `flexDirectionRow` 里会被摆成**一横排** ✗（那种错法一眼能看出来 ✓）。
    View {
        attr { flexDirectionRow(); alignItemsCenter() }
        Text {
            attr {
                text(if (ctx.connected) "已连接 · ${ctx.accessLabel()}" else ctx.status)
                fontSize(13f)
                // ⚠️ 未连接时**不能用链接色** ✗（实测：那行蓝字看着就是个超链接 ✓，
                // 而它是**状态**，不是可点的东西 ✗）。状态就用状态的颜色：
                // 连上=绿（有生机 ✓）、没连=中灰（安静地"没在跑" ✓）。
                color(if (ctx.connected) Color(0xFF5DD37C) else Ds.Color2.textDim)
                // ⚠️ **必须 flex(1f) ＋ lines(1)** ✓：不夹的话，长状态文字会把右边的
                // 按钮**整排挤出屏幕** ✗ —— 这个文件为同一件事**踩过两次** ✓
                //（URL 那行 ✓ ÷ 「断开」那行 ✓）。
                flex(1f)
                lines(1)
                marginRight(8f)
            }
        }
        // ⚠️⚠️ **只在【没有键行】的时候才留顶栏这个 ☰** ✓✓
        //（2026-09-27 按用户要求改 ✓：「在虚拟键盘上放一个"三"图标，
        //  左上角的"三"图标去掉，点击打开抽屉」✓）
        //
        // 键行上**已经有一个 ☰** ✓（屏幕那边 `1280` ÷ 终端那边 `1435` ✓）
        // ⇒ 两个重复，而且顶栏那个还占着**画布最上面那行**的位置 ✗。
        //
        // ⚠️ 但**不能无条件去掉** ✗：**没连上** ÷ 或者**四个视图都没开**时
        // **没有键行** ✓ ⇒ 那样子用户就**没有任何入口**开抽屉了
        //（设备列表、会话列表、配置都在里面 ✓）⇒ 会把人堵死 ✗。
        vif({ !ctx.keyRowVisible() }) {
            iconOnlyButton(
                bg = Ds.Color2.neutralAction,
                icon = { IconMenu(Ds.Color2.text) },
            ) { ctx.drawerOpen = true }
        }
        // 设置平时在**抽屉底部**（齿轮），不占顶栏。
        // 但**一台设备都没有**的时候顶栏得留个入口——
        // 否则新用户打开 App 会不知道从哪开始（抽屉里也没什么可看的）。
        vif({ ctx.devices.isEmpty() }) {
            // 纯文字，不带符号：
            // `⚙` 是 emoji（规范里"零 emoji"是硬规则），
            // 而齿轮**画不准**——16px 下会糊成一坨（试过滑杆，也糊）。
            // 规范允许"纯文字"这一档，那就用文字。
            actionButton("设置", Ds.Color2.neutralAction) { ctx.openSettings() }
        }
        // 控制区折叠开关。连上之后**一直显示**（用户 2026-09-29 要求 ✓）。
        //
        // ⚠️ **原来只在【没有键行】时留** ✗✓（2026-09-28 的写法 ✓）：那条规矩的由来是
        // "键行上的 ☰ ⇒ 抽屉 ⇒ 抽屉底部的「控制」也能到 ⇒ 顶栏这个重复" ✓ ——
        // 而用户 2026-09-29 把这条推翻了 ✓，原话：
        // 「**主要连上后的主页面，应该一直显示控制的展开或收起按钮**」✓
        // ⇒ 顶栏这个现在是**主入口** ✓（抽屉里那个已经按同一条要求**挪走了** ✗ ——
        //   它现在挂在**连接列表里那一行的右侧** ✓）。
        //
        // ⚠️ 注意它**进的是原本那格文字的位置** ✓（用户：「现在顶部有两个连接状态，
        // 右侧的替换为控制」✓）—— 那句重复的状态由 [TopBarNote] 收掉了 ✓。
        // ⚠️⚠️ **必须按 `controlsOpen` 分成两棵子树** ✗✓（2026-09-29 实测踩到 ✓）：
        //   第一版我写的是**一个**按钮，`label = if (ctx.controlsOpen) "收起" else "控制"` ✗ ——
        //   而 `label` 是**传给 `iconActionButton` 的实参** ✓，它在**组合那一刻**就算完了 ✗，
        //   读 `ctx.controlsOpen` 的地方**不在任何 `attr {}` 里** ✗ ⇒ 没有订阅 ✓
        //   ⇒ 面板开了、字还写着"控制" ✗（真机截图确认过 ✓：控制面板已展开、按钮仍是"控制"）
        //   ⭐ 而 `vif` 的条件**是会被观察的** ✓ ⇒ 把状态放进条件里，两棵子树各写各的字 ✓
        //   （这个"换模式 = 换树"的写法在本文件里已有先例：屏幕的省流量档 ✓）。
        vif({ ctx.connected && !ctx.controlsOpen }) {
            iconActionButton(
                label = "控制",
                bg = Ds.Color2.neutralAction,
                icon = { IconMore(Ds.Color2.text) },
            ) { ctx.controlsOpen = true }
        }
        vif({ ctx.connected && ctx.controlsOpen }) {
            iconActionButton(
                label = "收起",
                bg = Ds.Color2.surfaceHi,
                icon = { IconMore(Ds.Color2.text) },
            ) { ctx.controlsOpen = false }
        }
        // 当前设备的状态点也放一个到顶栏：抽屉关着时也能一眼看到
        // 「有没有人在等我」——这是参考实现里最有用的一处设计。
        vif({ ctx.connected }) {
            View {
                attr { marginLeft(10f); flexDirectionRow(); alignItemsCenter() }
                StatusDot(ctx.activeDot(), 11f)
                // ⚠️ 光有颜色不够：设计规范自己写着"语义交给旁边的文字标签，
                // 这样色盲用户也能靠文字读懂"，而这里一直只有一个孤零零的点。
                //
                // 只在"在等你"时补字——那才是用户需要停下手头事去处理的状态；
                // 平时保持安静，不让一个常驻标签天天占着顶栏。
                vif({ ctx.activeDot() == DotState.WARNING }) {
                    Text {
                        attr {
                            text("待你处理")
                            fontSize(11f)
                            color(statusColor(ConnStatus.DISCONNECTED))
                            marginLeft(4f)
                        }
                    }
                }
            }
        }
        // ⭐ **设备状态【并进这一行**】✓（2026-09-28 再压一刀 ✓）：
        // 左边那句「已连接 · 通用终端」和它说的是**同一件事的两面** ✓
        //（**接入方式** ÷ **具体连到谁 ＋ 画面档位 ＋ 看门狗的话** ✓）——
        // 拆成两行**白占 ≈60px** ✗（而用户那句抱怨的正是"移动工作页面应该足够大" ✓）。
        //
        // ⚠️ 而它**不能收起来** ✗：**看门狗的「画面卡住了，正在重连…」就是从这儿出的** ✓
        //（§208~212 那条注释记着**它是怎么丢过一次的** ✓ —— 那次它藏在 ☰ 面板里，
        //  而面板默认关着 ⇒ 几乎永远看不见 ✗）。
        // ⚠️⚠️ **键盘【归【谁 ⇒ 就在【这儿【说清】✗✓**（2026-09-28 修 ✓ ÷ 见 §312 ✗/§313 ✗ ✓）——
        //   那条规矩**没变** ✓，只是"挑哪一句"抽成了 [TopBarNote] ✓
        //（同一个判断原来内联在这个 `vif` 里 ✗ ⇒ **测不到** ✗；现在有单测 ✓）。
        //
        // ⭐ **2026-09-29 又收掉一句** ✓（用户：「现在顶部有两个连接状态，
        //    右侧的替换为控制」✓）：「终端已连接 10.0.2.2:18080」与左边那句
        //    「已连接 · 通用终端」是**同一件事** ✗ ⇒ 由 [TopBarNote] 吃掉 ✓。
        vif({ TopBarNote.text(ctx.focusedPane, ctx.screenNote, ctx.terminalStatus).isNotEmpty() }) {
            Text {
                attr {
                    text(TopBarNote.text(ctx.focusedPane, ctx.screenNote, ctx.terminalStatus))
                    fontSize(12f)
                    color(Ds.Color2.link)
                    // ⚠️ 在行里**必须夹** ✓（和左边那条同一个理由 ✓：
                    // 不夹的话长文字会把右边的按钮/圆点挤出去 ✗）。
                    flex(1f)
                    lines(1)
                    marginLeft(12f)
                }
            }
        }
    }
}
