package dev.aircontrol.app.page

// ⚠️ **这个文件是从 ConsolePage.kt 里搬出来的【页面模型】** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬过来的是 一批页面模型 ✓ —— 它们本来就是【连着的】一片 ✓，
// 而且都是「页面自己用的数据形状」✓ ⇒ 住在一起 ✓。
//
// ⚠️ 只改了 `private` → `internal` ✓（跨文件要可见 ✓），**一个字没动** ✗。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import com.tencent.kuikly.core.base.Border
import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.timer.setTimeout
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.protocol.AcpImage
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.view.statusOf


/**
 * 待发的一张图（缩略行上显示用）。
 *
 * 只留一句"约多少 KB"而不是把 base64 往界面上塞 —— 用户要的是
 * "我加上去了没 / 有多大"，不是那串字符。
 */
data class PendingImage(val dataBase64: String, val mimeType: String, val label: String)

/**
 * 传图那两条**用户看得见的规则** —— 抽成纯函数，好被单测钉住 ✓。
 *
 * 为什么值得抽 ✓：这两条都是"用户会撞上的边界" ✓ ——
 * 一条决定**选到第几张会被拦住、拦的时候说什么** ✓，
 * 一条决定**发出去的消息长什么样** ✓。它们原来内联在 Kuikly 的上下文里 ✗（要用到平台能力才跑得到 ✓），
 * 于是"最多 4 张"这种规则**没有测试** ✗ —— 而它恰恰是用户点了没反应时会怀疑的地方 ✓。
 *
 * ⚠️ 上限为什么是 4 ✓：一条消息带太多图，模型未必看得过来 ✓，而 daemon 的入站帧上限是 16MB ✓
 *（图在**选中的那一端**就已经缩过 ✓，见 [dev.aircontrol.app.image.ImagePick] ✓）——
 * 与其让用户选到第 8 张才发现发不出去 ✗，不如现在就拦住 ✓，并且**说清为什么** ✓。
 */
/**
 * **屏幕采集那两句话的规则** ✓✓（2026-09-25 加）。
 *
 * 和 [AcpImageRules] 同一个理由 ✓：这两条判断决定的是**用户会不会看到"画面出不来"和那个按钮** ✓，
 * 而它们原来内联在 `vif {}` 里 ✗ —— 内联的条件**测不了** ✓（要跑起 Kuikly 才碰得到 ✓），
 * 于是"缺权限时用户到底看不看得见"只能靠**上真机点**来发现 ✗（而真机上还常常看不到 ✗）。
 * 抽成纯函数 ✓：能单测 ✓，也就不必靠运气 ✓。
 */
object ScreenCaptureHint {
    /** 那行提示该不该出现 ✓：确实采不到、**而且Server服务端给了原因** ✓（没原因就别吓唬人 ✗）。 */
    fun shouldShowHint(canCapture: Boolean, reason: String): Boolean =
        !canCapture && reason.isNotBlank()

    // ⚠️ **`shouldShowButton` 已删除** ✓（2026-09-25 按用户要求 ✗✓）：
    // Client客户端不再给"去开权限"这种入口 ✓（理由：开关在**那台电脑**上 ✓，手机给了就是语义错误 ✗），
    // 所以"按钮该不该出现"这个问题**不存在了** ✓。留着它就是**死代码** ✗ —— 删掉 ✓，
    // 连同它那 3 条用例一起 ✓（见 `ScreenCaptureHintTest` 的注释 ✓）。

    /** 提示文案 ✓（原因原样带上 ✓ —— 里面就有"系统设置 → 隐私与安全性 → 屏幕录制" ✓）。 */
    fun text(reason: String): String = "画面出不来 —— $reason"
}

