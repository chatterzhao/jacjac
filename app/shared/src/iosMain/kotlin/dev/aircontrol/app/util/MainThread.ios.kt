package dev.aircontrol.app.util

import platform.Foundation.NSThread
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/**
 * 把一段活派到**主线程**上跑 ✓（iOS 的 UIKit / 剪贴板 / 通知都要求主线程 ✓）。
 *
 * ⚠️ **已经在主线程时直接跑** ✓（不用 `dispatch_async` ✓）：那些 API 常常是从
 * 主线程的 Kuikly 回调里调过来的 ✓，绕一圈队列只会让"点一下"慢一帧 ✓，
 * 而且会让**异常顺序**变得难读（栈里插进一个队列 ✓）。
 */
internal fun onMainThread(block: () -> Unit) {
    if (NSThread.isMainThread) {
        block()
    } else {
        dispatch_async(dispatch_get_main_queue()) { block() }
    }
}
