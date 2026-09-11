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
) {
    /** 设备 id 与手动添加保持一致（同一台机器不该被连两次）。 */
    val deviceId: String get() = "$host:$port"
}

/**
 * 解析连接串。**宽容**：扫码/粘贴/手输来的东西什么样都有，
 * 认不出来就返回 null 让上层提示，绝不抛。
 */
fun parseConnectUri(raw: String): PairingInfo? {
    val text = raw.trim()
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

    return PairingInfo(host = host, port = port, pin = pin)
}
