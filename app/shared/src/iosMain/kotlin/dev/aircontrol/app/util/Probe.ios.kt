package dev.aircontrol.app.util

import platform.Foundation.NSLog

/**
 * iOS 侧探针 ✓：走 **`NSLog`** ✗✓ ——
 * 这样 `xcrun simctl spawn <sim> log show --predicate 'eventMessage CONTAINS "[probe]"'` 才捞得到 ✓
 *（`println` 只到 stdout ✓，模拟器里读不到 ✗）。
 */
internal actual fun probeLog(msg: String) {
    NSLog("%s", msg)
}
