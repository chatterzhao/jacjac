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
 * 上一回**是不是因为证书指纹不匹配被拒**。
 *
 * ## 为什么需要这个记号（不是绕弯，是唯一可行的办法）
 *
 * 实测（把这一点钉住，免得以后有人"简化"掉）：证书不匹配时，
 * 客户端拿到的异常是
 *
 * ```
 * java.io.EOFException: Failed to parse HTTP response: the server prematurely closed the connection
 * ```
 *
 * —— **一个没有 cause 链的裸 EOFException**。而"连接码不对"产生的异常**一模一样**。
 * 也就是说：**光看异常，分不出"对面不是那台机器"和"码过期了"**。
 * 而这两件事该说的话完全不同（一个是安全事件，一个是去抄新码）。
 *
 * 所以只能由**信任管理器自己**在拒绝时留个记号，会话层失败后再来看一眼。
 */
object PinGuard {

    @Volatile
    private var mismatch: String? = null

    /** 信任管理器拒绝时调它。 */
    fun noteMismatch(detail: String) {
        mismatch = detail
    }

    /** 取走并清空 —— 一次性，避免上一次的记号污染下一次判断。 */
    fun takeMismatch(): String? {
        val m = mismatch
        mismatch = null
        return m
    }
}

/**
 * 把证书算成 `AB:CD:…` 形式的 SHA-256 指纹。
 *
 * 与 daemon 侧 `TlsIdentity.fingerprintOf` **必须完全一致**（同样的算法、同样的大写冒号格式），
 * 否则两边算出来的永远不相等 —— 那会表现成"怎么都连不上"，而原因极难看出来。
 */
internal fun fingerprintOf(cert: ByteArray): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(cert)
        .joinToString(":") { "%02X".format(it) }
