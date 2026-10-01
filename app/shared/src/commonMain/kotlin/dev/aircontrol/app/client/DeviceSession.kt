package dev.aircontrol.app.client

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import dev.aircontrol.app.notify.postApprovalNotification
import dev.aircontrol.app.notify.postAgentExitedNotification
import dev.aircontrol.app.notify.startKeepAlive
import dev.aircontrol.app.notify.stopKeepAlive
import dev.aircontrol.app.store.loadDeviceToken
import dev.aircontrol.app.store.deviceDisplayName
import dev.aircontrol.app.store.loadOrCreateDeviceId
import dev.aircontrol.app.store.saveDeviceToken
import dev.aircontrol.app.protocol.AcpEvent
import dev.aircontrol.app.protocol.AcpPlanEntryInfo
import dev.aircontrol.app.protocol.AcpImage
import dev.aircontrol.app.protocol.AcpState
import dev.aircontrol.app.protocol.FileChunk
import dev.aircontrol.app.protocol.FileContent
import dev.aircontrol.app.protocol.ApprovalRequest
import dev.aircontrol.app.protocol.AiProfileInfo
import dev.aircontrol.app.protocol.AgentOption
import dev.aircontrol.app.protocol.Capabilities
import dev.aircontrol.app.protocol.Output
import dev.aircontrol.app.protocol.SessionInfo
import dev.aircontrol.app.session.AirSession
import dev.aircontrol.app.util.postToKuikly
import dev.aircontrol.app.session.SessionState
import dev.aircontrol.app.util.stripAnsi

/** 一台Server服务端。 */
data class Device(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val pin: String,
    /**
     * Server服务端证书的 SHA-256 指纹。空 = 明文连接。
     *
     * ⚠️ **必须每次连接都拿它校验**，不能只在配对那一次 ——
     * 只在配对时校验的话，中间人只要等你重连就赢了。
     */
    val fp: String = "",
)

/**
 * **一台设备**的会话与状态。
 *
 * 为什么一台设备一个实例：多机器意味着多条独立连接同时活着。
 * 通知必须来自**所有**设备——A 机器上的智能体跑完了，你正在看 B 机器，
 * 也该被摇醒。这正是「多机器」相对「切来切去」的价值所在。
 */
class DeviceSession(val device: Device) {
    /**
     * **把回调包一层：保证它在 Kuikly 的页面上执行** ✓✓（2026-09-30 加 ✓）。
     *
     * 为什么必须包 ✓：`AirSession` 的这些回调是从 **WebSocket 的读循环**里发出来的 ✓ ——
     * 也就是**后台线程** ✗。而回调体里改的都是 Kuikly 的 `observable` ✓
     *（改一下就触发 Kuikly 更新 ⇒ 走到 native ✓）。
     *
     * ⇒ 两个平台的断言**不一样** ✗✓：
     *   · Android：只禁**主线程** ✓ ⇒ 后台线程改 observable **一直没事** ✓（所以这问题从没暴露过 ✓）；
     *   · iOS：只认 **Kuikly 自己那条 context 线程** ✗ ⇒ **后台线程一改就崩** ✓。
     * ⇒ 所以在**接线处**统一包一层 ✓（`postToKuikly` 的 Android 实现就是**直接跑** ✓ ⇒ 对 Android 零改动 ✓）。
     *
     * ⚠️ 只包"第一行赋值"而不是去改回调体 ✗✓：回调体是多行的 ✓，手改括号极易出错 ✓；
     *   包在赋值处**一处一行** ✓，改坏了编译立刻就知道 ✓。
     */
    private fun <A> onPage1(f: (A) -> Unit): (A) -> Unit = { a -> postToKuikly { f(a) } }

    private fun <A, B> onPage2(f: (A, B) -> Unit): (A, B) -> Unit = { a, b -> postToKuikly { f(a, b) } }

    private fun <A, B, C> onPage3(f: (A, B, C) -> Unit): (A, B, C) -> Unit =
        { a, b, c -> postToKuikly { f(a, b, c) } }


