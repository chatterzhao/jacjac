package dev.aircontrol.app.page

import dev.aircontrol.app.client.AirClient
import dev.aircontrol.app.session.SessionState
import dev.aircontrol.app.session.nowMillis

/**
 * **弹窗此刻该显示哪一幕** ✓✓（2026-10-05 加 ✓，**用户点名** ✓✓）。
 *
 * ## 用户原话 ✓
 *
 * > 「我要的就是**点击连接后，连接弹窗会根据情况准确弹对应交互** ✓，
 * >   让用户知道**进度** ✓，如果错误知道**准确错误** ✓。
 * >   **不是乱踢说** ✓，用户根本不知道问题出哪里」✓
 *
 * ## 为什么要有这一份 ✗
 *
 * 原来那个弹窗**只认 [`ConnectPhase`] 三个值** ✗（`IDLE` / `CONNECTING` / `FAILED` ✓），
 * 而"到底怎么了"散在五六个字段里各画各的 ✓：
 * `connectError` ÷ `awaitingApprovalHint` ÷ `connectDiagnosis` ÷ `device.state` ÷ …
 * ⇒ 后果就是用户看到的那两条 ✗：
 * · 「连接超时（12 秒）」—— 而**服务端根本没跑** ✓；
 * · 「检查地址和端口…同一个网络里」—— 而**只是码过期了** ✓。
 *
 * ⇒ 这一份是**唯一的那份判据** ✓：界面**只负责画** ✓，一个字判据都不写 ✗
 *（本仓那条「同一个问题只能有一份判据；两份实现必然漂」✓）。
 * 它是**纯函数** ✓ ⇒ **九种情况能一张表钉死** ✓（见 `ConnectViewTest` ✓）。
 *
 * @param phase        这次连接尝试走到哪一步了 ✓（`IDLE` 时弹窗不显示 ✓）
 * @param sessionState 底层会话状态 ✓（`null` = 还没有这台设备 ✓）
 * @param awaitingHint 服务端推来的"在等你点同意"那句 ✓（空 = 没在等 ✓）
 * @param awaitingUntilMs 等到的截止时刻 ✓（毫秒 ✓；`0` = 没有倒计时 ✓）
 * @param diagnosis    失败时"是哪一环" ✓（见 [`diagnoseConnect`] ✓）
 * @param target       在连哪台 ✓（`ip:port` ✓）
 * @param nowMs        现在 ✓（传进来而不是在里面取 ✓ ⇒ **倒计时可测** ✓）
 */
/**
 * 这些失败**值得自动重试**：Server服务端没起、地址暂时不通、被限流。
 * 其余（码不对 / 证书变了 / 协议不匹配 / 端口上是别的东西…）重试一万次也不会变对，
 * 必须立刻把人引到真正要改的那一处。
 */
private val TRANSIENT_CONNECT_FAULTS = setOf(
    ConnectFault.SERVER_DOWN,
    ConnectFault.HOST_WRONG,
    ConnectFault.TOO_MANY_TRIES,
)

/** "没人点同意"的宽限（毫秒）：服务端到点会自己拒，这边再等这么一下。 */
internal const val APPROVAL_GRACE_MS: Long = 2_000L

/**
 * **这一轮"等同意"是不是已经没戏了** ✓✓（2026-10-26 ✓）。
 * ⚠️ 必须用**第一次**的截止时刻 —— 最新那条会被重试刷新（实测 55→47→31 一直重置 ✗）。
 */
internal fun approvalExpired(awaitingHint: String, firstUntilMs: Long, nowMs: Long): Boolean =
    awaitingHint.isNotEmpty() && firstUntilMs > 0 && nowMs > firstUntilMs + APPROVAL_GRACE_MS

