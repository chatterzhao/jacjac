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
internal fun ViewContainer<*, *>.hiddenKeyboardInput(ctx: ConsoleCtx) {
            // 命令输入：终端专用。终端视图不可见时收起来，
            // 免得用户对着一个发出去看不见反应的框发呆。
            // ⚠️ **这里不再有可见的输入框。**
            //
            // 之前放了一个 TextArea + 发送键，但那是**多余的**：
            // 终端 View 自己就实现了 `onCreateInputConnection`（见
            // AirTerminalRenderView.kt:513）——点终端就弹键盘、文字直接
            // 进 PTY，而且点哪儿光标去哪儿（走 tmux 的 mouse 模式）。
            //
            // 两套输入并存反而把体验割裂了：键盘弹出来时
            // 「终端 + 输入框 + 键条 + 键盘」四层叠在一起，
            // 终端被压到只剩两三行，看着像远程控制而不是终端。
            //
            // 现在输入交给终端本身（SSH Client客户端就是这么做的），
            // 下面只留一个**看不见的 Input**，唯一用途是拿键盘高度。
            // 它不可见、不参与布局，只订阅 keyboardHeightChange。
    Input {
        attr {
            // ⚠️⚠️ **只写 size(1f,1f)+opacity(0f) 不够** ✗✓（2026-10-23 实测 ✓）：
            //   那个原生输入框**仍然占着一块 300×48 的命中区**（就在键条上方），
            //   用户点空白处会**莫名其妙弹出键盘**（实测：点屏幕视图下方的空白 → 键盘弹起、
            //   画面被压扁）✓。opacity 只让眼睛看不见，不解决"谁接了这一下" ✗。
            //   ⇒ 用绝对定位把它挪到屏幕外：仍然收 keyboardHeightChange ✓，
            //     但不再抢任何一次点击 ✓。
            absolutePosition(-1000f, -1000f)
            size(1f, 1f)
            opacity(0f)
        }
        event {
            keyboardHeightChange { params ->
                ctx.keyboardAnimation = createKeyboardAnimation(params)
                ctx.keyboardHeight = params.height
            }
        }
    }
}