    // ⚠️ **名字要报"手机自己"，不要报Server服务端地址。**
//
// 原来是 `"aircontrol-${device.id}"`，而 `device.id` 是**Server服务端的 host:port** ——
// 于是Server服务端的审批提示写的是「设备「aircontrol-<Server服务端地址>:8080」想连接」，
// 操作员**根本分不出是哪台手机** ✗（两台手机从同一网络来就一模一样）。
val session = AirSession(clientName = deviceDisplayName(), fp = device.fp).apply {
        // 本机安装的稳定标识（一处生成、全局共用）
        deviceId = loadOrCreateDeviceId()
        // 载入已保存的设备令牌：**配对过的机器重连不用再输连接码**
        deviceToken = loadDeviceToken(device.id)
        // Server服务端发来令牌 → 存下来
        //
        // ⚠️ 存下来还不够 ✗✓：**还要通知页面** —— 终端/屏幕那两条通道此刻正拿着
        // "已被 /ws 用掉的连接码"在重试 ✗，它们只有拿到令牌之后才会改用令牌重连 ✓
        //（完整时序写在 ConsolePage.deviceTokensVersion 的注释里 ✓）。
        onPaired = { _, token ->
            saveDeviceToken(device.id, token)
            // ⚠️⚠️ **下面两句必须回到 Kuikly 线程再跑** ✗✓（2026-09-30 修 ✓ —— 它俩原来**没包** ✗）
            //
            // `onPaired` 是 `AirSession` 从 **WebSocket 读循环**里发出来的 ✓ ⇒ **后台线程** ✗
            //（上面 `onPage1/2/3` 那段 KDoc 讲的就是这件事 ✓）。而这两句改的都是 Kuikly 状态 ✓：
            //   · `onTokenSaved?.invoke()` ⇒ 页面里 `deviceTokensVersion++`（`observable` ✓）
            //     以及 `syncHistoryTokens()`（还会写 `connHistory`，一个 `observableList` ✓）；
            //   · `awaitingApprovalHint = ""` ⇒ 也是页面上的 `observable` ✓。
            //
            // ⇒ **实测的后果** ✓（本仓那条"iOS 只认 Kuikly 自己那条 context 线程" ✓）：
            //   点「连接并保存」之后**偶发崩溃** ✗✓，栈是：
            //     BridgeManager.callNativeMethod → … → p_initContextHandlerWithContextCode
            //     → +[KuiklyRenderThreadManager assertContextQueue] → abort ✓
            //   ⚠️ **偶发**正是它的特征 ✓：只有这次配对**恰好撞上页面初始化/布局**时才崩 ✓
            //   ⇒ 同一段代码有的趟 `TEST SUCCEEDED`、有的趟崩 ✗✓（两次实测都撞到了 ✓）。
            //
            // ⚠️ 为什么**存盘留在外面** ✗：`saveDeviceToken` 是纯平台存储 ✓（线程安全 ✓），
            //   而且**越早落盘越好** ✓ —— 挪进线程里等于让"令牌已经到手"这件事晚一拍 ✓。
            postToKuikly {
                onTokenSaved?.invoke()
                // ★ **"在等你点同意"的提示到这儿作废** ✓✓（2026-09-30 加 ✓）——
                //   ⚠️ `Paired` **才是**"你被授权了"的权威信号 ✓（Server服务端只在**批准之后**才发它 ✓）；
                //   而**不能**拿Client客户端的 `READY` 当判据 ✗✓ —— 那是"发了 Hello 且宽限期内没收到 E_AUTH" ✓，
                //   Server服务端对正确的码是**静默**的 ✗ ⇒ 它**在还等人点同意的时候就已经 READY 了** ✓。
                awaitingApprovalHint = ""
            }
        }
    }

    /**
     * 令牌**刚存下来**时的回调 ✓（页面据此让终端/屏幕两条通道改用令牌重连 ✓）。
     *
     * 为什么与 `onChanged` 分开 ✗✓：那个说的是"连接状态变了" ✓，这个说的是"**凭据**变了" ✓ ——
     * 只有后者才会让 `/term`、`/screen` 从"被拒"变成"连上" ✓。
     */
    var onTokenSaved: (() -> Unit)? = null

    var state: SessionState = SessionState.CLOSED
        private set
    var status: String = "未连接"
    /**
     * Server服务端**明确告诉我们的**认证失败原因（`E_AUTH` 那一帧带的人话）。
     *
     * 为什么单独存一份，而不是让页面去看 `state`：
     * 会话 CLOSED 之后，页面要等到下一次 `mirror()` 才可能看到 —— 而它自己那个
     * 12 秒看门狗到点时，会把「连接超时」盖上去，**把真实原因冲掉**
     * （实测 2026-09-28：Server服务端明明回了「连接码不对或已失效」，用户看到的却是
     * 「连接超时（12 秒）」，于是一直在重试网络）。
     * 存下来 ⇒ 页面一读到就立刻说真话 ✓，跟状态时序无关 ✓。
     */
    var lastAuthError: String = ""

    /**
     * **最近几次断开的原因**（最新的在最后 ✓）—— 给页面显示用 ✓。
     *
     * 用户的手机上看得到 ✓ ⇒ "怎么会经常断开"才有据可查 ✓
     * （TCP 半开 / 读循环报断 / 看门狗判定静默，三者修法完全不同 ✓）。
     */
    var recentDrops: List<Pair<Long, String>> = emptyList()
        internal set
    var capabilities: Capabilities? = null
        private set

    /** Server服务端自报的主机名；多机器时用来区分是哪一台。 */
    var remoteName: String = ""
        private set
    var pendingApproval: ApprovalRequest? = null

    /**
     * Server服务端最近一次报的流量（上行 / 下行 / 屏幕部分）。null = 还没心跳过。
     */
    var traffic: Triple<Long, Long, Long>? = null

    /** 当前列的目录（空 = Server服务端工作目录根 ✓）。 */
    var fileListPath: String = ""

    /** 列出来的条目 ✓。 */
    var fileEntries: List<dev.aircontrol.app.protocol.FileEntry> = emptyList()

    /** 有没有被截断（界面上必须说出来 ✓，不然用户以为"就这么多" ✗）。 */
    var fileListTruncated: Boolean = false

    /** 列目录那句话（`3 个目录 · 12 个文件` ✓ / 报错 ✓）。 */
    var fileListNote: String = ""

    /** 上传那条提示（选文件 / 传着 / 传到哪儿了 ✓）。 */
    var uploadNote: String = ""

    /** 用户在上传前填的目标（路径框里的内容；空 = 工作目录根下 ✓）。 */
    private var uploadTargetTyped: String = ""