internal fun connectView(
    phase: ConnectPhase,
    sessionState: SessionState?,
    awaitingHint: String,
    awaitingUntilMs: Long,
    /** 这一轮**第一次**的截止时刻（判"没戏了"用；旧调用方不传 ⇒ 不判）。 */
    awaitingFirstUntilMs: Long = 0L,
    /**
     * 服务端**断线了**吗 ✓✓（2026-10-05 加 ✓，**用户点名** ✓✓）。
     *
     * 用户原话 ✓：
     * > 「client 弹窗**不是检查到服务端停止了就直接关闭弹窗** ✗，
     * >   应该是**更新内容** ✓：**服务端断线了** ✓，
     * >   检查网络或者是不是关机，或者服务端应用停止服务了」✓
     *
     * ⚠️ 我第一版就是"直接关掉" ✗ —— 那是**最坏的一种** ✓：
     * 用户看到弹窗没了，会以为"没事了/连上了" ✓，
     * 而真相是**服务端不在了** ✓ —— 他会一直等下去 ✓。
     */
    serverDropped: Boolean = false,
    /**
     * **底层会话正在连吗** ✓✓（2026-10-05 加 ✓，**用户点名** ✓✓）。
     *
     * 用户原话 ✓：
     * > 「比如**服务端不启动** ✓，直接从 client 点**重新连接** ✓，
     * >   **根本检测不到** ✗，**只在那里转圈** ✓，**根本不知道怎么了**」✗
     *
     * 根因 ✓：`reconnectDevice()` **压根不设 `connectPhase`** ✗ ⇒ 它一直是 `IDLE`
     * ⇒ 弹窗不画 ✓ ⇒ **用户只看到那一行在转圈** ✓✓。
     *
     * ⇒ **弹窗该由"WS 的真实状态"驱动** ✓，不是由"用户点没点连接"那个界面标志驱动 ✗
     *（用户原话：「毕竟 WS 连接，**状态实时监听**嘛」✓）。
     */
    sessionActive: Boolean = false,
    diagnosis: ConnectDiagnosis,
    target: String,
    nowMs: Long,


): ConnectView = when {
    // ⚠️⚠️ **这个顺序是判据的一部分，别随手调** ✗✓（每条都写清了为什么 ✓，
    //   而且 `ConnectViewTest` 有两条专门钉顺序的用例 ✓—— 我调错过一次，当场被它们抓到 ✓）。

    // ── ⑨ 连上了 ✓【必须最前】──────────────────────────────────
    //
    // 为什么最前 ✗：批准那一瞬间，`Paired` 已经到了 ✓ ⇒ 该说"连上了" ✓；
    // 而 `awaitingApprovalHint` 是**收到 `Paired` 才清**的 ✓ ⇒ 那一瞬**两条都成立** ✓。
    // 排在后面就会把「连上了」说成「还在等你点同意」✗ —— 用户会去电脑上白点一下 ✓。
    sessionState == SessionState.READY -> ConnectView(
        kind = ConnectView.Kind.READY,
        title = "连上了",
        detail = target,
        steps = emptyList(),
        secondsLeft = 0,
    )

    // ── ⑥ 送到电脑了，等有人点同意 ✓【必须排在 IDLE 和 CONNECTING 前面】──
    //
    // ⚠️ 为什么排在 `IDLE` 前面 ✗✓（2026-10-05 用户真机点名 ✓）：
    //   用户原话：「client 显示**重连中** ✓，server 弹窗 ✓ 但是 **client 没有对应
    //   弹窗提醒要点电脑端的同意连接**」✗
    //   根因：`connectPhase` **只有用户手点「连接」**才会变 `CONNECTING` ✗ ——
    //   **自动重连那条路它一直是 `IDLE`** ✗。而弹窗外层闸门原来写的是
    //   `vif({ connectPhase != IDLE })` ✗ ⇒ **整个弹窗根本不画** ✓。
    //   ⚠️ 按设计 ✓：**一个连接码第一次连接才要同意** ✓（用户原话 ✓）——
    //   要不同意**跟谁发起的那次连接无关** ✓，只跟"这个码批过没有"有关 ✓
    //   ⇒ 判据认**服务端推来的那句话** ✓，不认界面自己的 `connectPhase` ✗。
    //
    // ⚠️ 为什么排在 `CONNECTING` 前面 ✗：这两个在底层**同时成立** ✓ ——
    //   服务端对**正确的码是静默的** ✓ ⇒ 客户端压根不知道自己在被审批 ✓，
    //   能说明真相的只有服务端推来的那句 hint ✓。
    // ⚠️⚠️ **服务端断线 ⇒ 换内容，不是关掉** ✗✓（2026-10-05 用户点名 ✓✓）
    //
    // 判据：**本来在等同意** ✓ ＋ **会话已经不在连/已连** ✓
    //（服务端进程没了、机器关机、断网 —— 客户端看到的是同一件事 ✓，
    //  所以这里**只能列可能**、不能断言是哪一种 ✓ ——
    //  用户原话就是"检查网络或者是不是关机或者服务端应用停止服务了" ✓）。
    awaitingHint.isNotEmpty() && serverDropped -> ConnectView(
        kind = ConnectView.Kind.SERVER_GONE,
        title = "Server服务端断线了",
        detail = "刚才那台电脑上的 Server服务端已经联系不上了 —— " +
            "连接已经断开，那一边的审批也就无从谈起了。",
        steps = listOf(
            "检查网络：手机和那台电脑还在同一个网络里吗？",
            "那台电脑关机 / 睡眠了吗？",
            "电脑上那个 Server服务端应用还在跑吗？（窗口还开着吗？）",
            "它要是没在跑，重新启动它，然后按「重新连接」。",
        ),
        secondsLeft = 0,
    )

    // 这一轮审批没戏了 ⇒ 收起（外层 vif 靠 `approvalOverlaySuppressed` 整块不画 ✓，
    // 只换内容会留一个空框 ✗ —— 实测拍到了）。
    approvalExpired(awaitingHint, awaitingFirstUntilMs, nowMs) -> ConnectView(
        kind = ConnectView.Kind.HIDDEN,
        title = "",
        detail = "",
        steps = emptyList(),
        secondsLeft = 0,
    )

    awaitingHint.isNotEmpty() -> ConnectView(
        kind = ConnectView.Kind.WAITING_APPROVAL,
        title = "请在电脑上点「同意连接」",
        detail = "码是对的、网络也通了 —— 就差那台电脑上有人点一下。" +
            "那个框标题是「有设备想接进来」，不理它到点就自动拒绝了。",
        steps = listOf(
            "去跑 Server服务端 的那台电脑上看一眼。",
            "只在终端里跑的话：终端上会有一行「设备「…」想连接」，按 y 回车。",
        ),
        // ⚠️ **倒计时现算** ✗✓（`nowMs` 是传进来的 ✓ ⇒ 这条判据可测 ✓）
        secondsLeft = if (awaitingUntilMs > 0) {
            ((awaitingUntilMs - nowMs) / 1000).coerceAtLeast(0)
        } else {
            0
        },
    )

    // ── ⑩ 还在自动重试，而手里只有"暂时性"的失败原因 ─────────────
    //
    // ⚠️⚠️ 真机截图抓到的自相矛盾（2026-10-23）：
    //   列表行写「重连中（第 7 次 · 已试 52 秒）」，弹窗却写「连接失败 / 连不上那台机器」
    //   并给一个「重试」按钮 —— 一个说在重试、一个说失败了，用户不知道该信哪个。
    //
    // 判据：**只有"暂时性"原因 + 会话确实还在重试**，才把失败原因降级成说明；
    // 永久错误（码不对 / 证书变了 / 协议不匹配…）仍然必须**立刻说原因**，
    // 不能被"正在重连"盖住。
    sessionActive && diagnosis.fault in TRANSIENT_CONNECT_FAULTS -> ConnectView(
        kind = ConnectView.Kind.CONNECTING,
        title = "正在重连",
        detail = "上一次没连上：${diagnosis.title}。还在自动重试…",
        steps = diagnosis.steps,
        secondsLeft = 0,
    )

    // ── ②③④⑤⑦⑧ 有明确的失败原因 ⇒ **先说原因**（压过下面的"正在连接"）──
    //
    // ⚠️⚠️ 真机截图拍到的矛盾 ✓：**列表那一行**写着
    // 「连接失败：服务端没在跑 ÷ 重试中（第 5 次）」✓ —— 而**弹窗**写着「正在连接」✗✓。
    // 一个说失败、一个说在连，用户当然不知道该信哪个 ✓。
    //
    // ⇒ 判据：**只要手里有明确原因**（诊断标题非空 ✓），就先说原因 ✓ ——
    //   哪怕会话还在后台重试 ✓（"在重试"这件事写进步骤里 ✓，不必占标题 ✓）。
    diagnosis.title.isNotEmpty() -> ConnectView(
        kind = ConnectView.Kind.FAILED,
        title = diagnosis.title,
        detail = diagnosis.meaning,
        steps = diagnosis.steps,
        secondsLeft = 0,
    )

    // ── ① 正在连接（★ 由【会话状态】驱动，不看 connectPhase）──────
    //
    // ⚠️⚠️ 这一支是**用户点名**的那个 bug 的修复 ✓✓：
    //   原来只有 `phase == CONNECTING` 才显示 ✓ —— 而**「重新连接」这条路压根不设它** ✗
    //   ⇒ 服务端没起的时候点重新连接，**弹窗不画** ✓、只有那一行转圈 ✓
    //   ⇒ 「**根本不知道怎么了**」✓✓。
    //   ⇒ 判据改成**看会话在不在连** ✓（`sessionActive` ✓，由 `mirror()` 从 device.state 算 ✓）。
    sessionActive -> ConnectView(
        kind = ConnectView.Kind.CONNECTING,
        title = "正在连接",
        detail = "正在和 $target 建立连接…",
        steps = emptyList(),
        secondsLeft = 0,
    )

    // ── 没在连（弹窗不显示 ✓）──────────────────────────────────
    phase == ConnectPhase.IDLE -> ConnectView(
        kind = ConnectView.Kind.HIDDEN,
        title = "",
        detail = "",
        steps = emptyList(),
        secondsLeft = 0,
    )

    // ── ① 正在连接（还没到"等人点同意"那一步）────────────────────
    phase == ConnectPhase.CONNECTING -> ConnectView(
        kind = ConnectView.Kind.CONNECTING,
        title = "正在连接",
        detail = "正在和 $target 建立连接…",
        steps = emptyList(),
        secondsLeft = 0,
    )

    // ── ②③④⑤⑦⑧ 失败：具体哪一环，全看诊断 ✓ ────────────────────
    //
    // ⚠️ **失败这一支【一律】走诊断** ✗✓ —— 界面**不许**再自己写
    //   「连接超时」「检查网络」那种话 ✓（那正是用户抱怨的"乱踢说" ✓）。
    else -> ConnectView(
        kind = ConnectView.Kind.FAILED,
        title = diagnosis.title.ifBlank { "连不上" },
        detail = diagnosis.meaning,
        steps = diagnosis.steps,
        secondsLeft = 0,
    )
}