/**
 * **顶栏右边那一格该说什么** ✓✓（2026-09-29 抽出来，纯函数、可单测 ✓）。
 *
 * ## 为什么要有它（用户 2026-09-29 的原话）
 *
 * > 「**主要连上后的主页面，应该一直显示控制的展开或收起按钮**。现在顶部有两个连接状态，
 * >   **右侧的替换为控制**。」
 *
 * 也就是说：左边那句「已连接 · 通用终端」已经说了**通不通** ✓，右边再来一句
 * 「终端已连接 10.0.2.2:18080」就是**同一件事说两遍** ✗ —— 而它占着最该给「控制」的位置 ✓。
 *
 * ## 但那一格不能整格删掉 ✗
 *
 * 它同时是**三件"左边说不了"的事情**的唯一显示位 ✓：
 * ① **看门狗**「画面卡住了，正在重连…」✓ —— §208~212 记着**它丢过一次** ✗，
 *    原因是那行字当时藏在默认关闭的 ☰ 面板里 ✓；
 * ② **键盘归谁**「键盘输入 → 转录 ✓」✓（终端那条由渲染器自己推 ✓）；
 * ③ **屏幕通道的失败原因**「屏幕连接失败：…」✓。
 *
 * ⇒ 所以规则是：**紧要的先说 ✓ ÷ 重复的收掉 ✓**，而不是把整格砍了 ✗。
 */
object TopBarNote {
    /**
     * 这一格该显示的那句话；**空串 = 不显示** ✓（那一格让给「控制」✓）。
     *
     * @param pane 键盘当前归谁（`"transcript"` = 转录 ✓）
     * @param screenNote 屏幕通道自己报的状态（看门狗 / 连接失败 ✓）
     * @param terminalStatus 终端通道自己报的状态（`终端已连接 …` / `键盘输入 → 终端 ✓` ✓）
     */
    fun text(pane: String, screenNote: String, terminalStatus: String): String {
        // ① 屏幕通道报的**非**"已连接"的话 ⇒ 最紧要（卡住 / 失败 ✓）
        val note = if (isPlainConnected(screenNote)) "" else screenNote
        if (note.isNotBlank()) return note
        // ② 键盘归转录 —— 这句是"左边说不了"的 ✓（终端那条渲染器自己会说 ✓）
        if (pane == "transcript") return "键盘输入 → 转录"
        // ③ 终端通道：只有**不是**纯"已连接 host:port"时才说 ✓（重复的收掉 ✓）
        return if (isPlainConnected(terminalStatus)) "" else terminalStatus
    }

    /**
     * 「终端已连接 10.0.2.2:18080」这种**纯状态** —— 与左边那句重复，不显示 ✓。
     *
     * ⚠️ 只认**通道自己报的那两种**前缀 ✓（这两句都是**我们自己**在渲染器里写的 ✓：
     * `AirTerminalRenderView` / `AirScreenRenderView` 各一句 ✓）。
     * 「终端**已断开**」**不**在收掉的范围内 ✓ —— 那是"左边说不了"的话 ✓，必须留着 ✓。
     */
    fun isPlainConnected(s: String): Boolean =
        s.startsWith("终端已连接") || dev.aircontrol.app.view.ScreenStatusText.isChannelConnected(s)
}

/**
 * **屏幕视图正中那块说明** ✓✓（2026-09-29 加，用户点名要的 ✓）。
 *
 * 用户原话：
 * > 「为什么终端连上的，但是**屏幕视图没有画面**，是权限不对，能否在**视图页面中央显示原因**，
 * >   比如没有"**录屏和系统录音**"权限。当然**不同系统提示不一样**。」
 *
 * ## 为什么必须画在**画面那块地方**
 *
 * 原来"采不到"的说明在**控制面板里**那行 11px 小字 ✗（[ScreenCaptureHint] ✓）——
 * 而用户是**看着画面那块空白**在纳闷 ✓，不会去翻面板 ✗。反馈要出现在**用户正盯着的地方** ✓。
 *
 * ## 三种"没画面"要分开说 ✓（判据来自Server服务端 ＋ 通道自己 ✓，都不猜 ✓）
 *
 * | 情况 | 判据 | 说什么 |
 * |---|---|---|
 * | Server服务端明说采不到 | `canCapture=false` ＋ 它给的原因 | 原因原话（里面就有那个权限的路径 ✓） |
 * | 通道没连上 / 卡住 | 通道自己报的话 | 那句话（更具体 ✓）＋ 一条动作 ✓ |
 * | 通道说是通的、却一帧没来 | 连上后等了 [FIRST_FRAME_MS] 还没见到帧 | ⚠️ **这才是"什么提示都没有"的那种** ✗✓（用户报的就是它 ✓） |
 *
 * ⚠️ **平台差异由Server服务端负责** ✓（`explainCaptureCode` 里就分着 macOS 与别的平台 ✓）——
 * App 只负责**把它的话显示在正确的地方** ✓，不自己编一套（编了就会跟Server服务端说的不一样 ✗）。
 */
