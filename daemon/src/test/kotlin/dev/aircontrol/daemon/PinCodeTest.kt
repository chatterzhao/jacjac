package dev.aircontrol.daemon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 一次性连接码。
 *
 * 这几条都是**安全属性**，不是功能属性——它们决定了"隔壁工位的人
 * 能不能猜到码连进来"。所以每条都要有明确断言，不能只测"能用"。
 */
class PinCodeTest {

    @Test
    fun `a fresh pin is four digits`() {
        repeat(50) {
            val code = PinCode.randomPin()
            assertEquals(4, code.length, "必须是 4 位：$code")
            assertTrue(code.all { it.isDigit() }, "必须全是数字：$code")
        }
    }

    /**
     * 随机性：连续生成 200 个，**不该出现大量重复**。
     *
     * 这条不是严格的随机性检验（那要用统计方法），但它能挡住最蠢的实现——
     * 比如把 `Random` 写成了固定种子、或者每次返回同一个值。
     */
    @Test
    fun `pins are not all the same`() {
        val seen = (1..200).map { PinCode.randomPin() }.toSet()
        assertTrue(seen.size > 150, "200 次里只出现了 ${seen.size} 个不同的码——随机性有问题")
    }

    @Test
    fun `the right pin verifies`() {
        val pin = PinCode()
        assertTrue(pin.verify(pin.code))
    }

    /**
     * **一次性**：同一个码用第二次必须失败。
     *
     * 这是"截获了旧码也没用"的全部依据。少了它，一次泄露就是永久有效。
     */
    @Test
    fun `a pin cannot be used twice`() {
        val pin = PinCode()
        val first = pin.code
        assertTrue(pin.verify(first), "第一次应该成功")
        assertFalse(pin.verify(first), "同一个码用第二次必须失败")
        assertNotEquals(first, pin.code, "用过之后应该已经换了一个新码")
    }

    @Test
    fun `a wrong pin fails`() {
        val pin = PinCode()
        val wrong = if (pin.code == "0000") "1111" else "0000"
        assertFalse(pin.verify(wrong))
    }

    /**
     * 过期即废。
     *
     * 有效期是"泄露出去也只在几分钟内有用"的全部依据。
     */
    @Test
    fun `a pin expires`() {
        val pin = PinCode(ttlMs = 100)
        val code = pin.code
        Thread.sleep(150)
        assertTrue(pin.isExpired(), "过了有效期就该算过期")
        assertFalse(pin.verify(code), "过期的码不能用")
    }

    @Test
    fun `refreshIfExpired rotates and reports it`() {
        val pin = PinCode(ttlMs = 50)
        val before = pin.code
        assertFalse(pin.refreshIfExpired(), "没过期不该换")
        Thread.sleep(80)
        assertTrue(pin.refreshIfExpired(), "过期了该换")
        assertNotEquals(before, pin.code)
        assertFalse(pin.isExpired(), "换过之后应该是新的有效期")
    }

    @Test
    fun `refresh always produces a usable pin`() {
        val pin = PinCode()
        repeat(20) {
            val code = pin.refresh()
            assertEquals(code, pin.code)
            assertFalse(pin.isExpired())
        }
    }

    // ── 显式传 --pin 时的开发模式 ──

    /**
     * 固定模式下**不失效、可重复用**——不然每跑一次测试都得人肉读一遍随机码。
     *
     * 注意这条是**显式选择**才有的行为；不传 `--pin` 的默认值是安全的那套。
     */
    @Test
    fun `a fixed pin never expires and can be reused`() {
        val pin = PinCode(fixed = "1234")
        assertTrue(pin.isFixed)
        assertTrue(pin.verify("1234"))
        assertTrue(pin.verify("1234"), "固定模式可以重复用")
        assertEquals("1234", pin.code, "固定模式不会被换掉")
        assertEquals(Long.MAX_VALUE, pin.remainingMs())
        assertFalse(pin.isExpired())
    }

    @Test
    fun `a fixed pin still rejects the wrong value`() {
        val pin = PinCode(fixed = "1234")
        assertFalse(pin.verify("1235"))
        assertFalse(pin.verify(""))
    }

    /** 空字符串等于没传——应该退回安全默认值，而不是变成一个空码。 */
    @Test
    fun `a blank fixed pin falls back to random`() {
        val pin = PinCode(fixed = "  ")
        assertFalse(pin.isFixed, "空白不该被当成固定码")
        assertTrue(pin.verify(pin.code))
    }
}
