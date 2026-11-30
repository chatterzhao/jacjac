package dev.aircontrol.app.page

import dev.aircontrol.app.session.SessionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [`connectView`] 的判据 ✓✓（2026-10-05 加 ✓，**用户点名** ✓✓）。
 *
 * ## 用户原话 ✓
 *
 * > 「我要的就是**点击连接后，连接弹窗会根据情况准确弹对应交互** ✓，
 * >   让用户知道**进度** ✓，如果错误知道**准确错误** ✓。
 * >   **不是乱踢说** ✓，用户根本不知道问题出哪里」✓
 *
 * ⇒ **这一组测试就是那句话本身** ✓：**九种情况，弹窗说的必须就是那一种** ✓。
 */
class ConnectViewTest {

    private val ok = ConnectDiagnosis(ConnectFault.UNKNOWN, "", "", emptyList())

    private fun view(
        phase: ConnectPhase = ConnectPhase.CONNECTING,
        state: SessionState? = SessionState.CONNECTING,
        awaiting: String = "",
        until: Long = 0,
        diag: ConnectDiagnosis = ok,
        target: String = "192.168.1.9:8080",
        now: Long = 1_000_000,
        active: Boolean = false,
    ) = connectView(
        // ⚠️ **一律具名** ✗✓（2026-10-05 改 ✓）—— 位置参数在加参数时会**静默错位** ✓，
        //   我加 `serverDropped` 那次就整片红了 ✓（编译器抓到的 ✓，但白跑一轮 ✓）。
        phase = phase,
        sessionState = state,
        awaitingHint = awaiting,
        awaitingUntilMs = until,
        sessionActive = active,
        diagnosis = diag,
        target = target,
        nowMs = now,
    )

    // ══════════════════════════════════════════════════════════
    // ⭐⭐ 主判据：用户点名的那些情况，一个都不能混
    // ══════════════════════════════════════════════════════════

    /**
     * ⭐⭐ **九种情况的标题必须两两不同** ✓✓。
     *
     * ⚠️ 判据落在**标题**上（用户真正看见的那一句 ✓），不是枚举 ✗ ——
     * 枚举相同但话说得不一样，用户在意的正是后者 ✓。
     */
    @Test
    fun `九种情况的标题必须两两不同`() {
        val cases = linkedMapOf(
            // ① 正在连接
            "正在连接" to view(),
            // ⑥ 等电脑上点同意
            "等同意" to view(awaiting = "请在 Server服务端电脑上点一下「同意连接」", until = 1_030_000),
            // ⑨ 连上了
            "连上了" to view(state = SessionState.READY),
            // ② 服务端没启动
            "服务端没跑" to view(phase = ConnectPhase.FAILED, diag = diagnoseConnect("Connection refused", "h", "1", knownGood = true)),
            // ③ IP 不对
            "ip 不对" to view(phase = ConnectPhase.FAILED, diag = diagnoseConnect("UnknownHostException", "h", "1")),
            // ④ 端口不对
            "端口不对" to view(phase = ConnectPhase.FAILED, diag = diagnoseConnect("Connection refused", "h", "1", knownGood = false)),
            // ⑤ 连接码不对
            "码不对" to view(phase = ConnectPhase.FAILED, diag = diagnoseConnect("E_AUTH:连接码不对或已失效", "h", "1")),
            // ⑦ 等同意超时
            "没点同意" to view(phase = ConnectPhase.FAILED, diag = diagnoseConnect("E_NOT_TRUSTED:没人确认（超时）", "h", "1")),
            // ⑧ 证书变了
            "证书变了" to view(phase = ConnectPhase.FAILED, diag = diagnoseConnect("E_CERT_CHANGED:x", "h", "1")),
        )
        val titles = cases.mapValues { it.value.title }
        assertEquals(
            titles.size, titles.values.toSet().size,
            "有两条说的一模一样 —— 那用户就读不出区别 ✗：$titles",
        )
        // 而且每一条都得有话说 ✓（空标题 = 用户对着一片空白 ✓）
        cases.forEach { (name, v) ->
            assertTrue(v.title.isNotBlank(), "「$name」标题是空的 ✗")
            assertTrue(v.detail.isNotBlank(), "「$name」没有解释 ✗")
        }
    }

