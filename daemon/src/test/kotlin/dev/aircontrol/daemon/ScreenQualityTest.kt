package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.FrameImages
import dev.aircontrol.daemon.screen.JpegEncoder
import dev.aircontrol.daemon.screen.ScreenQuality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 画质档位。
 *
 * 光"参数解析对了"证明不了省流量真的省 ✗ —— 所以这里**真的编一遍**：
 * 同一张图，三档各编一次，**字节数必须低 < 中 < 高** ✓。
 * 这条断言就是"这个杠杆真的有用"的证据 ✓，也是将来换编码器时的回归网 ✓。
 */
class ScreenQualityTest {

    @Test
    fun `档位解析：认得出 low 与 high，其余都当正常`() {
        assertEquals(ScreenQuality.LOW, ScreenQuality.of("low"))
        assertEquals(ScreenQuality.LOW, ScreenQuality.of("LOW"))
        assertEquals(ScreenQuality.LOW, ScreenQuality.of(" l "))
        assertEquals(ScreenQuality.HIGH, ScreenQuality.of("high"))
        assertEquals(ScreenQuality.NORMAL, ScreenQuality.of("normal"))
        // ⚠️ 认不出的值**不报错**：一个拼错的参数不该让屏幕流直接失败 ✗
        assertEquals(ScreenQuality.NORMAL, ScreenQuality.of(null))
        assertEquals(ScreenQuality.NORMAL, ScreenQuality.of(""))
        assertEquals(ScreenQuality.NORMAL, ScreenQuality.of("ultra"))
        assertEquals(ScreenQuality.NORMAL, ScreenQuality.of("0.1"))
    }

    /**
     * **编一遍看字节**：这是"省流量档真的省"的判据 ✓。
     *
     * 造一张有渐变和文字的图（纯色图三档都会压到差不多大，测不出差别 ✗）。
     */
    @Test
    fun `低档比高档小（同一张图实测字节数）`() {
        val w = 320
        val h = 200
        val argb = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            // 渐变 + 斜条纹：既不是纯色，也不是噪声（噪声三档都很大，区分度差）
            val stripe = if ((x + y) % 17 < 6) 60 else 0
            val r = (x * 255 / w + stripe).coerceAtMost(255)
            val g = (y * 255 / h + stripe).coerceAtMost(255)
            val b = ((x + y) * 255 / (w + h)).coerceAtMost(255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val frame = dev.aircontrol.daemon.screen.Frame(w, h, argb)
        val image = FrameImages.toImage(frame)

        val low = JpegEncoder(ScreenQuality.LOW).use { it.encode(image).size }
        val normal = JpegEncoder(ScreenQuality.NORMAL).use { it.encode(image).size }
        val high = JpegEncoder(ScreenQuality.HIGH).use { it.encode(image).size }
        println("[带外] 同一张 ${w}x$h：low=$low normal=$normal high=$high 字节")

        assertTrue(low < normal, "低档必须更小：low=$low normal=$normal")
        assertTrue(normal < high, "高档必须更大：normal=$normal high=$high")
        // 省流量档至少要省出 25% —— 否则这个档位没有存在意义（只降一点点的话，
        // 用户凭什么牺牲清晰度 ✗）
        assertTrue(
            low < normal * 0.75,
            "省流量档的收益太小（low=$low vs normal=$normal）—— 这样的话这个档位不值得存在",
        )
    }
}