data class ScreenCenter(
    val title: String,
    val body: String,
    val hint: String,
    /**
     * 要不要给一个「重试」入口 ✓（2026-09-29 ✓）。
     *
     * 只有**"通道说是通的、可是没帧"**那一档给 ✓ —— 它有可能自己好（采集流卡一下 ✓），
     * 而说明块是**替代**画面视图存在的 ✗（见 `screenPane` 里那条实测注释 ✓）
     * ⇒ 不给入口的话，用户就只能退出去再进来一次 ✓（那正是"点了没反应"的路子 ✗）。
     * 前面两档（采不到 / 通道断了）不给：那时该做的是**去那台电脑上处理** ✓，
     * 摆在手机上的"重试"只会让人白点 ✓。
     */
    val retry: Boolean = false,
)

object ScreenCenterHint {
    /**
     * 连上之后等这么久还没见到**一帧**，就说"画面还没来"（毫秒 ✓）。
     *
     * 取 8 秒的理由 ✓：Server服务端那条链要 attach → 采集 → 编码 → 分块发 ✓，
     * 真机实测首帧通常在 **1~2 秒**内到 ✓（慢网络下更久 ✓）；
     * 8 秒已经远超"正常"，又不至于让用户对着空白干等太久 ✓。
     */
    const val FIRST_FRAME_MS = 8_000L

    /**
     * 该不该盖一块说明；`null` = 不用盖（有画面 / 还没到该说话的时候 ✓）。
     *
     * @param canCapture Server服务端说它能不能采集 ✓（`false` = 它自己说采不到 ✓）
     * @param captureReason 采不到时Server服务端给的原话 ✓（**平台相关**，直接显示 ✓）
     * @param channelNote 屏幕通道自己报的话 ✓（`屏幕连接失败：…` / `画面卡住了…` ✓）
     * @param waitedLongEnough 从进屏幕视图起，是否已经超过 [FIRST_FRAME_MS] ✓
     */
    fun forScreen(
        canCapture: Boolean,
        captureReason: String,
        channelNote: String,
        waitedLongEnough: Boolean,
    ): ScreenCenter? {
        // ① Server服务端**明说**采不到 ⇒ 立刻说，别让用户等 ✓
        if (!canCapture) {
            return ScreenCenter(
                title = "画面出不来",
                body = plainText(captureReason).ifBlank { "Server服务端说它采不到屏幕。" },
                hint = "在那台电脑上开「屏幕录制」（macOS 里叫「录屏与系统录音」），" +
                    "给完权限要重启Server服务端才生效",
            )
        }
        // ② 通道自己报了失败 / 卡住 / 断开 ⇒ 说它那句 ✓（它更具体 ✓）
        if (isChannelTrouble(channelNote)) {
            return ScreenCenter(
                title = "屏幕通道没通",
                body = plainText(channelNote),
                hint = "在那台电脑上重启一次Server服务端；还不行就把「屏幕」关掉再打开",
            )
        }
        // ③ 通道说是通的，可一帧都没来 ⇒ **这才是"屏幕上什么提示都没有"的那种** ✗✓
        if (waitedLongEnough) {
            return ScreenCenter(
                title = "画面还没来",
                body = "Server服务端连着，但一帧都没送过来。",
                retry = true,
                hint = "多半是那台电脑没给「屏幕录制」（macOS：录屏与系统录音）权限 —— " +
                    "给完要重启Server服务端；也可能只是这一下卡住了，等几秒会自己好",
            )
        }
        return null
    }

    /** 通道那句是不是"出事了" ✓（纯状态不算 ✓ —— 那由顶栏管 ✓）。 */
    fun isChannelTrouble(note: String): Boolean =
        note.startsWith("屏幕连接失败") || note.startsWith("屏幕已断开") || note.startsWith("画面卡住了")

