package dev.aircontrol.app.session

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager

/**
 * Android 侧：用 CIO 引擎，并在给了指纹时装一个**只认那张证书**的信任管理器。
 *
 * ⚠️ Android 上没有 iOS 那种 HTTP Client Engine，`CIO` 就是通用选择
 *（shared 的 androidMain 也依赖它，见 app/shared/build.gradle.kts）。
 */
actual fun airWebSocketClient(pinnedFingerprint: String): HttpClient = HttpClient(CIO) {
    if (pinnedFingerprint.isNotBlank()) {
        engine {
            https {
                trustManager = PinnedTrustManager(pinnedFingerprint)
            }
        }
    }
    install(WebSockets) { maxFrameSize = Long.MAX_VALUE }
}

/**
 * 只认指纹匹配的那张证书。
 *
 * 这里**不做证书链校验**（自签证书本来就没有链），全靠指纹 —— 这不是省事，
 * 是设计：配对那一刻人已经通过连接串把指纹带过来了，那就是信任的起点。
 */
private class PinnedTrustManager(private val expected: String) : X509TrustManager {

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val cert = chain?.firstOrNull() ?: throw CertificateException("服务器没给证书")
        val actual = fingerprintOf(cert.encoded)
        if (!actual.equals(expected, ignoreCase = true)) {
            // ⚠️ **先留记号，再抛。** 抛出去之后异常会被 TLS 层包成什么都说不准 ——
            // 实测Client客户端最后只看到一个**没有 cause 的裸 EOFException**，
            // 与"连接码不对"完全一样。不给记号的话，界面就只能瞎猜。
            PinGuard.noteMismatch("期望 $expected，实际 $actual")
            throw CertificateException(
                "证书指纹不匹配 —— 可能有人在中间。期望 $expected，实际 $actual",
            )
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
