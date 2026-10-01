package dev.aircontrol.app.session

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.Foundation.NSURLAuthenticationMethodServerTrust
import platform.Foundation.NSURLCredential
import platform.Foundation.NSURLSessionAuthChallengeCancelAuthenticationChallenge
import platform.Foundation.NSURLSessionAuthChallengePerformDefaultHandling
import platform.Foundation.NSURLSessionAuthChallengeUseCredential
import platform.Foundation.credentialForTrust
// ⚠️ `serverTrust` 是 **`NSURLProtectionSpace` 的分类属性** ✓ ⇒ Kotlin/Native 把它变成
//    一个**扩展属性** ✓，**必须显式 import** ✗✓（不 import 的话报的是
//    `Unresolved reference 'serverTrust'` ✓ —— 看起来像"这个类没这个属性" ✗，其实是没导入 ✓）。
import platform.Foundation.serverTrust
import platform.Security.SecCertificateCopyData
import platform.Security.SecTrustGetCertificateAtIndex
import platform.Security.SecTrustRef
import platform.posix.memcpy

/**
 * iOS 侧：用 **Darwin** 引擎（iOS 上只有它 ✓），并在给了指纹时**只认那张证书** ✓。
 *
 * ## 怎么"只认那张"（和 Android 那套的对应关系）
 *
 * Android 是装一个自定义 `X509TrustManager` ✓；iOS 没有那个东西 ✗ ——
 * 走的是 `NSURLSession` 的 **challenge 回调** ✓：
 * 服务器出示证书时问我们"信不信" ✓，我们**自己比对指纹** ✓，不信就
 * `NSURLSessionAuthChallengeCancelAuthenticationChallenge` ✓（直接掐掉这次连接 ✓）。
 *
 * ⚠️ **两边都刻意"不做证书链校验"** ✓✓（理由见 common 侧那份的 KDoc ✓）：
 * 自签证书**本来就没有链** ✓，全靠指纹 ✓ —— 这不是省事 ✓，是设计 ✓：
 * 配对那一刻人已经通过连接串把指纹带过来了 ✓，**那就是信任的起点** ✓。
 *
 * ⚠️ **待实测** ✗（如实记 ✓）：这一段**还没在真机上跑过一次** ✓（2026-09-30 ✓）——
 * 它需要"一台跑着Server服务端的 Mac ＋ 模拟器里的 App" ✓ 才能验 ✓。
 * 拿到那个环境后必须实测三件 ✓：
 * ① **指纹对 → 连得上** ✓（正常路径不能被自己掐掉 ✗）；
 * ② **指纹错 → 连不上，而且界面说的是"指纹不匹配"** ✓（不是一句裸的 `EOFException` ✗ ——
 *    那正是 Android 那边踩过的坑 ✓：异常被 TLS 层包没了 ✓，所以两边都要**先留记号再抛** ✓）；
 * ③ **不给指纹时行为不变** ✓（走默认处理 ✓）。
 */
@OptIn(ExperimentalForeignApi::class)
actual fun airWebSocketClient(pinnedFingerprint: String): HttpClient = HttpClient(Darwin) {
    if (pinnedFingerprint.isNotBlank()) {
        engine {
            // ⚠️ Ktor 3.0.3 的 `ChallengeHandler` **没有** `credential` 参数 ✗✓
            //（老版本有 ✓，照老版本写会编译不过 ✓）—— 签名见 Ktor 源码
            // `ktor-client-darwin/…/DarwinClientEngineConfig.kt` ✓。
            handleChallenge { _, _, challenge, completionHandler ->
                val space = challenge.protectionSpace
                if (space.authenticationMethod != NSURLAuthenticationMethodServerTrust) {
                    // 不是"服务器证书"这一类（比如 HTTP Basic ✓）⇒ 交回系统默认 ✓，别自作主张 ✗
                    completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
                    return@handleChallenge
                }
                val trust = space.serverTrust
                val actual = trust?.let { fingerprintOfTrust(it) }
                if (actual != null && actual.equals(pinnedFingerprint, ignoreCase = true)) {
                    // 指纹对上了 ✓ ⇒ 就用这次 TLS 凭据继续 ✓
                    completionHandler(
                        NSURLSessionAuthChallengeUseCredential,
                        NSURLCredential.credentialForTrust(trust),
                    )
                } else {
                    // ⚠️ **先留记号，再掐** ✓（与 Android 那份同一条规矩 ✓✓）：
                    // 掐掉之后异常会被 TLS 层包成什么都说不准 ✓ —— 实测 Android 上Client客户端
                    // 最后只看到一个**没有 cause 的裸 EOFException** ✗，与"连接码不对"完全一样 ✓。
                    // 不给记号的话，界面就只能瞎猜 ✓。
                    PinGuard.noteMismatch(
                        if (actual == null) "服务器没给证书（或读不到）"
                        else "期望 $pinnedFingerprint，实际 $actual",
                    )
                    completionHandler(NSURLSessionAuthChallengeCancelAuthenticationChallenge, null)
                }
            }
        }
    }
    install(WebSockets) { maxFrameSize = Long.MAX_VALUE }
}

/**
 * 从 `SecTrust` 里取出**服务器那张叶子证书**的 DER 字节 ✓。
 *
 * ⚠️ 用 `SecTrustGetCertificateAtIndex(trust, 0)` ✓ 而不是新的
 * `SecTrustCopyCertificateChain` ✓：后者要 iOS 15+ ✓，而且返回 `CFArrayRef`
 * 还得再 `CFArrayGetValueAtIndex` 转一次类型 ✓ —— 多两步、多两处会写错的地方 ✓。
 * 前者虽然被标了 deprecated ✓，但**照样能用** ✓，而且返回的就是 `SecCertificateRef` ✓。
 */
@OptIn(ExperimentalForeignApi::class)
private fun fingerprintOfTrust(trust: SecTrustRef): String? {
    val cert = SecTrustGetCertificateAtIndex(trust, 0) ?: return null
    val data = SecCertificateCopyData(cert) ?: return null
    val len = CFDataGetLength(data)
    if (len <= 0) return null
    val ptr = CFDataGetBytePtr(data) ?: return null
    val bytes = ByteArray(len.convert())
    bytes.usePinned { pinned ->
        // ⚠️ `memcpy` 要的是 `ULong` ✓，而 `CFDataGetLength` 给的是 `CFIndex`（= `Long` ✓）
        //   ⇒ 必须 `convert()` ✗✓（不转就是 `Argument type mismatch: actual type is 'Long',
        //   but 'ULong' was expected` ✓ —— 这类"数字类型对不上"在 Kotlin/Native 的 C 互操作里很常见 ✓）。
        memcpy(pinned.addressOf(0), ptr, len.convert())
    }
    return fingerprintOf(bytes)
}
