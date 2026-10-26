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
import dev.aircontrol.app.client.fileDownload
import dev.aircontrol.app.client.fileList
import dev.aircontrol.app.client.fileRead
import dev.aircontrol.app.client.pickAndUpload


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.fileReadActionRow(ctx: ConsoleCtx) {
                // ── 「看文件」：把那台机器上的一个文本文件读到手机上 ──
                //
                // 为什么先做「读」：最常用的一步是"把那个文件打开看看"（日志/配置/报错/
                // AI 刚写的代码）。下载到手机与在线编辑要碰手机的文件系统与分享面板，
                // 是另一半的事 —— 而"读"这一半**不需要任何平台代码**就能真的有用。
    View {
        attr { flexDirectionRow(); alignItemsCenter(); marginTop(8f) }
        actionButton("看文件", Ds.Color2.surfaceHi) {
            ctx.showFileRead = !ctx.showFileRead
        }
        // ⚠️ **必须用 `vif`，不能用 Kotlin 的 `if`** ——
        // 构建器里的普通 `if` 只在**构建那一刻**求值一次，
        // 之后状态变了它不会重新渲染：点了「看文件」什么都不出现，
        // 而且**没有任何报错**（实测就栽在这儿 ✗）。
        vif({ ctx.showFileRead }) {
            Input {
                attr {
                    flex(1f)
                    height(34f)
                    marginLeft(6f)
                    backgroundColor(Ds.Color2.surface)
                    borderRadius(Ds.Radius.control)
                    // ⚠️ 空 = 工作目录 ✓（服务端 `resolveDir` 对空串就是 cwd ✓）——
                    //   原来只写"例：build.gradle.kts" ⇒ 用户不知道不填也能列 ✓
                    placeholder("留空 = 工作目录；例：build.gradle.kts")
                    placeholderColor(Ds.Color2.textFaint)
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.text)
                }
                ref { ctx.fileReadInputRef = it }
                event { textDidChange { ctx.fileReadPath = it.text } }
            }
            actionButton("下载", Ds.Color2.surfaceHi) {
                // 下载是"存成手机上的一个文件"：任意文件都行（不像"读"只给文本），
                // 所以它对**二进制**（图片、压缩包）才是唯一的办法 ✓
                if (!ctx.connected) {
                    ctx.status = "还没连上，下不了。"
                } else if (ctx.fileReadPath.isBlank()) {
                    ctx.status = "先写个路径。"
                } else {
                    AirClient.active?.fileDownload(ctx.fileReadPath.trim())
                }
            }
            actionButton("列一下", Ds.Color2.surfaceHi) {
                // "看文件"只能读**一个文件** ✗ —— 想"看看 build 里有什么"
                // 原来没有任何办法 ✓。这一下把"列"补上 ✓。
                if (!ctx.connected) {
                    ctx.status = "还没连上，列不了。"
                } else {
                    AirClient.active?.fileList(ctx.fileReadPath.trim())
                }
            }
            actionButton("传上去", Ds.Color2.action) {
                // "上传"= 把**手机上的**文件传到那台机器 ✓ ——
                // 与「下载」正好相反 ✓，两个方向都得通 ✓（Phase D 文件管理）。
                // 目标路径不问用户 ✗：就放在Server服务端工作目录根下、用原文件名 ✓，
                // 落盘到底在哪由Server服务端在结果里回 savedPath ✓，那条提示会写出来 ✓。
                if (!ctx.connected) {
                    ctx.status = "还没连上，传不了。"
                } else {
                    // 目标路径：**路径框里填的那个目录**（或某个文件旁边）✓ ——
                    // 留空就还是老行为（工作目录根下 ✓）。安全由Server服务端把关 ✓。
                    AirClient.active?.pickAndUpload(ctx.fileReadPath.trim())
                    ctx.pollPickedUpload(0)   // 选好之后由轮询取回（见它的注释 ✓）
                }
            }
            actionButton("读", Ds.Color2.action) {
                // 没连接时说清楚，而不是发一个注定没人收的请求
                if (!ctx.connected) {
                    ctx.status = "还没连上，读不了。"
                } else if (ctx.fileReadPath.isBlank()) {
                    ctx.status = "先写个路径（相对路径按Server服务端的工作目录算）。"
                } else {
                    AirClient.active?.fileRead(ctx.fileReadPath.trim())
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
internal fun ViewContainer<*, *>.shotActionRow(ctx: ConsoleCtx) {
    View {
        attr { flexDirectionRow(); alignItemsCenter(); marginTop(8f) }
        // ⚠️ 这里叫「现在截屏」，不叫「截图」。
        //
        // 同一屏里还有一个**视图**叫「截图」（下面那排 tab）。
        // 两个同名按钮一个"立刻去做"、一个"切到某个视图"——
        // 用户没法从字面判断点下去会发生什么，实测就是这个感觉。
        // 动作说时机、视图说看什么，这样才分得开。
        actionButton("现在截屏", Ds.Color2.surfaceHi) {
            // 没有桌面时**直接说清**，不发一个注定失败的请求。
            // 发出去的话，用户会看到"转了一会儿然后什么都没有" ✗ ——
            // 那比立刻说清糟得多：他会以为是自己网络的问题。
            if (ctx.executorHasDesktop) {
                // ⚠️ **顺手把「截图」视图打开**。
                // 只请求不显示的话，图确实截到了、也传回来了，
                // 但用户什么都看不见 —— 实测就是"点了按钮没反应"，
                // 和坏了没法区分。截图的按钮就该给出截图。
                ctx.showShot = true
                AirClient.requestScreenshot()
            } else {
                ctx.status = "这台Server服务端没有图形界面，截不了屏。终端和命令不受影响。"
            }
        }
        actionButton(
            label = { ctx.heartbeatLabel() },
            bg = { Ds.Color2.surfaceHi },
        ) { AirClient.ping() }
        // 流量：搭心跳的车回来的，所以放在心跳旁边 ——
        // 「按一下心跳，顺便看到花了多少」比藏进设置里更可能被用上。
        // 屏幕流状态：紧挨着流量显示 ✓ —— 两者是一件事的两面
        //（花了多少 / 现在什么画质帧率 ✓），分开放用户就得两头找 ✗
        vif({ ctx.uploadNote.isNotEmpty() }) {
            Text {
                attr {
                    text(ctx.uploadNote)
                    fontSize(10f)
                    color(Ds.Color2.textDim)
                    marginLeft(8f)
                    // ⚠️ **必须给个宽度上限**（2026-09-27 实测 ✗）：这三个说明【没有 flex】，
                    // 于是它们按内容宽度撑开 —— 而「已传到 /Users/…」那种长路径
                    // 会把同一行末尾的【「断开」整个挤出屏幕】✗（实测：那个红按钮消失不见了，
                    // 用户于是【没法断开】）。和上面那条 URL 同款修法 ✓。
                    flex(1f)
                    lines(1)
                }
            }
        }
        vif({ ctx.screenNote.isNotEmpty() }) {
            Text {
                attr {
                    text(ctx.screenNote)
                    fontSize(10f)
                    color(Ds.Color2.textDim)
                    marginLeft(8f)
                    // 同上：说明文字给宽度上限，别把「断开」挤出屏幕 ✓
                    flex(1f)
                    lines(1)
                }
            }
        }
        vif({ ctx.trafficNote.isNotEmpty() }) {
            Text {
                attr {
                    text(ctx.trafficNote)
                    fontSize(10f)
                    color(Ds.Color2.textDim)
                    marginLeft(8f)
                    // 同上：说明文字给宽度上限，别把「断开」挤出屏幕 ✓
                    flex(1f)
                    lines(1)
                }
            }
        }
        actionButton("断开", Ds.Color2.destructive) { ctx.disconnectDevice(AirClient.activeId.orEmpty()) }
    }
}
