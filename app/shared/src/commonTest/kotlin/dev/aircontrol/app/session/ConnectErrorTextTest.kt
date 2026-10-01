package dev.aircontrol.app.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 「Server服务端那句 error → 给人看的话」的用例 ✓（2026-09-29 ③ ✓）。
 *
 * ⚠️ 旧的实现**根本没有 E_NOT_TRUSTED 这一支** ✗（全仓只在注释里出现过 ✓）
 * ⇒ 用户遇到"没人在电脑上确认"时屏幕上什么都没有 ✓ —— 第 1 条用例就是钉这个 ✓。
 */
class ConnectErrorTextTest {

    @Test
    fun `没人在那台电脑上确认时要说清在等谁、去哪儿点`() {
        val t = connectErrorText("E_NOT_TRUSTED", "")
        assertTrue(t.contains("等那台电脑确认"), "要说清在等谁：$t")
        assertTrue(t.contains("同意"), "有桌面的给一条动作：$t")
        assertTrue(t.contains("y 回车"), "无桌面的给一条动作：$t")
    }

    @Test
    fun `限流与认证各有各的话`() {
        assertTrue(connectErrorText("E_THROTTLED", "").contains("频繁"))
        assertEquals("码不对", connectErrorText("E_AUTH", "码不对"))
    }

    @Test
    fun `不认识的码不要吞掉Server服务端原话`() {
        assertEquals("端口不通", connectErrorText("E_WHATEVER", "端口不通"))
        assertTrue(connectErrorText("E_WHATEVER", "").contains("E_WHATEVER"))
    }
}
