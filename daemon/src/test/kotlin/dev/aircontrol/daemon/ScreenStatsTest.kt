package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.ScreenStats
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 屏幕流状态的快照（心跳读它、发送循环写它 ✓）。
 *
 * 要点只有两个：**写完能读到** ✓、**停了要回到空** ✓ —— 后者漏了的话，
 * 手机会一直显示"上次那个 3fps" ✗（用户看到的是一个已经不存在的事实 ✗）。
 */
class ScreenStatsTest {

    @AfterTest
    fun cleanup() {
        ScreenStats.clear()
    }

    @Test
    fun `默认是空的`() {
        ScreenStats.clear()
        val s = ScreenStats.snapshot()
        assertEquals(0, s.fps)
        assertEquals("", s.quality, "没在看屏幕时画质该是空串（不是 normal ✗）")
        assertEquals(0, s.sendMs)
    }

    @Test
    fun `写完能读到最新的整份快照`() {
        ScreenStats.update(fps = 3, quality = "low", sendMs = 42)
        val s = ScreenStats.snapshot()
        assertEquals(3, s.fps)
        assertEquals("low", s.quality)
        assertEquals(42, s.sendMs)
        // 再写一次 → 读到的是新的（不是合并出来的半新半旧 ✓）
        ScreenStats.update(fps = 5, quality = "normal", sendMs = 1)
        val s2 = ScreenStats.snapshot()
        assertEquals(5, s2.fps)
        assertEquals("normal", s2.quality)
        assertEquals(1, s2.sendMs)
    }

    @Test
    fun `停了要回到空`() {
        ScreenStats.update(fps = 3, quality = "low", sendMs = 42)
        ScreenStats.clear()
        assertEquals(0, ScreenStats.snapshot().fps, "停了还留着旧值 = 对用户说假话 ✗")
    }
}