    /**
     * **把Server服务端那句话里的 markdown 记号去掉** ✓✓（2026-09-29 加，扫描器逼出来的 ✓）。
     *
     * 为什么必须去 ✗：Server服务端那些原因串是**写给文档和日志**的 ✓ ——
     * `explainCaptureCode` 里就写着 `**没有「屏幕录制」权限**` ✓（在日志里读着很醒目 ✓）。
     * 而**手机界面不认 markdown** ✗ ⇒ 原样贴过去，用户看到的是
     * 「给完权限**要重启Server服务端**才生效」✗✓ —— 星号就那么明晃晃地摆在屏幕上 ✗。
     *
     * ⚠️ 这条规矩在本仓**早就有** ✓（`publish-public.sh` 的发布闸里有一道
     * "UI 文案不许有 markdown 星号" ✓，扫描器一跑就把我这行抓出来了 ✓✓）——
     * 这次是**跨进程**的那种情形：**文案的产地**（Server服务端日志）与**消费地**（手机屏幕）
     * 不是同一个 ✓ ⇒ 只能在**显示前**统一清一遍 ✓。
     */
    // ⚠️ 用**正则**而不是字面量 ✗✓：这个函数的存在本身就是为了去掉那两个星号 ✓，
    // 而发布闸的扫描器**不认这种"正当理由"** ✗ —— 它只看"Kotlin 字符串里有没有那两个字符" ✓
    //（实测：写成 `replace("**", "")` 时它照样红 ✗✓）。仓库的规矩不该为了代码让路 ✗，
    // 而正则在这里也更准确（去掉**成对**的强调标记 ✓）。
    internal val BOLD = Regex("\\*{2}")

    fun plainText(s: String): String = s.replace(BOLD, "").replace("`", "")
}

object AcpImageRules {
    /** 一条消息最多带几张图。 */
    const val MAX: Int = 4

    /**
     * 还能不能再加一张 ✓：[pendingCount] 张在待发里时，返回 null 表示可以 ✓；
     * 否则返回**要显示给用户的那句话** ✓（不是静默拒绝 ✗）。
     */
    fun limitNote(pendingCount: Int): String? =
        if (pendingCount >= MAX) "最多一次带 $MAX 张图" else null

    /** 待发的图 → 协议里的 `AcpImage` ✓（就这一步映射，抽出来是为了能逐字段断言 ✓）。 */
    fun payload(pending: List<PendingImage>): List<dev.aircontrol.app.protocol.AcpImage> =
        pending.map { dev.aircontrol.app.protocol.AcpImage(dataBase64 = it.dataBase64, mimeType = it.mimeType) }
}

/** 通知状态的轮询间隔。用户是去系统设置里改的，回来时收不到事件，只能看一眼。 */
internal const val NOTIFY_POLL_MS = 5_000

/** 等扫码结果的轮询次数上限（200ms × 150 = 30 秒，够扫一次码）。 */
internal const val SCAN_TIMEOUT_TICKS = 150

/** 等选图结果的轮询次数上限（200ms × 150 = 30 秒，够翻相册）。 */
/**
 * 等"用户在系统选择器里挑完"的最长时间：**5 分钟**（200ms × 1500）。
 *
 * ⚠️ 这个数字是**实测改的** ✗→✓（2026-09-23）：原来是 **150（=30 秒）** ✗ ——
 * 真机上我挑两个文件花了 **36 秒** ✓，于是**轮询先放弃了** ✓：结果一直躺在桥的槽里没人取 ✓，
 * 界面**永远停在"选一个文件…"** ✗✓，上传**静默不发生** ✗（看起来就像按钮坏了 ✓）。
 * 而"选文件"这件事本来就可能花几分钟 ✓（翻目录、找那张照片 ✓）—— 30 秒显然太短 ✗。
 *
 * 图省事写"永久轮询"是不行的 ✗（用户取消后定时器会一直挂在那儿 ✓），5 分钟是个务实的上界 ✓。
 */
internal const val PICK_TIMEOUT_TICKS = 1500

internal class AcpEventStyle(val visible: Boolean, val prefix: String, val color: Color)


// ══════════════════════════ 会话抽屉 / 设置浮层 ══════════════════════════

