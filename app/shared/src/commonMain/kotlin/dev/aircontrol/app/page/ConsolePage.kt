package dev.aircontrol.app.page

import com.tencent.kuikly.core.annotations.Page
import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewBuilder
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.pager.Pager
import com.tencent.kuikly.core.reactive.handler.observable
import com.tencent.kuikly.core.timer.setTimeout
import com.tencent.kuikly.core.views.Image
import com.tencent.kuikly.core.views.Input
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.session.AirSession
import dev.aircontrol.app.session.SessionState
import dev.aircontrol.app.util.stripAnsi

/**
 * Phase 0 控制台页：连接参数 / 状态 / 终端 / 截图 / 命令输入。
 *
 * 终端渲染走参考项目验证过的路线——等宽 [Text] 套 [Scroller]，
 * 不引 xterm.js、不嵌 WebView（见 docs/app-client.md 第 3 节）。
 * 截图用 `data:image/png;base64,` 的 [Image.src]（参考项目 ImageAdapterBenchmarks 同款）。
 */
@Page("console")
internal class ConsolePage : Pager() {

    private lateinit var ctx: ConsoleCtx

    override fun created() {
        super.created()
        ctx = ConsoleCtx(pagerId)
    }

    override fun pageWillDestroy() {
        super.pageWillDestroy()
        ctx.session.close()
    }

    override fun body(): ViewBuilder {
        // DSL builder 的隐式接收者会遮蔽页面成员，按参考项目做法取局部引用
        val ctx = this.ctx
        return {
            View {
                attr {
                    size(pagerData.pageViewWidth, pagerData.pageViewHeight)
                    backgroundColor(Color(0xFF14171A))
                    padding(12f)
                }

                // 状态行：接入层对用户可见（ADR-8）
                Text {
                    attr {
                        text(if (ctx.integration.isEmpty()) ctx.status else "${ctx.status} · ${ctx.integration}")
                        fontSize(13f)
                        color(if (ctx.connected) Color(0xFF5DD37C) else Color(0xFF8AB4F8))
                    }
                }

                // 待批准的请求：完整命令/diff 不截断——盲批等于安全漏洞
                vif({ ctx.pendingApproval != null }) {
                    View {
                        attr {
                            backgroundColor(Color(0xFF3A2A12))
                            borderRadius(6f)
                            padding(10f)
                            marginTop(8f)
                        }
                        Text {
                            attr {
                                text("大脑请求批准：${ctx.pendingApproval?.tool ?: ""}")
                                fontSize(13f)
                                color(Color(0xFFFFC107))
                            }
                        }
                        Scroller {
                            attr {
                                height(140f)
                                marginTop(6f)
                                backgroundColor(Color(0xFF241A0C))
                                borderRadius(4f)
                                padding(6f)
                            }
                            Text {
                                attr {
                                    text(ctx.pendingApproval?.detail ?: "")
                                    fontFamily("monospace")
                                    fontSize(11f)
                                    lineHeight(16f)
                                    color(Color(0xFFE6E6E6))
                                }
                            }
                        }
                        View {
                            attr { flexDirectionRow(); marginTop(8f) }
                            actionButton("拒绝", Color(0xFF8B3A3A)) { ctx.deny() }
                            actionButton("批准", Color(0xFF2E7D32)) { ctx.approve() }
                        }
                    }
                }

                // 连接参数：模拟器用 10.0.2.2，真机改成 daemon 机器的 Tailscale IP
                View {
                    attr { flexDirectionRow(); alignItemsCenter(); marginTop(8f) }
                    field("主机", ctx.host, flex = 2f) { ctx.host = it }
                    field("端口", ctx.portText, flex = 1f) { ctx.portText = it }
                }
                View {
                    attr { flexDirectionRow(); alignItemsCenter(); marginTop(6f) }
                    field("PIN", ctx.pinText, flex = 1f) { ctx.pinText = it }
                    actionButton("连接", Color(0xFF2F6FEB)) { ctx.connect() }
                    actionButton("截图", Color(0xFF39424A)) { ctx.requestScreenshot() }
                    actionButton("心跳", Color(0xFF39424A)) { ctx.session.ping() }
                }

                // 终端
                Scroller {
                    attr {
                        flex(1f)
                        marginTop(8f)
                        backgroundColor(Color(0xFF0B0E11))
                        borderRadius(6f)
                        padding(8f)
                    }
                    Text {
                        attr {
                            text(ctx.terminal.ifEmpty { "（终端暂无输出）" })
                            fontFamily("monospace")
                            fontSize(11f)
                            lineHeight(16f)
                            color(Color(0xFFD0D0D0))
                        }
                    }
                }

                // 截图
                vif({ ctx.screenshotUri.isNotEmpty() }) {
                    Image {
                        attr {
                            src(ctx.screenshotUri)
                            marginTop(8f)
                            height(180f)
                            borderRadius(6f)
                        }
                    }
                }

                // 命令输入
                View {
                    attr { flexDirectionRow(); alignItemsCenter(); marginTop(8f) }
                    Input {
                        attr {
                            flex(1f)
                            fontSize(14f)
                            color(Color(0xFFE6E6E6))
                            placeholder("输入命令，回车发送")
                            placeholderColor(Color(0xFF6B7280))
                            backgroundColor(Color(0xFF1F2429))
                            borderRadius(6f)
                            height(44f)
                        }
                        event { textDidChange { ctx.command = it.text } }
                    }
                    actionButton("发送", Color(0xFF2F6FEB)) { ctx.sendCommand() }
                }
            }
        }
    }
}

