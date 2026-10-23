package dev.aircontrol.app.util

import com.tencent.kuikly.core.render.android.scheduler.KuiklyRenderCoreContextScheduler

/**
 * Android：**排到 Kuikly 的 context 线程**（2026-10-23 修）。
 *
 * ## 为什么原来"直接跑"是错的
 *
 * 旧注释说 Android 只禁主线程（`assert(!isMainThread())`），后台线程碰 UI 是允许的。
 * **实测不是**：真机日志里每一条来自 WebSocket 读线程的回调都报
 * ```
 * ⚠️ Kuikly 线程校验失败：Callback function must create on context thread
 * ⚠️ Kuikly 线程校验失败：observable must access on context thread
 * ```
 * 后果不是崩溃，而是**状态更新被丢掉**：主 WS 已经收到 `Capabilities`，
 * `markAuthorized` 却没把 READY 传出去 ⇒ 界面永远停在「正在连接」；
 * 而服务端看起来一切正常（连接在、Ping 在）。
 *
 * ## 为什么用这个类
 *
 * `KuiklyRenderCoreContextScheduler` 是 Kuikly Android 渲染器自己的 context 调度器
 *（和 iOS 的 `ScheduleContextTask` 是同一层）。`scheduleTask(0, block)` 把任务排到
 * 那条线程上，正是 `setTimeout(pagerId, 0)` 背后做的事，但**不需要 pagerId**。
 *
 * ⚠️ 不要改成 `Handler(Looper.getMainLooper()).post`：Kuikly 的 context 线程
 * **不是主线程**，切主线程同样会撞断言。
 */
internal actual fun postToKuikly(block: () -> Unit) {
    runCatching {
        KuiklyRenderCoreContextScheduler.scheduleTask(0L, block)
    }.onFailure {
        // 调度器还没初始化（极早期）才走到这里；这时没有安全的 context 线程可用，
        // 直接跑至少不丢逻辑，但会留下日志方便定位。
        println("[kuikly] ⚠️ 排 context 线程失败，直接执行：${it::class.simpleName}: ${it.message}")
        block()
    }
}
