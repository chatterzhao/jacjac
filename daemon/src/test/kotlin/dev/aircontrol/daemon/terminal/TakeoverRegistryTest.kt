package dev.aircontrol.daemon.terminal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [TakeoverRegistry] 的两条语义 —— **它们各自对应一个真踩过的坑** ✓。
 *
 * ⚠️ 这里**故意用 `String`**：钉的是"谁该被交出来 ÷ 谁该被摘掉"这两条**逻辑** ✓，
 * 不需要真 tmux ÷ 也不需要真 PTY ✓（那种用例在 CI 上起不来 ✗ ⇒ 会变成静默跳过 ✗）。
 */
class TakeoverRegistryTest {

    @Test
    fun `新连接接管时把旧的交出来`() {
        val reg = TakeoverRegistry<String>()
        assertNull(reg.takeOver("dev-1", "第一条"), "第一次没人可顶 ✓")
        assertEquals("第一条", reg.takeOver("dev-1", "第二条"), "第二次要把第一条交出来 ✓")
        assertEquals("第二条", reg.current("dev-1"))
        assertEquals(1, reg.size(), "同一个键永远只留一条 ✓")
    }

    @Test
    fun `不同设备互不影响`() {
        val reg = TakeoverRegistry<String>()
        assertNull(reg.takeOver("dev-1", "A"))
        assertNull(reg.takeOver("dev-2", "B"), "另一台设备不该顶掉别人的 ✓")
        assertEquals(2, reg.size())
    }

    @Test
    fun `收尾时只摘自己那一条`() {
        val reg = TakeoverRegistry<String>()
        reg.takeOver("dev-1", "第一条")
        reg.takeOver("dev-1", "第二条")           // 第一条被顶掉（它的 finally 会跑得晚）
        assertTrue(reg.release("dev-1", "第二条"), "当前那条能摘掉 ✓")
        assertNull(reg.current("dev-1"))
    }

    @Test
    fun `被顶掉的那条收尾时不能把新的顶掉`() {
        // ⚠️ 这就是竞态 ✓：旧连接的 finally 在新连接登记**之后**才跑 ——
        // 如果那里用单参 remove ✗，新连接刚登记的那条会被**凭空摘掉** ✗✗
        //（⇒ 之后再来一条新连接时，就**没人可顶** ⇒ 泄漏又回来了 ✗）。
        val reg = TakeoverRegistry<String>()
        reg.takeOver("dev-1", "旧的")
        reg.takeOver("dev-1", "新的")
        assertFalse(reg.release("dev-1", "旧的"), "旧的不该摘得掉 ✓")
        assertEquals("新的", reg.current("dev-1"), "新的必须还在 ✓")
    }
}
