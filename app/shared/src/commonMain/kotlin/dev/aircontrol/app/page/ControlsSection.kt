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
import dev.aircontrol.app.client.fileList
import dev.aircontrol.app.client.fileRead
import dev.aircontrol.app.client.fileWrite


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.controlsSection(ctx: ConsoleCtx, portrait: Boolean) {
            // ══ 已连接：低频操作一行，视图/布局各一行，其余全给内容 ══
    vif({ ctx.connected && ctx.controlsOpen }) {
        shotActionRow(ctx)

        fileReadActionRow(ctx)
            // 列出来的条目：目录点进去、文件点一下把路径填好（再按「读」✓）——
            // 这才叫"看文件"：**先看见有什么，再决定看哪个** ✓
            vif({ ctx.fileListNote.isNotEmpty() }) {
                Text {
                    attr {
                        text(ctx.fileListNote)
                        fontSize(10f)
                        color(Ds.Color2.textDim)
                        marginLeft(8f)
                    }
                }
            }
            // ⚠️ 不用 `flexDirectionColumn` 包一层 ✗ —— 面板本身就是竖排的 ✓，
            // 直接把这些行平铺进去就行 ✓（包一层反而编译不过：那个作用域里没有它 ✓）。
            vif({ ctx.fileEntries.isNotEmpty() }) {
                vif({ ctx.fileListPath.isNotEmpty() }) {
                        actionButton("← 上一层", Ds.Color2.surfaceHi) {
                            AirClient.active?.fileList(
                                dev.aircontrol.app.files.FileListText.parentPath(ctx.fileListPath),
                            )
                        }
                    }
                    // ⚠️ **必须用 `vfor`，不能用 `forEach`** ✗✓（2026-09-23 实测）：
                    // `forEach` 只在**第一次构建**时把行建出来 ✓ —— 之后列表变短变长
                    // 都**不会重建** ✓，于是出现"摘要更新了、行还是上一次的" ✗✗
                    //（我实测：点进 `.claude` 后摘要是"1 个目录" ✓，下面却还列着
                    //  上一次那 23 项 ✓）。vfor 才是变长列表的正解 ✓，
                    // 项目里连接历史/设备列表都用它 ✓。
                    vfor({ ctx.fileEntries }) { entry ->
                        actionButton(
                            (if (entry.dir) "📁 " else "📄 ") + entry.name +
                                "   " + dev.aircontrol.app.files.FileListText.sizeLabel(entry),
                            Ds.Color2.surface,
                        ) {
                            val child = dev.aircontrol.app.files.FileListText.childPath(ctx.fileListPath, entry.name)
                            if (entry.dir) {
                                AirClient.active?.fileList(child)   // 目录 → 进去 ✓
                            } else {
                                ctx.fileReadPath = child            // 文件 → 填路径 ✓
                                AirClient.active?.fileRead(child)   // 顺手读出来 ✓（二进制会由Server服务端说明 ✓）
                            }
                        }
                    }
            }
        // 下载状态（进度 / 存到哪了 / 失败原因）
        //
        // 「存哪了」必须显示：用户下一步就是去那儿找文件 ——
        // 只说"保存成功"等于让他自己猜 ✗。
        vif({ ctx.downloadNote.isNotEmpty() }) {
            Text {
                attr {
                    text(ctx.downloadNote)
                    fontSize(10f)
                    color(if (ctx.downloadNote.contains("下") || ctx.downloadNote.contains("失败")) Ds.Color2.warning else Ds.Color2.link)
                    marginTop(4f)
                }
            }
        }
        // 读到的内容（或失败原因）。**读不到就说读不到**，不显示一块空白 ✗
        vif({ ctx.showFileRead && ctx.fileContentMeta.isNotEmpty() }) {
            View {
                attr {
                    marginTop(6f)
                    backgroundColor(Ds.Color2.surface)
                    borderRadius(Ds.Radius.control)
                    padding(8f)
                }
                Text {
                    attr {
                        text(ctx.fileContentMeta)
                        fontSize(10f)
                        color(Ds.Color2.textDim)
                    }
                }
                Scroller {
                    attr { height(180f); marginTop(4f) }
                    Text {
                        attr {
                            text(ctx.fileContentText)
                            fontSize(11f)
                            color(Ds.Color2.text)
                        }
                    }
                }
                // 「改一下」：把内容改成可编辑的，再写回那台机器。
                //
                // ⚠️ 两步：先「改」展开编辑区（此时**什么都没发生**），
                // 再「写回」并且**要确认一次** —— 写盘没有撤销键 ✗，
                // 误触一下就把人家文件改了是最不该发生的事。
                View {
                    attr { flexDirectionRow(); alignItemsCenter(); marginTop(6f) }
                    actionButton(
                        label = { if (ctx.fileEditOpen) "收起编辑" else "改一下" },
                        bg = { Ds.Color2.surfaceHi },
                    ) {
                        ctx.fileEditOpen = !ctx.fileEditOpen
                        if (ctx.fileEditOpen) {
                            ctx.fileEditText = ctx.fileContentText
                            ctx.fileWriteNote = ""
                        } else {
                            ctx.writeConfirm = false
                        }
                    }
                    vif({ ctx.fileEditOpen }) {
                        actionButton(
                            label = { if (ctx.writeConfirm) "确认写回" else "写回" },
                            bg = { if (ctx.writeConfirm) Ds.Color2.destructive else Ds.Color2.action },
                        ) {
                            if (!ctx.writeConfirm) {
                                // 第一下只是**亮出确认**，不动任何文件
                                ctx.writeConfirm = true
                                // 第二道防线：原文非空、而编辑框是空的 → 明确提醒
                                //（第一道是"预填原文"，见 fileEditRef 那段注释）
                                val wiping = ctx.fileContentText.isNotEmpty() &&
                                    ctx.fileEditText.isEmpty()
                                ctx.fileWriteNote = if (wiping) {
                                    "⚠️ 编辑框是空的 —— 再点一次会把文件清空（备份仍在）。"
                                } else {
                                    "再点一次「确认写回」才会真的写 —— Server服务端会先把原文备份一份。"
                                }
                            } else {
                                ctx.writeConfirm = false
                                AirClient.active?.fileWrite(
                                    ctx.fileReadPath.trim(),
                                    ctx.fileEditText,
                                )
                            }
                        }
                    }
                }
                vif({ ctx.fileEditOpen }) {
                    Input {
                        attr {
                            height(140f)
                            marginTop(4f)
                            backgroundColor(Ds.Color2.bg)
                            borderRadius(Ds.Radius.control)
                            fontSize(11f)
                            color(Ds.Color2.text)
                            // 编辑区**多行**（Kuikly 的 API 叫 lines(n)）——
                            // 单行的话改代码/配置基本没法用 ✗
                            lines(6)
                        }
                        // ⚠️ **必须把原文填进去**（真机上抓到的 bug）：
                        // 只设 `ctx.fileEditText` 是不够的 —— 那只改了状态，
                        // **控件里还是空的** ✗。用户点「改一下」看到的是一个空框，
                        // 随手写两个字再「写回」，**整个文件就被清成那两个字了** ✗✗
                        //（虽然Server服务端留了备份，但那是"没出事"的运气，不是设计）。
                        // `ref {}` 只在创建时执行一次，所以这里正好用来做初值。
                        ref {
                            ctx.fileEditRef = it
                            it.view?.setText(ctx.fileEditText)
                        }
                        event { textDidChange { ctx.fileEditText = it.text } }
                    }
                }
                vif({ ctx.fileWriteNote.isNotEmpty() }) {
                    Text {
                        attr {
                            text(ctx.fileWriteNote)
                            fontSize(10f)
                            color(if (ctx.fileWriteNote.contains("已写回")) Ds.Color2.link else Ds.Color2.warning)
                            marginTop(4f)
                        }
                    }
                }
            }
        }

        // ── 三个视图：各自独立开关，各自一种选中色 ──
        // 点一下选中、再点一下取消。颜色不同不是为了好看：
        // 两三个同时开着时，光看「哪个亮着」分不清谁是谁。
        View {
            attr { flexDirectionRow(); alignItemsCenter(); marginTop(8f) }
            Text {
                attr { text("视图"); fontSize(12f); color(Ds.Color2.link); marginRight(6f) }
            }
            toggleChip(
                "终端",
                active = { ctx.showTerminal },
                activeBg = ACCENT_TERMINAL,
            ) { ctx.showTerminal = !ctx.showTerminal
            // ⭐ 选完就收面板 ✓（面板使命已完成 ✓；收掉才让得出纵向空间 ✓，见 roadmap #474/#475 ✓）
            ctx.controlsOpen = false }
            toggleChip(
                "屏幕",
                active = { ctx.showScreen },
                activeBg = ACCENT_SCREEN,
            ) {
                val turningOn = !ctx.showScreen
                ctx.showScreen = turningOn
                if (turningOn) {
                    // ⭐ **竖屏下把屏幕放到整宽** ✓✓（2026-10-23 实测 ✓）：
                    //   左右分栏时屏幕只有半屏宽（384px）—— 一个 1470×956 的桌面
                    //   缩进去只有 384×250，字和按钮都看不清，大片黑边 ✗。
                    //   屏幕是"看"的视图，宽度就是可读性 ⇒ 竖屏默认改成上下。
                    //   用户仍可在「布局」里改回左右（那之后本方法不再覆盖）。
                    if (!ctx.stacked && portrait) {
                        ctx.stacked = true
                    }
                    // 键条归屏幕：否则终端那条和屏幕这条会同时出现（两排键抢地方）
                    // ⚠️ 先把终端的 IME 焦点收走：否则点屏幕输入框时字仍打进终端
                    ctx.terminalRef?.view?.hideKeyboard()
                    ctx.noteFocus("screen")
                } else if (ctx.showTerminal) {
                    ctx.noteFocus("terminal")
                }
                // ⭐ 选完就收面板 ✓（面板使命已完成 ✓；收掉才让得出纵向空间 ✓，见 roadmap #474/#475 ✓）
                ctx.controlsOpen = false
                ctx.status = if (ctx.showScreen) "屏幕视图：开" else "屏幕视图：关"
            }
            // 只在看屏幕时出现：省流量说的是屏幕流，平时冒出来只会占地方
            toggleChip(
                "截图",
                active = { ctx.showShot },
                activeBg = ACCENT_SHOT,
            ) { ctx.showShot = !ctx.showShot
            // ⭐ 选完就收面板 ✓（面板使命已完成 ✓；收掉才让得出纵向空间 ✓，见 roadmap #474/#475 ✓）
            ctx.controlsOpen = false }
            // 转录 = 结构化会话（ACP）。它和「终端」是两条路，
            // 但**不是互斥选项** —— 和另外三个视图一样各开各的，
            // 没打开结构化会话时这块会自己说明该怎么开。
            toggleChip(
                "转录",
                active = { ctx.showTranscript },
                activeBg = ACCENT_TRANSCRIPT,
            ) { ctx.showTranscript = !ctx.showTranscript
            // ⭐ **让状态可见** ✓✓（2026-09-26 加 ✓）：☰ 面板的开/关从外面**观测不到** ✗，
            // 自动化夹具"到底点没点中"只能靠顶部这行提示判断 ✓（亮 6 秒 ✓，见 docs/input-ux.md §5）。
            ctx.status = if (ctx.showTranscript) "视图：转录 开" else "视图：转录 关"
            // ⭐ 选完就收面板 ✓（面板使命已完成 ✓；收掉才让得出纵向空间 ✓，见 roadmap #474/#475 ✓）
            ctx.controlsOpen = false }
        }

        // ── 布局：只影响选中的视图怎么排 ──
        View {
            attr { flexDirectionRow(); alignItemsCenter(); marginTop(6f) }
            Text {
                attr { text("布局"); fontSize(12f); color(Ds.Color2.link); marginRight(6f) }
            }

            // ⚠️⚠️ **必须另起一行** ✗✓（2026-09-30 实测修的 ✓）：
            //   原来这三颗挤在「视图」那一行里 ✓ ⇒ **五颗 chip 溢出屏幕** ✗
            //   ⇒ **「原始尺寸」被切在右边缘、用户根本够不着** ✗✓
            //  （**够不着的按钮等于没做** ✓）。
            //   ⚠️ 没有用 `flexWrap` ✗ —— **那是没验证过的 API** ✓（技能第一条规矩：别自己发明 ✓），
            //   而**"再开一行"用的还是现成的 `flexDirectionRow()`** ✓。
            tabButton("左右", { !ctx.stacked }) { ctx.stacked = false }
            tabButton("上下", { ctx.stacked }) { ctx.stacked = true }
            // 截图另有「全屏」形态：弹层看细节，不占布局空间
            vif({ ctx.showsShot() }) {
                tabButton("截图全屏", { ctx.shotFullscreen }) { ctx.shotFullscreen = true }
            }
        }

        // ⭐ **「画面」与「画质」是两件事，分两行** ✓✓（2026-10-01 用户提的 ✓）——
        //   **「画面」= 怎么放进控件** ✓（看得全／点得着／看得清 ✓）；
        //   **「画质」= 发多少数据** ✓（原画／省流／流畅 ✓）。
        //   ⚠️ 挤一行已经出过一次事 ✗✓：五颗 chip 溢出屏幕 ⇒ 最后一颗被切在右边缘、够不着 ✓
        //  （**够不着的按钮等于没做** ✓）。
        vif({ ctx.showScreen }) {
            View {
                attr { flexDirectionRow(); alignItemsCenter(); marginTop(8f) }
                Text {
                    attr { text("画面"); fontSize(12f); color(Ds.Color2.link); marginRight(6f) }
                }
                toggleChip(
                    "铺满屏幕",
                    active = { ctx.screenFill },
                    activeBg = ACCENT_SCREEN,
                ) {
                    ctx.screenFill = !ctx.screenFill
                    saveFlag(FLAG_SCREEN_FILL, ctx.screenFill)
                    // ⚠️ **两档互斥** ✗✓（开一个就把另一个关掉 ✓）
                    if (ctx.screenFill) {
                        ctx.screenOriginal = false
                        saveFlag(FLAG_SCREEN_ORIGINAL, false)
                    }
                    ctx.controlsOpen = false
                }
                toggleChip(
                    "原始尺寸",
                    active = { ctx.screenOriginal },
                    activeBg = ACCENT_SCREEN,
                ) {
                    ctx.screenOriginal = !ctx.screenOriginal
                    saveFlag(FLAG_SCREEN_ORIGINAL, ctx.screenOriginal)
                    if (ctx.screenOriginal) {
                        ctx.screenFill = false
                        saveFlag(FLAG_SCREEN_FILL, false)
                        // 换档时把滚动位置归零 ✓（否则会莫名其妙偏一块 ✓）
                        ctx.screenOffX = 0f
                        ctx.screenOffY = 0f
                    }
                    ctx.controlsOpen = false
                }
            }
        }

        // ⭐⭐ **画质三档：原画 / 省流 / 流畅** ✓✓（**独立一行** ✓，2026-10-01 用户提的 ✓）——
        //   三档的分工见 `ScreenQualityLevel` 的注释 ✓（**与参考实现的三档逐字对上** ✓）。
        //   ⚠️ **档位名只许从 `label()` 来** ✗（写歪一个字，用户就看不懂那一档在干什么 ✓）。
        vif({ ctx.showScreen }) {
            View {
                attr { flexDirectionRow(); alignItemsCenter(); marginTop(8f) }
                Text {
                    attr { text("画质"); fontSize(12f); color(Ds.Color2.link); marginRight(6f) }
                }
                // ⚠️ **这是"单选"，不是三个开关** ✗✓ —— 恒有且只有一档生效 ✓
                //（**几个开关都亮着、而行为只按一个走，是最容易让人困惑的那种界面** ✗）。
                for (level in dev.aircontrol.app.view.ScreenQualityLevel.entries) {
                    toggleChip(
                        level.label(),
                        active = { ctx.screenQuality == level },
                        activeBg = ACCENT_SCREEN,
                    ) {
                        ctx.screenQuality = level
                        saveString(FLAG_SCREEN_QUALITY, level.wire())
                        // ⚠️ **换档必须收面板** ✗✓：下一帧整棵树会重建 ✓（换档 = 换树 ✓），
                        //   面板留在树上会**卡在旧树里** ✓。
                        ctx.controlsOpen = false
                    }
                }
            }
        }
        // ⭐⭐ **输入模式** ✓✓（2026-09-26 加，用户要求"触摸/光标分开、一个按钮切" ✓）
        // 触摸 = 手指就是鼠标（点哪点哪 ✓）；光标 = 手指当触控板（拖=移光标 ✓、点=在光标处点 ✓）
        // 见 docs/input-ux.md ✓
        View {
            attr { flexDirectionRow(); alignItemsCenter(); marginTop(8f) }
            Text {
                attr { text("输入"); fontSize(12f); color(Ds.Color2.link); marginRight(6f) }
            }
            tabButton("触摸", { !ctx.screenCursor }) { ctx.useScreenCursor(false) }
            tabButton("光标", { ctx.screenCursor }) { ctx.useScreenCursor(true) }
        }
    }
}
