package dev.aircontrol.app.scan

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
    NotifyBridge.ask()
}