    /** 屏幕流状态那行字（心跳带回来；空 = 没在看屏幕 ✓）。 */
    /** ⚠️ **"在等 Server服务端点同意"** ✓（空 = 没在等 ✓）；配对成功或失败都要清掉 ✓。 */
    var awaitingApprovalHint: String = ""
    /** 等到的截止时刻（毫秒 ✓）—— 过了它就不再提示 ✓（Server服务端那边已经自动拒绝了 ✓）。 */
    var awaitingApprovalUntil: Long = 0L

    var screenStatus: String = ""
        private set
    var agentRunning: Boolean = false
        private set

    /** 会话清单（快照帧）。对用户是「会话」，不是 tmux 窗口。 */
    var sessions: List<SessionInfo> = emptyList()
        private set

    /** 本机可用的智能体（快照帧）。 */
    var agents: List<AgentOption> = emptyList()

    /**
     * Server服务端上配好的 AI 档案（= 别名）。
     *
     * **只读**——写入只能在Server服务端本地做（见 docs/setup-and-tools.md §1.2）。
     * Client客户端拿它只为了"选哪个启动"。
     */
    var aiProfiles: List<AiProfileInfo> = emptyList()
        private set
    var currentAgent: String = ""
        private set

    // ── 结构化（ACP）会话：转录视图那一条 ──────────────────────────────────

    /** 会话级状态（成本条/命令面板/能力按钮）。null = 还没有结构化会话。 */
    var acpState: AcpState? = null

    /**
     * 转录：**按到达顺序**累积的事件。这就是上面那块"像终端一样滚动"的内容。
     *
     * 有上限：手机屏幕上看不到几百条，无限涨只是白占内存。
     */
    var acpEvents: List<AcpEvent> = emptyList()

    /**
     * agent 的**当前**计划（整份快照）。
     *
     * 会话级状态，不是转录内容 —— 界面要一直看得见"正在做第几步"。
     */
    var acpPlan: List<AcpPlanEntryInfo> = emptyList()

    /** 最近一轮的 stopReason（**Server服务端说的**）。空 = 还没跑过。 */
    var acpLastStop: String = ""

    /** 「看文件」读到的内容；null = 还没读过（界面据此不显示那块区域）。 */
    var fileContent: FileContent? = null

    /** 读文件失败的原因（非空就显示它，而不是显示一块空白） */
    var fileReadError: String = ""

    /** 下载状态一行（进度 / 存到哪了 / 失败原因）。空 = 没在下载。 */
    var downloadNote: String = ""

    /**
     * 断点续传要记住的三件事 ✓（见 `DownloadResume` 的注释 ✓）：
     * **下的哪个文件**、**已经拿到几块/多少字节**、**上次是不是断在半路**。
     */
    private var dlPath: String = ""
    private var dlChunks: Int = 0
    private var dlBytes: Long = 0
    private var dlInterrupted: Boolean = false
    private var dlResuming: Boolean = false

    /** 写回结果一行（成功带备份路径；失败说原因）。 */
    var fileWriteNote: String = ""

    /** 攒下载块的缓冲；null = 当前没有在下载。 */
    private var downloadBuffer: dev.aircontrol.app.files.ByteAccumulator? = null
    private var downloadName: String = "download.bin"
    private var downloadTotal: Long = 0

    /** `@` 补全的候选（与 [fileSearchQuery] 一起：结果回来晚于下一次输入时要能认出来） */
    var fileSearchQuery: String = ""
    var filePaths: List<String> = emptyList()
    var fileNames: List<String> = emptyList()


    /** 终端画面（剥离 ANSI 后的文本，供降级显示；真终端另有字节通道）。 */
    var terminal: String = ""
        private set
    var screenshotUri: String = ""
        private set

    /**
     * 最近一次心跳往返毫秒数；null = 还没测过。
     *
     * -1 是「没测到」（超时/发不出去）——和「还没测」必须分开，
     * 否则界面没法区分「你还没点」和「点了但对面没回」。
     */
    var lastRttMs: Long? = null
        private set

    /** 正在等这一次心跳的结果（用来先把按钮变成「测量中」）。 */
    var pinging: Boolean = false
        private set

    /** 这台设备的状态变化时回调（由注册表转发给订阅者）。 */
    var onChanged: (() -> Unit)? = null

    /** 上一帧状态里的智能体名，用来判断"是不是换了智能体"。 */
    private var acpAgentOfLastState: String = ""

    private fun changed() {
        onChanged?.invoke()
    }

