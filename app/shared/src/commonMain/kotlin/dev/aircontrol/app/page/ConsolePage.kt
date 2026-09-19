package dev.aircontrol.app.page

import com.tencent.kuikly.core.annotations.Page
import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewBuilder
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.base.ViewRef
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.pager.Pager
import com.tencent.kuikly.core.reactive.handler.observable
import com.tencent.kuikly.core.reactive.handler.observableList
import com.tencent.kuikly.core.timer.setTimeout
import com.tencent.kuikly.core.views.Image
import com.tencent.kuikly.core.views.Input
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.pairing.parseConnectUri
import dev.aircontrol.app.client.Device
import dev.aircontrol.app.client.DeviceSession
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.BrainOption
import dev.aircontrol.app.protocol.SessionInfo
import dev.aircontrol.app.session.SessionState
import dev.aircontrol.app.view.AirScreen
import dev.aircontrol.app.view.AirTerminal
import dev.aircontrol.app.view.AirTerminalView

/**
 * Phase 1 控制台页：连接参数 / 状态 / 终端 / 截图 / 命令输入 / 审批。
 *
 * 终端渲染走参考项目验证过的路线——等宽 [Text] 套 [Scroller]，
 * 不引 xterm.js、不嵌 WebView（见 docs/app-client.md 第 3 节）。
 * 截图用 `data:image/png;base64,` 的 [Image.src]。
 *
 * **页面不持有会话**：会话在 [AirClient]（应用级），页面只是订阅者。
 * 这样 Activity 被系统回收再回来，连接、终端、待批审批都还在。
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
        // 只退订，**不关连接**——连接的生命周期属于应用，不属于页面
        ctx.detach()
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

                // 配对：粘贴（或扫码得到的）连接串，一步连上——不手输 IP/PIN（ADR-5）
                View {
                    attr { flexDirectionRow(); alignItemsCenter(); marginTop(8f) }
                    // 用统一封装的 field()：它会用 ref 把外部改值同步回控件，
                    // 否则配对成功清空 pairingText 后，框里还留着旧串
                    field("粘贴连接串 aircontrol://connect?…", ctx.pairingText, flex = 1f) {
                        ctx.pairingText = it
                    }
                    actionButton("配对", Color(0xFF2E7D32)) { ctx.pair() }
                }

                // 设备条（多机器）：一台手机连多台执行端；点一下切焦点。
                // 切换只改焦点，**其它设备的连接不断**——它们是活的通知来源。
                vif({ ctx.devices.size > 1 }) {
                    View {
                        attr { flexDirectionRow(); marginTop(6f); alignItemsCenter() }
                        Text {
                            attr { text("设备"); fontSize(12f); color(Color(0xFF8AB4F8)); marginRight(6f) }
                        }
                        for (device in ctx.devices) {
                            deviceChip(device, ctx)
                        }
                    }
                }

                // 会话切换条（一机多脑）：这里对用户说是「会话」，不是 tmux 窗口
                vif({ ctx.sessions.size > 1 }) {
                    View {
                        attr { flexDirectionRow(); marginTop(6f); alignItemsCenter() }
                        for (session in ctx.sessions) {
                            sessionChip(session, ctx)
                        }
                    }
                }

                // 换脑：这台机器上有哪些大脑可选；点一下就换（会终止当前 CLI）
                vif({ ctx.brains.size > 0 }) {
                    View {
                        attr { flexDirectionRow(); marginTop(6f); alignItemsCenter() }
                        Text {
                            attr { text("换脑"); fontSize(12f); color(Color(0xFF8AB4F8)); marginRight(6f) }
                        }
                        for (brain in ctx.brains) {
                            brainChip(brain, ctx)
                        }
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
                            actionButton("拒绝", Color(0xFF8B3A3A)) { ctx.decideApproval(allow = false) }
                            actionButton("批准", Color(0xFF2E7D32)) { ctx.decideApproval(allow = true) }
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
                    actionButton("截图", Color(0xFF39424A)) { AirClient.requestScreenshot() }
                    // 终端 ⇄ 屏幕：同一块主区域的两种形态，不是两个并排的功能
                    actionButton(if (ctx.screenMode) "终端" else "屏幕", Color(0xFF39424A)) {
                        ctx.screenMode = !ctx.screenMode
                    }
                    actionButton("心跳", Color(0xFF39424A)) { AirClient.ping() }
                }

                // 真终端：字节流 + 终端模拟器渲染（见 docs/terminal-pipe-design.md）。
                // 之前的等宽 Text 只能「看」，这个能「用」——vim/htop 这类 TUI 靠它。
                vif({ !ctx.screenMode }) {
                    AirTerminal {
                        ref { ctx.terminalRef = it }
                        attr {
                            flex(1f)
                            marginTop(8f)
                            // 跟着**当前设备**走：切设备即换一条终端连接
                            host(ctx.activeHost)
                            port(ctx.activePort)
                            pin(ctx.activePin)
                        }
                        event {
                            status { ctx.status = it }
                            modifiers { ctx.ctrlOn = it.ctrl; ctx.altOn = it.alt }
                        }
                    }
                }

                // 屏幕画面（像素通道，ADR-10）：与终端**平行**的另一条通道，
                // 控件自持 /screen socket。终端解释不了的东西（GUI 弹窗）看这里。
                vif({ ctx.screenMode }) {
                    AirScreen {
                        attr {
                            flex(1f)
                            marginTop(8f)
                            host(ctx.activeHost)
                            port(ctx.activePort)
                            pin(ctx.activePin)
                            // 手机屏不需要全分辨率；低帧率 + 只发变化已经够用
                            maxWidth(1280)
                            maxFps(5)
                        }
                        event {
                            status { ctx.status = it }
                        }
                    }
                }

                // 常用键条：软键盘打不出 Esc/Tab/Ctrl/方向键，没有它 vim/htop 没法用。
                // 修饰键是粘滞的——轻点一次性、长按锁定（Termux 验证过的交互）。
                // 屏幕模式下没有终端可发键，整条隐藏。
                vif({ !ctx.screenMode }) {
                    View {
                        attr { flexDirectionRow(); marginTop(6f); alignItemsCenter() }
                        keyButton("Esc", ctx, "ESC")
                        keyButton("Tab", ctx, "TAB")
                        modifierButton("Ctrl", ctx.ctrlOn, Color(0xFF4A3A6B), ctx) { ctx.toggleModifier("ctrl") }
                        modifierButton("Alt", ctx.altOn, Color(0xFF4A3A6B), ctx) { ctx.toggleModifier("alt") }
                        keyButton("←", ctx, "LEFT")
                        keyButton("↑", ctx, "UP")
                        keyButton("↓", ctx, "DOWN")
                        keyButton("→", ctx, "RIGHT")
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

/**
 * 页面状态：**从 [AirClient] 镜像过来**，加上页面本地的输入框。
 * 避免 DSL builder 的隐式接收者遮蔽页面成员，故独立成类。
 */
