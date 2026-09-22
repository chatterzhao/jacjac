package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.FrameHeuristic
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FrameHeuristicTest {

    @Test
    fun `整幅同色算空白`() {
        val flat = IntArray(5000) { 0xFF000000.toInt() }
        assertTrue(FrameHeuristic.isFlat(flat))
    }

    @Test
    fun `有一处不一样就不算空白`() {
        val almost = IntArray(5000) { 0xFF000000.toInt() }
        // 差异要落在**采样点**上才看得见 —— 用 step=1 保证这次一定被看到
        almost[4321] = 0xFFFFFFFF.toInt()
        assertFalse(FrameHeuristic.isFlat(almost, step = 1))
    }

    @Test
    fun `深色但不是同一色，不算空白`() {
        // 深色主题的桌面 / 锁屏 / 黑场：大片黑，但**不是**整幅同色。
        // 把它判成"采不到"就是误伤 —— 这类画面用户是看得见的。
        val dark = IntArray(5000) { i -> if (i % 977 == 0) 0xFF101010.toInt() else 0xFF000000.toInt() }
        assertFalse(FrameHeuristic.isFlat(dark, step = 1))
    }

    @Test
    fun `空数组算空白（采不到）`() {
        assertTrue(FrameHeuristic.isFlat(IntArray(0)))
    }

    @Test
    fun `step 为 0 或负数不会死循环`() {
        val flat = IntArray(10) { 7 }
        assertTrue(FrameHeuristic.isFlat(flat, step = 0))
        assertTrue(FrameHeuristic.isFlat(flat, step = -3))
    }
}