    /** ① **正在连接**：要说清在连哪台 ✓（用户要的"知道进度"✓）。 */
    @Test
    fun `正在连接要说清在连哪台`() {
        val v = view(target = "192.168.1.9:18793")
        assertEquals(ConnectView.Kind.CONNECTING, v.kind)
        assertEquals("正在连接", v.title)
        assertTrue(v.detail.contains("192.168.1.9:18793"), "要说清在连哪台 —— 实得：${v.detail}")
        assertTrue(v.spinning, "还在连 ⇒ 该转圈 ✓")
    }

    /** ⑥ **等同意**：这是**用户在等**，不是在连 ✓ —— 要说清去哪儿点 ✓ + 有倒计时 ✓。 */
    @Test
    fun `等同意要说清去哪儿点 而且有倒计时`() {
        val v = view(awaiting = "请在 Server服务端电脑上点一下「同意连接」", until = 1_060_000, now = 1_000_000)
        assertEquals(ConnectView.Kind.WAITING_APPROVAL, v.kind)
        assertTrue(v.title.contains("同意连接"), "标题要说那个按钮 —— 实得：${v.title}")
        assertEquals(60, v.secondsLeft, "倒计时该是 60 秒（60 秒后截止 ✓）")
        assertTrue(v.spinning, "在等人点 ⇒ 该转圈 ✓（不然用户以为卡死了 ✓）")
    }

    @Test
    fun `倒计时过了截止就是 0 不会变负数`() {
        val v = view(awaiting = "x", until = 1_000_000, now = 2_000_000)
        assertEquals(0, v.secondsLeft, "过点了该是 0 —— 实得：${v.secondsLeft}")
    }

    /** ⑨ **连上了**：要说出来 ✓（然后弹窗才关 ✓）。 */
    @Test
    fun `连上了要说连上了`() {
        val v = view(state = SessionState.READY)
        assertEquals(ConnectView.Kind.READY, v.kind)
        assertEquals("连上了", v.title)
        assertFalse(v.spinning, "连上了不该还转圈 ✗")
    }

    /** 失败那一支**一律走诊断** ✓ —— 界面不许自己编"超时""检查网络" ✓。 */
    @Test
    fun `失败一律走诊断 界面不许多说一句`() {
        val d = diagnoseConnect("E_AUTH:连接码不对或已失效", "h", "1")
        val v = view(phase = ConnectPhase.FAILED, diag = d)
        assertEquals(ConnectView.Kind.FAILED, v.kind)
        assertEquals(d.title, v.title, "标题必须原样来自诊断 ✓")
        assertEquals(d.meaning, v.detail, "解释必须原样来自诊断 ✓")
        assertEquals(d.steps, v.steps, "步骤必须原样来自诊断 ✓")
        assertFalse(v.spinning, "失败了不该还转圈 ✗（用户会以为还在试 ✓）")
    }

    // ══════════════════════════════════════════════════════════
    // ⚠️ 两个【顺序】陷阱 —— 两条都真出过，别再翻回去
    // ══════════════════════════════════════════════════════════

    /**
     * ⚠️⚠️ **批准的那一瞬间：`READY` 和"在等同意"会同时成立** ✗✓。
     *
     * `awaitingApprovalHint` 是**收到 `Paired` 才清**的 ✓ ⇒ 中间那一瞬两条都真 ✓。
     * 排错了会把「**连上了**」说成「**还在等你点同意**」✗ —— 用户会去电脑上白点一下 ✓。
     */
    @Test
    fun `刚批准的那一瞬要说连上了 不许还说在等同意`() {
        val v = view(state = SessionState.READY, awaiting = "请在 Server服务端电脑上点一下「同意连接」")
        assertEquals(ConnectView.Kind.READY, v.kind, "连上了优先 ✓")
        assertEquals("连上了", v.title)
    }

