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
import dev.aircontrol.app.protocol.CLIENT_VERSION
import dev.aircontrol.app.update.DOWNLOAD_PAGE
import dev.aircontrol.app.update.GITEE_PAGE


/**
 * 从 `ConsolePage.kt` 的 `body()` 里【抽】出来的一节 ✓（2026-10-04 ✓）。
 *
 * ⚠️ 函数体就是原来那段文本 ✓，**只做了整体缩进平移** ✗（没改逻辑 ✓）。
 */
internal fun ViewContainer<*, *>.settingsMoreSection(ctx: ConsoleCtx) {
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
                label = {
                    when {
                        ctx.pickingSource -> "正在测速…"
                        ctx.downloadingUpdate -> "正在下载…"
                        else -> "下载新版本"
                    }
                },
                bg = {
                    if (ctx.pickingSource || ctx.downloadingUpdate) Ds.Color2.surfaceHi
                    else Ds.Color2.action
                },
            ) { ctx.downloadNewVersion() }
        }
        vif({ ctx.updateInstallNote.isNotEmpty() }) {
            Text {
                attr {
                    text(ctx.updateInstallNote)
                    fontSize(11f)
                    color(
                        if (ctx.updateInstallNote.contains("失败") || ctx.updateInstallNote.contains("校验失败")) {
                            Ds.Color2.danger
                        } else {
                            Ds.Color2.textDim
                        },
                    )
                    marginTop(6f)
                }
            }
        }
        vif({ ctx.updateInstallNote.contains("下载失败") || ctx.updateInstallNote.contains("连不上") }) {
            Button {
                attr {
                    marginTop(6f)
                    padding(8f)
                    borderRadius(6f)
                    backgroundColor(Color(IDLE_BG))
                    highlightBackgroundColor(dim(Color(IDLE_BG)))
                    titleAttr {
                        text("重试")
                        fontSize(12f)
                        color(Ds.Color2.text)
                    }
                }
                event { click { ctx.downloadNewVersion() } }
            }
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
                text("还没有断开记录（一直连着的话这里就是空的）")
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
        attr {
            flexDirectionRow()
            alignItemsCenter()
            marginTop(18f)
            accessibility("连接 Server服务端")
        }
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
                actionButton("+ 新建连接", Ds.Color2.action) { ctx.startNewConnection() }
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
                attr {
                    flexDirectionRow()
                    alignItemsCenter()
                    marginTop(8f)
                    height(44f)
                    padding(3f)
                    borderRadius(10f)
                    backgroundColor(Ds.Color2.surface)
                    border(inputStroke())
                }
                segmentedChip("扫码连接", { ctx.connectMode == MODE_QR }) {
                    ctx.connectMode = MODE_QR
                }
                segmentedChip("IP 连接", { ctx.connectMode == MODE_IP }) {
                    ctx.connectMode = MODE_IP
                }
                segmentedChip("连接串", { ctx.connectMode == MODE_PAIR }) {
                    ctx.connectMode = MODE_PAIR
                }
            }

            // 局域网发现放在三种方式上面：它是"少打字"的入口，扫码仍是最省事的（零输入）
            vif({ ctx.editingEntryKey.isEmpty() }) { discoveryPane(ctx) }

        }


    }   // ← 收 vif { ctx.connSectionOpen }
}


/** 设置页首层的「更多」入口：把版本/更新/诊断/安全收进子页，主设置只留连接。 */
internal fun ViewContainer<*, *>.settingsMoreEntry(ctx: ConsoleCtx) {
    View {
        attr {
            flexDirectionRow()
            alignItemsCenter()
            marginTop(18f)
            accessibility("更多设置")
        }
        event { click {
            ctx.settingsAboutOpen = false
            ctx.settingsMoreOpen = true
        } }
        Text {
            attr {
                text("更多")
                fontSize(Ds.Type.title)
                color(Ds.Color2.text)
                flex(1f)
            }
        }
        Text {
            attr {
                text("〉")
                fontSize(Ds.Type.title)
                color(Ds.Color2.textDim)
            }
        }
    }
}

/** 设置页首层的「关于」入口（内容在 aboutSubPage）。 */
internal fun ViewContainer<*, *>.settingsAboutEntry(ctx: ConsoleCtx) {
    View {
        attr {
            flexDirectionRow()
            alignItemsCenter()
            marginTop(12f)
            accessibility("关于 AirControl")
        }
        event { click {
            ctx.settingsMoreOpen = false
            ctx.settingsAboutOpen = true
        } }
        Text {
            attr {
                text("关于")
                fontSize(Ds.Type.title)
                color(Ds.Color2.text)
                flex(1f)
            }
        }
        Text {
            attr {
                text("〉")
                fontSize(Ds.Type.title)
                color(Ds.Color2.textDim)
            }
        }
    }
}

/** 版本号留在设置首屏最底（用户点名要求的位置），不跟着「更多」滚走。 */
internal fun ViewContainer<*, *>.settingsVersionFooter(ctx: ConsoleCtx) {
    Text {
        attr {
            text("AirControl " + CLIENT_VERSION)
            fontSize(11f)
            color(Ds.Color2.textFaint)
            marginTop(24f)
        }
    }
}

/**
 * 连接区完整卡片（2026-10-24，0.2.9）。
 *
 * 上一版只给 `connSectionForm` 套了卡片，结果「打开相机扫码」在另一个函数里，
 * 落在卡片外 ⇒ 半张卡。这里把三种表单一起收进同一个容器，才是完整分组。
 */
internal fun ViewContainer<*, *>.connCard(ctx: ConsoleCtx) {
    vif({ ctx.connSectionOpen }) {
        View {
            attr {
                marginTop(8f)
                padding(12f)
                backgroundColor(Ds.Color2.surface)
                borderRadius(12f)
                border(inputStroke())
            }
            connSectionForm(ctx)
            qrForm(ctx)
            ipForm(ctx)
            pairForm(ctx)
        }
    }
}
