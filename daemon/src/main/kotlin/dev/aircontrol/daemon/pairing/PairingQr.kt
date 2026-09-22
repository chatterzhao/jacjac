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
