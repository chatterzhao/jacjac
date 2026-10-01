package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.ScreenPacing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 自适应帧率的**策略**（纯状态机，所以能穷举着测 ✓）。
 *
 * 这张表就是它该守的规矩：
 * · 链路快 → **不越上限**（省电模式要 1fps，自适应不许顶回 5fps ✗）；
 * · 链路慢 → 降档，且**降得比升快**；
 * · 抖动 → **不来回抖**（滞回）；
 * · 再慢也有**下限**（画面不会"死住" ✗）。
 */
class ScreenPacingTest {

    @Test
    fun `链路快时停在上限，绝不越过去`() {
        val p = ScreenPacing(capFps = 5)
        repeat(50) { p.recordSend(1) }        // 每帧只花 1ms，余量巨大
        assertEquals(5, p.fps, "自适应不许超过Client客户端要的上限 ✗")
    }

    @Test
    fun `省电模式要 1fps 时不会被顶回去`() {
        val p = ScreenPacing(capFps = 1)
        repeat(50) { p.recordSend(0) }
        assertEquals(1, p.fps, "上限是 1 的时候，再快也只能是 1 ✗")
    }

    @Test
    fun `链路慢下来会降档，而且降得比升快`() {
        val p = ScreenPacing(capFps = 5)
        // 预算 = 200ms；发送耗时 150ms（>60% 预算）→ 判慢
        var changes = 0
        // ⚠️ 用**明显**慢的值（400ms）：150ms 在 4fps 的预算（250ms）上正好卡在
        // "60% = 150ms" 的边界，`>` 不成立 → 判不出慢 ✗（第一版测试就栽在这儿）。
        repeat(2) { if (p.recordSend(400)) changes++ }
        assertEquals(4, p.fps, "连续两次判慢就该降一档：$changes")
        repeat(2) { p.recordSend(400) }
        assertEquals(3, p.fps, "继续慢就继续降")
        // 一直慢 → 降到底为止，不会到 0
        repeat(40) { p.recordSend(500) }
        assertEquals(1, p.fps, "再慢也要留一帧：降到 0 = 画面死住 ✗")
    }

    @Test
    fun `缓过来会升回去，但升得慢`() {
        val p = ScreenPacing(capFps = 5)
        repeat(40) { p.recordSend(500) }
        assertEquals(1, p.fps)
        // 一两次"快"不足以升档（免得刚缓过来又压垮 ✗）
        p.recordSend(1); p.recordSend(1)
        assertEquals(1, p.fps, "只快了两次不该升")
        // ⚠️ 光有"连续 6 次快"还不够：滑动平均**自己也有惯性** ✓ ——
        // 从 500ms 的估计降下来要十几个样本 ✗（第一版测试只喂了 6 个，所以升不动）。
        // 这正是想要的行为：刚缓过来的一瞬间不该马上加压 ✓。
        repeat(30) { p.recordSend(1) }
        assertTrue(p.fps > 1, "持续快就该升上去（实际 ${p.fps}）")
    }

    /** ⚠️ 抖动不能让它来回跳 —— 那比固定帧率还糟 ✗。 */
    @Test
    fun `一次抖动不会改档`() {
        val p = ScreenPacing(capFps = 5)
        repeat(30) { p.recordSend(1) }
        assertEquals(5, p.fps)
        p.recordSend(190)                     // 单次慢
        p.recordSend(1)
        p.recordSend(190)
        p.recordSend(1)
        assertEquals(5, p.fps, "交替的抖动不该让它降档（滞回没生效 ✗）")
    }

    @Test
    fun `上限非法时也不低于下限`() {
        val p = ScreenPacing(capFps = 0)
        assertEquals(1, p.fps, "cap 给 0 的时候也该至少 1fps（不能死住）")
    }
}