internal class ConsoleCtx(private val pagerId: String) {
    var status by observable("未连接")
    var terminal by observable("")
    var screenshotUri by observable("")
    var command by observable("")
    /**
     * 主区域显示什么：`false` = 终端（默认），`true` = 屏幕画面。
     * 两者共用同一块空间——它们是同一根管道的两种保真度，不是两个并排的功能
     * （docs/remote-desktop-design.md §2）。
     */
    var screenMode by observable(false)
    /** 配对连接串（扫码/粘贴来的）；填了它就不用手输地址、端口、PIN。 */
    var pairingText by observable("")
    var host by observable(DEFAULT_HOST)
    var portText by observable("8080")
    var pinText by observable("1234")
    var connected by observable(false)

    /** 当前接入层（如 claude-hooks / pty），对用户可见——否则「批准按钮怎么没了」无法自解。 */
    var integration by observable("")
    var approvalsSupported by observable(false)

    /** 待人工决定的批准请求；daemon 侧正阻塞等着它。 */
    var pendingApproval by observable<ApprovalRequest?>(null)

    /** 大脑是否在跑（ADR-6 的进程观测）。 */
    var brainRunning by observable(false)

    /** 设备清单：一台手机对多台执行端。 */
    var devices by observableList<DeviceSession>()

    /** 当前设备的连接参数——终端控件跟着它走，切设备即换终端。 */
    var activeHost by observable(DEFAULT_HOST)
    var activePort by observable(8080)
    var activePin by observable("")

