package dev.aircontrol.app.page

// ⚠️ **这个文件是从 ConsolePage.kt 的 `body()` 里抽出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// ⚠️ 每一节的函数体都是**原封不动的块** ✓ —— 只做了整体缩进平移 ✗。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓：结构变了，界面必须一个字不变 ✓。

import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.compose.Button
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.protocol.CLIENT_VERSION
import dev.aircontrol.app.view.SafeAreaPadding


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.noticeBar(ctx: ConsoleCtx) {
    // ── 刚刚发生的那件事（**固定，不随表单滚走**）────────────────────────
    //
    // ⚠️ 为什么必须在这里也说一遍：`status` 原来**只在主屏**渲染
    // （`if (ctx.connected) … else ctx.status`），而**会设它的表单操作都发生在
    // 「设置」这个全屏浮层里** ✗ —— 于是"填了非法端口 → 点连接并保存 → 界面一个字没变" ✓。
    //
    // 只显示 [ConsoleCtx.notice]（**刚刚发生的事** ✓），不显示 `status` 本身 ✗ ——
    // 后者初值就是"未连接"、永远非空，摆在这里会变成一条常驻噪音 ✓（第一版就这么错的）。
    vif({ ctx.notice.isNotEmpty() }) {
        Text {
            attr {
                text(ctx.notice)
                fontSize(Ds.Type.caption)
                color(Ds.Color2.link)
                height(SETTINGS_STATUS_H)
                marginTop(6f)
                opacity(ctx.noticeAlpha)
            }
        }
    }
}


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.settingsTitleBar(ctx: ConsoleCtx) {
    View {
        attr {
            // 固定高度，下面的 Scroller 才算得准（同 sessionDrawer）
            height(DRAWER_TITLE_H)
            flexDirectionRow()
            alignItemsCenter()
        }
        Text {
            attr {
                text("设置")
                fontSize(Ds.Type.display)
                color(Ds.Color2.text)
                flex(1f)
            }
        }
        // 「关闭」原来是**一行灰字**，而它旁边四个同类操作（展开/收起、检查更新、
        // 复制）都有灰底按钮的待遇——只有退出的那个看起来像静态文字（评审指出）。
        // 而且整行都挂过 click，点标题或中间空白也会关掉设置、丢掉滚动位置。
        // 现在：给它按钮的样子，热区只限按钮本身。
        Button {
            attr {
                padding(Ds.Space.md)
                borderRadius(Ds.Radius.control)
                backgroundColor(Ds.Color2.neutralAction)
                highlightBackgroundColor(dim(Ds.Color2.neutralAction))
                titleAttr {
                    text("关闭")
                    fontSize(Ds.Type.body)
                    color(Ds.Color2.text)
                }
            }
            event { click {
                // 关设置时把子页也收起——否则下次打开设置会直接落在上次那个子页上
                ctx.settingsMoreOpen = false
                ctx.settingsAboutOpen = false
                ctx.stopDiscovery()
                ctx.settingsOpen = false
            } }
        }
    }
}


/**
 * ★★ 「关于」子页 ✗✓（2026-10-05 加 ✓，用户点名：「右侧一个 〉 图标，打开新页面」✓）。
 *
 * ★ 形状【照抄 `settingsTitleBar`】✓（同文件 ✓）：标题 ＋ 右侧一个按钮 ＋ 下面是内容 ✓。
 * ⚠️ 而它是【叠在设置页之上】的一层 ✓（见 `settingsOverlay` 末尾的 `vif` ✓）——
 *   ★ 所以它【要自己让开系统界面 ✗】（★ 浮层是另一层 ✓，`settingsOverlay` 也是自己让的 ✓）。
 *   ★ 所以它自己【要能返回】✗，而且返回时设置页【原封不动】✓（滚动位置也不动 ✓）。
 */
