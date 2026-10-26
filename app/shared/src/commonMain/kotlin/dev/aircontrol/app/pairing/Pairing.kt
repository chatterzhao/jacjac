package dev.aircontrol.app.pairing

/**
 * 配对连接串（ADR-5）：`aircontrol://connect?host=…&port=…#pin=…`
 *
 * **秘密放 fragment**（`#` 之后）——参考实现的踩坑：fragment 不随请求发出，
 * 连接串被粘贴、截图、贴进聊天时少一层泄露面。非秘密（地址、端口）放 query。
 *
 * 二维码是**短期凭证**：码里的地址是生成那一刻的，换网络即失效，重新生成一张就好。
 */
data class PairingInfo(
    val host: String,
    val port: Int,
    val pin: String,
    /**
     * Server服务端证书的 SHA-256 指纹（形如 `AB:CD:…`）。空 = 这条连接串没带指纹 → 走明文。
     *
     * **带了就必须固定**：连上之后只认这一张证书，换了就拒连 ——
     * 那是自签证书也能防中间人的全部依据。见 docs/security.md。
     */
    val fp: String = "",
) {
    /** 设备 id 与手动添加保持一致（同一台机器不该被连两次）。 */
    val deviceId: String get() = "$host:$port"
}

/**
 * 解析连接串。**宽容**：扫码/粘贴/手输来的东西什么样都有，
 * 认不出来就返回 null 让上层提示，绝不抛。
 */
/**
 * 把**全角标点**折回半角 ✓✓（2026-10-26 加 ✓，E2E 真机实测 ✓）。
 *
 * 用户拿中文键盘粘/打连接串时，`.` 会变成 `。`、`:` 变成 `：` ✓ ⇒
 * 解析器认不出 ✓，界面只会说「这串认不出来」✗ —— 用户看着自己粘的**一模一样的串**发呆 ✓。
 * （文件路径那边 2026-10-25 修过同一个病 ✓，表也照那份 ✓。）
 */
internal fun foldFullWidthPunct(raw: String): String {
    val out = StringBuilder(raw.length)
    for (ch in raw) {
        // ⚠️ **空白一律丢掉** ✗✓（2026-10-26 实测 ✓）：中文输入法会在 `:` 和 `?` 后面
        //   插空格 ✓（粘出来的串是「aircontrol: //connect? host=…」✗）⇒
        //   只折全角还不够 ✓ —— 而 URL 里本来就不该有空白 ✓，直接去掉最省事 ✓。
        if (ch.isWhitespace()) continue
        out.append(
            when (ch) {
                '。' -> '.'
                '：' -> ':'
                '／' -> '/'
                '＃' -> '#'
                '？' -> '?'
                '＝' -> '='
                '＆' -> '&'
                '，', '、' -> ','
                '；' -> ';'
                '－' -> '-'
                '～' -> '~'
                else -> ch
            },
        )
    }
    return out.toString().trim()
}

fun parseConnectUri(raw: String): PairingInfo? {
    val text = foldFullWidthPunct(raw)
    if (!text.startsWith("aircontrol://", ignoreCase = true)) return null

    val body = text.substringAfter("://")
    // 只认 connect 这一个动作；别的（未来的 invite/…）先不开
    val action = body.substringBefore('?').substringBefore('#').trimEnd('/')
    if (action.isNotEmpty() && !action.equals("connect", ignoreCase = true)) return null

    val query = body.substringAfter('?', "").substringBefore('#')
    val fragment = body.substringAfter('#', "")

    // query 与 fragment 都当参数表读——哪边放什么都没关系，宽容优先
    val params = buildMap {
        listOf(query, fragment).forEach { part ->
            part.split('&').forEach { pair ->
                val key = pair.substringBefore('=', "").trim()
                val value = pair.substringAfter('=', "").trim()
                if (key.isNotEmpty() && value.isNotEmpty()) put(key.lowercase(), value)
            }
        }
    }

    val host = params["host"] ?: params["ip"] ?: return null
    val port = params["port"]?.toIntOrNull() ?: return null
    val pin = params["pin"] ?: return null
    if (port !in 1..65535 || pin.isBlank()) return null
    // 指纹是可选的（老连接串没有它）。**形状要校验**：它会被拿去和证书指纹逐位比，
    // 塞进一段乱七八糟的东西只会让"连不上"变成"看不懂为什么连不上"。
    val fp = (params["fp"] ?: "").uppercase().filter { it == ':' || it in "0123456789ABCDEF" }
    // ⚠️ **host 必须先校验形状**，因为它会被拼进 `ws://$host:$port/ws`。
    //
    // 这个 URI 来自**导出的 BROWSABLE 深链**：任何 app、以及网页上点一下链接，
    // 都能构造一条 `aircontrol://connect?host=...`。不校验的话，Client客户端会
    // 连到任意主机、把这台设备的稳定标识发过去，并接受Server服务端推来的终端/画面。
    if (!isValidHost(host)) return null

    return PairingInfo(host = host, port = port, pin = pin, fp = fp)
}

/**
 * host 是否是可以安全拼进 URL 的形式。
 *
 * 允许：IPv4、主机名、带方括号的 IPv6。
 * 拒绝：任何能改变 URL 结构或 authority 的字符（`/` `@` `?` `#` `:` 空格等）——
 * 例如 `evil.example/x` 或 `a@evil.example` 这种能把请求引到别处去的形式。
 */
private fun isValidHost(host: String): Boolean {
    if (host.isEmpty() || host.length > 253) return false
    if (host.startsWith("[") && host.endsWith("]")) {
        val inner = host.substring(1, host.length - 1)
        return inner.isNotEmpty() && inner.all {
            it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.'
        }
    }
    // 只认 ASCII 字母数字、点和横线；顺带挡掉首尾点和连续点
    if (!host.all { (it in 'a'..'z') || (it in 'A'..'Z') || it.isDigit() || it == '.' || it == '-' }) {
        return false
    }
    return !host.startsWith('.') && !host.endsWith('.') && !host.contains("..")
}
