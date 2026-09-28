package dev.aircontrol.daemon.terminal

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「**太新的会话不记档**」这道门槛 —— 它对应一个**用户能看到的**坑 ✓。
 *
 * 背景（2026-09-28 ✓）：daemon 会旁观所有 tmux 会话 ✓ 并把"跑什么/在哪"记进档案 ✓。
 * 而测试/脚本起的**临时会话**几秒就没了 ✗ ÷ 记下来的那条却**永远留在档案里** ✓ ⇒
 * 用户打开抽屉会看到**满屏「已结束 · 之前跑 zsh」**✗（**实测【踩到：10 条垃圾 ÷ 而真会话只有 7 条 ✓**）。
 */
class SessionAgeGateTest {

    @Test
    fun `太新的会话不记`() {
        val now = 1_000_000L
        assertFalse(worthRemembering(now - 3, now), "才 3 秒 ⇒ 不记 ✓")
        assertFalse(worthRemembering(now - 29, now), "29 秒 ⇒ 也还不到门槛 ✓")
    }

    @Test
    fun `活够门槛就记`() {
        val now = 1_000_000L
        assertTrue(worthRemembering(now - 30, now), "正好 30 秒 ⇒ 记 ✓（边界含等号 ✓）")
        assertTrue(worthRemembering(now - 3600, now), "活了一小时 ⇒ 当然记 ✓")
    }

    @Test
    fun `不知道创建时间就不记`() {
        val now = 1_000_000L
        // ⚠️ 宁可少记一条（用户自己开的会话在 openWindow 那条路上会显式记 ✓），
        // 也不要往用户档案里塞垃圾 ✓。
        assertFalse(worthRemembering(0, now), "0 = 不知道 ⇒ 不记 ✓")
        assertFalse(worthRemembering(-1, now), "负数也当不知道 ✓")
    }
}
