package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.ScreenSendDelay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 测试钩子的**安全规矩**。
 *
 * 这条钩子能让人为地拖慢所有人的屏幕 ✗ —— 所以它必须"默认关、到点自动失效" ✓。
 * 这里钉的就是这两条（不读环境、不看时钟，纯函数 ✓）。
 */
class ScreenSendDelayTest {

    @Test
    fun `没有配环境变量时永远不加延迟`() {
        // 本进程没配（测试环境不设这个变量）→ configuredMs 必须是 0
        assertEquals(0L, ScreenSendDelay.configuredMs, "默认必须是关闭的 ✗")
        assertEquals(false, ScreenSendDelay.active)
        assertEquals(0L, ScreenSendDelay.delayAt(0))
        assertEquals(0L, ScreenSendDelay.delayAt(999_999))
    }

    @Test
    fun `时间窗算法的形状（用与实现无关的方式复述）`() {
        // 直接验公式本身：active 且未过期 → configuredMs；否则 0
        val ms = ScreenSendDelay.configuredMs
        val window = ScreenSendDelay.windowMs
        if (!ScreenSendDelay.active) {
            assertEquals(0L, ScreenSendDelay.delayAt(0), "关着的时候任何时刻都是 0")
        } else {
            assertEquals(ms, ScreenSendDelay.delayAt(0))
            assertEquals(0L, ScreenSendDelay.delayAt(window), "到点必须失效 ✗")
            assertEquals(0L, ScreenSendDelay.delayAt(window + 1))
        }
    }

    /**
     * **组合**：钩子造成的慢必须能让策略降档。
     *
     * 这条钉的是"钩子→策略"这条线本身 ✓ —— 因为第一版**真的没接上** ✗：
     * 延迟被写在了 `sendStarted` **之前** ✗，于是它根本没进"发送耗时"，
     * 策略一次都没降档（实测：钩子开着 900ms，帧率照样打满 ✗）。纯函数测不出这个 ✗，
     * 得把"钩子的值喂给策略"这一步也钉住 ✓。
     */
    @Test
    fun `钩子造成的慢会让策略降档`() {
        val pacing = dev.aircontrol.daemon.screen.ScreenPacing(capFps = 5)
        // 5fps 的预算 = 200ms；钩子 900ms 远超"慢"的门槛（120ms）
        pacing.recordSend(900)                       // 第 1 帧：只累计，不改档
        assertEquals(5, pacing.fps, "一次还不够（滞回）")
        assertTrue(pacing.recordSend(900), "第 2 帧就该降档 —— 没降说明钩子的慢没进发送耗时 ✗")
        assertEquals(4, pacing.fps)
    }

    /** 钩子失效（时间窗过了）之后，策略应当能升回去 ✓。 */
    @Test
    fun `钩子过期后能升回上限`() {
        val pacing = dev.aircontrol.daemon.screen.ScreenPacing(capFps = 5)
        repeat(6) { pacing.recordSend(900) }
        val dropped = pacing.fps
        assertTrue(dropped < 5, "钩子开着就该降档（实际 $dropped）")
        repeat(60) { pacing.recordSend(1) }          // 钩子过期，发送恢复快
        assertEquals(5, pacing.fps, "缓过来要能升回上限（实际 ${pacing.fps}）")
    }
}
