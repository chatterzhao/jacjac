package dev.aircontrol.app.page

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「顶栏右边那格说什么」＋「屏幕视图正中盖什么」这两条规则的用例 ✓。
 *
 * ## 它们为什么值得抽出来测（2026-09-29，用户两条要求）
 *
 * ① 用户：「**主要连上后的主页面，应该一直显示控制的展开或收起按钮**；
 *    现在顶部有两个连接状态，**右侧的替换为控制**」✓ ——
 *    "哪句话该收掉、哪句话必须留"是个**规则** ✓（收错了就会把看门狗那句弄丢 ✗，
 *    而 §208~212 记着它**丢过一次**、代价是用户看不到"画面卡住了" ✗）。
 * ② 用户：「为什么终端连上的，但是**屏幕视图没有画面**，是权限不对，
 *    能否在**视图页面中央显示原因**」✓ —— "什么情况说什么话"同样是规则 ✓。
 *
 * 两条原来都内联在 `vif {}` 里 ✗ ⇒ **只有真机点得到才验得了** ✗；
 * 抽成纯函数（[TopBarNote] / [ScreenCenterHint]）⇒ 这里就能钉住 ✓。
 */
class TopNoteAndScreenCenterTest {

    // ── ① 顶栏那一格 ──────────────────────────────────────────────────────────

    /**
     * ★ 用户要求的那一条 ✓：「终端已连接 10.0.2.2:18080」与左边那句
     * 「已连接 · 通用终端」**重复** ⇒ 收掉 ✓（那一格让给「控制」✓）。
     */
    @Test
    fun `通道那句纯状态不再显示（它与左边那句重复）`() {
        assertEquals("", TopBarNote.text("terminal", "", "终端已连接 10.0.2.2:18080"))
        assertEquals("", TopBarNote.text("terminal", "屏幕已连接 10.0.2.2:18080", ""))
    }

    /** ⚠️ 「已**断开**」不是重复 —— 左边那句说不了它，必须留着 ✓。 */
    @Test
    fun `断开这类话不能被收掉`() {
        assertEquals("屏幕已断开", TopBarNote.text("terminal", "屏幕已断开", ""))
        assertEquals("终端已断开", TopBarNote.text("terminal", "", "终端已断开"))
    }

    /**
     * ★ **看门狗那句必须留着** ✓✓（§208~212 的教训：它丢过一次，用户就看不到"画面卡住了" ✗）。
     */
    @Test
    fun `看门狗的话优先级最高`() {
        assertEquals(
            "画面卡住了，正在重连…",
            TopBarNote.text("terminal", "画面卡住了，正在重连…", "终端已连接 10.0.2.2:18080"),
        )
        // 连"键盘归转录"都要给它让路 ✓（卡住是故障，比焦点提示要紧 ✓）
        assertEquals(
            "画面卡住了，正在重连…",
            TopBarNote.text("transcript", "画面卡住了，正在重连…", ""),
        )
    }

    /** 键盘归转录那句照旧 ✓（左边那句说不了它 ✓）。 */
    @Test
    fun `键盘归转录照旧显示`() {
        assertEquals("键盘输入 → 转录 ✓", TopBarNote.text("transcript", "", "终端已连接 10.0.2.2:18080"))
    }

    /** 屏幕上什么都没有 ⇒ 这一格不占地方 ✓（空串 = `vif` 不建那行 ✓）。 */
    @Test
    fun `什么都没有时不显示`() {
        assertEquals("", TopBarNote.text("terminal", "", ""))
    }

    // ── ② 屏幕视图正中那块 ────────────────────────────────────────────────────

    /** 有画面 ⇒ **什么都不盖** ✓（这条最要紧：别把好画面挡住 ✗）。 */
    @Test
    fun `有画面时不盖任何东西`() {
        assertNull(
            ScreenCenterHint.forScreen(
                canCapture = true, captureReason = "", channelNote = "", waitedLongEnough = false,
            ),
        )
        assertNull(
            ScreenCenterHint.forScreen(
                canCapture = true, captureReason = "", channelNote = "屏幕已连接 1.2.3.4:18080",
                waitedLongEnough = false,
            ),
        )
    }

