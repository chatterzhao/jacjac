package dev.aircontrol.app.session

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH

/**
 * iOS 侧：**CommonCrypto** 的 `CC_SHA256` ✓。
 *
 * ⚠️ **为什么是 CommonCrypto 而不是 CryptoKit** ✗✓：CryptoKit 是 **Swift 框架** ✓，
 * Kotlin/Native 的 cinterop **看不到它** ✗（它没有 C 头文件 ✓）；
 * 而 CommonCrypto 是**C 接口** ✓，Kotlin/Native 直接就有（`platform.CoreCrypto` ✓）。
 * 算法完全一样（都是 SHA-256 ✓）⇒ 与 daemon、与 Android 算出来的指纹**逐字节一致** ✓。
 *
 * ⚠️ **空输入要单独处理** ✗✓：`bytes.addressOf(0)` 在**空数组**上会抛 ✗
 *（`usePinned` 里没东西可钉 ✓）—— 而空证书理论上到不了这里 ✓，但"理论到不了"不该
 * 变成一次崩溃 ✗ ⇒ 空的时候把 `data` 传 `null` ✓（C 那边收 null ＋ 长度 0 是合法的 ✓）。
 */
@OptIn(ExperimentalForeignApi::class)
internal actual fun sha256Digest(bytes: ByteArray): ByteArray {
    val out = ByteArray(CC_SHA256_DIGEST_LENGTH)
    out.usePinned { o ->
        val md = o.addressOf(0).reinterpret<kotlinx.cinterop.UByteVar>()
        if (bytes.isEmpty()) {
            CC_SHA256(null, 0u, md)
        } else {
            bytes.usePinned { b ->
                CC_SHA256(b.addressOf(0), bytes.size.convert(), md)
            }
        }
    }
    return out
}
