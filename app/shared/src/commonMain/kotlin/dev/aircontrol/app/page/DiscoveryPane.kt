package dev.aircontrol.app.page

import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vfor
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.discovery.discoverySupported

/**
 * 「附近的电脑」：扫同一 Wi-Fi 上正在广播的 Server服务端。
 *
 * 只负责**发现 + 填地址**；连接码仍由人从电脑上抄（第一次还要在电脑上点同意）。
 * 这是刻意的：广播里没有 PIN，发现本身不该等于能连。
 */
internal fun ViewContainer<*, *>.discoveryPane(ctx: ConsoleCtx) {
    View {
        // ⚠️ Kuikly 的 View 默认**不是**纵向 —— 不写这句，下面每一行会并排叠在一起
        // （实测：搜到机器后「重新搜索」压在机器行上，二维码说明也被顶掉）。
        attr { flexDirectionColumn(); marginTop(12f) }
        Text {
            attr {
                text("附近的电脑")
                fontSize(12f)
                color(Ds.Color2.link)
            }
        }
        Text {
            attr {
                text("手机和电脑连同一个 Wi-Fi 时，可以直接点下面的机器，不用手抄 IP。")
                fontSize(11f)
                color(Ds.Color2.textDim)
                marginTop(2f)
            }
        }
        if (!discoverySupported) {
            Text {
                attr {
                    text("这个平台暂不支持自动发现，请用扫码或手动输入地址。")
                    fontSize(11f)
                    color(Ds.Color2.textDim)
                    marginTop(6f)
                }
            }
        } else {
            vif({ ctx.discovered.isEmpty() }) {
                Text {
                    attr {
                        text(
                            when {
                                ctx.discoveryRunning -> "正在搜索…（约 8 秒）"
                                ctx.discoveryNote.isNotEmpty() -> ctx.discoveryNote
                                else -> "还没有搜索结果。"
                            },
                        )
                        fontSize(11f)
                        color(Ds.Color2.textDim)
                        marginTop(6f)
                    }
                }
                View {
                    attr { flexDirectionRow(); alignItemsCenter(); marginTop(6f) }
                    // ⚠️ 这里必须用 vif：`if (ctx.discoveryRunning)` 是构建期求值，
                    // 扫描状态变了按钮不会跟着换（Kuikly 的老坑）。
                    vif({ ctx.discoveryRunning }) {
                        actionButton("停止", Ds.Color2.neutralAction) { ctx.stopDiscovery() }
                    }
                    vif({ !ctx.discoveryRunning }) {
                        actionButton("搜索附近的电脑", Ds.Color2.action) { ctx.startDiscovery() }
                        View { attr { width(8f) } }
                        actionButton("改用 IP 连接", Ds.Color2.neutralAction) {
                            ctx.connectMode = MODE_IP
                        }
                    }
                }
            }
            vif({ ctx.discovered.isNotEmpty() }) {
                vfor({ ctx.discovered }) { server ->
                    View {
                        attr {
                            flexDirectionRow()
                            alignItemsCenter()
                            marginTop(6f)
                        }
                        View {
                            attr { flex(1f) }
                            Text {
                                attr {
                                    text(server.name)
                                    fontSize(13f)
                                    color(Ds.Color2.text)
                                }
                            }
                            Text {
                                attr {
                                    // 把"会走哪条通道"也写出来：加密/明文不是装饰，是安全决定。
                                    // 端口要显示**实际会用的那个**（加密时是 wss 端口，不是明文端口）。
                                    val secure = server.wssPort != null && server.fingerprint.isNotBlank()
                                    val shownPort = if (secure) server.wssPort else server.port
                                    text("${server.host}:$shownPort" + if (secure) " · 加密" else " · 明文")
                                    fontSize(10f)
                                    color(Ds.Color2.textFaint)
                                    marginTop(2f)
                                }
                            }
                        }
                        actionButton("用这台", Ds.Color2.action) { ctx.useDiscovered(server) }
                    }
                }
                View {
                    attr { flexDirectionRow(); alignItemsCenter(); marginTop(8f) }
                    actionButton("重新搜索", Ds.Color2.neutralAction) { ctx.restartDiscovery() }
                }
            }
        }
        Text {
            attr {
                text("发现不等于能连：还要输入电脑上显示的连接码；第一次连接还要在电脑上点「同意」。")
                fontSize(10.5f)
                color(Ds.Color2.textFaint)
                marginTop(8f)
            }
        }
    }
}
