package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `scheduleFormScroll`（4 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.scheduleFormScroll()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import com.tencent.kuikly.core.timer.setTimeout


internal fun ConsoleCtx.scheduleFormScroll() {
    // 键盘有弹出动画；等它稳定再滚，否则算出来的可视高度还是旧的
    setTimeout(pagerId, 700) { scrollFormToBottom() }
}

internal fun ConsoleCtx.scrollFormToBottom() {
    setTimeout(pagerId, 0) {
        val scroller = formScrollerRef?.view ?: return@setTimeout
        runCatching {
            val contentH = scroller.contentView?.frame?.height ?: return@runCatching
            val viewH = scroller.frame.height
            // 键盘没缩进 viewH，所以它那一截要自己补
            val keyboardish = viewH * KEYBOARD_SCREEN_RATIO
            scroller.setContentOffset(
                0f,
                (contentH - viewH + keyboardish).coerceAtLeast(0f),
                false,
            )
        }
    }
}

internal fun ConsoleCtx.noteConnectError(key: String, reason: String) {
    val kept = connectErrors.filterNot { it.key == key }
    connectErrors.clear()
    if (reason.isNotBlank()) connectErrors.add(ConnError(key, reason))
    connectErrors.addAll(kept)
}

internal fun ConsoleCtx.openSettings() {
    connSectionOpen = false
    settingsOpen = true
}

internal fun ConsoleCtx.openAlias(aliasName: String) {
    if (aliasName.isBlank()) return
    openAgent(aliasName)
}

internal fun ConsoleCtx.scrollTranscriptToBottom() {
    setTimeout(pagerId, 0) {
        val scroller = acpScrollerRef?.view ?: return@setTimeout
        runCatching {
            // contentView 是可空的（视图还没建好时就是 null）—— 那就先不滚
            val contentH = scroller.contentView?.frame?.height ?: return@runCatching
            val viewH = scroller.frame.height
            val target = (contentH - viewH).coerceAtLeast(0f)
            scroller.setContentOffset(0f, target, false)
        }
    }
}
