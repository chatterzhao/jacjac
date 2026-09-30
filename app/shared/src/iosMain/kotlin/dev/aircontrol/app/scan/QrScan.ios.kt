package dev.aircontrol.app.scan

import dev.aircontrol.app.util.onMainThread
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNUserNotificationCenter

/**
 * iOS 侧：转交给宿主注册的启动器（与 Android 那份**同一个形状** ✓）。
 *
 * 真正调 AVFoundation 取景、解二维码在宿主 App 里（Swift 那侧 ✓）——
 * shared 模块保持平台无关 ✓，**不引任何扫码库** ✓。
 * 这也是 `QrScan.kt` 里那句注释当年就写下的意思 ✓：
 * 「库依赖留在 app 模块，将来 iOS / 鸿蒙各写各的 actual 即可」✓ —— 现在就是那个"将来" ✓。
 */
actual fun startQrScan() {
    ScanBridge.start()
}

/**
 * iOS 侧：**通知授权**要由宿主去要 ✓（`UNUserNotificationCenter.requestAuthorization` ✓）。
 *
 * ⚠️ 和 Android 那份的差别**如实记** ✓：Android 是在这里 `requestPermissions`（要 Activity ✓），
 * iOS 则是"请求一次、系统只弹一次" ✓ ⇒ 宿主那侧要注意**别每次启动都请求** ✗
 * （系统第二次开始就不弹了 ✓，用户只会觉得"没反应" ✓）。
 */
actual fun askNotificationPermissionIfNeeded() {
    // ⚠️⚠️ **以前这里只写了一句 `NotifyBridge.ask()`** ✗✓ —— 而那个 Bridge
    //   是"**等宿主注册**"的 ✓，**iOS 宿主从来没注册过** ✗（全仓搜不到
    //   `NotifyBridge.ask = …` ✓）。⇒ **iOS 上这个函数是空操作** ✗✓：
    //   而 `Notify.ios.kt` 只**读**授权状态（`getNotificationSettings` ✓）、
    //   **从不请求** ✗ ⇒ **iOS 的通知实际上一直没工作过** ✗。
    //
    // ⇒ 2026-09-30 改成**在这里把事做实** ✓✓ —— 这正是本文件上面 KDoc
    //   当年写下的那句话（"要由宿主去要" ✓），只不过**宿主就是这里** ✓。
    //
    // ⚠️ 为什么**不**改成 Kuikly 的 Module ✗✓：官方文档说得很清楚 ——
    //   **纯内置类型**（我们这个）**可以直接依赖平台能力** ✓，
    //   `expect/actual` **本身就是官方列出的机制之一** ✓（见
    //   `docs/DevGuide/thread-and-coroutines.md` 的"概念和术语"✓）；
    //   Module 是给**要动态化**的页面用的 ✓。**问题从来不是机制** ✗，
    //   而是这个 `actual` **没干活** ✗✓。
    //
    // ⚠️ **必须在主线程** ✓（`UNUserNotificationCenter` 是 UIKit 那一侧的东西 ✓），
    //   而调用方在 **Kuikly 线程** ✓ ⇒ 过一次 `onMainThread` ✓。
    // ⚠️ 系统**只弹一次** ✓：之后无论同意与否都不再弹 ✓ ⇒ 调用方要自己
    //   记住"问过了"（`ConsolePage` 里的 `notifyAskedOnce` ✓ 正是干这个的 ✓）。
    onMainThread {
        val opts = UNAuthorizationOptionAlert or UNAuthorizationOptionSound or
            UNAuthorizationOptionBadge
        UNUserNotificationCenter.currentNotificationCenter()
            .requestAuthorizationWithOptions(opts) { _, _ -> }
    }
}
