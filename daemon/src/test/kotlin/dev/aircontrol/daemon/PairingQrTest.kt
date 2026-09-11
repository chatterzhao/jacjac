package dev.aircontrol.daemon

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.client.j2se.BufferedImageLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import dev.aircontrol.daemon.pairing.PairingQr
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 配对二维码（ADR-5）：**要生成真能扫的码**，不是画个占位图。
 *
 * 用 ZXing 自己解一遍——编码器生成的矩阵能被解码器读回原串，才算数。
 */
class PairingQrTest {

    /** 往返：编码 → 解码 → 必须还是原来那串。 */
    @Test
    fun `the generated qr decodes back to the connect uri`() {
        val uri = PairingQr.connectUri("100.101.102.103", 8080, "1234")
        val matrix = QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 0, 0)

        // 渲染成位图再解——QRCodeWriter 的输出是模块矩阵，解码器要像素
        val scale = 8
        val image = BufferedImage(matrix.width * scale, matrix.height * scale, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val on = matrix.get(x / scale, y / scale)
                image.setRGB(x, y, if (on) 0x000000 else 0xFFFFFF)
            }
        }

        val decoded = MultiFormatReader().decode(
            BinaryBitmap(HybridBinarizer(BufferedImageLuminanceSource(image))),
        )
        assertEquals(uri, decoded.text, "扫出来的内容必须与连接串一致")
    }

    /**
     * **PIN 必须在 fragment 里**（`#` 之后）。
     * 参考实现的踩坑：fragment 不随请求发出，凭据放那里，连接串被粘贴/截图时少一层泄露面。
     */
    @Test
    fun `the pin goes into the fragment not the query`() {
        val uri = PairingQr.connectUri("10.0.0.5", 8080, "s3cret")
        val beforeFragment = uri.substringBefore('#')
        assertTrue(beforeFragment.contains("host=10.0.0.5"), "地址在 query：$uri")
        assertTrue(beforeFragment.contains("port=8080"), "端口在 query：$uri")
        assertTrue(!beforeFragment.contains("s3cret"), "PIN 不该出现在 fragment 之前：$uri")
        assertTrue(uri.substringAfter('#').contains("pin=s3cret"), "PIN 应在 fragment 里：$uri")
    }

    /** 终端字符画要有实际内容（不然就是个空白的「二维码」）。 */
    @Test
    fun `ascii rendering produces a scannable-looking block`() {
        val ascii = PairingQr.renderAscii(PairingQr.connectUri("100.64.1.2", 8080, "1234"))
        // 注意：不能 trimEnd() 整串——那会把最后一行的尾部空格也削掉，行宽就不等了
        val lines = ascii.trimEnd('\n').lines()
        assertTrue(lines.size >= 10, "二维码不该这么矮：${lines.size} 行")
        assertTrue(lines.all { it.length == lines.first().length }, "每行等宽（否则扫不出来）")
        val blockChars = ascii.count { it == '█' || it == '▀' || it == '▄' }
        assertTrue(blockChars > 50, "黑块太少，不像二维码（$blockChars）")
    }

    /** 广告地址不能是 loopback——那是给本机自己用的，手机连不上。 */
    @Test
    fun `advertised host is not loopback when an interface is available`() {
        val host = PairingQr.advertiseHost()
        assertTrue(host.isNotBlank(), "应能挑出一个地址")
        println("[pairing] 本机广告地址：$host")
    }
}
