package dev.aircontrol.app.update

import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString

/**
 * iOS 侧打开外部链接。
 *
 * ⚠️ **用 `openURL:options:completionHandler:`，不用那个老的 `openURL:`** ✗✓：
 * 老的那个在 iOS 10 就废弃了 ✓，而且在**扩展/非前台上下文**里调用会被系统拒绝 ✓。
 *
 * 打不开就打不开 ✓（URL 非法 ⇒ 直接返回 ✓，不把 App 带崩 ✓）——
 * 与 Android 那份同一条规矩 ✓（那边是"设备上可能没有浏览器" ✓，这边是"URL 不合法" ✓）。
 */
actual fun openUrl(url: String) {
    val nsUrl = NSURL.URLWithString(url) ?: return
    UIApplication.sharedApplication.openURL(
        nsUrl,
        options = emptyMap<Any?, Any>(),
        completionHandler = null,
    )
}

/** 跳到**本应用**的系统设置页（通知被关掉时给用户一条照着走的路 ✓，见 [isNotifyAllowed] ✓）。 */
internal fun openAppSettings() {
    val nsUrl = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
    UIApplication.sharedApplication.openURL(
        nsUrl,
        options = emptyMap<Any?, Any>(),
        completionHandler = null,
    )
}

actual fun canInstallApk(): Boolean = false

actual fun openUnknownSourcesSettings() = Unit

/** iOS 不允许应用内安装 APK；返回 FAILED，调用方回退到 `openUrl`（App Store / 下载页）。 */
actual suspend fun installApkFromUrl(
    url: String,
    expectedSha256: String,
    onProgress: (Int) -> Unit,
): ApkInstallResult = ApkInstallResult.FAILED
