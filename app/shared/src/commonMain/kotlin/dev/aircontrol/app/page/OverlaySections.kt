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
    vif({ ctx.connectPhase != ConnectPhase.IDLE }) {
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
                    width(240f)
                }
                vif({ ctx.connectPhase == ConnectPhase.CONNECTING }) {
                    ActivityIndicator {
                        attr {
                            // iOS 限死 20x20，放大要用 transform
                            transform(Scale(1.4f, 1.4f))
                        }
                    }
                    Text {
                        attr {
                            text("连接中")
                            fontSize(15f)
                            color(Ds.Color2.text)
                            marginTop(14f)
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
                vif({ ctx.connectPhase == ConnectPhase.FAILED }) {
                    Text {
                        attr {
                            text("连接失败")
                            fontSize(15f)
                            color(Ds.Color2.warning)
                        }
                    }
                    Text {
                        attr {
                            text(ctx.connectError)
                            fontSize(12f)
                            color(Ds.Color2.textDim)
                            marginTop(6f)
                        }
                    }
                    Text {
                        attr {
                            text(ctx.connectTarget)
                            fontSize(12f)
                            color(Ds.Color2.link)
                            marginTop(2f)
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
                                titleAttr { text("重试"); fontSize(13f); color(Color.WHITE) }
                            }
                            event { click { ctx.retryConnect() } }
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
                            event { click { ctx.dismissConnect() } }
                        }
                    }
                }
            }
        }
    }
}