/** 页面状态与副作用集中在这里，避免 DSL builder 的隐式接收者遮蔽页面成员。 */
internal class ConsoleCtx(private val pagerId: String) {
    var status by observable("未连接")
    var terminal by observable("")
    var screenshotUri by observable("")
    var command by observable("")
    var host by observable(DEFAULT_HOST)
    var portText by observable("8080")
    var pinText by observable("1234")
    var connected by observable(false)

    /** 当前接入层（如 claude-hooks / pty），对用户可见——否则「批准按钮怎么没了」无法自解。 */
    var integration by observable("")
    var approvalsSupported by observable(false)

    /** 待人工决定的批准请求；daemon 侧正阻塞等着它。 */
    var pendingApproval by observable<ApprovalRequest?>(null)

    val session = AirSession()

    init {
        session.onCapabilities = { caps ->
            onKuiklyThread {
                integration = caps.integration
                approvalsSupported = caps.approvals == "structured"
            }
        }
        session.onApprovalRequest = { req -> onKuiklyThread { pendingApproval = req } }
        session.onState = { state, detail ->
            onKuiklyThread {
                status = detail
                connected = state == SessionState.READY
            }
        }
        // daemon 推的是带 ANSI 的全量画面，Phase 0 先剥掉再喂等宽 Text
        session.onOutput = { pane -> onKuiklyThread { terminal = stripAnsi(pane) } }
        session.onScreenshot = { b64 ->
            onKuiklyThread {
                screenshotUri = "data:image/png;base64,$b64"
                status = "截图已收到（${b64.length} 字符）"
            }
        }
        session.onError = { message -> onKuiklyThread { status = message } }
    }

    /** Kuikly 的 UI 操作只能在 Kuikly 线程；setTimeout 是零依赖的回线程方式。 */
    private fun onKuiklyThread(block: () -> Unit) {
        setTimeout(pagerId, 0) { block() }
    }

    fun connect() {
        val port = portText.trim().toIntOrNull()
        if (port == null) {
            status = "端口不合法：$portText"
            return
        }
        session.connect(host.trim(), port, pinText.trim())
    }

    fun approve() = decideOnApproval(allow = true)

    fun deny() = decideOnApproval(allow = false)

    private fun decideOnApproval(allow: Boolean) {
        val req = pendingApproval ?: return
        session.decideApproval(req.id, allow)
        pendingApproval = null
        status = if (allow) "已批准，大脑继续" else "已拒绝"
    }

    fun requestScreenshot() {
        status = "请求截图中…"
        session.requestScreenshot()
    }

    fun sendCommand() {
        val cmd = command.trim()
        if (cmd.isEmpty()) return
        session.sendPrompt(cmd)
        command = ""
    }

    private companion object {
        // 模拟器里 10.0.2.2 是宿主机回环；真机改成 daemon 机器的 Tailscale IP
        const val DEFAULT_HOST = "10.0.2.2"
    }
}

/** 带占位符的输入框。 */
private fun ViewContainer<*, *>.field(
    placeholder: String,
    value: String,
    flex: Float,
    onChange: (String) -> Unit,
) {
    Input {
        attr {
            flex(flex)
            fontSize(13f)
            color(Color(0xFFE6E6E6))
            placeholder(placeholder)
            placeholderColor(Color(0xFF6B7280))
            backgroundColor(Color(0xFF1F2429))
            borderRadius(6f)
            marginRight(6f)
            height(42f)
        }
        ref { it.view?.setText(value) }
        event { textDidChange { onChange(it.text) } }
    }
}

/** 简易按钮：Kuikly DSL 没有内置 Button，按参考项目做法用 View + Text + click。 */
private fun ViewContainer<*, *>.actionButton(
    label: String,
    bg: Color,
    onClick: () -> Unit,
) {
    View {
        attr {
            marginLeft(6f)
            padding(10f)
            borderRadius(6f)
            backgroundColor(bg)
        }
        Text { attr { text(label); fontSize(14f); color(Color.WHITE) } }
        event { click { onClick() } }
    }
}
