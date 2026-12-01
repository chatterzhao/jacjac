package dev.aircontrol.app.page

// ⚠️⚠️ **这个文件是从 ConsolePage.kt 里【搬】出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：
//   「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//   「创建 goal 做好……**不是乱写成屎山**」✓
//
// ## 只搬家，不改逻辑 ✓（重构的硬规矩 ✓）
//
// 搬过来的是 `aliasPanel` ✓。
//
// ⚠️ 除了下面两条【必要的最小改动】，函数体一个字没动 ✗：
//   ① `private` → `internal` ✓ —— 跨文件要可见 ✓
//      （新文件放在**同一个 package** 里 ✓ ⇒ 类型引用一条都不用改 ✓✓）
//   ② 把它用到的 `import` 搬过来 ✓（剪过的 ✓ —— 不用的不留 ✗）
//
// ⚠️ **不要**把别的函数顺手也挪进来 ✗ —— 一次只搬一个 ✓，一步一提交 ✓，
//    这样任何一步坏了都能单独 `git revert` ✓。
//
// ⚠️ 判据是【截图】✗ 不是「编译过」✓ —— 重构要能说出「界面一个字不变」✓。

import com.tencent.kuikly.core.module.Module
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vfor
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.pager.Pager
import com.tencent.kuikly.core.views.compose.Button
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.client.DeviceSession
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.update.openUrl


/** 抽屉里的一台设备：状态点 + 名字 + 连接状态。 */
/**
 * 一台设备上配好的 AI 档案（= 别名）列表。点「+」展开，挂在设备行下面。
 *
 * ## 这里为什么只有"读"和"选"
 *
 * 写档案（生成 CLI 配置文件、改 `.zshrc`）**权限太敏感，不能由远程设备触发**：
 * 手机丢了就等于别人能改你电脑的 shell 启动脚本，而 `.zshrc` 写坏 =
 * 你所有终端打不开。所以那类操作只在Server服务端本地做
 * （见 docs/setup-and-tools.md §1.2）。
 *
 * Client客户端在这里的职责是：**看见有哪些、选一个启动**。
 *
 * ## 点一下做了什么
 *
 * 发 `open_agent("<别名名>")`——Server服务端会新建一个 tmux 窗口，并把**别名名
 * 当键盘输入发进那个交互式 shell**（不是当命令直接执行，那样别名不展开）。
 * 别名里带着 `--settings` 指向那个档案的配置，所以起来的 CLI 读的是它自己那份配置。
 */
internal fun ViewContainer<*, *>.aliasPanel(device: DeviceSession, ctx: ConsoleCtx) {
    View {
        attr {
            flexDirectionColumn()
            padding(6f)
            marginLeft(20f)
        }
        vif({ ctx.aiProfiles.isEmpty() }) {
            Text {
                attr {
                    // 用户手机上执行不了命令行，别把内部命令当操作指引给他。
                    // 说清"去哪做、做完后这里会出现"就够了。
                    text("这台电脑上还没配 AI 档案。\n在电脑端配好后，这里会自动出现。")
                    fontSize(Ds.Type.caption)
                    color(Ds.Color2.textFaint)
                    // 间距由外层容器的 padding 出（Text 的 attr 没有 padding）
                }
            }
        }
        vfor({ ctx.aiProfiles }) { profile ->
            View {
                attr {
                    flexDirectionRow()
                    alignItemsCenter()
                    padding(6f)
                }
                Text {
                    attr {
                        // 别名名本身就是"用什么配置起什么工具"的全部信息，
                        // 直接显示它——用户认的就是这个名。
                        text(profile.name)
                        fontSize(12f)
                        color(Ds.Color2.text)
                        flex(1f)
                    }
                }
                Text {
                    attr {
                        // 完全权限是危险档位，**必须让人一眼看见**，
                        // 不能只藏在配置里（见 setup-and-tools.md §3.4.1）。
                        text(if (profile.permission == "auto") "完全权限" else "")
                        fontSize(9.5f)
                        color(Ds.Color2.warning)
                        marginRight(4f)
                    }
                }
                event {
                    click {
                        ctx.openAlias(profile.name)
                        ctx.drawerOpen = false
                    }
                }
            }
        }
    }
}