    /**
     * ⚠️⚠️ **"在等同意"要压过"正在连接"** ✗✓。
     *
     * 底层状态在等人点同意时**还是 `CONNECTING`** ✓（服务端对**正确的码是静默的** ✓，
     * 客户端压根不知道自己在被审批 ✓）—— 能说明真相的**只有服务端推来的那句话** ✓。
     * 排错了就退化成「正在连接」✗ —— 而这正是用户抱怨的那一幕 ✓：
     * 他盯着"连接中"转圈，不知道要**去电脑上点一下** ✓。
     */
    @Test
    fun `在等同意要压过正在连接`() {
        val v = view(state = SessionState.CONNECTING, awaiting = "请在 Server服务端电脑上点一下「同意连接」")
        assertEquals(ConnectView.Kind.WAITING_APPROVAL, v.kind, "有那句话就以它为准 ✓")
    }

    /**
     * ⭐⭐ **服务端断线了 ⇒ 换内容，不是关掉** ✓✓（2026-10-05 加 ✓，**用户点名** ✓✓）。
     *
     * 用户原话 ✓：
     * > 「client 弹窗**不是检查到服务端停止了就直接关闭弹窗** ✗，
     * >   应该是**更新内容** ✓：**服务端断线了** ✓，
     * >   检查网络或者是不是关机，或者服务端应用停止服务了」✓
     *
     * ⚠️ **"直接关掉"是最坏的一种** ✗✓：用户看到弹窗没了会以为"没事了/连上了" ✓，
     * 而真相是**服务端不在了** ✓ ⇒ 他会一直等下去 ✓。
     */
    @Test
    fun `服务端断线要换内容 不许直接关掉`() {
        val v = connectView(
            phase = ConnectPhase.CONNECTING,
            sessionState = SessionState.RECONNECTING,     // ← 服务端没了之后客户端就是这个
            awaitingHint = "请在 Server服务端电脑上点一下「同意连接」",
            awaitingUntilMs = 1_030_000,
            serverDropped = true,
            diagnosis = ok,
            target = "100.118.136.81:8080",
            nowMs = 1_000_000,
        )
        assertEquals(
            ConnectView.Kind.SERVER_GONE, v.kind,
            "★ 该换内容 ✗ 而不是 HIDDEN —— 实得：${v.kind}",
        )
        assertTrue(v.title.contains("断线"), "标题要说断线 —— 实得：${v.title}")
        // 用户点名要查的三件事，一条都不能少
        val all = (listOf(v.detail) + v.steps).joinToString(" ")
        assertTrue(all.contains("网络"), "要提网络 —— 实得：$all")
        assertTrue(all.contains("关机") || all.contains("睡眠"), "要提关机 —— 实得：$all")
        assertTrue(all.contains("应用") || all.contains("服务端"), "要提服务端应用停没停 —— 实得：$all")
    }

    /** `IDLE` = 没有连接在进行 ⇒ 弹窗**不显示** ✓（不是显示一句空话 ✓）。 */
    @Test
    fun `没在连的时候弹窗不显示`() {
        val v = view(phase = ConnectPhase.IDLE, state = SessionState.CLOSED)
        assertEquals(ConnectView.Kind.HIDDEN, v.kind)
        assertEquals("", v.title)
        assertFalse(v.spinning)
    }

