package dev.aircontrol.app.page

import com.tencent.kuikly.core.annotations.Page
import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewBuilder
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.pager.Pager
import com.tencent.kuikly.core.reactive.handler.observable
import com.tencent.kuikly.core.views.Image
import com.tencent.kuikly.core.views.Input
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.session.AirSession
import dev.aircontrol.app.session.SessionState

/**
 * Phase 0 控制台页：状态 / 终端 / 截图 / 输入。
 *
 * 终端渲染走参考项目验证过的路线——等宽 [Text] 套 [Scroller]，
 * 不引 xterm.js、不嵌 WebView（见 docs/kuikly-h5-feasibility.md 第 4 节）。
 * 截图用 `data:image/png;base64,` 的 [Image.src]（参考项目 ImageAdapterBenchmarks 同款）。
 */
@Page("console")
internal class ConsolePage : Pager() {

    private val ctx = ConsoleCtx()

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

                // 状态行
                Text {
                    attr {
                        text(ctx.status)
                        fontSize(13f)
                        color(if (ctx.connected) Color(0xFF5DD37C) else Color(0xFF8AB4F8))
                    }
                }

                // 终端：等宽文本 + 滚动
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

                // 输入行
                View {
                    attr {
                        flexDirectionRow()
                        alignItemsCenter()
                        marginTop(8f)
                    }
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
                        event { textDidChange { ctx.inputText = it.text } }
                    }
                    actionButton("发送", Color(0xFF2F6FEB)) { ctx.sendPrompt() }
                }

                // 操作行
                View {
                    attr { flexDirectionRow(); marginTop(8f) }
                    actionButton("连接", Color(0xFF2F6FEB)) { ctx.session.connect() }
                    actionButton("截图", Color(0xFF39424A)) { ctx.session.requestScreenshot() }
                    actionButton("心跳", Color(0xFF39424A)) { ctx.session.ping() }
                }
            }
        }
    }
}

/** 页面状态与副作用集中在这里，避免 DSL builder 的隐式接收者遮蔽页面成员。 */
internal class ConsoleCtx {
    var status by observable("未连接")
    var terminal by observable("")
    var screenshotUri by observable("")
    var inputText by observable("")
    var connected by observable(false)

    val session = AirSession(host = HOST, port = PORT, pin = PIN)

    init {
        session.onState = { state, detail ->
            status = detail
            connected = state == SessionState.READY
        }
        session.onOutput = { pane -> terminal = pane }
        session.onScreenshot = { b64 -> screenshotUri = "data:image/png;base64,$b64" }
        session.onError = { message -> status = message }
    }

    fun sendPrompt() {
        val cmd = inputText.trim()
        if (cmd.isEmpty()) return
        session.sendPrompt(cmd)
        inputText = ""
    }

    private companion object {
        // Phase 0 硬编码（roadmap.md：两端装 Tailscale，硬编码 Tailscale IP，不做自动发现）
        const val HOST = "127.0.0.1"
        const val PORT = 8080
        const val PIN = "1234"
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
            marginLeft(8f)
            padding(10f)
            borderRadius(6f)
            backgroundColor(bg)
        }
        Text { attr { text(label); fontSize(14f); color(Color.WHITE) } }
        event { click { onClick() } }
    }
}
