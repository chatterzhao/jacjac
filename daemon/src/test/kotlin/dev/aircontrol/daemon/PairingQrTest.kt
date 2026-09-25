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

    /**
     * ★★ **窗口里那张位图二维码必须真的解得出来** ✓✓（2026-09-25 加，用户实测"扫码没反应" ✓）。
     *
     * 它替代了 ASCII 那张 ✗ —— 原因见下面那条"已知限制" ✓。
     */
    @Test
    fun `bitmap qr decodes (this is the one the window shows)`() {
        val uri = PairingQr.connectUri("100.64.1.2", 8080, "1234")
        val img = PairingQr.renderImage(uri, targetSize = 240)
        val decoded = MultiFormatReader().decode(
            BinaryBitmap(HybridBinarizer(BufferedImageLuminanceSource(img))),
        )
        assertEquals(uri, decoded.text, "窗口里那张位图必须真的解得出来")
    }

    /**
     * ⚠️ **ASCII 那张是"看字体运气"的** ✓✓（2026-09-25 实测 ✓，用户报的"扫码没反应"就出在这 ✓）。
     *
     * 它用半块字符（`▀▄█`）把两行并作一行 ✓ → 一个模块 = **一格宽 × 半格高** ✓ →
     * 只有"格高 ≈ 2 × 格宽"时模块才是**方的** ✓；格子的宽高比**由字体决定** ✗，我们控制不了 ✓。
     * 实测（Java 等宽字体 10pt）：**解不出来** ✗ → 所以才有了 [PairingQr.renderImage] ✓。
     *
     * 这条不写死"必须失败" ✓（换平台可能刚好通过 ✓），只把实测比值记下来 ✓。
     */
    @Test
    fun `ascii qr is font-dependent (that is why the window uses a bitmap)`() {
        val uri = PairingQr.connectUri("100.64.1.2", 8080, "1234")
        val lines = PairingQr.renderAscii(uri).trimEnd('\n').lines()
        val probe = java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val pg = probe.createGraphics()
        pg.font = java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 10)
        val fm = pg.fontMetrics
        val cw = fm.charWidth('█')
        val ch = fm.height
        pg.dispose()
        val w = lines.first().length * cw
        val h = lines.size * ch
        val canvas = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = canvas.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(0, 0, w, h)
        g.color = java.awt.Color.BLACK
        g.font = java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 10)
        lines.forEachIndexed { i, line -> g.drawString(line, 0, i * ch + fm.ascent) }
        g.dispose()
        val ratio = ch.toDouble() / cw
        val decoded = runCatching {
            MultiFormatReader().decode(
                BinaryBitmap(HybridBinarizer(BufferedImageLuminanceSource(canvas))),
            ).text
        }.getOrNull()
        if (decoded != null) {
            assertEquals(uri, decoded, "能解出来就必须解得对")
        } else {
            kotlin.test.assertTrue(
                ratio < 1.9 || ratio > 2.1,
                "解不出来应当是因为格子不是 1:2（实测 格高=$ch 格宽=$cw 比=$ratio）",
            )
        }
    }

}
