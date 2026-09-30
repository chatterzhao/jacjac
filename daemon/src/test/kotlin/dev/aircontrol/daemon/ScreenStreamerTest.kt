package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.Capturer
import dev.aircontrol.daemon.screen.Frame
import dev.aircontrol.daemon.screen.FrameEncoders
import dev.aircontrol.daemon.screen.FrameImages
import dev.aircontrol.daemon.screen.JpegEncoder
import dev.aircontrol.daemon.screen.ScreenFrameHeader
import dev.aircontrol.daemon.screen.ScreenStreamer
import dev.aircontrol.daemon.screen.ScreenTile
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 像素通道的编解码与流水线。用假采集器驱动，**完全不碰真实屏幕**——
 * 所以在无头环境（CI、Gradle 测试 JVM）里也能跑。
 */
class ScreenStreamerTest {

    private val w = 40
    private val h = 24

    /** 可以按需改像素的假采集器：像素通道的测试不该依赖屏幕录制权限。 */
    private class FakeCapturer(override val width: Int, override val height: Int) : Capturer {
        override val backend = "fake"
        var pixels = IntArray(width * height)
        var captures = 0
        override fun capture(): IntArray {
            captures++
            return pixels.copyOf()
        }
    }

    private fun streamer(fake: FakeCapturer) = ScreenStreamer(fake, JpegEncoder(0.8f), tileSize = 8)

    private val headerJson = Json { ignoreUnknownKeys = true }

    // ---------------------------------------------------------------- 流水线

    @Test
    fun `首帧整屏，无变化不发帧，改了才发`() {
        val fake = FakeCapturer(w, h)
        streamer(fake).use { s ->
            val first = assertNotNull(s.next(), "首帧必须发")
            val (h1, p1) = assertNotNull(ScreenStreamer.unpack(first))
            assertTrue(h1.full, "首帧必须标记 full，Client客户端据此重建画布")
            assertTrue(h1.tiles.isNotEmpty())
            assertTrue(p1.isNotEmpty())

            assertNull(s.next(), "像素没变就不该发帧——这是「无变化流量不涨」的兑现点")
            assertNull(s.next())

            fake.pixels[0] = 0x00FF00
            val third = assertNotNull(s.next(), "改了一个像素必须发帧")
            val (h3, _) = assertNotNull(ScreenStreamer.unpack(third))
            assertTrue(!h3.full)
            assertEquals(1, h3.tiles.size, "只改一个块，就该只发一个块")
            assertTrue(h3.seq > h1.seq, "seq 必须单调递增")
        }
    }

    @Test
    fun `请求关键帧后下一帧整屏重发`() {
        val fake = FakeCapturer(w, h)
        streamer(fake).use { s ->
            s.next()
            fake.pixels[5] = 0x123456
            val incremental = assertNotNull(s.next())
            assertTrue(!assertNotNull(ScreenStreamer.unpack(incremental)).first.full)

            s.requestFullFrame()
            fake.pixels[9] = 0x654321
            val full = assertNotNull(s.next())
            val (h, _) = assertNotNull(ScreenStreamer.unpack(full))
            assertTrue(h.full, "重置基线后必须整屏重发")
            assertEquals(0, h.tiles.single().x)
        }
    }

    @Test
    fun `每块载荷的位置与长度都落在载荷范围内`() {
        val fake = FakeCapturer(w, h)
        streamer(fake).use { s ->
            s.next()
            for (y in 0 until h) fake.pixels[y * w] = 0x00FF00
            val bytes = assertNotNull(s.next())
            val (header, payload) = assertNotNull(ScreenStreamer.unpack(bytes))
            assertTrue(header.tiles.isNotEmpty())
            for (t in header.tiles) {
                assertTrue(t.off >= 0 && t.len > 0, "块 $t 的偏移/长度非法")
                assertTrue(t.off + t.len <= payload.size, "块 $t 越界：载荷只有 ${payload.size} 字节")
            }
            // 块之间不能重叠——重叠说明合并逻辑算错了
            val sorted = header.tiles.sortedBy { it.off }
            for (i in 1 until sorted.size) {
                assertTrue(sorted[i].off >= sorted[i - 1].off + sorted[i - 1].len, "块区间重叠")
            }
        }
    }

    // ---------------------------------------------------------------- 编解码

    @Test
    fun `JPEG 编出来的块能解回原尺寸`() {
        val pixels = IntArray(w * h) { i -> if (i % 3 == 0) 0x336699 else 0xCCCCCC }
        val image = FrameImages.toImage(Frame(w, h, pixels))
        JpegEncoder(0.9f).use { enc ->
            val bytes = enc.encode(image.getSubimage(8, 8, 16, 16))
            assertEquals(JpegEncoder.ID, enc.id)
            val decoded = ImageIO.read(ByteArrayInputStream(bytes))
            assertNotNull(decoded, "编出来的必须是可解码的 JPEG")
            assertEquals(16, decoded.width)
            assertEquals(16, decoded.height)
        }
    }

    @Test
    fun `帧打包解包往返一致`() {
        val header = ScreenFrameHeader(
            seq = 7, full = false, width = w, height = h, encoding = "jpeg",
            tiles = listOf(ScreenTile(0, 0, 8, 8, 0, 4), ScreenTile(8, 0, 8, 8, 4, 3)),
        )
        val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7)
        val (back, body) = assertNotNull(ScreenStreamer.unpack(ScreenStreamer.pack(header, payload)))
        assertEquals(header, back)
        assertTrue(payload.contentEquals(body))
    }

    @Test
    fun `坏数据只返回 null，绝不抛异常`() {
        assertNull(ScreenStreamer.unpack(ByteArray(0)), "空数据")
        assertNull(ScreenStreamer.unpack(byteArrayOf(1, 2, 3)), "不足 4 字节")
        assertNull(ScreenStreamer.unpack(byteArrayOf(0, 0, 0, 99.toByte(), 1, 2)), "头长度超出实际数据")
        assertNull(
            ScreenStreamer.unpack(byteArrayOf(0, 0, 0, 3, '{'.code.toByte(), 'x'.code.toByte(), '}'.code.toByte())),
            "头不是合法 JSON",
        )
    }

    // ---------------------------------------------------------------- 编码协商

    @Test
    fun `编码协商——只在与Client客户端声明的交集里选`() {
        assertEquals(JpegEncoder.ID, FrameEncoders.select(listOf("jpeg"), 0.7f)?.first?.id)
        assertEquals(JpegEncoder.ID, FrameEncoders.select(listOf("webp", "jpeg"), 0.7f)?.first?.id)
        assertNull(FrameEncoders.select(listOf("webp"), 0.7f), "Client客户端只支持Server服务端没实现的档，必须失败而不是偷偷换格式")
        assertEquals(JpegEncoder.ID, FrameEncoders.select(emptyList(), 0.7f)?.first?.id, "不声明时用Server服务端默认")
        assertTrue(FrameEncoders.implementedIds().contains(JpegEncoder.ID))
    }
}
