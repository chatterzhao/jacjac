package dev.aircontrol.app.deeplink

import dev.aircontrol.app.util.postToKuikly

/**
 * **iOS 宿主的深链入口** ✓✓ —— 这是给 Swift 调的**唯一一个**函数 ✓。
 *
 * ## 为什么入口做在共享层，而不是在 Swift 里直接调 `DeepLink` ✗✓
 *
 * 因为 **Kuikly 的线程规矩** ✗：页面（含 `DeepLink.onArrive` 的回调 ✓）跑在
 * **Kuikly 自己的 context 线程**上 ✓，而 iOS 的 `onOpenURL` 是**主线程**回调 ✗
 * ⇒ 直接 `DeepLink.deliver(url)` 会让页面回调**在错误的线程上跑** ✗✓。
 *
 * ⇒ 规矩是「**先把活儿送回 context 线程**」✓（`postToKuikly` ✓）——
 * 而 `postToKuikly` 是 `internal` ✓、只在 `iosMain` 里 ✓
 * ⇒ 那就**把入口也放在 `iosMain`** ✓✓：线程规矩留在**一处** ✓，
 * **Swift 侧只负责"把字符串交上来"** ✓ —— 这正是原生层该干的事
 *（收集事件 ✓，不掺逻辑 ✓）。
 *
 * ⚠️ **与 Android 对称** ✓：Android 那边是
 * `Thread({ DeepLink.deliver(uri) }, "aircontrol-deeplink").start()` ✓
 *（Kuikly 在 Android 上"**不许在主线程**"✓，和 iOS 相反 ✓）——
 * 两端各按自己的规矩把 URI 送进去 ✓，**共用的是同一个 `DeepLink`** ✓✓。
 *
 * ⚠️ **`Info.plist` 里必须注册 `aircontrol` scheme** ✗✓（`CFBundleURLTypes` ✓），
 * 否则 iOS 根本不会把这个 URL 交给应用 ✓（实测：`simctl openurl` 报
 * `LSApplicationWorkspaceErrorDomain error 115` ✓ —— Android 有 `intent-filter` ✓，
 * iOS 这边**以前漏了** ✗）。
 */
fun deliverDeepLinkFromHost(uri: String) {
    postToKuikly { DeepLink.deliver(uri) }
}
