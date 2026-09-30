@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.aircontrol.app.util

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.staticCFunction
import platform.Foundation.NSLock

/**
 * **iOS 侧的真解** ✓✓（2026-09-30 加 ✓）：把 block 排到 Kuikly **自己那条 context 线程**上。
 *
 * ## 为什么不能"切主线程" ✗
 *
 * Kuikly iOS 的断言是 `NSThread.currentThread == gContextThread` ✓ ——
 * `gContextThread` 是它**自己起的一条线程**（`p_contextThreadMain` ✓），
 * **既不是主线程、也不是随便哪条后台线程** ✗✗。
 * ⇒ 我试过切主队列，**照崩不误** ✗（那条弯路记在 `app/iosApp/README.md` 里 ✓）。
 *
 * ## 用的是 Kuikly 自己给的 C 桥 ✓
 *
 * 渲染器 `core-render-ios/Thread/KuiklyRenderThreadBridge.h` 里写着 ✓：
 * ```c
 * /// C-callable: Schedule a task on the Kuikly context queue for the given pagerId.
 * FOUNDATION_EXPORT void com_tencent_kuikly_ScheduleContextTask(
 *         const char *pagerId, void (*onSchedule)(const char *pagerId));
 * FOUNDATION_EXPORT bool com_tencent_kuikly_IsCurrentOnContextThread(const char *pagerId);
 * ```
 * 而 `core-cinterop-kuikly` **已经把它导给 Kotlin 了** ✓
 *（在 klib 里能搜到 `com_tencent_kuikly_ScheduleContextTask` ✓）。
 *
 * ## 为什么要"槽" ✗✓
 *
 * 那个回调是 **C 函数指针** ✓ —— Kotlin 的 lambda **捕获不了** ✗
 * ⇒ 只能：**平台侧把 block 放进槽 ✓ → 静态回调在 context 线程上把槽取走执行** ✓。
 * 那正是 `docs/kuikly-thread-discipline.md` 里"**放槽 ＋ 轮询**"的老办法 ✓ ——
 * 只不过这里不用轮询 ✓：Kuikly 直接给了"排到它线程上"的入口 ✓。
 *
 * ## ⚠️ 踩过的两个坑（都记下来 ✓）
 *
 * ① **别用 `pthread_mutex_t` ＋ `PTHREAD_MUTEX_INITIALIZER`** ✗ ——
 *    那是个**宏** ✓，cinterop **导不出来** ✓（`Unresolved reference` ✓）。
 *    ⇒ 改用 `NSLock`（ObjC 类 ✓，从 Kotlin/Native 用起来干净 ✓）。
 * ② **出了锁再执行任务** ✗✓：任务里可能又调 `postToKuikly` ✓，持着锁跑会**自锁** ✓。
 */
private val slotLock = NSLock()
private val slot = ArrayDeque<() -> Unit>()

/** context 线程上被调用 ✓：把槽里的任务**全部**取走执行 ✓。 */
private val drainSlot = staticCFunction { _: CPointer<ByteVar>? ->
    slotLock.lock()
    val take = mutableListOf<() -> Unit>()
    while (slot.isNotEmpty()) take += slot.removeFirst()
    slotLock.unlock()
    // ⚠️ 出了锁再跑 ✓（见 KDoc 坑② ✓）
    take.forEach { runCatching { it() } }
}

internal actual fun postToKuikly(block: () -> Unit) {
    // 已经在 context 线程上 ⇒ **直接跑** ✓（省一次跨线程，也别无谓排队 ✓）
    if (com.tencent.kuikly.com_tencent_kuikly_IsCurrentOnContextThread(null)) {
        block()
        return
    }
    slotLock.lock()
    slot.addLast(block)
    slotLock.unlock()
    com.tencent.kuikly.com_tencent_kuikly_ScheduleContextTask(null, drainSlot)
}