/**
 * 弹窗那一幕的**全部文案** ✓ —— **一处算好，界面只负责画** ✓。
 *
 * ⚠️ 界面**不许**在这里之外再拼任何判据性的话 ✗（那样又会漂 ✓）。
 */
internal data class ConnectView(
    val kind: Kind,
    val title: String,
    val detail: String,
    val steps: List<String>,
    /** `> 0` 才显示倒计时 ✓（别的幕没有倒计时 ✓ —— 显示 0 秒只会让人以为要断了 ✓）。 */
    val secondsLeft: Long,
) {
    enum class Kind {
        /** 弹窗不显示 ✓。 */
        HIDDEN,

        /** 正在建连 ✓。 */
        CONNECTING,

        /** 送到电脑了，等有人点同意 ✓。 */
        WAITING_APPROVAL,

        /** 服务端**断线了** ✓（不是"没事了"✗ —— 要说清是哪一种处境 ✓）。 */
        SERVER_GONE,

        /** 连上了 ✓。 */
        READY,

        /** 失败 —— 哪一环看 `title` ✓。 */
        FAILED,
    }

    /** 转圈吗 ✓（"连上了"不转 ✓、"失败"不转 ✓）。 */
    val spinning: Boolean get() = kind == Kind.CONNECTING || kind == Kind.WAITING_APPROVAL
}