    init {


        // 断开归因有更新 ⇒ 页面能显示「最近为什么断」✓
        session.onDrop = onPage1 { list: List<Pair<Long, String>> -> recentDrops = list }
        session.onState = onPage2 { next: SessionState, detail: String ->
            state = next
            status = detail
            when (next) {
                SessionState.READY -> {
                    lastAuthError = ""      // 连上了就把上一次的认证失败翻篇
                    startKeepAlive("已连接 ${device.host}:${device.port}")
                    // 连上就取一次档案列表——用户点「+」时就不用等。
                    // 只读操作，Server服务端只把结果推回来，不产生任何写。
                    session.listAiProfiles()
                    // ⚠️ **也把结构化会话的现状要一次** ✗✓（2026-09-27 加 ✓）——
                    // 转录只在Server服务端内存里，而推送是纯推的 ✗：
                    // 切后台、重开 app、断线回来之后**没人推给它** ✗ ⇒ 界面停在空态 ✓
                    //（实测 §107 ✓）。同样只读 ✓。
                    session.acpSync()
                }
                SessionState.CLOSED -> {
                    stopKeepAlive()
                    // 下到一半断了要**当场说清** ✓ —— 不然用户只看到进度停住不动 ✓，
                    // 既不知道断没断、也不知道"再点一次能接着下" ✓。
                    if (downloadBuffer != null && dlPath.isNotBlank()) {
                        dlInterrupted = true
                        downloadNote = dev.aircontrol.app.files.DownloadResume
                            .interruptedNote(dlChunks, dlBytes)
                    }
                }
                else -> Unit
            }
            changed()
        }
        session.onCapabilities = onPage1 { caps: Capabilities ->
            capabilities = caps
            if (caps.host.isNotBlank()) remoteName = caps.host
            changed()
        }
        // ⚠️ **配对前的"等你同意"** ✓（用户第 1 条 ✓）—— 它比 ApprovalRequest 更早到 ✓
        // ⚠️⚠️ **这里【绝对不能】再写 `session.onPaired = …`** ✗✓（2026-09-30 我自己踩了 ✓）：
        //   `onPaired` **早就在上面那个 `AirSession(…).apply { }` 里接好了** ✓（存令牌 + 通知页面 ✓）——
        //   我原先在这儿重新赋一次值 ✗ ⇒ **把原来那个覆盖掉** ✗✓ ⇒ 令牌会**存不下来** ✓，
        //   而它的后果正是"每次重连都得回电脑前抄码" ✓（用户报过的连接不稳定 ✓）。
        //   ⇒ 清提示这件事，挂到**原来那一处**里去 ✓（见上面 `apply` 块 ✓）。
        println("[aircontrol] DeviceSession 正在接 onAwaitingApproval")
        session.onAwaitingApproval = onPage1 { msg ->
            awaitingApprovalHint = msg.hint
            awaitingApprovalUntil = msg.deadlineMs
        }
        session.onApprovalRequest = onPage1 { req ->
            // 摇醒人：手机在口袋里也该知道智能体卡住了。**任何一台设备都要能叫醒你。**
            postApprovalNotification(req.tool, req.detail)
            pendingApproval = req
            changed()
        }
        session.onAgents = onPage1 { snapshot ->
            agents = snapshot.available
            currentAgent = snapshot.current
            changed()
        }
        session.onAiProfiles = onPage1 { snapshot ->
            aiProfiles = snapshot.items
            changed()
        }
        session.onSessions = onPage1 { snapshot ->
            sessions = snapshot.items
            changed()
        }
        session.onAgentState = onPage1 { agent ->
            // 只在**由有变无**这个转换上通知。
            // daemon 首次观测必报一次状态（否则Client客户端不知道起点），
            // 那不是「退出」——一开始就没有智能体，不该弹通知。
            val wasRunning = agentRunning
            agentRunning = agent.running
            if (wasRunning && !agent.running) postAgentExitedNotification(agent.command)
            changed()
        }
        session.onAcpState = onPage1 { st ->
            acpState = st
            acpPlan = st.plan
            // 换了一个智能体（或会话重开）→ 旧转录必须清掉，
            // 否则新会话的事件会接在旧内容后面，看起来像"它记得刚才那件事"
            if (st.agent.isNotBlank() && st.agent != acpAgentOfLastState) {
                acpAgentOfLastState = st.agent
                acpEvents = emptyList()
                acpLastStop = ""
            }
            changed()
        }
        session.onAcpHistory = onPage1 { history ->
            // 快照**整体覆盖**：重连/打开时把上面那块区域补回来
            acpEvents = history.events.takeLast(ACP_EVENT_LIMIT)
            changed()
        }
        session.onAcpEvent = onPage1 { event ->
            acpEvents = mergeAcpEvent(acpEvents, event)
            changed()
        }
        session.onFileWriteResult = onPage1 { res ->
            fileWriteNote = "已写回「${res.path}」（${res.bytesWritten} 字节）" +
                if (res.backupPath.isNotBlank()) " · 改错了去这里找：${res.backupPath}" else ""
            changed()
        }
        session.onFileChunk = onPage1 { chunk -> onDownloadChunk(chunk) }
        // 列目录失败要**明确显示** ✓（不能悄悄留个空列表 ✗ —— 那看起来像"目录是空的" ✗）
        session.onProtocolError = onPage2 { code, message ->
            if (code == "E_AUTH") {
                lastAuthError = message
                changed()
            }
            if (code == "E_FILE_LIST") {
                fileEntries = emptyList()
                fileListTruncated = false
                fileListNote = message
                changed()
            }
        }
        session.onFileContent = onPage1 { content ->
            fileContent = content
            fileReadError = ""
            changed()
        }
        session.onFileSearchResult = onPage1 { res ->
            // 每次都是整份结果（不是增量）：搜的是"当前这个词"，旧候选没有意义
            fileSearchQuery = res.query
            filePaths = res.paths
            fileNames = res.names
            changed()
        }
        session.onAcpTurnDone = onPage1 { done ->
            acpLastStop = done.stopReason
            changed()
        }
        session.onOutput = onPage1 { pane: String ->
            terminal = stripAnsi(pane)
            changed()
        }
        session.onScreenshot = onPage1 { b64: String ->
            screenshotUri = "data:image/png;base64,$b64"
            status = "截图已收到（${b64.length} 字符）"
            changed()
        }
        session.onError = onPage1 { message ->
            status = message
            changed()
        }
        session.onFileListResult = onPage1 { res ->
            fileListPath = res.path
            fileEntries = res.entries
            fileListTruncated = res.truncated
            fileListNote = dev.aircontrol.app.files.FileListText.summary(res.entries, res.truncated)
            changed()
        }
        session.onUploadResult = onPage1 { res ->
            // ⚠️ 提示必须说**真的落盘数**与**真的落在哪** ✓ —— 用户最关心的就是这两件事 ✓；
            // Server服务端说失败时，把它的原因原样带出来 ✓（不要自己编一句"上传失败" ✗）。
            uploadNote = if (res.ok) {
                "已传到 ${res.savedPath}$uploadSeqLabel（${res.bytesWritten} 字节）"
            } else {
                "没传成：${res.reason}"
            }
            changed()
            // 队里还有就接着传 ✓（前一个成没成都继续：一个失败不该把后面几个全丢掉 ✗）
            nextUpload()
        }
        session.onScreenStats = onPage3 { fps, quality, sendMs ->
            // ⚠️⚠️ **档位名要单独取** ✗✓（2026-10-01 修 ✓，实测抓到的真 bug ✓）：
            //   `quality` 是**服务端实际在用的 q** ✓，而**「省流」和「流畅」发的都是 `q=low`** ✓
            //   ⇒ 光看它，那行字在两档下**长得一模一样** ✓ ——
            //   **实测**：切到「流畅」，顶栏却写「省流…」✓ ⇒ **用户会以为点错了** ✗。
            //   ⇒ **档位名从持久化那份读** ✓（**只有客户端知道用户点了哪个** ✓），
            //     `quality` 留着判"是不是被服务端自动降了" ✓。
            val savedLevel = dev.aircontrol.app.store.loadString(
                dev.aircontrol.app.store.FLAG_SCREEN_QUALITY,
                "",
            )
            val levelLabel = savedLevel
                .takeIf { it.isNotBlank() }
                ?.let { dev.aircontrol.app.view.ScreenQualityLevel.fromWire(it).label() }
            val text = dev.aircontrol.app.view.screenStatusText(fps, quality, sendMs, levelLabel)
            if (text != screenStatus) {
                screenStatus = text
                changed()
            }
        }
        session.onTraffic = onPage3 { up, down, screen ->
            traffic = Triple(up, down, screen)
            changed()
        }
        session.onRtt = onPage1 { rtt ->
            // ⚠️ **不要写 status**：页面每次同步都会把 status 重算成
            // 「已连接」，写进去立刻被覆盖——用户只会看到闪一下然后没了，
            // 比不显示更糊涂。结果只落 lastRttMs，由「心跳」按钮自己显示。
            lastRttMs = rtt
            pinging = false
            changed()
        }
    }

