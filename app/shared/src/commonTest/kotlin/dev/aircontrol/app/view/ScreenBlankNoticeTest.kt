package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `screenBlankNotice` 的判据 ✓（2026-10-01 建 ✓）。
 *
 * ## 这份测试在守什么 ✗✓
 *
 * 它守的**不是**某句文案好不好听 ✓ —— 而是**一件真发生过的事** ✓：
 * > 那台机器**是屏幕锁着** ✓，而界面说的是「**多半跑在服务/SSH 会话里**」✗
 * > ⇒ **用户照那句话去查 SSH** ✓，**什么也查不到** ✓；**而解锁就好了** ✓。
 *
 * ⇒ 所以下面三条是**硬判据** ✓：
 * 1. **锁屏时那句话里必须有「锁」** ✓（用户一眼能对上自己眼前那台电脑 ✓）；
 * 2. **锁屏时【不许】提 SSH / 会话** ✗✓（**那就是把人往错方向带** ✓，实测栽过 ✓）；
 * 3. **说不清原因时【不许】编** ✗✓ —— 只能承认不知道 ✓，并且**不能出现
 *    "多半是…"这种没根据的断言** ✓（**老 Server服务端会走到这条路** ✓）。
 */
class ScreenBlankNoticeTest {

    private val panes = listOf(ScreenBlankPane.LIVE, ScreenBlankPane.SHOT)

    @Test
    fun `锁屏时要说锁屏，而且要说解锁就好`() {
        for (pane in panes) {
            val n = screenBlankNotice(pane, ScreenBlankReason.LOCKED)
            assertTrue(
                n.title.contains("锁") || n.body.contains("锁"),
                "「锁屏」两个字必须出现 —— 用户要能一眼对上自己眼前那台电脑 ✗：${n.title} / ${n.body}",
            )
            assertTrue(
                n.hint.contains("解锁"),
                "下一步必须是「解锁」✓（只说「看不到」等于没说 ✗）：${n.hint}",
            )
        }
    }

    @Test
    fun `锁屏时【下一步】绝不能指向 SSH 或会话`() {
        // ⚠️⚠️ **这条是整份测试里最重要的一条** ✗✓ ——
        //   实测：那台机器根本没跑在 SSH 里 ✓，而旧文案就是这么写的 ✓ ⇒ 用户被带偏 ✓。
        //
        // ⚠️ **判据是"指向"，不是"出现过这个词"** ✗✓（**第一版写死了，被自己的文案打回** ✓）：
        //   `hint` 是**"下一步做什么"** ✓ ⇒ 那里出现 SSH = **真的把人指错了** ✗；
        //   而**正文里说「跟 SSH 无关」是对的** ✓ ——
        //   它正是在**抵消**旧文案留下的印象 ✓（用户脑子里可能还留着那句 ✓）。
        //   ⇒ 所以：**hint 一律禁** ✓；**正文若提，必须带「无关」** ✓。
        for (pane in panes) {
            val n = screenBlankNotice(pane, ScreenBlankReason.LOCKED)
            assertFalse(
                n.hint.contains("SSH") || n.hint.contains("会话"),
                "锁屏时的【下一步】提到 SSH/会话 = 把人往错方向带 ✗（两件事的解法完全不同 ✓）：${n.hint}",
            )
            if (n.body.contains("SSH") || n.body.contains("会话")) {
                assertTrue(
                    n.body.contains("无关"),
                    "正文里提 SSH/会话，就必须【明说无关】✓（否则用户会以为方向在那儿 ✗）：${n.body}",
                )
            }
        }
    }

    @Test
    fun `没有图形会话时，才说 SSH 与会话`() {
        val n = screenBlankNotice(ScreenBlankPane.LIVE, ScreenBlankReason.NO_SESSION)
        assertTrue(
            n.body.contains("会话") || n.body.contains("SSH"),
            "这一档【该】说会话/SSH ✓（真因就在那儿 ✓）：${n.body}",
        )
        // 反过来：这一档不该让人去解锁 ✗（解锁解决不了"根本没有桌面" ✓）。
        assertFalse(n.hint.contains("解锁"), "这一档的解法不是解锁 ✗：${n.hint}")
    }

    @Test
    fun `说不清原因时【不许编】，也不能像旧文案那样打包票`() {
        // ⚠️ 老 Server服务端没有 reason 字段 ⇒ 空串会落到这里 ✓；
        //   而认不出来的怪值也必须落到这里 ✓（**不硬猜** ✗）。
        for (reason in listOf("", ScreenBlankReason.UNKNOWN, "某种以后才加的新原因")) {
            for (pane in panes) {
                val n = screenBlankNotice(pane, reason)
                val all = n.title + n.body + n.hint
                assertFalse(
                    all.contains("多半"),
                    "「多半是…」正是那条**没根据的断言** ✗（实测就是它把人带偏的 ✓）：$all",
                )
                assertTrue(
                    all.contains("说不清") || all.contains("没有东西可采") || all.contains("看不出"),
                    "认不出来就得**承认认不出来** ✓：$all",
                )
                // ⚠️ 但**下一步还是得给** ✓（"不知道"不等于"什么都不说" ✓）。
                assertTrue(n.hint.isNotBlank(), "即使说不清，也要给一句可试的下一步 ✓")
            }
        }
    }

    @Test
    fun `两处界面问的是同一件事，但措辞各说各的`() {
        // 「屏幕」视图想的是"看画面" ✓，「截图」视图想的是"截一张" ✓ ——
        // ⚠️ 标题该不一样 ✓（**但原因和下一步必须一致** ✓，所以只比 title ✓）。
        for (reason in listOf(ScreenBlankReason.LOCKED, ScreenBlankReason.NO_SESSION, "")) {
            val live = screenBlankNotice(ScreenBlankPane.LIVE, reason)
            val shot = screenBlankNotice(ScreenBlankPane.SHOT, reason)
            assertTrue(
                live.title != shot.title || live.body != shot.body,
                "两处的说法不该一模一样 ✗（用户此刻想干的事不同 ✓）",
            )
        }
    }

    @Test
    fun `三样都不能是空的`() {
        for (reason in listOf("", ScreenBlankReason.LOCKED, ScreenBlankReason.NO_SESSION, ScreenBlankReason.UNKNOWN)) {
            for (pane in panes) {
                val n = screenBlankNotice(pane, reason)
                assertEquals(n.title, n.title.trim(), "标题不该有首尾空白 ✓")
                assertTrue(n.title.isNotBlank() && n.body.isNotBlank() && n.hint.isNotBlank())
            }
        }
    }
}