/**
 * **把当前这一堆状态收成"弹窗该显示什么"** ✓✓ —— 界面只调这一个 ✓。
 *
 * ⚠️ 界面**不许**自己再去读 `connectError` / `device.state` 拼话 ✗ ——
 * 那正是"两份实现必然漂" ✓（用户抱怨的「乱踢说」就是这么来的 ✓）。
 */
internal fun ConsoleCtx.currentConnectView(
    serverDropped: Boolean = false,
    sessionActive: Boolean = false,
): ConnectView {
    // 在连的是哪台：`connectTarget` 就是 `host:port` ✓，按它找那台设备 ✓
    val dev = AirClient.devices.firstOrNull {
        connectTarget.isNotBlank() && connectTarget == "${it.device.host}:${it.device.port}"
    } ?: AirClient.devices.firstOrNull()
    val awaiting = awaitingApprovalNow()
    return connectView(
        phase = connectPhase,
        sessionState = dev?.state,
        awaitingHint = awaiting?.first.orEmpty(),
        awaitingUntilMs = awaiting?.second ?: 0L,
        awaitingFirstUntilMs = connectApprovalFirstUntil,
        serverDropped = serverDropped,
        sessionActive = sessionActive,
        diagnosis = connectDiagnosis,
        target = connectTarget,
        nowMs = nowMillis(),
    )
}
