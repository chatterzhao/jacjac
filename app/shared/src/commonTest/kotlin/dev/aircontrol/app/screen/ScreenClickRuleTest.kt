package dev.aircontrol.app.screen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「松手这一下算什么」的边界 ✓。
 *
 * ⚠️ 这些用例**证明不了手感** ✗（那要真机 ✓）—— 它们钉的是**不该发生的事** ✗：
 * 拖过光标又补一次左键 ✓、抖动被当成右键 ✓、阈值差 1ms 就换了含义 ✓。
 */
class ScreenClickRuleTest {

    @Test
    fun 轻点_左键() {
        assertEquals(ScreenClickRule.Release.LEFT, ScreenClickRule.release(pressMs = 120, movedPx = 0.0, slopPx = 20.0))
    }

    @Test
    fun 长按到点_右键() {
        assertEquals(ScreenClickRule.Release.RIGHT, ScreenClickRule.release(pressMs = 500, movedPx = 0.0, slopPx = 20.0))
    }

    @Test
    fun 长按差一毫秒_仍是左键() {
        assertEquals(ScreenClickRule.Release.LEFT, ScreenClickRule.release(pressMs = 499, movedPx = 0.0, slopPx = 20.0))
    }

    @Test
    fun 按住超过阈值_但拖动过_什么都不发() {
        assertEquals(ScreenClickRule.Release.NONE, ScreenClickRule.release(pressMs = 900, movedPx = 21.0, slopPx = 20.0))
    }

    @Test
    fun 位移刚好等于阈值_不算拖动() {
        assertEquals(ScreenClickRule.Release.RIGHT, ScreenClickRule.release(pressMs = 600, movedPx = 20.0, slopPx = 20.0))
    }

    @Test
    fun 非法数值_什么都不发() {
        assertEquals(ScreenClickRule.Release.NONE, ScreenClickRule.release(100, Double.NaN, 20.0))
        assertEquals(ScreenClickRule.Release.NONE, ScreenClickRule.release(100, Double.POSITIVE_INFINITY, 20.0))
        assertEquals(ScreenClickRule.Release.NONE, ScreenClickRule.release(100, 0.0, -1.0))
    }

    @Test
    fun 长按生效后_没拖就是右键() {
        assertTrue(ScreenClickRule.longPressReleaseIsRightClick(dragged = false))
        assertFalse(ScreenClickRule.longPressReleaseIsRightClick(dragged = true))
    }

    /**
     * ⚠️ 500ms 是**两端系统默认值** ✓ —— 改成别的会让"按住"的手感和系统对不上 ✗。
     */
    @Test
    fun 长按阈值是系统默认的500ms() {
        assertEquals(500L, ScreenClickRule.LONG_PRESS_MS)
    }
}