internal fun ViewContainer<*, *>.aboutSubPage(ctx: ConsoleCtx, pageWidth: Float, pageHeight: Float) {
    View {
        attr {
            // 盖住设置页：★ 和 `settingsOverlay` 自己那个做法一致 ✓
            absolutePosition(0f, 0f)
            size(pageWidth, pageHeight)
            backgroundColor(Ds.Color2.bg)
            // ⚠️⚠️ **必须让开系统界面** ✗✓（2026-10-05 实测抓到 ✓）——
            //   ★ 第一版【没有让 ✗】⇒ 真机截图里「关于」和「返回」
            //   【和系统时钟「挤在同一行」✗✓】，右上角「返回」被状态栏压住 ✓。
            //   ⚠️ 而 `settingsOverlay` 里【写着完全相同的那个坑 ✗】（第 1868 行 ✓）：
            //     「设置浮层原来【没有】让开系统界面 ⇒ App 自己的「设置」和系统时钟挤在同一行，
            //      右上角的「关闭」被切得只剩一个「闭」字」✓
            //   ⇒ ★ 浮层是【另一层】✗ ⇒ 【每一层都得自己让 ✗✓】✓
            val ins = pagerData.safeAreaInsets
            val pad = SafeAreaPadding.around(12f, ins.top, ins.left, ins.bottom, ins.right)
            padding(top = pad[0], left = pad[1], bottom = pad[2], right = pad[3])
        }
        // ── 标题栏：★ 形状照抄 `settingsTitleBar` ✓
        View {
            attr {
                height(DRAWER_TITLE_H)
                flexDirectionRow()
                alignItemsCenter()
            }
            Text {
                attr {
                    text("关于")
                    fontSize(Ds.Type.display)
                    color(Ds.Color2.text)
                    flex(1f)
                }
            }
            Button {
                attr {
                    padding(Ds.Space.md)
                    borderRadius(Ds.Radius.control)
                    backgroundColor(Ds.Color2.neutralAction)
                    highlightBackgroundColor(dim(Ds.Color2.neutralAction))
                    titleAttr {
                        text("返回")
                        fontSize(Ds.Type.body)
                        color(Ds.Color2.text)
                    }
                }
                event { click { ctx.settingsAboutOpen = false } }
            }
        }
        // ── 内容：★ 从设置页【搬过来】的两段（★ 一字未改 ✓）
        Text {
            attr {
                text("AirControl：把手机变成你电脑的屏幕和键盘，让 AI 在你的机器上干活。")
                fontSize(12f)
                color(Ds.Color2.textDim)
                marginTop(4f)
            }
        }
        Text {
            attr {
                text("手机看画面、发指令；真正的活在Server服务端那台机器上跑。")
                fontSize(11f)
                color(Ds.Color2.textDim)
                marginTop(3f)
            }
        }
        // ⚠️ **关于页不能只有一句话** ✗✓（2026-10-26 加 ✓，E2E 截图抓到 ✓）：
        //   实测打开「关于」只有上面两行介绍，**版本 / 许可 / 隐私 / 仓库地址一个都没有** ✓
        //   （`/tmp/v-about.png`）—— 而版本号只藏在设置页最底部 ✓。
        //   ⇒ 补三条**都经得起核对**的：版本（编译期常量 ✓）、仓库（真实地址 ✓）、
        //     数据去向（产品事实：没有账号/没有云端 ✓）。
        Text {
            attr {
                text("版本 " + CLIENT_VERSION)
                fontSize(12f)
                color(Ds.Color2.textDim)
                marginTop(12f)
            }
        }
        Text {
            attr {
                text("源码与发布：github.com/chatterzhao/aircontrol")
                fontSize(11f)
                color(Ds.Color2.textFaint)
                marginTop(3f)
            }
        }
        Text {
            attr {
                text("没有账号、没有云端；数据只在你和你的 Server服务端之间。")
                fontSize(11f)
                color(Ds.Color2.textFaint)
                marginTop(3f)
            }
        }
    }
}

/**
 * 「更多」子页：版本 / 检查更新 / 下载地址 / 连接诊断 / 安全。
 *
 * 形状照抄 [aboutSubPage]：全屏盖住设置页、自己让开系统安全区、标题栏带「返回」。
 * 内容只在 [settingsMoreSection] 里维护一份，主设置页不再重复。
 */
internal fun ViewContainer<*, *>.moreSubPage(ctx: ConsoleCtx, pageWidth: Float, pageHeight: Float) {
    View {
        attr {
            absolutePosition(0f, 0f)
            size(pageWidth, pageHeight)
            backgroundColor(Ds.Color2.bg)
            val ins = pagerData.safeAreaInsets
            val pad = SafeAreaPadding.around(12f, ins.top, ins.left, ins.bottom, ins.right)
            padding(top = pad[0], left = pad[1], bottom = pad[2], right = pad[3])
        }
        View {
            attr {
                height(DRAWER_TITLE_H)
                flexDirectionRow()
                alignItemsCenter()
            }
            Text {
                attr {
                    text("更多")
                    fontSize(Ds.Type.display)
                    color(Ds.Color2.text)
                    flex(1f)
                }
            }
            Button {
                attr {
                    padding(Ds.Space.md)
                    borderRadius(Ds.Radius.control)
                    backgroundColor(Ds.Color2.neutralAction)
                    highlightBackgroundColor(dim(Ds.Color2.neutralAction))
                    titleAttr {
                        text("返回")
                        fontSize(Ds.Type.body)
                        color(Ds.Color2.text)
                    }
                }
                event { click { ctx.settingsMoreOpen = false } }
            }
        }
        Scroller {
            attr {
                width(pageWidth - DRAWER_PAD * 2)
                height(pageHeight - DRAWER_PAD * 2 - DRAWER_TITLE_H)
            }
            View {
                attr { flexDirectionColumn(); padding(bottom = 24f) }
                settingsMoreSection(ctx)
            }
        }
    }
}