    /**
     * ⭐⭐ **自动重连时也必须弹「去电脑点同意」** ✓✓（2026-10-05 加 ✓，**用户真机点名** ✓✓）。
     *
     * ## 用户原话 ✓
     *
     * > 「client 显示**重连中** ✓，server 弹窗 ✓ 但是 **client 没有对应弹窗提醒要点
     * >   电脑端的同意连接**」✗
     *
     * ## 为什么这条非有不可 ✗✓
     *
     * `connectPhase` **只有用户手点「连接」**那条路才会变成 `CONNECTING` ✗ ——
     * **自动重连那条路它一直是 `IDLE`** ✗。
     * 而弹窗外层那道闸门原来写的正是 `ctx.connectPhase != IDLE` ✗
     * ⇒ **整个弹窗根本不画** ✓✓ —— 用户在电脑上框都看到了，手机上**什么都没有** ✓。
     *
     * ⚠️ 按设计 ✓：**一个连接码第一次连接才要同意** ✓（用户原话 ✓）——
     * 也就是说"要同意"这件事**跟谁发起的那次连接无关** ✓，
     * 只跟"这个码在这台服务端上被批过没有"有关 ✓。
     * ⇒ 判据就该认**服务端推来的那句"在等你"** ✓，而不是认界面自己的 `connectPhase` ✗。
     */
    @Test
    fun `自动重连时也弹去电脑点同意`() {
        val v = view(
            phase = ConnectPhase.IDLE,          // ← 自动重连时它就是 IDLE ✗
            state = SessionState.RECONNECTING,  // ← 界面正是这么显示的：「重连中」
            awaiting = "请在 Server服务端电脑上点一下「同意连接」",
            until = 1_030_000,
        )
        assertEquals(
            ConnectView.Kind.WAITING_APPROVAL, v.kind,
            "★ 自动重连 + 在等同意 ⇒ 必须弹这一幕 ✗ 而不是 HIDDEN —— 实得：${v.kind}",
        )
        assertTrue(v.title.contains("同意连接"), "要说那个按钮 —— 实得：${v.title}")
        assertEquals(30, v.secondsLeft, "倒计时也要有（截止 1030000，现在 1000000）")
    }

    // ══════════════════════════════════════════════════════════
    // ⭐ 自动重试中：暂时性失败不能被说成"连接失败"
    // ══════════════════════════════════════════════════════════

    @Test
    fun `暂时连不上但还在重试 ⇒ 说正在重连，不说连接失败`() {
        val v = view(
            phase = ConnectPhase.FAILED,
            state = SessionState.RECONNECTING,
            active = true,
            diag = diagnoseConnect("Connection refused", "h", "18087", knownGood = true),
        )
        assertEquals(ConnectView.Kind.CONNECTING, v.kind)
        assertEquals("正在重连", v.title)
        assertTrue(v.detail.contains("还在自动重试"), "要把重试状态说清：${v.detail}")
        assertTrue(v.detail.contains("Server服务端"), "失败原因也别丢：${v.detail}")
    }

    @Test
    fun `永久错误即使会话还在转 ⇒ 仍然先说原因`() {
        val v = view(
            phase = ConnectPhase.FAILED,
            state = SessionState.CONNECTING,
            active = true,
            diag = diagnoseConnect("E_AUTH:连接码不对或已失效", "h", "18087"),
        )
        assertEquals(ConnectView.Kind.FAILED, v.kind)
        assertTrue(v.title.contains("连接码"), "码不对不能被'正在重连'盖住：${v.title}")
    }

    @Test
    fun `判到期用第一次的截止时刻，重试刷新不影响`() {
        val first = 1_000_000L
        assertFalse(approvalExpired("等", first, first + 1_000), "宽限内不算")
        assertTrue(approvalExpired("等", first, first + APPROVAL_GRACE_MS + 1), "过了宽限就算")
        val v = connectView(
            phase = ConnectPhase.IDLE,
            sessionState = SessionState.CONNECTING,
            awaitingHint = "在等你点同意",
            awaitingUntilMs = first + 60_000L,   // 最新那条还没到
            awaitingFirstUntilMs = first,        // 这一轮早该结束了
            serverDropped = false,
            sessionActive = true,
            diagnosis = diagnoseConnect("", "h", "18087"),
            target = "h:18087",
            nowMs = first + APPROVAL_GRACE_MS + 5_000,
        )
        assertEquals(ConnectView.Kind.HIDDEN, v.kind, "收起，交给外层整块不画")
    }

    @Test
    fun `审批等待按服务端截止时间判断`() {
        val now = 1_000_000L
        assertTrue(approvalPending("等同意", now + 60_000L, now))
        assertTrue(approvalPending("等同意", 0L, now), "没给截止时间时按有提示等待")
        assertFalse(approvalPending("", now + 60_000L, now))
        assertFalse(approvalPending("等同意", now, now), "到点就不再等")
    }

}
