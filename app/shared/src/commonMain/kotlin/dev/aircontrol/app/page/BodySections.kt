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
internal fun ViewContainer<*, *>.compatNoteBar(ctx: ConsoleCtx) {
            // 版本错配提示：两边能独立升级，错配是常态不是异常。
            // 不写这句，用户只会觉得「这 App 今天怎么怪怪的」，然后去猜。
    vif({ ctx.compatNote.isNotEmpty() }) {
        Text {
            attr {
                text("⚠️ ${ctx.compatNote}")
                fontSize(12f)
                color(Ds.Color2.warning)
                marginTop(4f)
            }
        }
    }
}


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.screenCursorToggle(ctx: ConsoleCtx) {
            // ── 连接反馈弹窗：转圈 / 失败 ──
            //
            // 为什么必须弹出来：点「连接」之后握手要几百毫秒到几秒，
            // 中间没有可见反馈的话，用户会以为没点上（实测被反馈过）。
            // 超时也要**明说超时**——用户要的不是"还在试"，是"到底行不行"。
            // ── 会话抽屉（左）与设置（整页）──
            // 都做成浮层而不是常驻区域：手机屏幕窄，常驻侧边栏会永久吃掉三分之一宽度。
            // 浮层用 absolutePosition 实现，**纯 Kuikly**——iOS / 鸿蒙端同一份代码。
            // 页面尺寸先取成局部量：vif 的 lambda 里内层接收者会把 pagerData 遮蔽掉
            // 屏幕视图底下那行字：**能点 / 不能点**两种形状。
            //
            // 为什么必须写：这块画面用户上手就会去戳。
            // **能点而不说** → 他根本不知道能点（于是白用终端）；
            // **不能点而不说** → 他会以为坏了、反复戳（"点了没反应"是这个项目的老毛病）。
            // ⚠️⚠️ **同一句文案要拆成两个 `vif`** ✓✓（2026-09-26 实测 ✓）：
            // Kuikly 的 `attr { }` **只在创建时求值一次** ✗ —— 写成 `if (…) "a" else "b"`
            // 的话，**切换模式不会重绘** ✗（截图实测：模式已是光标、底下还写着"拖动 = 滚动" ✗）。
            // 拆成两个 `vif`、把 `screenCursor` 放进条件里就一定能重生 ✓
            //（这招在本文件到处在用 —— 屏幕面板本身就是这么显隐的 ✓）。
    vif({ ctx.connected && ctx.showsScreen() && ctx.screenCursor && ctx.screenCanClick }) {
        Text {
            attr {
                text("拖动 = 移动光标 · 点一下 = 在光标处点击")
                fontSize(11f)
                color(Ds.Color2.textDim)
                marginTop(6f)
            }
        }
    }
}


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.connectedBar(ctx: ConsoleCtx) {
            // ── 主区域 ──
            // 三个面板都写在同一个容器里，各自用 `vif` 控制是否**进视图树**。
            // 没选中的视图根本不会被创建——`AirScreen` 不进树就不会建 socket，
            // daemon 那边也就不采集。省电是这条链路的自然结果，不是额外做的功耗管理。
    vif({ ctx.connected }) {
        View {
            attr {
                flex(1f)
                marginTop(8f)
                // ⚠️ 必须**显式设置两个方向**。Kuikly 的 attr 是「设置」语义：
                // `if (!stacked) flexDirectionRow()` 在不满足时不会把方向复位成
                // 纵向，上一次设的 ROW 会留着——表现就是切到「上下」后面板仍并排
                // （实测踩过）。
                // ⭐⭐ **给主区域一个最小高度** ✓✓（2026-09-26 加 ✓）：
                // 为什么必须有它：**横屏下这一块会被兄弟块挤到几乎为零** ✗ ——
                // 实测（`AirScreenSize` / `AirTerminalSize` ✓）：
                //   **竖屏** `pane=493x1242` ✓（够用 ✓）
                //   **横屏·左右** `1089x91` ✗、**横屏·上下** `2195x0` ✗（**与方向无关** ✓）
                // 原因是**兄弟块的行高是按竖屏定的** ✓：状态三行 + 工具栏 + 屏幕区提示
                // + 两排屏幕键行 + 输入行 + 两排终端键行 ≈ `1000` ✗ —— 竖屏 `2400` 够分 ✓，
                // 横屏只有 `1080` ✗ ⇒ **主区域被挤成 0~91** ✗ ⇒ 画面完全没法看 ✓。
                // ⇒ 画面是这块屏幕的**第一优先级** ✓ ⇒ 先保底 ✓，让别的块去挤 ✓。
                minHeight(220f)
                if (ctx.stacked) flexDirectionColumn() else flexDirectionRow()
            }
            vif({ ctx.showsTerminal() }) { terminalPane(ctx, gapRight = !ctx.stacked) }
            vif({ ctx.showsScreen() }) { screenPane(ctx, gapRight = !ctx.stacked) }
            vif({ ctx.showsShot() }) { shotPane(ctx) }
            vif({ ctx.showsTranscript() }) { transcriptPane(ctx) }
        }
    }
}