    /**
     * 测一次心跳。先把状态置成「测量中」——点了要有立刻的反馈，
     * 否则用户不知道这一下点进去没有。
     */
    /**
     * 在结构化会话里发一轮。
     *
     * 草稿**不放在这里** —— 它在界面上是个 `observable`（见 `ConsoleCtx.acpDraft`），
     * 放这边写成普通字段的话改它不会触发重组，输入框看起来像卡住了。
     */
    fun acpSend(text: String, images: List<AcpImage> = emptyList()) {
        val trimmed = text.trim()
        // 只有文字也没有图 = 空消息，不发（真 agent 收到空的会当成一次空提问）
        if (trimmed.isEmpty() && images.isEmpty()) return
        session.acpPrompt(trimmed, images)
    }

    /** 停下当前这一轮。 */
    fun acpCancel() = session.acpCancel()

    /**
     * 下载：把块攒起来，**最后一块到了才存盘**。
     *
     * ⚠️ 攒齐之前**绝不写盘** —— 写一个半截文件比失败更糟：用户以为拿到了 ✗。
     * 攒的内存也有限（下载上限 32MB），不会失控。
     */
    // ⚠️ `kotlin.io.encoding.Base64` 到 2.1.21 还是 **@ExperimentalEncodingApi** ✓ ——
    //    这是**唯一**一处需要 opt-in 的地方 ✓（换掉 java.util.Base64 的代价 ✓）。
    @OptIn(ExperimentalEncodingApi::class)
    private fun onDownloadChunk(chunk: FileChunk) {
        val buf = downloadBuffer ?: dev.aircontrol.app.files.ByteAccumulator().also { downloadBuffer = it }
        // ⚠️ **不能只看 `index == 0` 就清缓冲** ✗✓（2026-09-23 续传时发现的坑 ✓）：
        // 续传那一批的**首块 index 是 N > 0** ✓ —— 这时候清掉 = 把已经下好的前半截扔了 ✗，
        // 文件就少一截 ✓。只有"这次是从头下"（dlResuming == false）才清 ✓。
        if (chunk.index == 0 && !dlResuming) buf.reset()
        val payload = runCatching { Base64.decode(chunk.dataBase64) }.getOrDefault(ByteArray(0))
        buf.write(payload)
        dlChunks = maxOf(dlChunks, chunk.index + 1)
        dlBytes = buf.size.toLong()
        // 落盘 ✓（顺序是判据的一部分 ✓）：**先写字节** ✓、**再写"我写到哪了"** ✓ ——
        // 中间被杀掉只会少记 ✓（下次多下一两块 ✓ 无害 ✓）；反过来就会虚报 ✗ → 接错位置 ✗✗。
        val key = downloadName.ifBlank { chunk.path.substringAfterLast('/') }
        // ★ **写不进去就别记账** ✗✓（2026-09-24 真机抓到的）：原来不看返回值 ✓，
        // 于是磁盘写失败时**元信息照样往前推** ✗ —— 实测见过 `.part` 只有 786432 字节 ✓
        // 而 meta 写着 `4 块 / 1048576` ✗✓：下次续传就会**从第 4 块往后要** ✓，
        // 手里那半截却只到第 3 块 ✓ → 拼出来**中间缺一块**且**不报错** ✗✗。
        // 这正是本文件顶上那条铁律要防的事 ✓：**记的块数绝不能超过文件里真正有的字节数** ✓。
        if (dev.aircontrol.app.files.PartialStore.append(key, payload)) {
            dev.aircontrol.app.files.PartialStore.saveMeta(
                key,
                dev.aircontrol.app.files.PartialDownload.Meta(
                    path = chunk.path,
                    chunks = dlChunks,
                    bytes = dlBytes,
                    totalBytes = chunk.totalBytes,
                ),
            )
        } else {
            // 落盘失败要说出来 ✓（静默失败正是"看着好好的、文件却是坏的"的来源 ✗）
            println("[acp] 半截落盘失败：${chunk.path} 第 ${chunk.index} 块 —— 下次续传会退回上一块 ✓")
        }
        downloadName = chunk.path.substringAfterLast('/').substringAfterLast('\\')
        downloadTotal = chunk.totalBytes
        if (!chunk.eof) {
            downloadNote = "正在下载… ${buf.size} / ${chunk.totalBytes} 字节"
            changed()
            return
        }
        // 最后一块：存盘
        val bytes = buf.toByteArray()
        downloadBuffer = null
        dlInterrupted = false
        dlResuming = false
        dev.aircontrol.app.files.PartialStore.clear(downloadName)
        val saved = dev.aircontrol.app.files.saveDownloadedFile(downloadName, bytes)
        downloadNote = when (saved) {
            is dev.aircontrol.app.files.SaveResult.Ok ->
                "已存到「${saved.location}」（${saved.bytes} 字节）"
            is dev.aircontrol.app.files.SaveResult.Failure -> "存不下：${saved.reason}"
        }
        changed()
    }

