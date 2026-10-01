package dev.aircontrol.app.util

/**
 * **把一个 block 排到 Kuikly 的页面线程上去执行** ✓✓（2026-09-30 加 ✓）。
 *
 * ## 为什么非有它不可（这是 iOS 上"一连就崩"的解法 ✓）
 *
 * Kuikly 两边都有线程断言，但**规矩是反的** ✗✓：
 *
 * | 平台 | 断言 | 后台线程碰 Kuikly |
 * |---|---|---|
 * | Android | `assert(!isMainThread())` —— 只禁**主线程** ✓ | **允许** ✓ |
 * | iOS | `isContextQueue` ＝ `currentThread == gContextThread` —— 只认**它自己那条线程** ✗ | **崩** ✗ |
 *
 * ⇒ 于是像 `DeviceSession` 那些**跑在 Ktor/WebSocket 线程上**的回调 ✓
 *（改一个 `observable` 就会触发 Kuikly 更新 ⇒ 走到 native ✓）
 * **在 Android 上一路没事 ✓，在 iOS 上必崩** ✗✓ —— 同一份代码，两种命运 ✓。
 *
 * ## 用法
 *
 * ```kotlin
 * session.onState = { next, detail ->
 *     postToKuikly { state = next; status = detail; changed() }   // ← 包一层就对了 ✓
 * }
 * ```
 *
 * ## 为什么 actual 是"直接跑"而不是"也切线程"
 *
 * Android 那条 `actual` **就是直接跑** ✓ —— 因为 Android 上后台线程本来就允许 ✓，
 * 包一层等于**什么都没改** ✓ ⇒ **对 Android 零风险** ✓✓（不是"忘了改" ✗）。
 * ⚠️ 千万别顺手改成"切主线程" ✗ —— 那正好撞上 Android 的断言 ✓，会把好好的 Android 弄崩 ✓。
 */
internal expect fun postToKuikly(block: () -> Unit)
