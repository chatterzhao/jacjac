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
            event { click { ctx.settingsOpen = false } }
        }
    }
}
