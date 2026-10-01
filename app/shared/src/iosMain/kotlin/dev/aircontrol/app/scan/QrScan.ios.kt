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