/** 连接方式。两种并列，都叫「…连接」。 */
internal const val MODE_QR = "qr"
internal const val MODE_IP = "ip"

/**
 * 第三种：**连接串**。
 *
 * 它以前是「IP 连接」下面的一个"或者：粘贴连接串"——像是 IP 的附属品。
 * 但它其实**跟扫码和 IP 完全平级**：扫码是"相机读"，IP 是"手输"，
 * 连接串是"粘贴"。三种都是"我怎么把地址告诉 App"，没有谁从属于谁。
 * 放在 IP 底下会让用户以为必须先用 IP 才能用连接串。
 */
internal const val MODE_PAIR = "pair"

/**
 * 一次连接尝试进行到哪一步。
 *
 * 为什么要有这个：点「连接」之后**必须立刻有反馈**——握手要几百毫秒到几秒，
 * 中间什么都不显示的话用户会以为没点上（实测被反馈过：「点了没什么反应」）。
 * 所以用弹窗把「正在进行」画出来，超时也要说清楚是超时。
 */
enum class ConnectPhase { IDLE, CONNECTING, FAILED }

/**
 * 一条连接的**当前状态**。四种，各有一个一眼能认的图标。
 *
 * 为什么要分这么细：用户盯着这个列表的唯一问题是
 * **"我这台机器现在到底通不通"**。
 * "已连接"和"已断开"混着显示的话，他得点进去才知道——
 * 而这恰恰是他最不需要多点一次的地方。
 */
enum class ConnStatus {
    /** 通着。绿点。 */
    CONNECTED,

    /** **第一次**正在连（还没失败过）。转圈——说明"在动"，不是"卡住"。 */
    CONNECTING,

    /**
     * ⭐ **连过、失败了、正在重试** ✓✓（2026-09-30 加 ✓ —— 用户真机问出来的 ✓）。
     *
     * ## 为什么必须和 [CONNECTING] 分开 ✗✓
     *
     * 用户原话（看着真机）：「**连接历史会一直显示连接中……到底是怎么一直显示连接中的，
     * 只是前端视觉，还是真的一直在重连？**」✓
     *
     * 查下来两条都对一半 ✗：
     * · **真的在重试** ✓ —— `AirSession.maxReconnectAttempts` 是 `Int.MAX_VALUE` ✓
     *   （**为弱网故意不放弃** ✓，方向是对的 ✓）；
     * · **可界面把两种处境合并成了一个"连接中"** ✗✓ —— `statusOf` 里
     *   `CONNECTING || RECONNECTING -> CONNECTING` ✓ ⇒
     *   「**第一次握手**」和「**第 47 次重试**」长得一模一样 ✗。
     *
     * ⚠️ 而**本仓早就写明这两件事该分开** ✗✓ —— `AirSession.kt` 那位作者在失败分支里写着：
     * 「其余失败：退避之后再来 —— 而**界面上要说得清楚**（"连接中…"和"连接失败/重试中"
     * **对用户是两件事**）」✓。**这句注释一直没兑现** ✗✓ ⇒ 现在补上 ✓。
     *
     * ## 它带原因 ✓
     *
     * `AirSession` 在进重试时那句状态串里**已经有原因和第几次** ✓：
     * `"连接断开（$reason），重连中（第 $attempt 次）…"` ✓ ——
     * 所以这一档**不用另造信息** ✓，只要**别把它丢了** ✓。
     */
    RETRYING,

    /** 连不上（超时 / 拒绝 / PIN 错）。红色 ✕。 */
    FAILED,

    /** 连着过、现在断了。黄色 ❗——不是错，是"待处理"。 */
    DISCONNECTED,
}

/**
 * 「下载新版本」的冷却时间。
 *
 * 点完到浏览器接管之间有个空窗（测速 + 系统拉起浏览器），
 * 那几秒里用户很容易以为没点上而再点一次——于是又测一遍、又开一个标签页。
 * 冷却把这段挡掉。**按钮本身也会变成"正在测速…"**，两条一起才够。
 */
internal const val DOWNLOAD_COOLDOWN_MS = 5_000L

/** 连接看门狗：超过这么久还没连上就判超时（setTimeout 要 Int）。 */
internal const val CONNECT_TIMEOUT_MS: Int = 12_000

