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
internal fun connectView(
    phase: ConnectPhase,
    sessionState: SessionState?,
    awaitingHint: String,
    awaitingUntilMs: Long,
    diagnosis: ConnectDiagnosis,
    target: String,
    nowMs: Long,
): ConnectView = when {
    // ── 还没开始（弹窗根本不显示 ✓）───────────────────────────────
    phase == ConnectPhase.IDLE -> ConnectView(
        kind = ConnectView.Kind.HIDDEN,
        title = "",
        detail = "",
        steps = emptyList(),
        secondsLeft = 0,
    )

    // ── ⑨ 连上了 ✓ ───────────────────────────────────────────────
    //
    // ⚠️ **必须排在"等同意"前面** ✗✓：批准之后服务端会发 `Paired` ✓、
    //   而 `awaitingApprovalHint` 是**收到 `Paired` 才清**的 ✓ ——
    //   中间那一瞬间两条都成立 ✓ ⇒ 排错了会把"连上了"说成"还在等你点同意" ✗。
    sessionState == SessionState.READY -> ConnectView(
        kind = ConnectView.Kind.READY,
        title = "连上了",
        detail = target,
        steps = emptyList(),
        secondsLeft = 0,
    )

    // ── ⑥ 送到电脑了，等有人点同意 ✓ ──────────────────────────────
    //
    // ⚠️ **这一条必须排在"正在连接"前面** ✗✓：这两个在底层是**同时成立**的 ✓
    //   （会话状态还是 `CONNECTING` ✓，代码注释里写着
    //    「Client客户端的 `READY` 是发了 Hello 且宽限期内没收到 `E_AUTH`」✓ ——
    //    而服务端对**正确的码是静默的** ✓ ⇒ 它在等人点同意的时候，底层可能早就 READY ✓）。
    //   ⇒ 判据要认**服务端那句话** ✓，而不是猜底层状态 ✓。
    phase == ConnectPhase.CONNECTING && awaitingHint.isNotEmpty() -> ConnectView(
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
internal fun ConsoleCtx.currentConnectView(): ConnectView {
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
        diagnosis = connectDiagnosis,
        target = connectTarget,
        nowMs = nowMillis(),
    )
}
