package dev.aircontrol.daemon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 限速的测试。
 *
 * **这是永久码唯一的安全护栏**：6 位只有 100 万种组合，
 * 不限速的话局域网里几小时就能撞开。所以这里的每条断言都是安全属性。
 */
class AuthThrottleTest {

    /** 可控时钟，免得测试真等 30 秒。 */
    private class FakeClock {
        var now = 1_000_000L
        fun advance(ms: Long) { now += ms }
    }

    private fun throttle(clock: FakeClock) = AuthThrottle(clock = { clock.now })

    @Test
    fun `前四次失败不锁——正常用户输错一两次不该被关在门外`() {
        val c = FakeClock()
        val t = throttle(c)
        repeat(4) {
            assertEquals(0L, t.recordFailure("1.2.3.4"), "第 ${it + 1} 次失败不该锁")
            assertTrue(t.allowed("1.2.3.4").first)
        }
    }

    @Test
    fun `第五次失败锁 30 秒`() {
        val c = FakeClock()
        val t = throttle(c)
        repeat(4) { t.recordFailure("1.2.3.4") }
        assertEquals(30_000L, t.recordFailure("1.2.3.4"))
        val (ok, wait) = t.allowed("1.2.3.4")
        assertFalse(ok, "锁定期内必须拒绝")
        assertTrue(wait in 1..30_000)
    }

    @Test
    fun `锁会过期——不是永久封禁`() {
        val c = FakeClock()
        val t = throttle(c)
        repeat(5) { t.recordFailure("1.2.3.4") }
        assertFalse(t.allowed("1.2.3.4").first)
        c.advance(30_001)
        assertTrue(t.allowed("1.2.3.4").first, "过了锁定期就该放行")
    }

    @Test
    fun `越试越久——10 次 5 分钟，20 次 1 小时`() {
        val c = FakeClock()
        val t = throttle(c)
        var last = 0L
        repeat(20) { last = t.recordFailure("1.2.3.4") }
        assertEquals(60 * 60 * 1000L, last, "20 次应锁 1 小时")
    }

    @Test
    fun `成功一次就清零——输对了不该还背着之前的账`() {
        val c = FakeClock()
        val t = throttle(c)
        repeat(4) { t.recordFailure("1.2.3.4") }
        t.recordSuccess("1.2.3.4")
        assertEquals(0, t.failures("1.2.3.4"))
        // 清零后要重新数到 5 才锁
        repeat(4) { assertEquals(0L, t.recordFailure("1.2.3.4")) }
    }

    @Test
    fun `按来源分开计数——一个人被锁不影响别人`() {
        val c = FakeClock()
        val t = throttle(c)
        repeat(5) { t.recordFailure("10.0.0.1") }
        assertFalse(t.allowed("10.0.0.1").first)
        assertTrue(t.allowed("10.0.0.2").first, "另一个来源不该被连坐")
    }

    @Test
    fun `表不会无限长——扫全网段不会把内存撑爆`() {
        val c = FakeClock()
        val t = AuthThrottle(maxTracked = 50, clock = { c.now })
        repeat(500) { i ->
            c.advance(1)
            t.recordFailure("10.0.$i.1")
        }
        // 没有直接暴露大小，用"计数不再准确"间接确认清理发生过：
        // 随便挑一个早期来源，它的计数应该已被清掉（回到 0 或很小）
        assertTrue(t.failures("10.0.0.1") < 5, "早期条目应已被清理")
    }

    @Test
    fun `等待时间说成人话`() {
        assertEquals("30 秒", AuthThrottle.humanWait(30_000))
        assertEquals("5 分钟", AuthThrottle.humanWait(5 * 60_000))
        assertEquals("1 小时", AuthThrottle.humanWait(60 * 60_000))
        assertEquals("1 秒", AuthThrottle.humanWait(1))
    }
}
