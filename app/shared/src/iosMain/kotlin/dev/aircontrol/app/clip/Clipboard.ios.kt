package dev.aircontrol.app.clip

import dev.aircontrol.app.util.onMainThread
import platform.UIKit.UIPasteboard

/**
 * iOS 侧：`UIPasteboard.generalPasteboard`。
 *
 * ⚠️ **必须回主线程** ✗✓（2026-09-30 ✓）：`UIPasteboard` 与 UIKit 一样**只能在主线程碰** ✓，
 * 而 Kuikly 的页面回调**不保证在主线程** ✓（Android 那边 `ClipboardManager` 是系统服务、
 * 哪个线程都行 ✓，所以那份没有这层 ✗ —— **两边不一样，这一条是 iOS 独有的** ✓）。
 * 不派发的话表现是随机崩溃 / 偶尔没反应 ✓，而不是一句能读的错 ✗。
 */
actual fun copyToClipboard(text: String) {
    onMainThread {
        UIPasteboard.generalPasteboard.string = text
    }
}
