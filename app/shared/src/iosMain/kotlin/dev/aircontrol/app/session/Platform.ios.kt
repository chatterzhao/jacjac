package dev.aircontrol.app.session

import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970

/**
 * iOS 侧：单调时钟。
 *
 * ⚠️ **用 `NSDate` 而不是 `mach_absolute_time`** ✓（2026-09-30 ✓）：这个函数只用来算
 * **两次调用之间差了多少** ✓（心跳超时、重连退避 ✓），不需要"绝对时间"✓。
 * `NSDate` 受系统时钟调整影响 ✗，但我们比的是**同一次运行内**的两个读数 ✓ ——
 * 用户中途改系统时间那种情况，影响也只是"这一次退避算歪了" ✓，不值得为它引 mach 那套 ✓。
 *
 * （Android 那份是 `System.currentTimeMillis()` ✓，同样是墙钟 ✓ —— 两边行为一致 ✓。）
 */
internal actual fun nowMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
