package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.Capturer
import dev.aircontrol.daemon.screen.Capturers
import dev.aircontrol.daemon.screen.FrameEncoders
import dev.aircontrol.daemon.screen.ScreenStreamer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **换采集器之后，整条流还得能跑** ✓✓（2026-09-25 加）。
 *
 * 为什么单独写它 ✓：这是"省流量模式整条黑掉"那个坑的**翻版** ✓ ——
 * 2026-09-24 实测过：请求 640 宽、实际帧还是 1280 宽 ✗ → `TileDiffer` 判"帧大小不符" ✗ →
 * 连续失败 3 次 → **整条流断掉** ✓。所以**换采集器时必须把 `TileDiffer` 一起换掉** ✓
 * （它是按尺寸建的 ✓）；只换采集器、不换 differ ✗ → 下一帧就"大小不符" ✓。
 *
 * 这里用**假采集器** ✓（真采集要看机器有没有权限 ✓、还要看它今天心情 ✓）：
 * 换一个**尺寸不同**的采集器 ✓，然后断言 `next()` **照样出帧** ✓✓。
 */
class StreamerRecreateTest {

    /** 假采集器：尺寸可控、内容可控，还能记账"有没有被关掉" ✓。 */
    private class FakeCapturer(override val width: Int, override val height: Int) : Capturer {
        var closed = false
        var frames = 0
        override val backend = "fake-${width}x$height"
        override fun capture(): IntArray {
            frames++
            return IntArray(width * height) { it or 0xFF000000.toInt() }
        }
        override fun close() { closed = true }
    }

    private fun jpeg() = FrameEncoders.select(listOf("jpeg"), quality = 0.5f)!!.first

    @Test
    fun `换了尺寸不同的采集器之后，下一帧照样出得来`() {
        val big = FakeCapturer(320, 200)
        val small = FakeCapturer(160, 100)
        ScreenStreamer(big, jpeg()).use { s ->
            assertEquals(320, s.width, "一开始是大的 ✓")
            assertTrue(s.next() != null, "第一帧要出得来（首帧整屏 ✓）")

            val why = s.recreateCapturer { Capturers.Selection(small, "测试用的新采集器") }
            assertEquals("测试用的新采集器", why, "要把新后端的说明带回去（好打日志 ✓）")
            assertEquals(160, s.width, "换完就该是新尺寸 ✓")
            assertEquals("fake-160x100", s.backend, "后端名也要跟着换 ✓")

            // 🔴 **这条就是回归**：differ 若还按 320x200 收 ✗，这里会抛"帧大小 16000 与 320x200 不符" ✗✓
            assertTrue(s.next() != null, "**换完之后下一帧必须照样出得来** ✓（differ 要跟着换 ✓）")
            assertTrue(big.closed, "**旧的采集器要关掉** ✓（不然 macOS 上会一直占着采集流 ✓）")
        }
    }

    @Test
    fun `重建失败时不该把旧的弄坏`() {
        val old = FakeCapturer(64, 48)
        ScreenStreamer(old, jpeg()).use { s ->
            val threw = runCatching { s.recreateCapturer { throw java.io.IOException("重建失败（假装）") } }
            assertTrue(threw.isFailure, "失败要抛出来给调用方处理 ✓")
            assertEquals(64, s.width, "**失败时旧的采集器要留着** ✓（不能把还能用的弄丢 ✓）")
            assertTrue(s.next() != null, "而且旧的还得能出帧 ✓")
        }
    }
}
