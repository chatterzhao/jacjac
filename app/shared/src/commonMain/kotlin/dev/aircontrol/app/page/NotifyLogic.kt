package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `toast`（13 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.toast()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import com.tencent.kuikly.core.timer.setTimeout
import dev.aircontrol.app.notify.isNotifyAllowed
import dev.aircontrol.app.notify.isNotifyStateKnown


internal fun ConsoleCtx.toast(msg: String) {
    notice = msg
    noticeSeq += 1
    val gen = noticeSeq
    fadeNotice(from = 0f, to = 1f, steps = NOTICE_FADE_IN_STEPS, stepMs = NOTICE_FADE_IN_STEP_MS, gen = gen)
    setTimeout(pagerId, NOTICE_MS) {
        if (gen != noticeSeq) return@setTimeout
        fadeNotice(
            from = 1f, to = 0f,
            steps = NOTICE_FADE_OUT_STEPS, stepMs = NOTICE_FADE_OUT_STEP_MS, gen = gen,
        ) { if (gen == noticeSeq) notice = "" }
    }
}

internal fun ConsoleCtx.fadeNotice(
    from: Float,
    to: Float,
    steps: Int,
    stepMs: Int,
    gen: Int,
    onDone: () -> Unit = {},
) {
    var i = 0
    fun tick() {
        if (gen != noticeSeq) return                    // 被新消息顶掉了，停 ✓
        i += 1
        val t = i.toFloat() / steps.toFloat()
        noticeAlpha = from + (to - from) * t
        if (i >= steps) onDone() else setTimeout(pagerId, stepMs) { tick() }
    }
    setTimeout(pagerId, stepMs) { tick() }
}

internal fun ConsoleCtx.pollNotifyState() {
    setTimeout(pagerId, NOTIFY_POLL_MS) {
        if (!alive) return@setTimeout
        val known = isNotifyStateKnown()
        if (known != notifyKnown) notifyKnown = known
        val now = isNotifyAllowed()
        if (now != notifyAllowed) {
            notifyAllowed = now
            // 重新允许了：把"知道了"也复位，下次真被关掉还会提醒
            if (now) notifyHintDismissed = false
        }
        pollNotifyState()
    }
}
