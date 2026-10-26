package dev.aircontrol.app.page

// ⚠️⚠️ **这个文件是从 ConsolePage.kt 里【搬】出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：
//   「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//   「创建 goal 做好……**不是乱写成屎山**」✓
//
// ## 只搬家，不改逻辑 ✓（重构的硬规矩 ✓）
//
// 搬过来的是 `deviceChip` ✓。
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

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import com.tencent.kuikly.core.views.compose.Button
import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.client.DeviceSession
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.session.SessionState
import dev.aircontrol.app.view.DotState
import dev.aircontrol.app.view.StatusDot


/** 设备芯片：显示设备名与连接状态；当前设备高亮，点一下切焦点。 */
internal fun ViewContainer<*, *>.deviceChip(device: DeviceSession, ctx: ConsoleCtx) {
    val isActive = device.device.id == AirClient.activeId
    View {
        attr {
            marginRight(6f)
            padding(left = 10f, top = 8f, right = 10f, bottom = 8f)
            borderRadius(4f)
            backgroundColor(if (isActive) Ds.Color2.action else Ds.Color2.border)
        }
        Text {
            attr {
                // Server服务端自报的主机名（拿不到就退回地址）+ 端口 + 连接状态点
                text(
                    "${device.remoteName.ifEmpty { device.device.host }}:${device.device.port} " +
                        if (device.state == SessionState.READY) "●" else "○",
                )
                fontSize(12f)
                color(if (isActive) Color.WHITE else Ds.Color2.textDim)
            }
        }
        event { click { ctx.selectDevice(device.device.id) } }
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
 * 主页面上的**一台已连接设备**。
 *
 * 一行说清「连的是谁」，右边两个动作：**重新连接** / **断开**。
 *
 * 连上之后**不再显示输入框**——地址/端口/PIN 是一次性配置，长期占着首屏没意义。
 * 想再连一台点「新建连接」，想改某条点历史里的「修改」（会更新原记录）。
 *
 * PIN **明文显示**：这一行是给用户核对"我连的到底是哪台"的，打码反而看不出连错没有。
 * （历史列表里仍打码——那是列表，容易被旁人扫到。）
 */
internal fun ViewContainer<*, *>.connectedDeviceRow(device: DeviceSession, ctx: ConsoleCtx) {
    // 同 connectionStatusRow：状态一律现算，不在 `attr{}` 外面缓存
    View {
        attr {
            flexDirectionRow()
            alignItemsCenter()
            padding(10f)
            marginTop(6f)
            borderRadius(6f)
            backgroundColor(
                if (device.state == SessionState.READY) Ds.Color2.surface else Ds.Color2.bg,
            )
        }
        StatusDot(ctx.dotOf(device), 9f)
        View {
            attr { flex(1f); marginLeft(8f) }
            // ⚠️ 和顶栏、会话列表同一条原则：**「在等你」必须写出来，不能只靠颜色。**
            // 已连接时这一行本来只有地址，状态全靠圆点颜色——色盲用户读不到，
            // 而这个状态恰恰是要人立刻去处理的。
            vif({ ctx.dotOf(device) == DotState.WARNING }) {
                Text {
                    attr {
                        text("待你处理")
                        fontSize(11f)
                        color(statusColor(ConnStatus.DISCONNECTED))
                    }
                }
            }
            Text {
                attr {
                    text(
                        if (device.state == SessionState.READY) {
                            // ⚠️⚠️ **不许把连接码明文显示出来** ✗✓（2026-10-26 修 ✓，E2E 截图抓到 ✓）：
                            //   原来这里拼了 `:${device.device.pin}` ✓ ⇒ 设置页上**明文躺着 246835** ✗，
                            //   而同一页下面写着「别把二维码或连接串发出去」✓ —— 自相矛盾 ✓。
                            //   连接码是"进门的钥匙" ✓，屏上看一眼就能被旁边的人抄走 ✓。
                            //   ⇒ 只显示 host:port ✓；码一律用掩码 ✓（要改码走「修改」✓）。
                            "已连接：${device.device.host}:${device.device.port}（连接码已隐藏）"
                        } else {
                            // 未连上时，**地址单独一行，原因单独一行**——
                            // 原来把 `地址 · 原始状态` 挤在一起，那句原始状态可能是
                            // `Failed to parse HTTP response: ...`，又长又看不懂，
                            // 而且把地址也挤没了。现在用「连接失败：<原因>」的固定格式。
                            "${device.device.host}:${device.device.port}"
                        },
                    )
                    fontSize(12f)
                    color(
                        if (device.state == SessionState.READY) Color(0xFFB7E1C0) else Ds.Color2.textDim,
                    )
                }
            }
            // 未连上时补一行**原因**，固定格式「连接失败：…」——
            // 跟 connectionStatusRow 一致。同一个概念两处长得不一样，用户得学两遍。
            vif({ device.state != SessionState.READY }) {
                Text {
                    attr {
                        // 去掉开头重复的"认证失败："——外层已经写了「连接失败：」，
                        // 里面再来一遍就成了"连接失败：认证失败：…"（实测截图发现）
                        text(
                            "连接失败：" + friendlyConnectError(device.status)
                                .removePrefix("认证失败：").removePrefix("认证失败:")
                                .lineSequence().first(),
                        )
                        fontSize(Ds.Type.micro)
                        color(Ds.Color2.error)
                        marginTop(2f)
                    }
                }
            }
        }
        // ⚠️ **「控制」不在这里** ✗✓（2026-09-29 试过、又挪走了 ✓）：
        // 用户要的是「**连接列表里那一行**」✓ —— 而抽屉里那份列表用的是 [deviceRow] ✓
        //（这一行 `connectedDeviceRow` 只出现在**主页**的连接区里 ✓）。
        // 主页面那边已经有**顶栏常驻的「控制」** ✓ ⇒ 这里再放一个就是重复 ✗。
        Button {
            attr {
                padding(8f)
                borderRadius(6f)
                backgroundColor(Ds.Color2.actionPressed)
                highlightBackgroundColor(dim(Ds.Color2.actionPressed))
                titleAttr { text("重新连接"); fontSize(12f); color(Color.WHITE) }
            }
            event { click { ctx.reconnectDevice(device.device.id) } }
        }
        Button {
            attr {
                marginLeft(6f)
                padding(8f)
                borderRadius(6f)
                backgroundColor(Ds.Color2.destructive)
                highlightBackgroundColor(dim(Ds.Color2.destructive))
                titleAttr { text("断开"); fontSize(12f); color(Ds.Color2.destructiveText) }
            }
            event { click { ctx.disconnectDevice(device.device.id) } }
        }
    }
}

internal fun ViewContainer<*, *>.deviceRow(device: DeviceSession, ctx: ConsoleCtx) {
    View {
        attr {
            flexDirectionRow()
            alignItemsCenter()
            padding(8f)
            borderRadius(6f)
            backgroundColor(if (AirClient.activeId == device.device.id) Ds.Color2.surfaceHi else Ds.Color2.transparent)
        }
        // 四种状态各有各的图标，跟主页面的「连接历史」一致——
        // 同一个概念在两处长得不一样的话，用户得学两遍。
        val st = when (device.state) {
            SessionState.READY -> ConnStatus.CONNECTED
            SessionState.CONNECTING, SessionState.RECONNECTING -> ConnStatus.CONNECTING
            SessionState.CLOSED -> ConnStatus.DISCONNECTED
        }
        if (st == ConnStatus.CONNECTED) {
            StatusDot(DotState.ONGOING, 9f)
        } else {
            // 同 connectionStatusRow：画圆点，不用 emoji
            View {
                attr {
                    size(9f, 9f)
                    borderRadius(4.5f)
                    backgroundColor(statusColor(st))
                }
            }
        }
        Text {
            attr {
                text(device.device.name)
                fontSize(13f)
                color(Ds.Color2.text)
                marginLeft(8f)
                flex(1f)
            }
        }
        // ⚠️⚠️ **未连上时要把错误翻成人话** ✗✓（2026-10-05 改 ✓✓，**用户实测报的** ✓）
        //
        // 原来这里直接是 `text(device.status)` ✗ ⇒ 抽屉里显示的是**原始英文异常** ✓：
        // ```
        //   ● 127.0.0.1   Connection refused      ← 用户读不出"服务端没在跑"
        // ```
        // 用户原话 ✓：「服务端进程没有了，client 客户端连接应该正确显示问题是
        //   **服务端不可达** ✓。网络或服务进程没有运行 ✓。」
        //
        // ⇒ 未连上走 [friendlyConnectErrorShort] ✓（**短版** —— 这一行是一行紧凑布局，
        //   长版那 20 多字塞不下 ✓）；**已连上就照原样** ✓（那时 `status` 是人话，
        //   而且它是唯一带地址/端口那句话 ✓ —— 翻了反而丢信息 ✗）。
        Text {
            attr {
                // ⚠️⚠️ **已连接时不要再显示 `device.status`** ✗✓（2026-10-26 修 ✓，E2E 抓到 ✓）：
                //   `status` 是"最后一条消息"的槽位 ✓ —— ACP 一条
                //   `Internal error: Free usage limit reached …` 写进去以后 ✓，
                //   抽屉里的设备卡就被这段**几十字的长文本**撑满 ✗ ⇒
                //   **右侧的「控制」「+」被挤出屏幕、点不到** ✗（实测截图 ✓）。
                //   连接状态就该是固定的一句话 ✓；具体原因在未连上时才需要 ✓。
                text(
                    if (device.state == SessionState.READY) "已连接"
                    else friendlyConnectErrorShort(device.status),
                )
                fontSize(10f)
                color(Ds.Color2.textFaint)
            }
        }
        // ⭐⭐ **「控制」挂在【已连接那一行】的右侧** ✓✓（2026-09-29 按用户要求加 ✓）。
        //
        // 用户原话：「**控制按钮放在了抽屉页面底部这不对，应该是连接列表，当连上的，
        //   应该在哪一行右侧显示控制**」✓。
        //
        // 为什么这样更对 ✓：「控制」是**针对某一台已连接设备**的动作 ✓ ——
        // 原来那个位置在抽屉**底部**、是个固定条 ✓，跟"哪一台"是脱开的 ✗
        //（多台设备时更说不清 ✓）；挂到**这一行**上，语义自己就写明了 ✓，
        // 点开抽屉一眼就能看到 ✓。
        //
        // ⚠️ 只在**连上**的那一行给 ✓（用户说的就是"当连上的" ✓）——
        // 没连上时没有可控制的东西 ✗，摆个按钮只会让人白点一次 ✓。
        //
        // ⚠️ 千万别加 `size(...)` 把它做小 ✗：这一行整行有一个"选中这台设备"的 click ✓
        //（见下面那个 `event {}` ✓）—— 按钮必须**自己是个有足够高度的 Button** ✓，
        // 否则点在边缘会漏到整行的 click 上、变成"切了设备但没开控制面板" ✗。
        vif({ device.state == SessionState.READY }) {
            Button {
                attr {
                    marginLeft(6f)
                    padding(8f)
                    borderRadius(6f)
                    backgroundColor(Ds.Color2.action)
                    highlightBackgroundColor(dim(Ds.Color2.action))
                    titleAttr { text("控制"); fontSize(12f); color(Color.WHITE) }
                }
                event {
                    click {
                        // 先选中这台 ⇒ 控制面板改的就是**它** ✓（不然多设备时会改到别人 ✗）
                        ctx.selectDevice(device.device.id)
                        ctx.controlsOpen = true
                        ctx.drawerOpen = false
                    }
                }
            }
        }
        // 「+」：这台设备上配好的 AI 档案（= 别名）。
        //
        // ⚠️ **只对已连接的设备显示**：档案列表是Server服务端连上之后推过来的，
        // 没连上时它一定是空的——摆一个点了没反应的按钮比不摆更差。
        //
        // Client客户端在这里**只读、只选**：写档案（生成配置、改 .zshrc）权限太敏感，
        // 只能在Server服务端本地做（见 docs/setup-and-tools.md §1.2）。
        vif({ device.state == SessionState.READY }) {
            View {
                attr {
                    size(24f, 24f)
                    marginLeft(6f)
                    borderRadius(4f)
                    backgroundColor(
                        if (ctx.aliasPanelDevice == device.device.id) Ds.Color2.surfaceHi
                        else Ds.Color2.transparent,
                    )
                    alignItemsCenter()
                    justifyContentCenter()
                }
                Text {
                    attr {
                        text("+")
                        fontSize(15f)
                        color(
                            if (ctx.aliasPanelDevice == device.device.id) Ds.Color2.text
                            else Ds.Color2.textFaint,
                        )
                    }
                }
                event {
                    click {
                        val opening = ctx.aliasPanelDevice != device.device.id
                        ctx.aliasPanelDevice = if (opening) device.device.id else ""
                        if (opening) {
                            // vfor 只吃 ObservableList，所以展开时把这台设备的
                            // 档案同步进 ctx.aiProfiles——顺带也让面板和
                            // 「当前设备」保持一致。
                            ctx.aiProfiles.clear()
                            ctx.aiProfiles.addAll(device.aiProfiles)
                            // 顺手重取一次：用户可能在Server服务端刚加过档案
                            device.session.listAiProfiles()
                        }
                    }
                }
            }
        }
        event {
            click {
                ctx.selectDevice(device.device.id)
                ctx.drawerOpen = false
            }
        }
    }
}
