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
                text("拖动 = 移动光标 · 点一下 = 左键 · 长按松手 = 右键")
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
/**
 * 网络断开但**页面还留着**时的横幅。
 *
 * 远程桌面/终端正开着，掉线不该把人踢回连接历史；先保住页面，
 * 用一条不遮内容的横幅说明“在重连”，并把「立即重试」「断开」放在手边。
 * 只有认证失败（码错/撤销）才会真的收掉页面（见 `MirrorSection` 的 keepPanes）。
 */
internal fun ViewContainer<*, *>.networkLostBar(ctx: ConsoleCtx) {
    vif({ ctx.connected && ctx.reconnecting }) {
        View {
            attr {
                backgroundColor(Ds.Color2.warningSurface)
                borderRadius(8f)
                padding(10f)
                marginTop(8f)
            }
            Text {
                attr {
                    text("网络断了 · 原页面先留着")
                    fontSize(12.5f)
                    color(Ds.Color2.onWarning)
                }
            }
            Text {
                attr {
                    text("正在自动重连；输入已暂停，恢复后会自动继续。")
                    fontSize(11f)
                    color(Ds.Color2.textDim)
                    marginTop(3f)
                }
            }
            View {
                attr { flexDirectionRow(); alignItemsCenter(); marginTop(8f) }
                actionButton("立即重试", Ds.Color2.action) { ctx.retryConnect() }
                View { attr { width(8f) } }
                actionButton("断开", Ds.Color2.neutralAction) { ctx.disconnect() }
            }
        }
    }
}

internal fun ViewContainer<*, *>.connectedBar(ctx: ConsoleCtx) {
            // ── 主区域 ──
            // 三个面板都写在同一个容器里，各自用 `vif` 控制是否**进视图树**。
            // 没选中的视图根本不会被创建——`AirScreen` 不进树就不会建 socket，
            // daemon 那边也就不采集。省电是这条链路的自然结果，不是额外做的功耗管理。
            // 控制面板展开时先移除原生视图，避免它盖住 Kuikly 控件。
    vif({ ctx.connected && !ctx.controlsOpen }) {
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
            // ⚠️ **屏幕拿到焦点时，给它更多空间** ✗✓（2026-10-23 实测 ✓）：
            //   上下布局里两者各 flex(1f) ⇒ 屏幕只有 322px 高，一张 1470×956 的桌面
            //   缩成一条横带（上下都裁掉）✗。屏幕是"看"的视图，高度就是可读性 ⇒
            //   屏幕 2 / 终端 0.35（约 85% : 15%）✓；终端仍留着，能看最后几行 ✓。
            //   两个分支都写出来（不是条件改 flex）—— Kuikly 的 attr 是"设置"语义，
            //   按条件不设值会把上一次的值留着（见上面 flexDirection 那条注释）✓。
            // ⚠️⚠️ **每个窗格只能有一个 `vif` 分支** ✗✓（2026-10-25 修 ✓，由 E2E 抓到 ✓）：
            //   原来"共享/聚焦"两种布局各写了一个 `vif` 分支 ✗ —— 聚焦状态一变，
            //   Kuikly 会**卸载一棵、新建一棵** ✓ ⇒ `AirScreen` 原生视图被**重建** ✓
            //   ⇒ 新视图建一条新 `/screen` 通道 ✓，而旧视图没被立刻 dealloc ✗
            //   ⇒ **旧通道一直活着**（实测：切到省流后，服务端仍在打 1470x956 @8fps ✓，
            //     同一时刻挂着原画/省流/流畅三条流 ✓）。
            //   ⇒ flex 用**表达式**给（attr 是"设置"语义，每次都有值 ✓，不会留旧值 ✓）。
            vif({ ctx.showsTerminal() }) {
                terminalPane(
                    ctx,
                    gapRight = !ctx.stacked,
                    flex = if (ctx.showsScreen() && ctx.focusedPane == "screen") 0.35f else 1f,
                )
            }
            vif({ ctx.showsScreen() }) {
                screenPane(
                    ctx,
                    gapRight = !ctx.stacked,
                    flex = if (ctx.showsTerminal() && ctx.focusedPane == "screen") 2f else 1f,
                )
            }
            vif({ ctx.showsShot() }) { shotPane(ctx) }
            vif({ ctx.showsTranscript() }) { transcriptPane(ctx) }
        }
    }
}


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
// ⚠️ 它要用 `body()` 里的两个局部量（pageW / pageH ✓）⇒ **当参数传进来** ✓
//    （不去重新计算它们 ✗ —— 那会引入第二份真相 ✓）

