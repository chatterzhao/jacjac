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
internal fun ViewContainer<*, *>.bodyScreenSection(ctx: ConsoleCtx) {
            // ⚠️⚠️ **这里原来还带 `&& !ctx.screenCursor`** ✗✓（2026-09-26 修 ✓）——
            // 那个条件把**后面的输入行与屏幕按键行一起关在了"触摸模式"里** ✗，
            // 于是切到光标模式后：**输入框整块不建** ✓、屏幕按键行也没了 ✗
            //（实测：点哪儿都不弹键盘、dump 里查无此节点 ✓）。
            // 现在这个块两种模式都进 ✓；触摸模式那句提示由它自己那句留空来管 ✓（见下 ✓）。
    vif({ ctx.connected && ctx.showsScreen() }) {
        Text {
            attr {
                text(
                    // ⭐ 光标模式下**这句留空** ✓✓（空文本不显示 ✓，零括号改动最安全 ✓）：
                    // 光标模式那句提示在它自己那个 `vif` 里 ✓（见上面 ✓）。
                    if (ctx.screenCursor) {
                        ""
                    } else if (ctx.screenCanClick) {
                        "点一下 = 点击 · 长按松手 = 右键 · 拖动 = 滚动 · 长按后拖 = 拖拽"
                    } else {
                        // ⚠️ **只取Server服务端那句原因的【首行】** ✓✓（2026-09-26 改，与Server服务端对齐 ✓）：
                        // Server服务端给的理由是**"短首行 + 换行 + 细节"**的格式 ✓（首行能独立成句 ✓），
                        // 而手机屏幕窄 ✗ —— 整段糊上来会变成一大块字 ✓，
                        // 用户反而看不到"到底怎么了" ✓。细节留给需要的人（Server服务端日志/Server服务端 ✓）。
                        // ⚠️ 用 `substringBefore` 而**不是** `lineSequence()` ✗✓：
                        // 后者是 **JVM 专有**的扩展 ✓ —— 这段是 Kuikly 的**公共代码** ✓，
                        // 用了它 Android 端编不过（实测：`Daemon compilation failed` ✗）。
                        "只能看，点不动 —— " + ctx.screenClickReason
                            .substringBefore('\n').trim()
                            .let { if (it.length > 60) it.take(60) + "…" else it }
                    },
                )
                fontSize(11f)
                color(if (ctx.screenCanClick) Ds.Color2.textDim else Ds.Color2.warning)
                marginTop(6f)
            }
        }
        // ⭐ **"键盘会注进哪"** ✓✓（2026-09-26 加）：`text` / `key` 的落点由**宿主前台**决定 ✗
        //（实测见 `docs/testing.md` §27：前台是终端 ⇒ 字进了终端 ✓；前台是浏览器 ⇒ 进了浏览器 ✗）。
        // 用户看不到Server服务端日志 ✓ ⇒ 把Server服务端观察到的那句话**原样**带到这里 ✓。
        // 空串（没拿到 / 没 attach / 已断开）⇒ **整块不显示** ✓（不猜、也不撒谎 ✓）。
        vif({ ctx.screenForeground.isNotEmpty() }) {
            Text {
                attr {
                    // 与上面那句同一个做法 ✓：**只取首行 ＋ 超长截断** ✓ ——
                    // 手机屏幕窄 ✗，整段糊上来会变成一大块字 ✓。
                    text(
                        ctx.screenForeground
                            .substringBefore('\n').trim()
                            .let { if (it.length > 60) it.take(60) + "…" else it },
                    )
                    fontSize(11f)
                    color(Ds.Color2.textDim)
                    marginTop(4f)
                }
            }
        }
        // 缺权限时给一条**现成的路**：请Server服务端打开那一页设置。
        //
        // 开关在**那台电脑**上，手机这边做什么都没用 —— 所以这个按钮
        // 发一条控制报文过去，由Server服务端把系统设置打开（见 AirScreenView）。
        // 只在Server服务端说"这一页真能解决"时才显示：按了没用的按钮比没有按钮更糟。
        // ⚠️⚠️ **这里原来有个「去开权限」按钮 —— 2026-09-25 按用户要求移出** ✗✓。
        //
        // 用户原话 ✓："我看Client客户端有个设置权限的 ✓。这块移出 ✓。**这完全不合理** ✓。
        // 权限应该在安装的时候或者每次用到相关功能时检查 ✓，**只有Server服务端可以处理** ✓，
        // 前端**仅仅可以提示**什么权限没有给 ✓，提示到Server服务端电脑授权 ✓。"
        //
        // 他对 ✓：开关在**那台电脑**上 ✓，手机点了也只是"请Server服务端去打开那一页" ✓ ——
        // 看起来像"手机能设权限" ✗，语义就是错的 ✓。现在只留**提示** ✓。
        vif({ !ctx.screenCanClick }) {
            Text {
                attr {
                    // **说清楚"下一步做什么"** ✓（2026-09-26 改）：原来只说"改不了" ✓ ——
                    // 用户会卡在原地 ✗。Server服务端那边确实有个「重新检测」按钮 ✓（2026-09-26 加的 ✓），
                    // 而且授权变化**要重启Server服务端才生效** ✓ —— 这两句就是他能照做的动作 ✓。
                    text(
                        "权限要在那台电脑上开 —— 手机这边改不了；" +
                            "在那台电脑的 AirControl 窗口里点「重新检测」" +
                            "（改完系统设置要重启Server服务端才生效）",
                    )
                    fontSize(11f)
                    color(Ds.Color2.textDim)
                    marginTop(6f)
                }
            }
        }
        // **采集这一半** ✓（2026-09-25 加）：缺「屏幕录制」权限时屏幕上什么都没有 ✓，
        // 而用户以前**连原因都看不到** ✗（"连上了但黑屏"）—— 和上面那条同一个规矩：
        // **说清缺什么 + 给一条现成的路** ✓。
        vif({ ctx.connected && ctx.showsScreen() && ScreenCaptureHint.shouldShowHint(ctx.screenCanCapture, ctx.screenCaptureReason) }) {
            Text {
                attr {
                    text(ScreenCaptureHint.text(ctx.screenCaptureReason))
                    fontSize(11f)
                    color(Ds.Color2.warning)
                    marginTop(6f)
                }
            }
            // ⚠️ **同上（2026-09-25 按用户要求移出）** ✗✓：手机不给"去开权限"这种入口 ✓，
            // 只提示缺什么、以及要去**那台电脑**上开 ✓（理由见上面那段注释 ✓）。
            vif({ !ctx.screenCanCapture }) {
                Text {
                    attr {
                        text("「屏幕录制」也要在那台电脑上开 —— 手机这边改不了")
                        fontSize(11f)
                        color(Ds.Color2.textDim)
                        marginTop(6f)
                    }
                }
            }
        }
        // 「打得出字」：屏幕视图的第二半（设计文档 §7 的 `text` 事件）。
        //
        // 为什么不复用终端那个输入：**两条通道的语义完全不同** ——
        // 终端那条往 PTY 写字节，这条是往**宿主当前的焦点**注入 Unicode。
        // 混在一起会出现"我以为在跟终端说话，字却打进了别的窗口"。
        //
        // ⚠️ 只在Server服务端说"能打字"时才给这个框。缺权限时**不另写一行说明** ——
        // 上面那句"点不动"的原因里写的本来就是同一个权限，
        // 再摆一个打不了字的框只会让人白试一次（能力可见 ≠ 把每项都念一遍）。
        // 「按键」那一行：ESC/TAB/方向键/回车 —— 屏幕这边的"键盘另一半"。
        //
        // 为什么不复用终端那条键条：**两条通道的去向完全不同**（终端往 PTY 写、
        // 这里往宿主的焦点送），而两个视图常常同开 —— 一条键条两条去向，
        // 用户永远说不清自己按的那个 ESC 去了哪儿 ✗。放在屏幕面板下面 = 去向写在脸上。
        //
        // 只在Server服务端说"能注入"时出现（和点击同一个能力位、同一个权限）。
        // ⚠️ 且**只在屏幕拿到焦点时**出现 ✓（2026-10-23）：终端拿到焦点时这排收起，
        //   否则两排键同时在场（同一件事两个去向，最容易被误按）✓。
        vif({ ctx.screenCanClick && !ctx.reconnecting && ctx.focusedPane != "terminal" }) {
            View {
                attr { flexDirectionRow(); alignItemsCenter(); marginTop(6f) }
                // ⭐⭐ **与终端页同一套按键、同一套排法** ✓✓（2026-09-26 按用户要求统一 ✓）：
                // 用户原话「**虚拟键盘按键与终端模式页面布局一样**」✓。
                // 当初这两条键条是**故意分开**的 ✓（注释：两条通道去向不同、怕用户
                // 说不清按的 ESC 去了哪儿 ✗）—— 那个顾虑现在由**焦点提示**兜住了 ✓
                //（顶部会写「键盘输入 → 屏幕区 / 终端 ✓」✓），所以布局可以统一 ✓。
                // ⚠️ 但**通道与修饰键状态仍然各用各的** ✓：这里发的是屏幕通道
                //（`ctx.screenRef…sendKey` ✓）、用的是 `screenShiftOn/…` ✓。
                //
                // ⚠️⚠️ **两行必须用 column 包住** ✓✓（2026-09-26 实测踩到 ✓）：
                // 父容器是**横向**的 ✗ —— 直接把两个 `View` 塞进来，它们会**并排**
                // （实测截图：`ESC SHIFT ↑ END PGUP` 与 `TAB CTRL ALT` 挤成了一行 ✗）。
                // 这一条老注释里早就写过（"必须独占一行" ✓），换布局时**照做**就行 ✓。
                View {
                    attr {
                        // ⭐⭐ **横屏时把两排键行【并成一排】** ✓✓（2026-09-26 加 ✓）：
                        // 横屏高只有 1080 ✓，而"状态+工具栏+提示+键行+输入行"这些兄弟块要 ~1000 ✗
                        // ⇒ 主区域被挤到 91（甚至 0）✗（实测见主区域 minHeight(220f) 旁的注释 ✓）。
                        // 而**横屏本来就宽**（2400 ✓）：两排并成一排既省一整排高度 ✓、又不缩小按键 ✓。
                        // 判据用视口宽高比 ✓，不依赖 App 传朝向 ✓。
                        if (pagerData.pageViewWidth > pagerData.pageViewHeight) flexDirectionRow()
                        else flexDirectionColumn()
                    }
                // 第一行：ESC · SHIFT · ↑ · END · PGUP（与终端第一行一致 ✓）
                View {
                    attr { flexDirectionRow(); alignItemsCenter() }
                    keyButton("ESC", ctx, "ESC") {
                        ctx.screenRef?.view?.sendKey("ESC", ctx.screenMods())
                    }
                    // ☰ 抽屉（与终端第一行对齐 ✓）。⚠️ `⌨` 是**终端专用** ✓ ——
                    // 屏幕这边的键盘由**输入框自己唤起** ✓，硬塞一个只会让人误按 ✓。
                    iconKeyButton(icon = { IconMenu(Ds.Color2.text) }) { ctx.drawerOpen = true }
                    modifierButton("SHIFT", { ctx.screenShiftOn }, Ds.Color2.actionPressed, ctx) {
                        ctx.screenShiftOn = !ctx.screenShiftOn
                    }
                    keyButton("↑", ctx, "UP") {
                        ctx.screenRef?.view?.sendKey("UP", ctx.screenMods())
                    }
                    keyButton("END", ctx, "END") {
                        ctx.screenRef?.view?.sendKey("END", ctx.screenMods())
                    }
                    keyButton("PGUP", ctx, "PAGEUP") {
                        ctx.screenRef?.view?.sendKey("PAGEUP", ctx.screenMods())
                    }
                }
                // 第二行：TAB · CTRL · ALT · ← · ↓ · → · ↵（与终端第二行一致 ✓）
                View {
                    attr {
                        flexDirectionRow(); alignItemsCenter()
                        // 并排时（横屏）改成左边距 ✓，否则两排会贴在一起 ✓
                        if (pagerData.pageViewWidth > pagerData.pageViewHeight) marginLeft(4f)
                        else marginTop(4f)
                    }
                    keyButton("TAB", ctx, "TAB") {
                        ctx.screenRef?.view?.sendKey("TAB", ctx.screenMods())
                    }
                    modifierButton("CTRL", { ctx.screenCtrlOn }, Ds.Color2.actionPressed, ctx) {
                        ctx.screenCtrlOn = !ctx.screenCtrlOn
                    }
                    modifierButton("ALT", { ctx.screenAltOn }, Ds.Color2.actionPressed, ctx) {
                        ctx.screenAltOn = !ctx.screenAltOn
                    }
                    keyButton("←", ctx, "LEFT") {
                        ctx.screenRef?.view?.sendKey("LEFT", ctx.screenMods())
                    }
                    keyButton("↓", ctx, "DOWN") {
                        ctx.screenRef?.view?.sendKey("DOWN", ctx.screenMods())
                    }
                    keyButton("→", ctx, "RIGHT") {
                        ctx.screenRef?.view?.sendKey("RIGHT", ctx.screenMods())
                    }
                    keyButton("↵", ctx, "ENTER") {
                        ctx.screenRef?.view?.sendKey("ENTER", ctx.screenMods())
                    }
                }
                }
            }
        }
        vif({ ctx.screenCanType && !ctx.reconnecting }) {
            View {
                attr { flexDirectionRow(); alignItemsCenter(); marginTop(6f) }
                Input {
                    attr {
                        flex(1f)
                        height(40f)
                        backgroundColor(Ds.Color2.surface)
                        borderRadius(Ds.Radius.control)
                        placeholder("点进Server服务端的输入框，再在这里打字")
                        placeholderColor(Ds.Color2.textFaint)
                        fontSize(Ds.Type.caption)
                        color(Ds.Color2.text)
                    }
                    // 同 ACP 那处：`ref {}` 只在创建时跑一次，发完清空要显式 setText
                    ref {
                        ctx.screenTypeRef = it
                        it.view?.setText(ctx.screenTypeDraft)
                    }
                    event { textDidChange {
                        ctx.screenTypeDraft = it.text
                        // ⭐ **实时差分发送** ✓✓ —— 退格/实时输入都靠这一句 ✓
                        ctx.pushScreenInput(it.text)
                        // ⭐ 打字就说明"键盘归屏幕这块" ✓（第 4 条焦点可见性 ✓）
                        ctx.noteFocus("screen")
                    } }
                }
                actionButton("打进去", Ds.Color2.action) { ctx.typeIntoHost() }
            }
        }
    }
}
