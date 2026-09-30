package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 屏幕状态那行字。
 *
 * 要紧的是**两个不能骗人的地方** ✓：
 * ① 没在看屏幕时**不显示**（而不是显示 "0fps" ✗）；
 * ② 是"网慢自动降的"就要**说出来** ✓ —— 否则用户只会觉得画面莫名其妙变卡 ✗。
 */
class ScreenStatusTextTest {

    @Test
    fun `没在看屏幕时不显示这一行`() {
        assertEquals("", screenStatusText(fps = 0, quality = "", sendMs = 0))
    }

    @Test
    fun `正常时只说帧率与画质`() {
        val t = screenStatusText(fps = 5, quality = "normal", sendMs = 1)
        assertTrue(t.contains("5fps"), t)
        assertTrue(t.contains("标准画质"), t)
        assertTrue(!t.contains("网慢"), "链路好好的不该说网慢 ✗：$t")
    }

    /** ★ 这条是重点：**降了就要说清是"我们降的"** ✓。 */
    @Test
    fun `发包耗时接近一帧预算时要说清是自动降的`() {
        // 3fps 的预算约 333ms；发包 300ms（≥60%）→ 判慢
        val t = screenStatusText(fps = 3, quality = "low", sendMs = 300)
        assertTrue(t.contains("3fps"), t)
        assertTrue(t.contains("省流量画质"), t)
        assertTrue(t.contains("网慢") && t.contains("自动降"), "必须说清是Server服务端主动降的 ✗：$t")
    }

    @Test
    fun `刚好卡在门槛上下要分得清`() {
        // 5fps 预算 200ms，门槛 120ms
        assertTrue(!screenStatusText(5, "normal", 119).contains("网慢"), "119 不该算慢")
        assertTrue(screenStatusText(5, "normal", 121).contains("网慢"), "121 该算慢")
    }
}