/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.noneShownHint(ctx: ConsoleCtx) {
            // 一个都没选：说清楚，别让用户对着空白发呆
    vif({ ctx.connected && ctx.showsNone() }) {
        Text {
            attr {
                text("上面四个视图都没选——点一下「终端 / 屏幕 / 截图 / 转录」就能看到内容")
                fontSize(12f)
                color(Ds.Color2.textFaint)
                marginTop(12f)
            }
        }
    }
}



/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.agentChipsRow(ctx: ConsoleCtx) {
            // 打开：这台机器上装了哪些 AI CLI；点一下就**新建一个会话**跑它。
            //
            // 为什么不叫「切换」（旧名）：旧语义是**替换当前那个** CLI，
            // 一次只能有一个；而「打开」是**再开一个**、互不影响 ——
            // 这才是「一机多智能体」。名字不对，用户就会以为新的会顶掉旧的。
            // ── 折叠控制区 ──
            //
            // 连上之后天天用的是「终端 + 输入 + 虚拟键」，那些控制（打开智能体、
            // 截图、心跳、断开、视图、布局）都是**偶发**操作。
            // 常驻会把终端区挤掉一截——手机上每一行像素都是终端行数。
            // 所以默认收起，由顶栏的「⋯」展开。
            // ⚠️ 必须带 `connected`：断线后 agents 还在内存里，
            // 只判 controlsOpen + agents.size 的话，这一行会**留在未连接的主界面上**
            // （实测截图发现）——没有连接却摆着一排"打开 Claude Code"，点了也没用。
    vif({ ctx.connected && ctx.controlsOpen && ctx.agents.size > 0 }) {
        // ⚠️ **分行摆，别指望一行放得下**（2026-09-23 实测踩到）：
        //
        // 原来就是一个 `flexDirectionRow` 的行，CLI 攒到 9 个之后**放不下**，
        // 它既不换行也不能滚 —— 右半边直接**够不到**：Codex 就在被裁掉的那半边里，
        // **手机上点不到它** ✗。那次是为了验 `@` 补全才发现的 ——
        // **功能做完了、入口却是死的**，只有照着用户的路走一遍才会露头。
        //
        // 用 `chunked` 手动分行（不依赖布局引擎的换行支持）：行数随 CLI 数量长，
        // 每个都在屏幕内、都点得到 ✓。
        for ((rowIndex, row) in ctx.agents.chunked(AGENTS_PER_ROW).withIndex()) {
            View {
                attr {
                    flexDirectionRow()
                    alignItemsCenter()
                    marginTop(if (rowIndex == 0) 6f else 4f)
                }
                if (rowIndex == 0) {
                    Text {
                        attr {
                            text("打开")
                            fontSize(12f)
                            color(Ds.Color2.link)
                            marginRight(6f)
                        }
                    }
                }
                for (agent in row) {
                    agentChip(agent, ctx)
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
internal fun ViewContainer<*, *>.disconnectedPane(ctx: ConsoleCtx) {
            // ══ 未连接：连接历史占首屏 ══
            //
            // **只在未连接时占首位**。连上之后用户要的是终端——
            // 那才是这个应用存在的理由；历史这时是低频信息，
            // 它在抽屉里另有一份（"设备"列表），首屏不该被它吃掉三分之一。
            //
            // 这是层次问题，不是"哪个更好看"：一屏只能有一个主角。
    vif({ !ctx.connected }) {
        // ── 首次使用：给一条**能走的路**，不是一句干提示 ──
        //
        // 2026-10-23 独立评审实测：原来的空状态只有一句「去设置连接」，
        // 用户不知道 Server服务端去哪装、装完长什么样，也不知道最省事的是扫码。
        // 而「去设置连接」还要再点开折叠区才看得到扫码 —— 首启的门槛全堆在这里。
        // ⇒ 空状态直接给三步 + 扫码主动作 + 手动入口 + 下载入口。
        vif({ ctx.connHistory.isEmpty() && ctx.devices.isEmpty() }) {
            firstRunPane(ctx)
        }
    }
}


/**
 * 首启欢迎屏：**三步走完就能连上**，而不是把用户丢进设置页。
 *
 * 为什么单独成一个函数：这一屏的判据是「第一次打开的人知不知道下一步」，
 * 和「未连接但有历史」是两种处境，混在一个函数里两边都不好改。
 */
internal fun ViewContainer<*, *>.firstRunPane(ctx: ConsoleCtx) {
    Scroller {
        attr { height(0f); flex(1f); marginTop(Ds.Space.lg); paddingBottom(Ds.Space.lg) }

        Text {
            attr {
                text("把电脑装进手机")
                fontSize(Ds.Type.display)
                color(Ds.Color2.text)
            }
        }
        Text {
            attr {
                text("不是投屏。是一台能跑 AI、能开终端的电脑，装在你口袋里。")
                fontSize(Ds.Type.body)
                color(Ds.Color2.textDim)
                marginTop(Ds.Space.xs)
            }
        }

        onboardingStep("1", "在电脑上装好 Server服务端", "Windows、macOS、Linux 都有安装包。")
        onboardingStep("2", "打开它，看屏幕上的二维码", "窗口里会显示二维码和连接码。")
        onboardingStep("3", "用手机扫这张码", "扫到就会自动连上；以后打开直接进终端。")

        View {
            attr { marginTop(Ds.Space.lg) }
            actionButton("扫码连接", Ds.Color2.action) { ctx.startScan() }
        }
        View {
            attr { marginTop(Ds.Space.sm) }
            actionButton("手动连接", Ds.Color2.neutralAction) { ctx.startNewConnection(MODE_IP) }
        }

        // 安装入口必须在首屏：没有它，「扫码连接」对一个还没装 Server服务端的人
        // 就是一句没有出路的命令。放在最后，是因为它只对「还没装」的人是第一步。
        View {
            attr { marginTop(Ds.Space.xl); flexDirectionRow(); alignItemsCenter() }
            Text {
                attr {
                    text("还没装 Server服务端？")
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.textDim)
                }
            }
            Button {
                attr {
                    marginLeft(Ds.Space.xs)
                    padding(4f)
                    backgroundColor(Ds.Color2.transparent)
                }
                Text {
                    attr {
                        text("去下载")
                        fontSize(Ds.Type.caption)
                        color(Ds.Color2.link)
                    }
                }
                event { click { openUrl(GITEE_PAGE) } }
            }
        }
    }
}

/** 首启三步里的一个小步：左边序号，右边标题 + 一句说明。 */
private fun ViewContainer<*, *>.onboardingStep(number: String, title: String, detail: String) {
    View {
        attr { flexDirectionRow(); marginTop(Ds.Space.md) }
        View {
            attr {
                width(24f)
                height(24f)
                borderRadius(Ds.Radius.pill)
                backgroundColor(Ds.Color2.tint(Ds.Color2.action, 0.18f))
                alignItemsCenter()
                justifyContent(FlexJustifyContent.CENTER)
            }
            Text {
                attr {
                    text(number)
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.link)
                }
            }
        }
        View {
            attr { flex(1f); marginLeft(Ds.Space.sm) }
            Text {
                attr {
                    text(title)
                    fontSize(Ds.Type.body)
                    color(Ds.Color2.text)
                }
            }
            Text {
                attr {
                    text(detail)
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.textDim)
                    marginTop(2f)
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
internal fun ViewContainer<*, *>.disconnectedWithHistory(ctx: ConsoleCtx) {
            // ══ 已连接：每台一行「已连接 ip:port:PIN」+ 重连/断开 ══
            //
            // 连上之后**不再摆输入框**——那些是一次性配置，长期占着首屏没意义。
            // 要再连一台就点「新建连接」，它把设置页打开。
            // 连接历史 + 「+ 新建连接」——**全页面只有这一处**，
            // 而且**只在未连接时出现**（连上后整块让给终端）
    vif({ !ctx.connected && (ctx.connHistory.isNotEmpty() || ctx.devices.isNotEmpty()) }) {
        View {
            attr { marginTop(10f) }
            // 「连接历史」而不是「已连接」：这里列的是**你连过的每一台**
            // 以及它现在的状态，不只是当前通着的那台——
            // 断了的、失败的同样要看得到（否则用户不知道刚才那次怎么了）。
            Text {
                attr { text("连接历史"); fontSize(11f); color(Ds.Color2.link) }
            }
            // ⚠️ **放在这里，不是放在"连接中"那张大卡片里** ✗。
            //
            // 第一版我加在大卡片上 ✓，可**断线时用户根本看不到那张卡片** ✗ ——
            // 他看到的是**这一屏**（连接历史 + 每台机器的状态）✓。
            // 实测：杀Server服务端 30 秒后，界面上只有「连接中」两个字 ✓。
            //
            // 连不上有两类常见原因，**别说成一种** ✗：
            //   ① Server服务端没在跑（它可能是个后台服务，也可能是终端里前台跑着的）
            //   ② 它在跑，但**不认识这个设备**了（换过实例目录 / 换过连接码 / 码过期）
            // 原来这里只说了①，而且断言"它是个命令行程序，关掉窗口就退了" ✗ ——
            // 用户 2026-09-28 指出这句不对（后台装的Server服务端关窗口根本不停）。
            // 所以改成两件都提，并且**不下断言**。
            vif({ ctx.connectSlow }) {
                Text {
                    attr {
                        text("还在连？先看电脑 —— 如果 Server服务端那边弹了「同意连接」，点一下「同意」才会通（不理它，约 1 分钟后自动拒绝）。" +
                            "\n\n还不行再看两件事：Server服务端还在那台机器上跑着吗；以及它是不是不认识这个设备了（那样得重新输入一次连接码）。")
                        fontSize(11f)
                        color(Ds.Color2.textFaint)
                        marginTop(6f)
                    }
                }
            }
            vfor({ ctx.connHistory }) { entry -> connectionStatusRow(entry, ctx) }
            // 历史里没有、但当前又连着的（比如刚用深链连上还没记档）补上
            vfor({ ctx.devices }) { device ->
                // ⚠️ `vfor` 体内必须**恰好一个非条件子节点**——
                // 直接套 `vif` 会在运行时抛
                // 「vfor creator闭包内子孩子必须为非条件指令」（实测崩过）。
                // 外面包一层普通 View 就合规了，里面的 `vif` 决定画不画。
                View {
                    // 历史里已经有的就不再画一遍（同一个 key 只出现一次）
                    vif({ ctx.connHistory.none { it.key == device.device.id } }) {
                        connectedDeviceRow(device, ctx)
                    }
                }
            }
            View {
                attr { marginTop(8f) }
                actionButton("+ 新建连接", Ds.Color2.action) { ctx.startNewConnection() }
            }
        }
    }
}
