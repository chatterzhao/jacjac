package dev.aircontrol.app.testutil

/**
 * ⚠️⚠️ **commonTest 里的格式化助手 —— 因为 `String.format` 是 JVM 专有** ✗✓（2026-10-01 加 ✓）。
 *
 * ## 为什么需要它 ✗
 *
 * 本仓的 `commonTest` 要**编到 iOS 去** ✓（`kotlin.test` ＋ `allTests` ✓）。
 * 而 `"%.2f".format(x)` ✓ / `"%02X".format(b)` ✓ 这些是 **JVM 的 `String.format`** ✗ ——
 * **Kotlin/Native 和 JS 上都没有** ✗✓。
 *
 * ⚠️ **而它是【悄悄坏的** ✗**】**：JVM 那份测试跑得好好的 ✓，
 * **只有 iOS 那份测试目标编不过** ✗ —— 实测有两处栽在这上面 ✓：
 * ```
 * TerminalBufferStyleTest.kt:155  Unresolved reference      ← "%02X".format(…)
 * ScreenQualityLevelTest.kt:155   Unresolved reference      ← "%.2f".format(…)
 * ```
 *
 * ## ⚠️ 为什么它【一直没被发现** ✗✓
 *
 * **`scripts/check-all.sh` 里没有编 iOS 那份测试** ✗ ⇒
 * **24/24 全绿 ✓，而 iOS 测试目标【根本编译不过** ✗】。
 * ⇒ 这正是本仓那句「**守卫说绿 ≠ 问题没了**」的又一个实例 ✓。
 *
 * ## 用法 ✓
 *
 * ```kotlin
 * assertEquals("1B 5B 41", TerminalKeys.bytes("up", null, false)!!.toHexSpaced())
 * assertTrue(upscale >= limit, "${level.label()} 只放大 ${upscale.asFixed2()} 倍")
 * ```
 *
 * ⚠️ **只给测试用** ✗ —— 放 `commonTest` ✓，别放进 `commonMain` ✓
 *（生产代码里真要格式化，该按各自的显示需要写 ✓，不是拿这个凑 ✗）。
 */

/** 两位大写十六进制 ✓（`0x1B` ⇒ `"1B"` ✓）—— 替掉 `"%02X".format(b)` ✗。 */
internal fun Int.asHex2(): String {
    val v = this and 0xFF
    val digits = "0123456789ABCDEF"
    return "${digits[v shr 4]}${digits[v and 0x0F]}"
}

/** 一串字节按空格分隔的十六进制 ✓（`1B 5B 41` ✓）—— 终端转义序列断言常用 ✓。 */
internal fun ByteArray.toHexSpaced(): String = joinToString(" ") { (it.toInt() and 0xFF).asHex2() }

/**
 * 保留两位小数 ✓ —— 替掉 `"%.2f".format(x)` ✗。
 *
 * ⚠️ **四舍五入用 `round`** ✓（不用"加 0.5 再截断"✗ —— 那对负数是错的 ✓，
 * 而这些数虽然都是正的，**写对了就不必每次再想一遍** ✓）。
 */
internal fun Double.asFixed2(): String {
    val scaled = kotlin.math.round(kotlin.math.abs(this) * 100.0).toLong()
    val sign = if (this < 0) "-" else ""
    return "$sign${scaled / 100}.${(scaled % 100).toString().padStart(2, '0')}"
}
