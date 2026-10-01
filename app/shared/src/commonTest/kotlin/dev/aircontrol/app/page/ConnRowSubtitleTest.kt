package dev.aircontrol.app.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「连接历史」那一行的**副标题**：三档要分得开 ✓✓（2026-09-30 加 ✓）。
 *
 * ## 守的是什么 ✗✓
 *
 * 用户真机原话：「**连接历史会一直显示连接中……到底是怎么一直显示连接中的，
 * 只是前端视觉，还是真的一直在重连？**」✓
 *
 * 查下来两条都对一半 ✗：
 * · **真的在重试** ✓（`AirSession.maxReconnectAttempts = Int.MAX_VALUE` ✓，**为弱网故意不放弃** ✓）；
 * · **可界面把两种处境合并成了一个"连接中"** ✗✓ ——
 *   `statusOf` 原来是 `CONNECTING || RECONNECTING -> CONNECTING` ✓ ⇒
 *   「**第一次握手**」和「**已经失败四十次**」长得一模一样 ✗。
 *
 * ⇒ 现在 [ConnRowSubtitle] 把 [ConnStatus.RETRYING] 单列 ✓，
 *   **而且把会话侧那句"断开原因 ＋ 第几次"原样带出来** ✓
 *   （`AirSession` 早就在写了 ✓，只是界面以前把它丢了 ✗）。
 */
class ConnRowSubtitleTest {

    @Test
    fun `重试中要说清原因和第几次`() {
        val note = "连接断开（握手超时），重连中（第 47 次）…"
        assertEquals(
            note,
            connRowSubtitle(ConnStatus.RETRYING, needsNewCode = false, liveNote = note),
            "重试中不能只说'重试中'——原因和第几次才是用户要的 ✓",
        )
    }

    @Test
    fun `重试中但会话还没说话时_退回标签`() {
        assertEquals(
            "重试中",
            connRowSubtitle(ConnStatus.RETRYING, needsNewCode = false, liveNote = ""),
        )
    }

    /** ⚠️ **第一次握手 ≠ 失败后重试** ✗✓ —— 这条就是这个类存在的理由 ✓。 */
    @Test
    fun `第一次握手不能带重试的话`() {
        val s = connRowSubtitle(ConnStatus.CONNECTING, needsNewCode = false, liveNote = "重连中（第 9 次）…")
        assertEquals("连接中", s, "CONNECTING 档不该冒出'第几次'——那会让人以为已经失败过 ✗")
    }

    /** 码失效那一档**优先级最高** ✓（它要说的是"下一步做什么" ✓，别的都得让位 ✓）。 */
    @Test
    fun `码失效优先于一切`() {
        assertEquals(
            "连接码已失效，请修改后连接",
            connRowSubtitle(ConnStatus.RETRYING, needsNewCode = true, liveNote = "连接断开（码不对）…"),
        )
        assertEquals(
            "连接码已失效，请修改后连接",
            connRowSubtitle(ConnStatus.DISCONNECTED, needsNewCode = true, liveNote = ""),
        )
    }

    @Test
    fun `其余状态走标签`() {
        assertEquals("已连接", connRowSubtitle(ConnStatus.CONNECTED, false, ""))
        assertEquals("已断开连接", connRowSubtitle(ConnStatus.DISCONNECTED, false, ""))
        assertEquals("连接失败", connRowSubtitle(ConnStatus.FAILED, false, ""))
    }

    /** ⚠️ 每一档都要有**非空**的字 ✓ —— 空的副标题等于那一行什么都没说 ✗。 */
    @Test
    fun `每一档都不许是空串`() {
        for (st in ConnStatus.entries) {
            assertTrue(
                connRowSubtitle(st, needsNewCode = false, liveNote = "").isNotEmpty(),
                "$st 这一档的副标题是空的 —— 那一行就白写了 ✗",
            )
        }
    }

    // ══════════════════════════════════════════════════════════════
    // ⚠️ 「原因行已经在说原因时，副标题不许再说一遍」✗✓
    //   （2026-10-01 真机 + 独立裁判抓到 ✓，见 and-D1 ✓）
    // ══════════════════════════════════════════════════════════════

    /**
     * ⭐ **主判据**：原因行已经显示时，副标题只留「第 N 次」✓，**不许把原因再说一遍** ✗。
     *
     * ⚠️ 实测现场（`and-D1` ✓）一屏里同时出现：
     * ```
     * 连接失败：Connection refused        ← 原因行
     * Connection refused，重连中（第 3 次）…  ← 副标题（原因又一遍）
     * ```
     * 而**第二行折行后只剩尾巴** ✓ ⇒ 裁判在图上看成了 `÷ 重试中（第 3 次）…` ✗
     *（那个 `÷` 是折行后的残形 ✓，不是符号 ✓）。
     */
    @Test
    fun `原因行已显示时副标题不许重复原因`() {
        val live = "连接断开（Connection refused），重连中（第 3 次）…"
        val out = connRowSubtitle(
            status = ConnStatus.RETRYING,
            needsNewCode = false,
            liveNote = live,
            reasonShown = true,
        )
        assertFalse(
            out.contains("Connection refused"),
            "原因行已经在说了，这里不许再说一遍 ✗——实得：$out",
        )
        assertTrue(
            out.contains("第 3 次"),
            "但它【必须】保留自己多出来的那半截：第几次 ✓——实得：$out",
        )
    }

    /** 原因行**没**显示时（比如别处复用），原样给整句 ✓ —— 不许把话吞掉 ✗。 */
    @Test
    fun `原因行没显示时副标题保留整句`() {
        val live = "连接断开（超时），重连中（第 2 次）…"
        val out = connRowSubtitle(
            status = ConnStatus.RETRYING,
            needsNewCode = false,
            liveNote = live,
            reasonShown = false,
        )
        assertEquals(live, out, "该说全就得说全 ✓——实得：$out")
    }

    /**
     * ⚠️ **剥不出来就原样返回** ✓ —— 上游改了那句话的格式时，
     * 这里**不许返回空串** ✗（那会让用户看到一个空行 ✓，比重复一次糟得多 ✗）。
     */
    @Test
    fun `剥不出来时原样返回不许变空`() {
        // 没有逗号 ⇒ 剥不出来 ✓
        val noComma = "重连中（第 5 次）…"
        assertEquals(noComma, retryCountPart(noComma), "不许吞话 ✓")
        // 逗号后面是空的 ⇒ 也剥不出来 ✓
        val emptyTail = "连接断开（x），"
        assertEquals(emptyTail, retryCountPart(emptyTail), "不许返回空串 ✗")
        // 空串进、空串出 ✓
        assertEquals("", retryCountPart(""), "空进空出 ✓")
    }

    /** 半角逗号和全角逗号都认 ✓（我们自己的句子用全角 ✓，但也别在别的源上坏掉 ✓）。 */
    @Test
    fun `半角全角逗号都认`() {
        assertEquals("重连中（第 1 次）", retryCountPart("连接断开（a）,重连中（第 1 次）").trim())
        assertEquals("重连中（第 1 次）", retryCountPart("连接断开（a），重连中（第 1 次）").trim())
    }
}
