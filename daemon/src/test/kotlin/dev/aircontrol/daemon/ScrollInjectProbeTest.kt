package dev.aircontrol.daemon

import dev.aircontrol.daemon.input.MacHostInput
import kotlin.test.Test

/**
 * **滚动注入的真机探针** ✓✓（2026-09-25 加，判据"不靠肉眼" ✓）。
 *
 * 判据不在这个测试里 ✓，在**外面**：先读 TextEdit 的**滚动条数值** ✓ → 这里调一次
 * `MacHostInput.scroll(nx, ny, dy)` ✓ → 再读一次 ✓ —— **数字变了就是成功** ✓✓。
 *
 * ⚠️ 注意 `scroll` 里有一道 `if (!trusted) return` ✓ —— 没有「辅助功能」权限时它**静默不动** ✓
 * （这正是用户看到"点了没反应"的根源之一 ✓）。测试 JVM 的负责人是终端 ✓，而终端有权限 ✓，
 * 所以这里能真跑 ✓。
 */
class ScrollInjectProbeTest {

    @Test
    fun `往 TextEdit 窗口中心滚一下`() {
        val input = MacHostInput()
        // TextEdit 窗口 position (146,71) size (656,422) ✓ → 中心 (474,282) ✓
        // 屏幕 1470x956 点 ✓ → 归一化 (0.3224, 0.2950) ✓
        // 🔍 先问两个数字 ✓（别猜 ✓）：① 能力位（它背后就是 `trusted` ✓）② scrollPixels 到底算出多少 ✓
        val caps = input.click
        val px = dev.aircontrol.daemon.input.HostInput.scrollPixels(0.5, 956)
        println("[scroll] 能力位 available=${caps.available} reason=${caps.reason}")
        println("[scroll] scrollPixels(dyNorm=0.5, height=956) = $px")
        // ② **点一下**（验"坐标映射对不对" ✓）：点到 TextEdit 正文区 → 它应该跳到前台 ✓
        input.tap(nx = 0.3224, ny = 0.2950)
        // ③ **反号滚一下**（验"符号对不对" ✓）：注释说 dyNorm 向下为正、事件里取负 ✓
        val before = System.nanoTime()
        input.scroll(nx = 0.3224, ny = 0.2950, dyNorm = -0.5)
        val ms = (System.nanoTime() - before) / 1_000_000
        println("[scroll] 已经发了一次滚动（dyNorm=0.5 ✓，耗时 ${ms}ms ✓）—— 判据在外面读滚动条 ✓")
    }
}