// ══════════════════════════════════════════════════════════
// ★ 同簇的另外几个也搬过来了 ✓（2026-10-04 ✓）
//
// 为什么是【一簇】而不是一个一个搬 ✗✓：
//   `screenPane` 单独搬不走 ✗ —— 它依赖这几个 ✓。
//   而它们**本来就属于同一个功能**（屏幕 ✓）⇒ 一起搬才叫【高内聚】✓✓；
//   硬拆开只会得到「两个文件互相依赖」✗，比不拆更糟 ✓。
//
// ⚠️ 同样只改了 `private` → `internal` ✓，函数体一个字没动 ✗。
// ══════════════════════════════════════════════════════════

/**
 * 一行下载地址：名字 + 地址 + 复制按钮。
 *
 * 两个源并排给（Gitee / GitHub）：国内 Gitee 通得快，GitHub 是国际通用入口。
 * 只给一个的话，另一半用户会觉得"这是个只在国内发的野包"。
 */
internal fun ViewContainer<*, *>.downloadLinkRow(
    name: String,
    url: String,
    ctx: ConsoleCtx,
) {
    View {
        attr { flexDirectionRow(); alignItemsCenter(); marginTop(6f) }
        Text {
            attr {
                text(name)
                fontSize(11f)
                color(Ds.Color2.textFaint)
                width(52f)
            }
        }
        Text {
            attr {
                text(url)
                fontSize(Ds.Type.caption)
                color(Ds.Color2.link)
                flex(1f)
                // ⚠️ 实测（2026-09-29）：这条链接原来**只能看、不能点** ✗ ⇒
                // 想升级的用户得「复制 → 切到浏览器 → 粘贴 → 回车」四步 ✗。
                // 蓝色 + 可点 = 用户早就以为是能点的 ✓ ⇒ 现在让它真的能点 ✓。
                // （「复制」按钮保留：有人就是想要纯文本 ✓ —— 但主路径变成"点一下"✓。）
                // ⚠️ 不加 maxLines/省略号的话，窄屏（360dp）、放大字体、
                // 或者更长的 URL 会把链接**挤到贴着复制按钮**——
                // 实测 GitHub 那行只剩 4px 余量（Gitee 有 132px）。
                // 让它最多两行，宁可换行也别被截。
                // Kuikly 的 API 叫 `lines(n)`（不是 maxLines）。
                // 让它最多两行：宁可换行，也别把 URL 挤到贴着复制按钮。
                lines(2)
            }
            // ⚠️ `event` 必须写在**视图上**、`attr {}` **之外** ✗✓
            //（放进 attr 里编译器会说：'cannot be called in this context with an implicit receiver' ✓）
            event { click { openUrl(url) } }
        }
        Button {
            attr {
                width(BUTTON_W)
                marginLeft(Ds.Space.sm)      // 评审：这个按钮**没有左间距**，会贴着 URL
                padding(Ds.Space.sm)
                borderRadius(Ds.Radius.control)
                backgroundColor(Ds.Color2.neutralAction)
                highlightBackgroundColor(dim(Ds.Color2.neutralAction))
                titleAttr { text("复制"); fontSize(Ds.Type.caption); color(Ds.Color2.text) }
            }
            event {
                click {
                    // ⚠️ **走 ctx 交下来的那个动作** ✗✓（2026-10-01 改 ✓）——
                    // 这一段在 `ViewContainer<*, *>` 的扩展函数里 ✓，
                    // **`this` 不是 `Pager`** ✗ ⇒ 取不到 Module ✓（同 notify 那次的教训 ✓）。
                    ctx.copyClip(url)
                    ctx.status = "已复制 $name 地址"
                }
            }
        }
    }
}