    /** 下载那台机器上的一个文件（分块回来，攒齐了才存盘 —— 见 onDownloadChunk）。 */
    fun fileDownload(path: String) {
        if (path.isBlank()) return
        val plan = dev.aircontrol.app.files.DownloadResume.plan(
            path,
            dev.aircontrol.app.files.DownloadResume.State(dlPath, dlChunks, dlInterrupted),
        )
        dlResuming = plan.resuming
        // ★ App 被杀掉之后再进来 ✓：内存是空的 ✗，但磁盘上可能还留着半截 ✓ ——
        // 先把它读回来当"已有进度" ✓，再按同一套规矩决定从第几块接着要 ✓。
        if (downloadBuffer == null && !plan.resuming) {
            val key = path.substringAfterLast('/').substringAfterLast('\\')
            val persisted = dev.aircontrol.app.files.PartialStore.loadMeta(key)
            if (dev.aircontrol.app.files.PartialDownload.canResumeFrom(persisted, path)) {
                val restored = dev.aircontrol.app.files.PartialStore.read(key)
                if (restored != null && restored.isNotEmpty() && persisted != null) {
                    downloadBuffer = dev.aircontrol.app.files.ByteAccumulator().also { it.write(restored) }
                    dlChunks = persisted.chunks
                    dlBytes = restored.size.toLong()
                    dlPath = path
                    dlInterrupted = true
                }
            }
        }
        // ⚠️ **这里原来还有一份 `if (!plan.keepPartial) { …清空… }`** ✗✓（2026-09-24 删掉）：
        // 它排在"从磁盘读回进度"**之后** ✓ —— 于是刚恢复的半截被**立刻清掉** ✗✗，
        // `fromChunk` 永远算出 0 ✓，而磁盘上那个 `.part` **还留着旧前缀** ✗ →
        // 下一次真续传就会把新内容接在旧内容后面 ✓ = **坏文件且不报错** ✗✗。
        // （设备实测：第二次下载Server服务端打的是"下载："而不是"下载续传：" ✓，App 落盘从
        //   `共 7864320` 接着涨 ✓ —— 两边的证据一起指向这里 ✓。）
        // 清不清空**只由下面 `plan2` 决定** ✓，别在这儿再清一次 ✓。
        //
        // ⚠️ 上一步可能刚从磁盘读回了进度 ✓ —— 那 plan 就得**按新状态重算** ✓，
        // 不然会拿着"从头下"的计划去发请求 ✓，磁盘里那半截白读了 ✗。
        val plan2 = dev.aircontrol.app.files.DownloadResume.plan(
            path,
            dev.aircontrol.app.files.DownloadResume.State(dlPath, dlChunks, dlInterrupted),
        )
        dlResuming = plan2.resuming
        if (!plan2.keepPartial) {
            downloadBuffer = null
            dlChunks = 0
            dlBytes = 0
            // ★ **磁盘上的半截也要清** ✗✓（2026-09-24 补）：内存清了、`.part` 留着的话 ✓，
            // 那个文件里是**上一次**的内容 ✓ —— 下次要是又判定"能续传" ✗，
            // 拼出来的就是**旧前缀 + 新数据** ✓ = 坏文件且不报错 ✗✗。
            dev.aircontrol.app.files.PartialStore.clear(path.substringAfterLast('/').substringAfterLast('\\'))
        }
        dlPath = path
        dlInterrupted = false
        val planFinal = plan2
        downloadNote = if (planFinal.resuming) {
            dev.aircontrol.app.files.DownloadResume.resumingNote(planFinal.fromChunk, dlBytes)
        } else {
            "正在下载…"
        }
        changed()
        session.fileDownload(path, planFinal.fromChunk)
    }

