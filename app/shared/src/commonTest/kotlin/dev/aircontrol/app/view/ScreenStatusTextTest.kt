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

    /**
     * ⭐⭐ **档位名要说对** ✓✓（2026-10-01 加 ✓ —— 实测抓到的真 bug ✓）。
     *
     * ## 守的是什么 ✗✓
     *
     * `quality` 是**服务端实际在用的 q** ✓，而**「省流」和「流畅」发的都是 `q=low`** ✓
     * ⇒ 只看 `quality`，那行字在两档下**长得一模一样** ✗✓。
     * **实测**：真机上切到「流畅」，顶栏却写「省流…」✓ ⇒ **用户会以为点错了** ✗。
     *
     * ⇒ **档位名由客户端给** ✓（**只有它知道用户点了哪个** ✓）；
     * `quality` 只留着判"是不是被服务端自动降了" ✓。
     */
    @Test
    fun `有档位名时就用它`() {
        val smooth = screenStatusText(10, "low", 5, levelLabel = "流畅")
        assertTrue(smooth.contains("流畅"), "给了档位名就该用它：$smooth ✗")
        assertTrue(
            !smooth.contains("省流"),
            "「流畅」那一档不该显示成「省流」——两档发的都是 q=low，光看 quality 分不开 ✗：$smooth",
        )
        // 「省流」自己也要说对 ✓
        assertTrue(screenStatusText(1, "low", 5, levelLabel = "省流").contains("省流"))
        // 「原画」同理 ✓
        assertTrue(screenStatusText(8, "high", 5, levelLabel = "原画").contains("原画"))
    }

    /** ⚠️ **不传档位名时退回按 `quality` 猜** ✓ —— **行为必须与加这个参数之前【逐字一致】** ✓。 */
    @Test
    fun `不给档位名时退回老行为`() {
        assertTrue(screenStatusText(3, "low", 5).contains("省流量画质"))
        assertTrue(screenStatusText(5, "high", 5).contains("高画质"))
        assertTrue(screenStatusText(5, "normal", 5).contains("标准画质"))
        assertEquals(
            screenStatusText(5, "normal", 5),
            screenStatusText(5, "normal", 5, levelLabel = null),
            "不传与传 null 必须一样 ✗",
        )
    }

    /** **"网慢"那句判据不受档位名影响** ✓（两件事分开 ✓）。 */
    @Test
    fun `档位名与网慢判据互不干扰`() {
        val slow = screenStatusText(10, "low", 121, levelLabel = "流畅")
        assertTrue(slow.contains("流畅") && slow.contains("网慢"), "两句该同时出现：$slow ✗")
    }
}
