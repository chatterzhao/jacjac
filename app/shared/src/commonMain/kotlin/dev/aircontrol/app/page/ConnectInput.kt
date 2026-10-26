package dev.aircontrol.app.page

/**
 * **连接表单的形状校验** ✓✓（2026-10-26 加 ✓，E2E 实测逼出来的 ✓）。
 *
 * ## 为什么要有它
 *
 * 实测（第三十八轮）：填表时焦点跑偏，PIN 的 `246835` 被追加进了地址栏 ⇒
 * 地址成了 `192.16848099246835` ✓ —— 而 App **照单全收** ✓，
 * 一路走到网络层，最后只回一句「连不上。检查地址和端口对不对…」✗。
 * 用户看着一句通用的失败提示，根本想不到是**自己多打了一位** ✓。
 *
 * 对比：**证书指纹**早就有 `isFingerprintShape` ✓（形状不对当场说 ✓、连都不连 ✓）——
 * 地址和端口是同一个表单里、同样"打错就必然连不上"的东西 ✗ ⇒ 用同一套规矩 ✓。
 *
 * ⚠️ 这里只做**形状**判断 ✓：**不判断"通不通"** ✗（那是网络的事 ✓）。
 * 判据保守一点：只要能是 IP 或主机名就放行 ✓，别把合法的 mDNS 名字挡掉 ✓。
 */
internal fun connectHostShapeError(host: String): String? {
    val h = host.trim()
    if (h.isEmpty()) return "地址不能为空"
    // IPv4：四段数字，每段 0..255
    val parts = h.split('.')
    if (parts.size == 4 && parts.all { it.isNotEmpty() && it.all(Char::isDigit) }) {
        for (p in parts) {
            val n = p.toIntOrNull() ?: return "地址里的 $p 不是数字"
            if (n > 255) return "地址里的 $p 超出 0~255"
        }
        return null
    }
    // 主机名/IPv4 混写：只允许**ASCII** 字母、数字、点、横线
    // ⚠️ 必须是 ASCII 判断 ✗✓：Kotlin 的 `isLetterOrDigit()` 对中文返回 true ✓
    //   ⇒ 用它会放行「主机.local」这种 ✗（单测当场抓到 ✓）。
    val okChars = h.all { c ->
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '.' || c == '-'
    }
    if (!okChars) return "地址只能用英文字母、数字、点、横线（中文/空格不行）"
    // 只由数字和点组成、却不是四段 ⇒ 几乎肯定是多点/少点（例如 192.16848099246835）
    if (h.all { it in '0'..'9' || it == '.' }) return "这不像 IP（点不对：要四段）"
    if (h.startsWith('.') || h.endsWith('.') || h.contains("..")) return "地址里的点不对"
    return null
}

/** 端口的形状：`1..65535` 的十进制 ✓（空 = 用默认值，交给调用方 ✓）。 */
internal fun connectPortShapeError(portText: String): String? {
    val t = portText.trim()
    if (t.isEmpty()) return null
    if (!t.all(Char::isDigit)) return "端口只能是数字"
    val n = t.toIntOrNull() ?: return "端口太大"
    if (n < 1 || n > 65535) return "端口要在 1~65535 之间"
    return null
}