    /** 当前设备是否已连接（区别于「本页是否已发起连接」）。 */
    var deviceConnected by observable(false)

    /** 会话清单（快照帧）。对用户是「会话」，不是 tmux 窗口。 */
    var sessions by observableList<SessionInfo>()

    /** 本机可用的大脑（快照帧）。换脑的前提是先看见有哪些。 */
    var brains by observableList<BrainOption>()
    var currentBrain by observable("")

    /** 粘滞修饰键的显示状态（权威在原生侧，由 modifiers 事件同步过来）。 */
    var ctrlOn by observable(false)
    var altOn by observable(false)

    /** 终端控件引用；由 `ref { }` 在渲染时注入。 */
    var terminalRef: ViewRef<AirTerminalView>? = null

    /** 轻点=一次性，长按=锁定；重复点同一个键则取消。 */
    fun toggleModifier(name: String, lock: Boolean = false) {
        terminalRef?.view?.setModifier(name, if (lock) "lock" else "tap")
    }

    /** 换脑：终止当前 CLI，在同一会话里换上另一个。 */
    fun switchBrain(command: String) = AirClient.switchBrain(command)

    /** 切到某个会话（一机多脑）。 */
    fun switchSession(index: Int) = AirClient.switchSession(index)

    /** 常用键条：把特殊键送进终端。 */
    fun onKey(key: String) {
        terminalRef?.view?.sendKey(key)
    }

    /** 页面存活标记：销毁后退订，避免往已死的 pager 里塞更新。 */
    private var alive = true

    private val refresh: () -> Unit = {
        if (alive) setTimeout(pagerId, 0) { mirror() }
    }

    init {
        AirClient.addListener(refresh)
        mirror()
    }

    fun detach() {
        alive = false
        AirClient.removeListener(refresh)
    }

    /**
     * 把**当前设备**的状态拉进页面可观察字段。
     * 设备清单本身也镜像过来，页面据此渲染设备条。
     */
    private fun mirror() {
        devices.clear()
        devices.addAll(AirClient.devices)

        val device = AirClient.active
        if (device == null) {
            connected = false
            return
        }
        // 终端控件跟着当前设备走：换了设备就换一条终端连接
        activeHost = device.device.host
        activePort = device.device.port
        activePin = device.device.pin

        status = device.status
        connected = device.state == SessionState.READY
        deviceConnected = connected
        terminal = device.terminal
        screenshotUri = device.screenshotUri
        pendingApproval = device.pendingApproval
        brainRunning = device.brainRunning
        sessions.clear()
        sessions.addAll(device.sessions)
        brains.clear()
        brains.addAll(device.brains)
        currentBrain = device.currentBrain
        integration = device.capabilities?.integration ?: ""
        approvalsSupported = device.capabilities?.approvals == "structured"
    }

    /** 连接：把当前填写的参数作为**一台设备**加进注册表（已存在则切过去）。 */
    fun connect() {
        val port = portText.trim().toIntOrNull()
        if (port == null) {
            status = "端口不合法：$portText"
            return
        }
        val h = host.trim()
        val p = pinText.trim()
        AirClient.addDevice(
            Device(
                // 同一 host:port 视为同一台设备——重复连接是幂等的
                id = "$h:$port",
                name = h,
                host = h,
                port = port,
                pin = p,
            ),
        )
    }

    /**
     * 配对：从连接串里解析出地址/端口/PIN，直接连过去——**不手输**。
     * 解析失败就提示，不抛。
     */
    fun pair() {
        val info = parseConnectUri(pairingText)
        if (info == null) {
            status = "连接串认不出来，应为 aircontrol://connect?host=…&port=…#pin=…"
            return
        }
        // 回填到输入框，让人看得见「连的是哪儿」
        host = info.host
        portText = info.port.toString()
        pinText = info.pin
        AirClient.addDevice(
            Device(id = info.deviceId, name = info.host, host = info.host, port = info.port, pin = info.pin),
        )
        // 故意不清空输入框：Kuikly 的 Input 不会同步外部改值（ref {} 只在创建时执行一次），
        // 清了状态反而会让「框里有串、状态是空」对不上。留着也正好让人看见刚才连的是哪儿。
        // 重复点「配对」是幂等的（addDevice 对同一 host:port 直接切焦点）。
    }