    /**
     * 发起一次"上传"：弹系统文件选择器 ✓。
     *
     * 真正的字节由宿主（app 模块）读好后回调 [uploadPicked] ✓ ——
     * shared 拿不到 ContentResolver ✓（与扫码同一条分界线 ✓）。
     */
    fun pickAndUpload(typedTarget: String = "") {
        uploadTargetTyped = typedTarget
        uploadNote = "选一个文件…"
        changed()
        val why = dev.aircontrol.app.files.UploadBridge.start()
        if (why != null) {
            uploadNote = why
            changed()
        }
    }

    /** 由 Kuikly 侧轮询调用 ✓：把宿主/界面的文案写进上传提示（外面碰不到私有的 changed ✓）。 */
    // ⚠️ 不能叫 `setUploadNote` ✗ —— `uploadNote` 是 var ✓，它生成的 setter 正好叫这个名字 ✓，
    // JVM 签名冲突（编译器直接报 Platform declaration clash ✓）。
    fun showUploadNote(text: String) {
        if (text == uploadNote) return
        uploadNote = text
        changed()
    }

    /**
     * 宿主选好了文件 → 真的发出去 ✓。
     *
     * ⚠️ 目标路径**就在工作目录根下、用原文件名** ✓ —— 界面上不多问一层 ✗；
     * 落盘到底在哪儿，Server服务端会在结果里回 `savedPath` ✓，那条提示会写出来 ✓。
     */
    /**
     * 待上传队列 ✓（一次可以选多个 ✓，**一个一个传** ✓）。
     *
     * 逻辑在 [dev.aircontrol.app.files.UploadQueue] 里 ✓（纯类 + 6 条单测 ✓）——
     * ⚠️ **别在这儿再写一份** ✗：那份没被测过 ✓，而"少传一个却显示都传好了" ✗
     * 正是最不该发生的事 ✓。所以这里只负责"取下一个 → 发出去 → 回来再取" ✓。
     */
    // ⚠️ 属性不能和下面那个 `uploadQueue(files)` 函数**同名** ✗（Kotlin 会报
    // Conflicting declarations ✓，实测撞到 ✓）→ 属性叫 `uploadPending` ✓。
    private var uploadPending: dev.aircontrol.app.files.UploadQueue? = null
    private var uploadSeqLabel: String = ""

    /** 一次选了多个 → 建队，开始传第一个 ✓。 */
    fun uploadQueue(files: List<Pair<String, ByteArray>>) {
        uploadPending = dev.aircontrol.app.files.UploadQueue(files)
        nextUpload()
    }

    private fun nextUpload() {
        val item = uploadPending?.next()
        if (item == null) {
            uploadPending = null
            uploadSeqLabel = ""
            return
        }
        uploadSeqLabel = item.progressLabel
        uploadPicked(item.name, item.bytes)
    }

    fun uploadPicked(name: String, bytes: ByteArray) {
        val clean = dev.aircontrol.app.files.UploadNames.safeName(name)
        // 目标 = 用户在路径框里填的地方 + 文件名 ✓（留空就是工作目录根下 ✓，老行为不变 ✓）
        val target = dev.aircontrol.app.files.uploadTargetPath(uploadTargetTyped, clean)
        uploadNote = "正在上传$uploadSeqLabel → $target（${bytes.size} 字节）…"
        changed()
        // app 侧的 session 方法是"发出去就返回" ✓（协程在它内部 ✓），所以这里不用 launch ✓
        session.fileUpload(target, bytes)
    }

    /**
     * 把内容写回那台机器上的文件（**先备份再原子替换**，都在Server服务端做）。
     *
     * 界面侧只负责把路径与文本送出去；**成功/失败的判断留给Server服务端** ——
     * 手机上"看起来写成功了"是最危险的错觉 ✗。
     */
    fun fileWrite(path: String, text: String) {
        if (path.isBlank()) return
        fileWriteNote = "正在写回…"
        changed()
        session.fileWrite(path, text)
    }

    /**
     * 列一下那台机器上某个目录里有什么 ✓。
     *
     * 为什么要有：面板上那个按钮叫「看文件」✓，但它只能**读一个文件** ✗ ——
     * 想"看看 build 里有什么"时没有任何办法 ✓。**"看"本来就该包含"列"** ✓。
     */
    fun fileList(path: String) {
        fileListPath = path
        fileListNote = "正在列…"
        changed()
        session.fileList(path)
    }

    /** 看那台机器上的一个文本文件。 */
    fun fileRead(path: String) {
        // ⚠️⚠️ **读【之前，把上一次【"**列目录 ✗"✗ 【的结果【清掉】✗✓**（2026-09-28 加 ✓ ÷ 见 §338 ✗）——
        //   **为什么**：两个【东西【抢【面板【里【同【一【块【地方（**列表【在上 ÷ 内容【在下 ✓**）⇒
        //   **先【列了【一个【大【目录（**实测 `docs ✗` 有 36 ✗ 项 ✓**）⇒ 【再【读【文件 ⇒
        //   **内容【落【在【旧【列表【下面 ⇒ **用户【看【不【到 ✗**（**实测【撞到 ✓ ÷ 而【把【列表【清空【后【就【显示 ✓**）✗✗
        //   ⇒ ⭐ **规矩：**"**一个【新【动作 ÷ 【替【换【掉【上【一个【视图 ✗"✗** ✓
        //     （**而【那【是【产品【判断 ÷ 【不【是【技术【判断 ✓** —— **三个【候选【方案【里【它【最【可【预【测 ✓**）✓
        fileEntries = emptyList()
        fileListTruncated = false
        fileListNote = ""
        if (path.isBlank()) return
        fileContent = null
        fileReadError = ""
        changed()
        session.fileRead(path)
    }

