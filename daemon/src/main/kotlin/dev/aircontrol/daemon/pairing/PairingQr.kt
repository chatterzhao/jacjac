package dev.aircontrol.daemon.pairing

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 配对：一键拉起，扫码即连（[docs/architecture.md] ADR-5）。
 *
 * 目标是把「输入 IP + 端口 + PIN」这件事干掉——那是 Phase 0 的临时手段。
 *
 * 两条来自参考实现的经验（见 [docs/references.md] 第 3 节）：
 * 1. **密钥放 URI fragment**（`#` 之后）。HTTP 请求不会把 fragment 发到网络，
 *    这里虽然是自定义 scheme、本就不上网，但把凭据放 fragment 能让连接串
 *    被随手粘贴、截图、贴进聊天时少一层泄露面；
 * 2. **二维码是短期会话凭证，不是长期配置**——码里写的是「此刻这台机器在这个网络里的地址」，
 *    换 Wi-Fi / 换热点后旧码即失效，重新生成一张就好。
 */
object PairingQr {

    /**
     * 拼装连接串。
     *
     * 非秘密（地址、端口）放 query，**秘密（PIN）放 fragment**。
     */
    fun connectUri(host: String, port: Int, pin: String, fp: String = ""): String {
        val base = "aircontrol://connect?host=$host&port=$port"
        // 证书指纹不是秘密（它就在证书里），所以放 query；
        // **秘密（PIN）仍然放 fragment** —— 别把两者混在一起。
        val fpPart = if (fp.isBlank()) "" else "&fp=$fp"
        return "$base$fpPart#pin=$pin"
    }

    /**
     * 挑一个「手机能连上的」本机地址。
     *
     * 优先 Tailscale（100.64.0.0/10，ADR-5 的虚拟局域网方案），
     * 其次是普通的对内 IPv4。loopback 永远不选——那是给本机自己用的。
     */
    fun advertiseHost(): String {
        val candidates = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { nic ->
                    nic.inetAddresses.toList()
                        .filterIsInstance<Inet4Address>()
                        .filter { !it.isLoopbackAddress }
                        .map { nic.name to it.hostAddress }
                }
        }.getOrDefault(emptyList())

        // Tailscale 的地址段是 100.64.0.0/10（CGNAT）
        val tailscale = candidates.firstOrNull { (name, ip) ->
            name.startsWith("tailscale") || ip.startsWith("100.") && ip.split('.')[1].toIntOrNull() in 64..127
        }
        return (tailscale ?: candidates.firstOrNull())?.second ?: "127.0.0.1"
    }

    /**
     * 渲染成终端里能直接扫的字符画。
     *
     * 用上下半块字符（`▀▄█`）把两行并作一行，高度减半——终端字符是高的，
     * 否则二维码在终端里会被拉成竖条。
     */
        /**
         * ★★ **画一张真位图二维码** ✓✓（2026-09-25 加，用户实测"**扫码没反应**" ✓）。
         *
         * 为什么必须换成位图 ✓：见 `PairingQrTest.ascii qr …` 那条测试 —— **ASCII 那张解不出来** ✗
         *（`NotFoundException` ✓，实测 ✓）。原因是几何上的 ✓：它用半块字符（`▀▄█`）把两行并作一行 ✓ →
         * 一个模块 = **一格宽 × 半格高** ✓，只有"格高 ≈ 2 × 格宽"时模块才是**方的** ✓；
         * 而格子的宽高比**由终端/窗口的字体决定** ✗，我们控制不了 ✓ ——
         * 换句话说那张字符画**能不能扫是碰运气** ✗，用户碰到的就是不能 ✓。
         *
         * 位图没这个问题 ✓：模块由我们按像素画 ✓，**必然是方的** ✓，大小也能定 ✓。
         */
        fun renderImage(text: String, targetSize: Int = 240, quietZone: Int = 4): java.awt.image.BufferedImage {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to quietZone,
            )
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
            val scale = ((targetSize + matrix.width - 1) / matrix.width).coerceAtLeast(1)
            val side = matrix.width * scale
            val img = java.awt.image.BufferedImage(side, side, java.awt.image.BufferedImage.TYPE_INT_RGB)
            for (y in 0 until side) {
                for (x in 0 until side) {
                    val on = matrix.get(x / scale, y / scale)
                    img.setRGB(x, y, if (on) 0x000000 else 0xFFFFFF)
                }
            }
            return img
        }

    fun renderAscii(text: String, quietZone: Int = 4): String {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to quietZone,
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)

        val sb = StringBuilder()
        var y = 0
        while (y < matrix.height) {
            for (x in 0 until matrix.width) {
                val top = matrix.get(x, y)
                val bottom = if (y + 1 < matrix.height) matrix.get(x, y + 1) else false
                sb.append(
                    when {
                        top && bottom -> '█'   // █ 上下都黑
                        top -> '▀'              // ▀ 只有上
                        bottom -> '▄'           // ▄ 只有下
                        else -> ' '
                    },
                )
            }
            sb.append('\n')
            y += 2
        }
        return sb.toString()
    }
}