    /** 切到某台设备：只切焦点，其它设备连接不断（它们是活的通知来源）。 */
    fun selectDevice(id: String) = AirClient.setActive(id)

    /** 移除某台设备。 */
    fun removeDevice(id: String) = AirClient.removeDevice(id)

    fun decideApproval(allow: Boolean) {
        AirClient.decideApproval(allow)
        mirror()
    }

    fun sendCommand() {
        val cmd = command.trim()
        if (cmd.isEmpty()) return
        AirClient.sendPrompt(cmd)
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

/** 会话芯片：显示这个会话里跑的是什么大脑，当前会话高亮；点一下切过去。 */
private fun ViewContainer<*, *>.sessionChip(session: SessionInfo, ctx: ConsoleCtx) {
    View {
        attr {
            marginRight(6f)
            padding(8f)
            borderRadius(4f)
            backgroundColor(if (session.active) Color(0xFF2F6FEB) else Color(0xFF2A3138))
        }
        Text {
            attr {
                text(session.command.ifBlank { session.name })
                fontSize(12f)
                color(if (session.active) Color.WHITE else Color(0xFFB0B8C0))
            }
        }
        event { click { ctx.switchSession(session.index) } }
    }
}

/** 设备芯片：显示设备名与连接状态；当前设备高亮，点一下切焦点。 */
private fun ViewContainer<*, *>.deviceChip(device: DeviceSession, ctx: ConsoleCtx) {
    val isActive = device.device.id == AirClient.activeId
    View {
        attr {
            marginRight(6f)
            padding(left = 10f, top = 8f, right = 10f, bottom = 8f)
            borderRadius(4f)
            backgroundColor(if (isActive) Color(0xFF2F6FEB) else Color(0xFF2A3138))
        }
        Text {
            attr {
                // 对端自报的主机名（拿不到就退回地址）+ 端口 + 连接状态点
                text(
                    "${device.remoteName.ifEmpty { device.device.host }}:${device.device.port} " +
                        if (device.state == SessionState.READY) "●" else "○",
                )
                fontSize(12f)
                color(if (isActive) Color.WHITE else Color(0xFFB0B8C0))
            }
        }
        event { click { ctx.selectDevice(device.device.id) } }
    }
}

/** 换脑芯片：这颗大脑正在跑就高亮；点一下换过去。 */
private fun ViewContainer<*, *>.brainChip(brain: BrainOption, ctx: ConsoleCtx) {
    View {
        attr {
            marginRight(6f)
            padding(left = 10f, top = 8f, right = 10f, bottom = 8f)
            borderRadius(4f)
            backgroundColor(if (brain.command == ctx.currentBrain) Color(0xFF7A5C1E) else Color(0xFF2A3138))
        }
        Text {
            attr {
                text(brain.label)
                fontSize(12f)
                color(if (brain.command == ctx.currentBrain) Color(0xFFFFD479) else Color(0xFFB0B8C0))
            }
        }
        event { click { ctx.switchBrain(brain.command) } }
    }
}

/** 常用键：点一下就往终端送一个特殊键。 */
private fun ViewContainer<*, *>.keyButton(label: String, ctx: ConsoleCtx, key: String) {
    View {
        attr {
            marginRight(6f)
            padding(8f)
            borderRadius(4f)
            backgroundColor(Color(0xFF2A3138))
        }
        Text { attr { text(label); fontSize(12f); color(Color(0xFFD0D0D0)) } }
        event { click { ctx.onKey(key) } }
    }
}

/** 修饰键：高亮表示生效中。 */
private fun ViewContainer<*, *>.modifierButton(
    label: String,
    active: Boolean,
    activeColor: Color,
    ctx: ConsoleCtx,
    onClick: () -> Unit,
) {
    View {
        attr {
            marginRight(6f)
            padding(8f)
            borderRadius(4f)
            backgroundColor(if (active) activeColor else Color(0xFF2A3138))
        }
        Text { attr { text(label); fontSize(12f); color(if (active) Color.WHITE else Color(0xFFD0D0D0)) } }
        event { click { onClick() } }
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
