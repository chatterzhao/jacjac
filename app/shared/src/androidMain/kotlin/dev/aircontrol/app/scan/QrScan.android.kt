package dev.aircontrol.app.scan

/**
 * Android 侧：转交给宿主 Activity 注册的启动器。
 *
 * 具体调起相机、拿结果，都在 `KuiklyRenderActivity` 里（只有那里拿得到 Activity）。
 * 这里只做一层转发，**不引 zxing**——库依赖留在 app 模块，
 * shared 模块保持平台无关（将来 iOS / 鸿蒙各写各的 actual 即可）。
 */
actual fun startQrScan() {
    ScanBridge.start()
}

/**
 * Android 侧：转交给宿主 Activity —— 只有它拿得到 `requestPermissions`。
 *
 * 和 [startQrScan] 一样只做转发：**库/权限留在 app 模块**，shared 保持平台无关。
 */
actual fun askNotificationPermissionIfNeeded() {
    NotifyBridge.ask()
}