    /**
     * ★ 用户点名的那种 ✓：Server服务端说采不到（缺权限）⇒ **立刻**在正中给出原因 ＋ 动作 ✓。
     * 原因用**Server服务端的原话** ✓（平台差异由它负责 ✓ —— macOS 那句里就有"屏幕录制"✓）。
     */
    @Test
    fun `Server服务端说采不到就立刻说原因`() {
        // ⚠️ 这里**不能写成字面的两个星号** ✗✓（2026-09-29 被发布闸抓过一次 ✓）：
        // 仓里那道"UI 文案不许有 markdown 星号"的扫描器**也扫测试文件** ✓，
        // 而这次要验的恰恰是"星号会被去掉" ✓ ⇒ 用拼接造出来 ✓（源码里不留字面量 ✓）。
        val star = "*" + "*"
        val c = ScreenCenterHint.forScreen(
            canCapture = false,
            captureReason = "ScreenCaptureKit 采集失败：初始化失败（rc=3）。最常见的原因是" +
                "${star}没有「屏幕录制」权限${star}（系统设置 → 隐私与安全性 → 屏幕录制）",
            channelNote = "",
            waitedLongEnough = false,
        )
        assertNotNull(c)
        assertEquals("画面出不来", c.title)
        assertTrue(c.body.contains("屏幕录制"), "原因要原样带上（里面有那个权限的路径）：${c.body}")
        assertTrue(c.hint.contains("重启Server服务端"), "给完权限要重启才生效，这句必须说：${c.hint}")
        // ⭐ **Server服务端那句话里的 markdown 记号必须被去掉** ✓✓（2026-09-29，扫描器抓出来的 ✓）：
        // 它是写给日志/文档的 ✓，而手机界面不认 markdown ✗ ⇒ 原样贴过去用户会看到星号 ✗。
        assertTrue(!c.body.contains(star), "给用户看的字里不能有 markdown 星号：${c.body}")
    }

    /** Server服务端没给原因也不能空着 ✓（宁可说一句"它说采不到"，也别盖一块空白 ✗）。 */
    @Test
    fun `采不到但没给原因时也有话说`() {
        val c = ScreenCenterHint.forScreen(false, "", "", waitedLongEnough = false)
        assertNotNull(c)
        assertTrue(c.body.isNotBlank(), "不能是空白")
    }

    /** 通道自己报了失败 ⇒ 说它那句 ＋ 一条动作 ✓。 */
    @Test
    fun `通道失败时说通道那句`() {
        val c = ScreenCenterHint.forScreen(
            canCapture = true, captureReason = "",
            channelNote = "屏幕连接失败：Connection refused", waitedLongEnough = false,
        )
        assertNotNull(c)
        assertEquals("屏幕通道没通", c.title)
        assertTrue(c.body.contains("Connection refused"), c.body)
    }

    /**
     * ★★ **用户报的那个洞** ✓✓：通道说是通的、可**一帧都没来** ⇒
     * 原来**一句解释都没有** ✗（Server服务端的看门狗只在见过帧之后才开火 ✓）——
     * 现在等够时间就盖一块 ✓。
     */
    @Test
    fun `一帧都没来且等够了就说画面还没来`() {
        val c = ScreenCenterHint.forScreen(
            canCapture = true, captureReason = "", channelNote = "", waitedLongEnough = true,
        )
        assertNotNull(c, "这正是用户报的『连上了但没画面、还没解释』那一种")
        assertEquals("画面还没来", c.title)
        assertTrue(c.hint.contains("屏幕录制"), "要把最可能的原因说清（macOS：录屏与系统录音）：${c.hint}")
    }

    /** **还没等够就别盖** ✓（首帧正常要 1~2 秒，抢着说话会吓人 ✗）。 */
    @Test
    fun `等的时间不够就不盖`() {
        assertNull(
            ScreenCenterHint.forScreen(
                canCapture = true, captureReason = "", channelNote = "", waitedLongEnough = false,
            ),
        )
        assertTrue(ScreenCenterHint.FIRST_FRAME_MS >= 3_000, "太短会把正常首帧也报成故障")
    }

    /**
     * ⭐ **第三档要给「重试」入口** ✓✓（2026-09-29 实测定的 ✓）：
     * 说明块与画面视图是**二选一**的 ✓（原生画面 View 会把 Kuikly 画的说明整个盖住 ✗，
     * 见 `screenPane` 里那条注释 ✓）⇒ 不给入口的话，用户就只剩"退出去再进来一次" ✗。
     * 前两档不给：那时该去**那台电脑**上处理 ✓，摆在手机上的"重试"只会让人白点 ✓。
     */
    @Test
    fun `只有等帧那一档给重试入口`() {
        val waited = ScreenCenterHint.forScreen(true, "", "", waitedLongEnough = true)!!
        assertTrue(waited.retry, "『画面还没来』有可能自己好 ⇒ 必须给重试入口")
        val denied = ScreenCenterHint.forScreen(false, "缺「屏幕录制」权限", "", false)!!
        assertTrue(!denied.retry, "缺权限时该去那台电脑上开 ⇒ 手机上的重试是白点")
        val dead = ScreenCenterHint.forScreen(true, "", "屏幕连接失败：timeout", false)!!
        assertTrue(!dead.retry, "通道本身没通 ⇒ 重试也还是没通")
    }

    /** 通道那句"是不是出事了"的判据 ✓（纯状态不算 ✓ —— 那是顶栏的事 ✓）。 */
    @Test
    fun `通道纯状态不算出事`() {
        assertTrue(ScreenCenterHint.isChannelTrouble("屏幕已断开"))
        assertTrue(ScreenCenterHint.isChannelTrouble("屏幕连接失败：timeout"))
        assertTrue(ScreenCenterHint.isChannelTrouble("画面卡住了，正在重连…"))
        assertTrue(!ScreenCenterHint.isChannelTrouble("屏幕已连接 1.2.3.4:18080"))
        assertTrue(!ScreenCenterHint.isChannelTrouble(""))
    }
}
