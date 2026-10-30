package dev.aircontrol.app.page

// ⚠️ **这个文件是从 ConsolePage.kt 的 `body()` 里抽出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// ⚠️ 每一节的函数体都是**原封不动的块** ✓ —— 只做了整体缩进平移 ✗。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓：结构变了，界面必须一个字不变 ✓。

import dev.aircontrol.app.session.nowMillis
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
internal fun ViewContainer<*, *>.pendingConfirmOverlay(ctx: ConsoleCtx, pageW: Float, pageH: Float) {
    vif({ ctx.pendingConfirm != null }) {
        View {
            attr {
                absolutePosition(0f, 0f)
                size(pageW, pageH)
                backgroundColor(Ds.Color2.tint(Ds.Color2.bg, 0.7f))
                alignItemsCenter()
                justifyContentCenter()
            }
            View {
                attr {
                    padding(Ds.Space.xl)
                    borderRadius(Ds.Radius.card)
                    backgroundColor(Ds.Color2.surface)
                    width(280f)
                }
                Text {
                    attr {
                        text(ctx.pendingConfirm?.title.orEmpty())
                        fontSize(Ds.Type.title)
                        color(Ds.Color2.text)
                    }
                }
                Text {
                    attr {
                        // body 说清**后果**，不只是重复问题。
                        // 用户做判断需要的是"会发生什么"。
                        text(ctx.pendingConfirm?.body.orEmpty())
                        fontSize(Ds.Type.caption)
                        color(Ds.Color2.textDim)
                        marginTop(Ds.Space.sm)
                    }
                }
                View {
                    attr {
                        flexDirectionRow()
                        alignItemsCenter()
                        justifyContent(FlexJustifyContent.FLEX_END)
                        marginTop(Ds.Space.lg)
                    }
                    Button {
                        attr {
                            width(Ds.Size.actionBtnW)
                            padding(Ds.Space.md)
                            borderRadius(Ds.Radius.control)
                            backgroundColor(Ds.Color2.neutralAction)
                            highlightBackgroundColor(dim(Ds.Color2.neutralAction))
                            titleAttr {
                                text("取消")
                                fontSize(Ds.Type.body)
                                color(Ds.Color2.text)
                            }
                        }
                        event { click { ctx.confirmNo() } }
                    }
                    Button {
                        attr {
                            width(Ds.Size.actionBtnW)
                            marginLeft(Ds.Space.sm)
                            padding(Ds.Space.md)
                            borderRadius(Ds.Radius.control)
                            // **破坏性动作用破坏性色**——处处一致。
                            // 一个蓝色的「删除」是个 bug。
                            backgroundColor(Ds.Color2.destructive)
                            highlightBackgroundColor(dim(Ds.Color2.destructive))
                            titleAttr {
                                text(ctx.pendingConfirm?.confirmLabel.orEmpty())
                                fontSize(Ds.Type.body)
                                color(Ds.Color2.destructiveText)
                            }
                        }
                        event { click { ctx.confirmYes() } }
                    }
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
internal fun ViewContainer<*, *>.blockedSessionOverlay(ctx: ConsoleCtx, pageW: Float, pageH: Float) {
    vif({ ctx.blockedSession.isNotEmpty() }) {
        View {
            attr {
                absolutePosition(0f, 0f)
                size(pageW, pageH)
                backgroundColor(Ds.Color2.tint(Ds.Color2.bg, 0.7f))
                alignItemsCenter()
                justifyContentCenter()
            }
            View {
                attr {
                    padding(20f)
                    borderRadius(10f)
                    backgroundColor(Ds.Color2.surface)
                    width(260f)
                }
                Text {
                    attr {
                        text("打不开「${ctx.blockedSession}」")
                        fontSize(15f)
                        color(Ds.Color2.text)
                    }
                }
                Text {
                    attr {
                        text(
                            when (ctx.activeStatus()) {
                                ConnStatus.CONNECTED -> "设备已连接，请重试"
                                ConnStatus.CONNECTING -> "设备正在连接中，稍等一下再点"
                                // ⭐ 重试中别和"第一次握手"说一样的话 ✓（见 ConnStatus.RETRYING ✓）
                                ConnStatus.RETRYING -> "设备一直连不上，正在重试"
                                ConnStatus.FAILED -> "上次连接失败"
                                ConnStatus.DISCONNECTED -> "设备已断开连接"
                            },
                        )
                        fontSize(12f)
                        color(statusColor(ctx.activeStatus()))
                        marginTop(8f)
                    }
                }
                Text {
                    attr {
                        text("会话跑在远端那台机器上，得先连上才能打开。")
                        fontSize(11f)
                        color(Ds.Color2.textDim)
                        marginTop(6f)
                    }
                }
                View {
                    attr { flexDirectionRow(); alignItemsCenter(); marginTop(16f) }
                    Button {
                        attr {
                            padding(10f)
                            borderRadius(6f)
                            backgroundColor(Ds.Color2.action)
                            highlightBackgroundColor(dim(Ds.Color2.action))
                            titleAttr { text("重连"); fontSize(13f); color(Color.WHITE) }
                        }
                        event { click { ctx.reconnectActive() } }
                    }
                    Button {
                        attr {
                            marginLeft(8f)
                            padding(10f)
                            borderRadius(6f)
                            backgroundColor(Ds.Color2.neutralAction)
                            highlightBackgroundColor(dim(Ds.Color2.neutralAction))
                            titleAttr { text("取消"); fontSize(13f); color(Color.WHITE) }
                        }
                        event { click { ctx.blockedSession = "" } }
                    }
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
internal fun ViewContainer<*, *>.connectProgressOverlay(ctx: ConsoleCtx, pageW: Float, pageH: Float) {
    // ⚠️⚠️ **闸门要走那份判据，不看 `connectPhase`** ✗✓（2026-10-05 修 ✓✓）
    //
    // 原来写的是 `ctx.connectPhase != IDLE` ✗ —— 而 `connectPhase` 只有
    // **用户手点「连接」**才会变成 `CONNECTING` ✓，**自动重连那条路一直是 `IDLE`** ✗
    // ⇒ 用户在电脑上看到框都弹出来了、手机上**整个弹窗都不画** ✗✓
    //（他的原话：「server 弹窗但是 client 没有对应」✓）。
    // ⇒ 改成问那份唯一的判据 ✓（`connectView` ✓）：**该显示哪一幕，由它说了算** ✓。
    // ⚠️ **连上之后要把整块收掉** ✗✓（2026-10-23 实测 ✓，不是只换内层文案 ✓）：
    //
    // 只让 `connectView` 返回 READY（外层 vif 仍为真）时，原生视图层会留下
    // **一块 300×48 的卡片底色**在终端中央（截图实测；灰底、无字、无按钮）✓。
    // 那是内层内容被换掉、卡片背景没跟着走 ✓ —— 用户看到的就是"屏幕上有个空框" ✗。
    // ⇒ 外层判据加上 `!ctx.connected`：连上即整块移除 ✓（进度已经在顶栏说完了 ✓）。
    vif({ ctx.connectViewNow.kind != ConnectView.Kind.HIDDEN && !ctx.connected && !ctx.approvalOverlaySuppressed }) {
        View {
            attr {
                absolutePosition(0f, 0f)
                size(pageW, pageH)
                backgroundColor(Ds.Color2.tint(Ds.Color2.bg, 0.7f))
                alignItemsCenter()
                justifyContentCenter()
            }
            View {
                attr {
                    padding(24f)
                    borderRadius(10f)
                    backgroundColor(Ds.Color2.surface)
                    alignItemsCenter()
                    // ⚠️ **失败时要宽一些** ✗✓（2026-10-05 改 ✓）——
                    //   失败那半现在要放"**逐条查**"（带真实地址端口的三条步骤 ✓），
                    //   240dp 里每行只能放十来个字 ✗ ⇒ 折成一大坨，等于没排版 ✓。
                    //   360dp 屏上留 30dp 边距 ✓，够用 ✓（"转圈"那半没变 ✓）。
                    width(
                        if (ctx.connectViewNow.kind == ConnectView.Kind.CONNECTING) 240f else 300f,
                    )
                }
                // ⚠️⚠️ **整张卡片可点 = 取消** ✗✓（2026-10-30 加 ✓，**兜底** ✓）
                //
                // 为什么需要兜底 ✗：探针实测 —— 点击**能到卡片** ✓，但卡片里的按钮行收不到 ✗
                //（换成 View+click、改高度都试过 ✗）。用户卡在"连不上、退不出" ✓ 只能杀 App ✓。
                // ⇒ 先保证**永远有一条路** ✓：点卡片任意处 = 取消 ✓（模态框的常见手势 ✓）。
                // ⚠️ 按钮仍然保留 ✓（真点得动时它更精确 ✓）；两个都能用 ✓。
                event { click { ctx.dismissConnect() } }
                // 转不转圈，问那一份判据（2026-10-05 修）。
                // 原来写的是 connectPhase == CONNECTING —— 而【自动重连时它一直是 IDLE】
                // ⇒ 转圈不画 ⇒ 整个弹窗成了一个【空的暗框】（截图拍到了）。
                vif({ ctx.connectViewNow.spinning }) {
                    ActivityIndicator {
                        attr {
                            // iOS 限死 20x20，放大要用 transform
                            transform(Scale(1.4f, 1.4f))
                        }
                    }
                    // ⚠️⚠️ **"连接中"和"在等你点同意"是两件事** ✗✓（2026-10-05 改 ✓，**用户点名** ✓✓）
                    //
                    // 用户原话 ✓：「应该是**连接后弹窗同意没点** ✓。应该显示**请点同意连接** ✓」
                    //
                    // 原来这里一味写「连接中」✗ —— 而真相是"**请求已经送到了，就差有人点一下**"✓，
                    // 用户盯着转圈只会以为"网慢，再等等" ✓（本仓早记过这一族 ✓：
                    // `ConnectLogic` 那边为了"别把等同意盖成超时"已经让过一轮 ✓，
                    // 但**这个弹窗本身**一直没提 ✓）。
                    // ⚠️⚠️ **这一幕的判据只有一份** ✗✓（2026-10-05 改 ✓✓）：
                    //   文案全由 [`connectView`] 算好 ✓（纯函数、九种情况一张表、有测试 ✓），
                    //   这里**只负责画** ✓ —— 界面自己再判一次就一定会漂 ✗
                    //   （用户抱怨的「乱踢说」就是这么来的 ✓）。
                    vif({ ctx.connectViewNow.kind == ConnectView.Kind.CONNECTING }) {
                        Text {
                            attr {
                                text(ctx.connectViewNow.title)
                                fontSize(15f)
                                color(Ds.Color2.text)
                                marginTop(14f)
                            }
                        }
                    }
                    // ⑨ **连上了** ✓（原来【没有】这一幕 ✗ —— 用户点名要"知道进度"✓，
                    //   而"连上了"正是进度的终点 ✓。它一出现，`mirror` 那边就会把弹窗收掉 ✓）
                    vif({ ctx.connectViewNow.kind == ConnectView.Kind.READY }) {
                        Text {
                            attr {
                                text(ctx.connectViewNow.title)
                                fontSize(15f)
                                color(Ds.Color2.success)
                                marginTop(14f)
                            }
                        }
                    }
                    // 在等同意 ⇒ **把"该干什么"顶到最大最显眼的位置** ✓
                    vif({ ctx.connectViewNow.kind == ConnectView.Kind.WAITING_APPROVAL }) {
                        Text {
                            attr {
                                text(ctx.connectViewNow.title)
                                fontSize(15f)
                                color(Ds.Color2.warning)
                                marginTop(14f)
                            }
                        }
                    }
                    // ⚠️⚠️ **服务端断线那一幕也要有渲染分支** ✗✓（2026-10-05 ✓）
                    //
                    // 差一点又漏了 ✓ —— 这一族的坑我已经踩过两次：
                    // **判据里加了一幕，界面没跟着加，结果就是一个空框** ✗✓
                    //（第一次是 `connectPhase` 那两处漏改 ✓，第二次就是这个 ✓）。
                    // ⇒ 记住：**`ConnectView.Kind` 加一项，这里必须加一段** ✓。
                    vif({ ctx.connectViewNow.kind == ConnectView.Kind.SERVER_GONE }) {
                        Text {
                            attr {
                                text(ctx.connectViewNow.title)
                                fontSize(15f)
                                color(Ds.Color2.error)
                                marginTop(14f)
                            }
                        }
                    }
                    Text {
                        attr {
                            text(ctx.connectTarget)
                            fontSize(12f)
                            color(Ds.Color2.link)
                            marginTop(4f)
                        }
                    }
                    vif({ ctx.connectViewNow.kind == ConnectView.Kind.CONNECTING }) {
                        Text {
                            attr {
                                text(ctx.connectViewNow.detail)
                                fontSize(11f)
                                color(Ds.Color2.textDim)
                                marginTop(6f)
                                width(220f)
                            }
                        }
                    }
                    // 等同意时补一句"在哪儿点"＋"还会等多久" ✓ ——
                    // ⚠️ 秒数是**每次重画时现算**的 ✓（页面本来就在周期刷新 ✓），
                    //   不另起一个每秒的定时器 ✓（那会多一条常驻线程 ✓，而这里够用 ✓）。
                    // 等同意那一幕的**解释 ＋ 倒计时** ✓ —— 也全由 `ConnectView` 算好 ✓。
                    //
                    // ⚠️ 原来这里是**第二份实现** ✗（自己读 `awaitingApprovalNow()`、
                    //   自己算秒数 ✓）—— 那就是"两份实现必然漂" ✓。
                    //   ⇒ 秒数的判据现在只有 [`connectView`] 那一份 ✓（有测试钉着 ✓），
                    //     这里只是把 `secondsLeft` 印出来 ✓。
                    // 服务端断线 ⇒ **解释 ＋ 逐条查**（用户点名要查的三件事 ✓）
                    vif({ ctx.connectViewNow.kind == ConnectView.Kind.SERVER_GONE }) {
                        Text {
                            attr {
                                text(
                                    ctx.connectViewNow.detail + "\n\n逐条查：\n" +
                                        ctx.connectViewNow.steps.joinToString("\n") { "· $it" },
                                )
                                fontSize(11f)
                                color(Ds.Color2.textDim)
                                marginTop(8f)
                                width(252f)
                            }
                        }
                    }
                    vif({ ctx.connectViewNow.kind == ConnectView.Kind.WAITING_APPROVAL }) {
                        Text {
                            attr {
                                text(
                                    ctx.connectViewNow.detail +
                                        run {
                                            val left = ctx.connectViewNow.secondsLeft
                                            if (left > 0) "\n\n还有约 $left 秒自动拒绝。" else ""
                                        },
                                )
                                fontSize(11f)
                                color(Ds.Color2.textDim)
                                marginTop(6f)
                                width(240f)
                            }
                        }
                    }

                    // 正在自动重试时，给一个**立即再试**的出口；不然用户只能等或取消。
                    vif({ ctx.connectViewNow.kind == ConnectView.Kind.CONNECTING }) {
                        View {
                            attr { flexDirectionRow(); alignItemsCenter(); marginTop(16f) }
                            actionButton("立即重试", Ds.Color2.action) { ctx.retryConnect() }
                            View { attr { width(8f) } }
                            actionButton("取消", Ds.Color2.neutralAction) { ctx.dismissConnect() }
                        }
                    }
                    // 其他状态（等同意/连上/断线）：只需要取消。
                    vif({ ctx.connectViewNow.kind != ConnectView.Kind.CONNECTING }) {
                        Button {
                            attr {
                                marginTop(16f)
                                padding(8f)
                                borderRadius(6f)
                                backgroundColor(Ds.Color2.neutralAction)
                                highlightBackgroundColor(dim(Ds.Color2.neutralAction))
                                titleAttr { text("取消"); fontSize(12f); color(Color.WHITE) }
                            }
                            event { click { ctx.dismissConnect() } }
                        }
                    }
                }
                // 同理：失败那一整块也不能按 connectPhase 判（2026-10-05 修）。
                // 自动重连失败时 connectPhase 还是 IDLE ⇒ 失败内容一个字都不画
                // ⇒ 用户看到连不上却不知道为什么（正是他抱怨的「不知道问题出哪里」）。
                vif({ ctx.connectViewNow.kind == ConnectView.Kind.FAILED }) {
                    Text {
                        attr {
                            text("连接失败")
                            fontSize(15f)
                            color(Ds.Color2.warning)
                        }
                    }
                    // ⚠️⚠️ **这里原来印的是 `ctx.connectError`** ✗✓（2026-10-05 拿掉 ✓✓）
                    //
                    // 用户原话 ✓：「**不是乱踢说** ✓，用户根本不知道问题出哪里」✓
                    //
                    // 那一句就是"乱踢说"的源头 ✓：它是个**兜底散文**，
                    // 实测印出来是「连不上。检查地址和端口对不对、手机和Server服务端在不在同一个网络里。」
                    // ✗ —— 而当时**服务端在跑、只是码过期了** ✓✓。
                    // ⇒ 用户照着查网络，永远查不出来 ✓。
                    //
                    // ⇒ **删掉它** ✓：下面那个诊断块说的是**具体哪一环** ✓
                    //   （标题 ＋ 解释 ＋ 逐条查 ✓，判据只有一份 ✓）。
                    //   两句话叠在一起的话，笼统那句会把具体那句盖掉 ✗。
                    Text {
                        attr {
                            text(ctx.connectTarget)
                            fontSize(12f)
                            color(Ds.Color2.link)
                            marginTop(2f)
                        }
                    }
                    // ⭐⭐ **"到底是哪一环"** ✓✓（2026-10-05 加 ✓，**用户点名** ✓）
                    //
                    // 用户原话 ✓：
                    // > 「总之弹窗交互不符合实际，弹窗应该能**检查一些场景** ✓，
                    // >   连不上到底是**服务端没有响应** ✓，是 **ip** ✓，还是**端口** ✓，
                    // >   还是**连接码** ✓，还是**没有点同意连接** ✓。」
                    //
                    // 判据全在 [diagnoseConnect] ✓（纯函数、8 条测试 ✓）——
                    // **这里只负责画** ✗，一个字判据都不写 ✓（不然两处必然漂 ✓）。
                    //
                    // ⚠️ **上面那行 `connectError` 保留** ✗✓：它给的是"这句话什么意思" ✓，
                    //   而这块给的是"该去查哪一环 + 下一步做什么" ✓ —— **两件事** ✓。
                    vif({ ctx.connectDiagnosis.title.isNotEmpty() }) {
                        View {
                            attr {
                                // ⚠️ **给个明确宽度** ✗✓ —— 外层是 `alignItemsCenter()` ✓，
                                //   不夹的话这个盒子会**缩到内容宽** ✓ ⇒ 每行字数不一样、
                                //   左边参差不齐 ✓（"逐条查"那种列表最怕这个 ✓）。
                                width(252f)
                                marginTop(12f)
                                padding(10f)
                                borderRadius(8f)
                                backgroundColor(Ds.Color2.tint(Ds.Color2.warning, 0.10f))
                            }
                            // ── 病因：一句话，最大最醒目 ✓ ──
                            Text {
                                attr {
                                    text(ctx.connectDiagnosis.title)
                                    fontSize(14f)
                                    color(Ds.Color2.warning)
                                }
                            }
                            // ── 这句话什么意思 ✓ ──
                            Text {
                                attr {
                                    text(ctx.connectDiagnosis.meaning)
                                    fontSize(11f)
                                    color(Ds.Color2.textDim)
                                    marginTop(6f)
                                }
                            }
                            // ── 逐条查 ✓（有才画 ✓ —— 认不出来时 steps 是空的 ✓）──
                            //
                            // ⚠️ **合成一个 `Text`，不用 `vfor`** ✗✓（2026-10-05 实测 ✓）：
                            //   `vfor` 只吃 `ObservableList<T>` ✓，而 `steps` 是个普通
                            //   `List<String>` ✓ ⇒ 编译期就红 ✓
                            //   （`Argument type mismatch: actual type is 'List<String>'` ✓）。
                            //   ⚠️ 而**不该为了让它编译过去就把字段改成 ObservableList** ✗ ——
                            //   步骤在一次诊断里是**不变的常量** ✓，为渲染 API 去改数据形状是本末倒置 ✓。
                            //   ⇒ 一个多行 `Text` 就够 ✓（也少一堆节点 ✓）。
                            vif({ ctx.connectDiagnosis.steps.isNotEmpty() }) {
                                Text {
                                    attr {
                                        text(
                                            "逐条查：\n" +
                                                ctx.connectDiagnosis.steps.joinToString("\n") { "· $it" },
                                        )
                                        fontSize(11f)
                                        color(Ds.Color2.textDim)
                                        marginTop(8f)
                                        // ⚠️ **不设 `lines(n)` 上限** ✗✓（2026-10-05 想了一下 ✓）：
                                        //   那个是**最多几行** ✓ ⇒ 长步骤折行后会被**截掉尾巴** ✗
                                        //   —— 而这里截掉的正好是"该去干什么" ✓。
                                        //   步骤最多 4 条 ✓（见 `diagnoseConnect` ✓）⇒ 本来就是有界的 ✓，
                                        //   不需要再拿一个会伤人的上限去兜 ✓。
                                    }
                                }
                            }
                        }
                    }
                    View {
                        // ⚠️⚠️ **必须给行一个明确高度、按钮要撑满** ✗✓（2026-10-30 实验结论 ✓）：
                        //   探针显示：点击落在**卡片**上 ✓，既没到「按钮行」也没到按钮本身 ✗。
                        //   说明这一行的**命中区**和画出来的位置不一致（Kuikly 里 `flexDirectionRow` 的
                        //   行在"内容高度由子决定"时容易量成 0 ✗）。
                        //   ⇒ 行给 44 ✓、两个按钮各 `flex(1f)` 撑满 ✓ —— 命中区就是整行 ✓。
                        attr {
                            flexDirectionRow()
                            alignItemsCenter()
                            marginTop(16f)
                            height(44f)
                        }
                        // ⚠️⚠️ **这两个按钮曾经是"画出来但点不动"的死路** ✗✓（2026-10-30 修 ✓，实测 ✓）
                        //
                        // 原因就是本仓早就记过的那条（`Widgets.kt:52` ✓）：
                        //   **`Button` + `titleAttr` 只负责【画】✓，不参与【命中测试】✗** ⇒
                        //   用户看到「重试 / 取消」✓，点下去什么都不发生 ✓ ——
                        //   而屏幕上写着"连接码不对…逐条查"✓，两个能救命的路都是死的 ✓。
                        //   ⇒ 换成 [actionButton]（内容直接放进 Button ✓，那个是能点的 ✓）。
                        // ⚠️⚠️ **这里必须用「普通 View + click」，不能用 Button** ✗✓（2026-10-30 实测 ✓）
                        //
                        // 现场：这个浮层里换成 `actionButton`（内部是 `Button`）之后，
                        //   **点击仍然到不了处理器** ✗（加了 println 验的：一行日志都没有 ✓）。
                        //   而同一屏的**抽屉**用 `View + event{click}` 是好的 ✓ ⇒ 差别就在控件本身 ✓。
                        //   （本仓那条 `Button + titleAttr` 的老坑只是其中一半 ✓；这里是 `Button` 本体 ✓。）
                        // ⇒ 学抽屉那套：**普通 View 撑出按钮样子 + event { click }** ✓。
                        View {
                            attr {
                                flex(1f)
                                height(44f)
                                borderRadius(6f)
                                backgroundColor(Ds.Color2.action)
                                alignItemsCenter()
                                justifyContentCenter()
                            }
                            Text {
                                attr { text("重试"); fontSize(13f); color(Color.WHITE) }
                            }
                            event { click { ctx.retryConnect() } }
                        }
                        View { attr { width(8f) } }
                        View {
                            attr {
                                flex(1f)
                                height(44f)
                                borderRadius(6f)
                                backgroundColor(Ds.Color2.neutralAction)
                                alignItemsCenter()
                                justifyContentCenter()
                            }
                            Text {
                                attr { text("取消"); fontSize(13f); color(Color.WHITE) }
                            }
                            event {
                                click {
                                    ctx.dismissConnect()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