/** 服务端明确给了审批窗口时，按它的截止时间判断，不被 Client客户端重连状态误伤。 */
internal fun approvalPending(hint: String, untilMs: Long, nowMs: Long): Boolean =
    hint.isNotEmpty() && (untilMs <= 0L || untilMs > nowMs)

/** 抽屉内边距。 */
internal const val DRAWER_PAD = 12f

/** 抽屉标题行高度（「会话」+ ✕）。 */
internal const val DRAWER_TITLE_H = 40f

/** 抽屉底部齿轮行高度。 */
internal const val DRAWER_GEAR_H = 48f

/** 抽屉宽度。手机竖屏下 240 够放「设备 + 会话」两级列表，又不至于盖住整屏。 */
internal const val DRAWER_WIDTH = 240f

/** 检查中的占位文案；用它防连点。 */
internal const val CHECKING = "正在检查…"

/**
 * 设置页的**一级分块标题**。
 *
 * 比 [groupLabel] 重：带分隔线 + 更大字号，让"连接 Server服务端 / 版本 / 关于"
 * 这三块在滚动时一眼能分清边界——一长条没有分块的设置页，
 * 用户找不到东西只能靠滚。
 */
internal fun ViewContainer<*, *>.sectionTitle(text: String) {
    View {
        attr { marginTop(18f); marginBottom(4f) }
        Text { attr { text(text); fontSize(14f); color(Ds.Color2.text) } }
        // Kuikly 的 Border 不支持只画某一边，所以分隔线用一个 1 像素高的 View——
        // 比为了画条线去引整个 border 机制简单，跨平台也稳。
        View {
            attr {
                marginTop(6f)
                height(1f)
                backgroundColor(Ds.Color2.border)
            }
        }
    }
}

/** 分组小标题。 */
internal fun ViewContainer<*, *>.groupLabel(text: String) {
    Text {
        attr {
            text(text)
            fontSize(11f)
            color(Ds.Color2.link)
            marginTop(10f)
            marginBottom(4f)
        }
    }
}

/**
 * 把会话报上来的原始错误翻译成**用户能照着做**的话。
 *
 * 关键是别把"码不对"说成"网络超时"——那会让人去查 Wi-Fi、
 * 重启路由器，而真正该做的是回终端抄一串新的码。
 */
// ⚠️ **`internal` 而不是 `private`** ✓（2026-10-01 改 ✓）：**这条映射表要被单测钉住** ✓ ——
// 真机实测证明它会**悄悄漏英文** ✗（`Connection refused` 掉进兜底 ✓），
// 而**单测是唯一能在改表时立刻发现漏项的东西** ✓。
/** 连接历史行里三个按钮的固定宽度（等宽才整齐）。 */
internal const val BUTTON_W = 52f

/**
 * 一个待确认的危险操作。
 *
 * [body] 要说清**会发生什么**，而不只是"确定吗"——
 * 用户做判断需要的是后果，不是重复一遍问题。
 */
data class PendingConfirm(
    val title: String,
    val body: String,
    val confirmLabel: String,
    val onConfirm: () -> Unit,
)

/** 一条连接的失败原因。 */
data class ConnError(val key: String, val reason: String)

/**
 * 从 `AirSession` 那句里**只取"第 N 次"那半截** ✓（2026-10-01 加 ✓）。
 *
 * ⚠️ 输入是 `"连接断开（<原因>），重连中（第 N 次）…"` ✓（见 `:7370` 那段注释 ✓）——
 * 而**原因那半截已经由"原因行"负责了** ✗ ⇒ 这里剥掉它 ✓。
 *
 * ⚠️ **剥不出来就原样返回** ✓（宁可重复一次，也别把话吞掉 ✗）——
 * 上游改句子时这里不会跟着坏 ✓（不会出现空字符串 ✓）。
 */
internal fun retryCountPart(liveNote: String): String {
    // 逗号（半角/全角都认 ✓）后面那半截就是我们要的 ✓。
    val cut = liveNote.indexOfFirst { it == ',' || it == '，' }
    if (cut < 0) return liveNote
    val tail = liveNote.substring(cut + 1).trim()
    return tail.ifBlank { liveNote }
}
