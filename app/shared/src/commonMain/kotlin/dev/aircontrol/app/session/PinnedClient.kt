package dev.aircontrol.app.session

import io.ktor.client.HttpClient

/**
 * 建 WebSocket 用的 HTTP 客户端。
 *
 * [pinnedFingerprint] 非空时：**只信任指纹匹配的那张证书**。
 * 那是"自签证书也能防中间人"的全部依据 —— 不依赖任何 CA，也不需要域名。
 *
 * 为什么是 expect/actual：TLS 的信任链配置是**平台相关**的
 *（Android 上要配 CIO 引擎的 trustManager），而 [AirSession] 在 commonMain。
 */
expect fun airWebSocketClient(pinnedFingerprint: String): HttpClient

/**
 * 把证书算成 `AB:CD:…` 形式的 SHA-256 指纹。
 *
 * 与 daemon 侧 `TlsIdentity.fingerprintOf` **必须完全一致**（同样的算法、同样的大写冒号格式），
 * 否则两边算出来的永远不相等 —— 那会表现成"怎么都连不上"，而原因极难看出来。
 */
internal fun fingerprintOf(cert: ByteArray): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(cert)
        .joinToString(":") { "%02X".format(it) }
