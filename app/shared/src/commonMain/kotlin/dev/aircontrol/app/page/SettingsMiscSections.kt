package dev.aircontrol.app.page

// ⚠️ **这个文件是从 ConsolePage.kt 的 `body()` 里抽出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// ⚠️ 每一节的函数体都是**原封不动的块** ✓ —— 只做了整体缩进平移 ✗。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓：结构变了，界面必须一个字不变 ✓。

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vfor
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import com.tencent.kuikly.core.views.compose.Button
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.update.DOWNLOAD_PAGE
import dev.aircontrol.app.update.GITEE_PAGE


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.settingsMoreSection(ctx: ConsoleCtx) {
    vif({ ctx.settingsMoreOpen }) {
        // ══════════ 版本 ══════════
        //
        // 这里只放**Client客户端自己**的版本。
        View {
            // ⚠️ **标签与按钮【分两行】** ✗✓（2026-10-04 改 ✓，用户点名 ✓）：
            //   原来写成 `flexDirectionRow()` ⇒ 「看看 App 有没有新版：」与「检查更新」
            //   **挤在同一行** ✗ ⇒ 窄屏上容易被压得看不清 ✓。
            //   ⚠️ 去掉横排之后，那两处【为横排服务的】边距也要一起去掉 ✗ ——
            //   否则会留下「左边空 8dp、右边空 8dp」的无主空白 ✓。
            attr { marginTop(8f) }
            Text {
                attr {
                    // 实测：这个按钮孤零零悬着，没说它更新的是什么 ✗
                    // （上方「版本」区放的是**Server服务端**的版本 ⇒ 更容易误会 ✓）
                    text("看看 App 有没有新版：")
                    fontSize(11f)
                    color(Ds.Color2.textDim)
                }
            }
            actionButton(
                label = { if (ctx.pickingSource) "正在测速…" else "检查更新" },
                bg = { Color(IDLE_BG) },
            ) { ctx.checkUpdate() }
            vif({ ctx.updateNote.isNotEmpty() }) {
                Text {
                    attr {
                        text(ctx.updateNote)
                        fontSize(12f)
                        color(if (ctx.updateUrl.isNotEmpty()) Ds.Color2.warning else Ds.Color2.textDim)
                    }
                }
            }
        }
        vif({ ctx.updateUrl.isNotEmpty() }) {
            View {
                attr { marginTop(8f) }
                actionButton(
                    label = { if (ctx.pickingSource) "正在测速…" else "下载新版本" },
                    bg = { if (ctx.pickingSource) Ds.Color2.surfaceHi else Ds.Color2.successFill },
                ) { ctx.downloadNewVersion() }
            }
        }

        // ── 下载地址（**两个包都在这**）──
        //
        // 放在**版本**区而不是「关于」：它是"去哪拿版本"的问题，
        // 跟版本号是一件事；「关于」回答的是"这是个什么应用"。
        //
        // 两个源都给：国内 Gitee 通得快，GitHub 是国际通用入口。
        // 只给一个的话，另一半用户会觉得"这是个只在国内发的野包"。
        //
        // ⚠️ **标题原来只写「安装包下载地址」** —— 而"哪个包"恰恰是新用户最需要知道的：
        // 他刚装好手机 App，下一步要去**电脑上装Server服务端**，而那两个页面里
        // 既有Server服务端的包、也有手机 App 的新版本。写清楚"两个都在这"，
        // 他就不必猜、也不必去别处找。（原来那行还是全屏最小的字号，等于没说 ✗）
        Text {
            attr {
                text("Server服务端（电脑上跑的那个）和新版 App 都在这里下")
                fontSize(Ds.Type.micro)
                color(Ds.Color2.textFaint)
                marginTop(12f)
            }
        }
        downloadLinkRow("Gitee", GITEE_PAGE, ctx)
        downloadLinkRow("GitHub", DOWNLOAD_PAGE, ctx)

        // 连接码那句**不属于关于**——它是"怎么连"的注意事项，
        // 放到连接Server服务端里（见那一块）。

        // ══════════ 安全 ══════════
        // ══════════ 连接诊断 ══════════
        //
        // ⚠️ 为什么要有这一块（2026-09-29 加 ✓）：用户报「**经常提示断开重连**」✗，
        //   而断开归因原本**只 println 进 logcat** ✗ —— 手机在他手上，他看不到 ✓，
        //   于是"怎么会经常断"这个问题**没有证据可查** ✗。
        //   现在把最近几次断开的原因显示出来 ✓：他截个图，就能判是
        //   TCP 半开 / 读循环报断 / 还是看门狗判定静默 ✓（三者修法完全不同 ✓）。
        sectionTitle("连接诊断")
        val drops = ctx.devices.firstOrNull()?.recentDrops.orEmpty().takeLast(4)
        if (drops.isEmpty()) {
            Text {
                attr {
                    text("还没有断开记录 ✓（一直连着的话这里就是空的）")
                    fontSize(11f)
                    color(Ds.Color2.textFaint)
                    marginTop(4f)
                }
            }
        } else {
            Text {
                attr {
                    text("最近 ${drops.size} 次断开的原因（最新在最后）：")
                    fontSize(11f)
                    color(Ds.Color2.textDim)
                    marginTop(4f)
                }
            }
            drops.forEach { (_, why) ->
                Text {
                    attr {
                        text("· $why")
                        fontSize(11f)
                        color(Ds.Color2.textFaint)
                        marginTop(2f)
                    }
                }
            }
        }
        sectionTitle("安全")
        Text {
            attr {
                // "数据不经过其他端"是**安全/隐私**声明，不是"关于我们"。
                // 挂在关于下面会让人以为是在讲公司；挂在安全下面是讲事实。
                text("数据直接从你的Server服务端到你的手机，不经过任何其他端。")
                fontSize(12f)
                color(Ds.Color2.textDim)
                marginTop(4f)
            }
        }
        Text {
            attr {
                text("Server服务端跑在你自己的机器上；连接是你和它之间的直连。")
                fontSize(11f)
                color(Ds.Color2.textDim)
                marginTop(3f)
            }
        }
        // ══════════ 关于 ══════════
        //
        // 「关于」只回答一个问题：**这是个什么应用。**
        // 版本号在版本区、下载地址在版本区、数据怎么走在安全区——
        // 关于里再堆一遍，用户就得在三处看到同样的信息，反而记不住。
        sectionTitle("关于")
        Text {
            attr {
                // 「关于」只回答一个问题：这是个什么应用。
                // 一句话说完——版本、下载地址、数据怎么走都在各自的区里，
                // 这里再堆一遍，用户就得在三处看到同样的信息。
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
    }
}


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.settingsFootnote(ctx: ConsoleCtx) {
        // ⭐ **次要内容：默认收起** ✓✓（2026-10-01 加 ✓，见 `settingsMoreOpen` 的注释 ✓）
        //
        // ⚠️ **这一行必须在折叠【之外】** ✗✓ —— 本文件踩过一模一样的坑 ✓：
        //   上面「Server服务端：未连接」那段的注释写着"注释说在折叠之外、代码却在折叠里面"
        //   ⇒ 收起时那条状态完全看不见 ✗，**而收起恰恰是默认状态** ✓
        //   ⇒ **开关自己要是被折进去了，就永远展不开了** ✗。
    View {
        attr { flexDirectionRow(); alignItemsCenter(); marginTop(18f) }
        Text {
            attr {
                // ⚠️ **标签不能太长** ✗✓（2026-10-01 实测 ✓）——
                //   第一版写的是「更多：版本与更新、连接诊断、安全、关于」✓，
                //   而它**顶到了右边那个按钮上** ✗（截图里「关于」和「展开」几乎叠在一起 ✓）。
                //   ⇒ **短标签 ＋ 留出右边距** ✓（`marginRight` 那 8f 是给按钮让位的 ✓）。
                text("更多")
                fontSize(11f)
                color(Ds.Color2.textFaint)
                flex(1f)
                marginRight(8f)
            }
        }
        // ⚠️ 按 `settingsMoreOpen` **分两棵子树** ✗✓（不能写成 `if (…) "甲" else "乙"` ✓）——
        //   实参在**组合那一刻**就算完了 ✓、没有订阅 ✓（`controlsOpen` 那个坑就是这么踩的 ✓，
        //   注释见 :327 ✓）。**`vif` 的条件才会被观察** ✓。
        vif({ !ctx.settingsMoreOpen }) {
            actionButton(label = { "展开 ▾" }, bg = { Ds.Color2.neutralAction }) {
                ctx.settingsMoreOpen = true
            }
        }
        vif({ ctx.settingsMoreOpen }) {
            actionButton(label = { "收起 ▴" }, bg = { Ds.Color2.surfaceHi }) {
                ctx.settingsMoreOpen = false
            }
        }
    }
}


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.settingsServerState(ctx: ConsoleCtx) {
        // ── 当前连着的Server服务端 ──
        // 放在连接区：它是**连接**的状态，跟"我连过哪些机器"是一类东西。
        // ⚠️ 它**必须在 vif({ connSectionOpen }) 之外**。
        //
        // 这里踩过坑：注释一直写着"在折叠之外"，代码却在折叠**里面**——
        // 结果收起时这条状态**完全看不见**，而收起恰恰是它的默认状态
        // （从抽屉齿轮进来就是收起）。注释说一套、代码做一套，
        // 比没有注释更坏，因为它会让 review 的人放心地跳过。
    Text {
        attr {
            text(
                if (ctx.serverVersion.isBlank()) "Server服务端：未连接"
                else "Server服务端：${ctx.serverVersion} · 协议 ${ctx.serverProtocol}",
            )
            fontSize(11f)
            color(if (ctx.connected) Ds.Color2.success else Ds.Color2.textFaint)
            marginTop(8f)
        }
    }
}


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.spacerRow(ctx: ConsoleCtx) {
    View {
        attr { marginTop(6f); height(1f); backgroundColor(Ds.Color2.border) }
    }
}


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.connStatusPanel(ctx: ConsoleCtx) {
        // ══════════ 连接Server服务端 ══════════
        //
        // 这一块的主语是**「我连过哪些机器」**（连接历史），
        // "再连一台"是偶发操作，所以收在「+ 新建连接」后面。
        // 早先是反过来的：一上来就是一张大表单，历史被挤到最底下——
        // 天天用的是历史，一天用一次的是表单，主次正好摆反了。
        // ══════════ 连接Server服务端（可折叠整块）══════════
        //
        // 折叠的是**整块**（标题 + 内容），不只是内容——只剩一个孤立标题
        // 挂在页面上没有意义，而且"折叠到版本上面"才符合用户的心理模型。
        //
        // 两种入口期望不同：
        //   - 从首页点「新建/修改」进来 → 要干活 → **展开**
        //   - 从抽屉齿轮进来 → 多半看版本/关于 → **折叠**
    View {
        attr { flexDirectionRow(); alignItemsCenter(); marginTop(18f) }
        View {
            attr { flex(1f) }
            Text {
                attr {
                    text("连接 Server服务端")
                    fontSize(14f)
                    color(Ds.Color2.text)
                }
            }
            vif({ !ctx.connSectionOpen }) {
                Text {
                    attr {
                        text(
                            if (ctx.connHistory.isEmpty()) "还没连过 Server服务端"
                            else "已记录 ${ctx.connHistory.size} 台",
                        )
                        fontSize(11f)
                        color(Ds.Color2.textDim)
                        marginTop(2f)
                    }
                }
            }
        }
        Button {
            attr {
                padding(10f)
                borderRadius(6f)
                backgroundColor(Color(IDLE_BG))
                highlightBackgroundColor(dim(Color(IDLE_BG)))
                titleAttr {
                    text(if (ctx.connSectionOpen) "收起" else "展开")
                    fontSize(12f)
                    color(Ds.Color2.textDim)
                }
            }
            event {
                click {
                    ctx.connSectionOpen = !ctx.connSectionOpen
                    // 收起时**必须把表单一起关掉**。表单的字段渲染在
                    // `newConnOpen && mode` 上，跟 `connSectionOpen` 无关——
                    // 只收折叠区的话，地址/端口/连接码会**孤儿一样**留在
                    // 「版本」上面，没有标题也没有模式选择（评审指出）。
                    if (!ctx.connSectionOpen) {
                        ctx.newConnOpen = false
                        ctx.editingEntryKey = ""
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
internal fun ViewContainer<*, *>.connSectionForm(ctx: ConsoleCtx) {
    vif({ ctx.connSectionOpen }) {
        // ── 视图一：连接历史（**列表，跟首页长一样**）+ 下面一个「新建连接」
        //
        // 用 connectionStatusRow —— **全项目只有这一个**连接历史行组件。
        // （以前还有一份 historyRow 与它并存，早就没人调了，纯粹是死代码；
        //   而它的存在害过我一回：改按钮时改到了那份死代码上，屏幕上毫无变化。
        //   已删。同一个东西在两处长得不一样，用户得学两遍，改的人也容易改错。）
        vif({ !ctx.newConnOpen }) {
            vif({ ctx.connHistory.isEmpty() && ctx.devices.isEmpty() }) {
                Text {
                    attr {
                        text("还没连过任何 Server服务端。点下面的「+ 新建连接」连第一台。")
                        fontSize(11f)
                        color(Ds.Color2.textDim)
                        marginTop(6f)
                    }
                }
            }
            vfor({ ctx.devices }) { device ->
                View {
                    vif({ ctx.connHistory.none { it.key == device.device.id } }) {
                        connectedDeviceRow(device, ctx)
                    }
                }
            }
            vfor({ ctx.connHistory }) { entry -> connectionStatusRow(entry, ctx) }

            View {
                attr { marginTop(10f) }
                actionButton("+ 新建连接", Ds.Color2.successFill) { ctx.startNewConnection() }
            }

            // 连接码的安全提示放**这一区**：它是"怎么连"的一部分，
            // 不是"关于我们"的一部分（放关于里，用户找连接时看不到）。
            Text {
                attr {
                    text("连接码是进门的钥匙：3 分钟有效、连一次就换。别把二维码或连接串发出去。")
                    fontSize(11f)
                    color(Ds.Color2.warning)
                    marginTop(10f)
                }
            }
        }

        // ── 视图二：新增 / 修改（互斥）
        vif({ ctx.newConnOpen }) {
            Text {
                attr {
                    text(if (ctx.editingEntryKey.isNotEmpty()) "修改连接" else "新增连接")
                    fontSize(15f)
                    color(Ds.Color2.text)
                    marginTop(6f)
                }
            }
            vif({ ctx.editingEntryKey.isNotEmpty() }) {
                Text {
                    attr {
                        text("改完点「连接并保存」会更新原来那条，不会新增。")
                        fontSize(11f)
                        color(Ds.Color2.link)
                        marginTop(3f)
                    }
                }
            }
            View {
                attr { flexDirectionRow(); alignItemsCenter(); marginTop(6f) }
                toggleChip("扫码连接", { ctx.connectMode == MODE_QR }, ACCENT_SCREEN) {
                    ctx.connectMode = MODE_QR
                }
                toggleChip("IP 连接", { ctx.connectMode == MODE_IP }, ACCENT_TERMINAL) {
                    ctx.connectMode = MODE_IP
                }
                toggleChip("连接串", { ctx.connectMode == MODE_PAIR }, ACCENT_SHOT) {
                    ctx.connectMode = MODE_PAIR
                }
            }

        }


    }   // ← 收 vif { ctx.connSectionOpen }
}