    /**
     * 模糊找文件（手机上的 `@` 补全）。
     *
     * 只有支持它的会话能搜（现在是 codex 的 `app-server`）；不支持时 daemon 回
     * `E_NO_FILE_SEARCH` —— 界面会把那句话显示出来，而不是装作"没搜到"。
     */
    fun fileSearch(query: String) {
        if (query.isEmpty()) {
            // 查询空了（用户把 `@xx` 删了）→ 本地直接清掉，不用等一个来回
            fileSearchQuery = ""
            filePaths = emptyList()
            fileNames = emptyList()
            changed()
            return
        }
        session.fileSearch(query)
    }

    /**
     * 打开一个智能体。
     *
     * @param forceTerminal `true` = 就算支持结构化也开终端（想看 CLI 自己的 TUI）
     */
    fun openAgent(command: String, forceTerminal: Boolean = false) {
        // 界面用它决定**转录视图给不给输入框**：有结构化会话当然给；
        // 没有的话，Claude 还能走"一次性问答"那条只读路（daemon 侧 ClaudeOneShotSession）。
        lastOpenedCommand = command
        session.openAgent(command, forceTerminal)
    }

    /**
     * 最近一次「打开」的 CLI 命令。空 = 还没打开过任何 CLI。
     *
     * ⚠️ 这是个**宽松判据**：判错了的后果是"界面不给输入框"（用户少一个入口），
     * 而不是"发出去没人接"。**失败要往安全那边倒。**
     */
    var lastOpenedCommand: String = ""
        private set

    fun acpAuth(methodId: String) = session.acpAuth(methodId)

    /**
     * 把待批卡片收掉。
     *
     * 决定发出去之后必须调它 —— 原来没人调，于是 `pendingApproval` **只被赋值、
     * 从没被清空**，卡片会一直挂在屏幕上显示「待你处理」，
     * 而 daemon 那边早就没有待批了（用户再点一次是**静默无操作**）。
     */
    fun clearPendingApproval() {
        pendingApproval = null
        changed()
    }

    fun ping() {
        if (state != SessionState.READY) {
            status = "还没连上，心跳测不了。"
            changed()
            return
        }
        pinging = true
        lastRttMs = null
        changed()
        session.ping()
    }

    /**
     * 连接这台设备。
     *
     * [pinOverride] 用于「断开后重新连接」：设备对象还是原来那条，
     * 但连接码已经换过一轮了，必须用用户这次填的那个。
     */
    fun connect(pinOverride: String? = null) {
        status = "连接中 ${device.host}:${device.port} …"
        changed()
        session.connect(device.host, device.port, pinOverride ?: device.pin)
    }

    /** 用户主动断开某台设备。 */
    fun disconnect() = session.close()
}

/**
 * 转录最多留多少条。
 *
 * 手机屏幕上看不到几百条，而 daemon 是长驻的 —— 无限涨只是白占内存。
 * daemon 侧也有一层同样的上限（`AcpClient.DEFAULT_BUFFER_LIMIT`），
 * 这里这层管的是**界面**这一份。
 */
private const val ACP_EVENT_LIMIT = 400

/**
 * 追加一条转录事件；**工具卡片就地更新，不追加成第二张**。
 *
 * agent 发的是 `tool_call`（开始）然后若干 `tool_call_update`（进度）。
 * 照单全收的话手机上会刷出一串几乎一样的卡片，而它们其实是**同一件事** ——
 * 真机实测就是这个表现。
 *
 * daemon 侧的转录缓冲有一份同样的规则（`AcpClient.appendOrReplace`）。
 * 两边都要有：daemon 那份管它自己的缓冲，这份管**手机屏幕上看到的**。
 *
 * 合并时保留三样，都是为了卡片不在界面上"跳一下"：
 * · 首条的 `atMs`（那是这张卡片**开始**的时间）
 * · 首条的 `kind`（卡片始终是"工具卡片"，不中途换身份）
 * · 首条的可读标题（更新报文常常不带 `title`，直接覆盖会把标题抹成空）
 */
/**
 * 把一条事件并进转录列表。
 *
 * `internal` 而不是 `private`：**给测试用**。这条规则在 daemon 侧还有一份
 *（`AcpClient.appendOrReplace`），两份漂移过一次 —— 有测试才谈得上"钉住"。
 */
internal fun mergeAcpEvent(list: List<AcpEvent>, event: AcpEvent): List<AcpEvent> {
    val id = event.toolCallId
    if (id != null) {
        val idx = list.indexOfLast { it.toolCallId == id }
        if (idx >= 0) {
            val old = list[idx]
            val merged = old.copy(
                text = event.text ?: old.text,
                status = event.status ?: old.status,
            )
            return list.toMutableList().also { it[idx] = merged }
        }
    }
    return (list + event).takeLast(ACP_EVENT_LIMIT)
}
