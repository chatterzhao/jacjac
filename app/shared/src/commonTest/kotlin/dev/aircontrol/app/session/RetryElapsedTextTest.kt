package dev.aircontrol.app.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **"这一轮已经试了多久"** ✓✓（2026-09-30 加 ✓ —— 真机上抓出来的 ✗）。
 *
 * ## 守的是什么 ✗✓
 *
 * 真机上那条重试记录**只有"第 3 次"** ✓，用户看了还是不知道"这是刚开始还是试了半小时" ✓。
 * 而**写重试状态的地方有三处** ✗✓（`open()` 的握手失败 ✓、`supervise()` 的重连循环 ✓、
 * `supervise()` 里 `open()` 抛异常那处 ✓）—— 实测：
 * **我先只改了一处，真机上看到的还是老样子** ✗✓（因为它显示的是另一处写的 ✓）。
 *
 * ⇒ 所以这条格式化被抽成一个纯函数 ✓，**三处都调它** ✓，而这个文件把它的行为钉死 ✓。
 */
class RetryElapsedTextTest {

    @Test
    fun `不足一分钟按秒说`() {
        assertEquals("0 秒", retryElapsedText(nowMs = 1_000, sinceMs = 1_000))
        assertEquals("13 秒", retryElapsedText(nowMs = 14_000, sinceMs = 1_000))
        assertEquals("59 秒", retryElapsedText(nowMs = 60_000, sinceMs = 1_000))
    }

    @Test
    fun `满一分钟按分秒说`() {
        assertEquals("1 分 0 秒", retryElapsedText(nowMs = 61_000, sinceMs = 1_000))
        // 真机上那句话的例子 ✓：2 分 13 秒 ✓
        assertEquals("2 分 13 秒", retryElapsedText(nowMs = 134_000, sinceMs = 1_000))
    }

    /**
     * ⚠️ **还没开始重试时（`sinceMs = 0`）返回空串** ✗✓ ——
     * 调用方据此**整段不显示** ✓（而不是显示"已试 0 秒"那种像坏了的字 ✓）。
     */
    @Test
    fun `还没开始时返回空串`() {
        assertEquals("", retryElapsedText(nowMs = 999_999, sinceMs = 0))
    }

    /**
     * ⚠️ **时钟倒退（或起点在未来）不许出现负数** ✗✓ ——
     * 那会显示成"-3 秒" ✓，用户只会以为这软件坏了 ✓。
     */
    @Test
    fun `时钟倒退也不出负数`() {
        val t = retryElapsedText(nowMs = 1_000, sinceMs = 9_000)
        assertEquals("0 秒", t)
        assertTrue(!t.contains("-"), "出现负数了：$t ✗")
    }
}
