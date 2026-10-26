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

/**
 * **把表单滚回顶部** ✓✓（2026-10-25 加 —— E2E 第一轮就抓到的真问题 ✓）。
 *
 * ## 症状
 *
 * 从首页点【+ 新建连接】/【手动连接】，表单打开时停在**底部** ✓：
 * 第一眼看到的是「连接码 / 证书指纹 / 还差：地址还没填」，而**地址栏在视野外** ✗
 * （证据：`/tmp/v-form.png`）。
 *
 * ## 真根因（**不是**"Scroller 记住了上次的偏移" ✗✓ —— 那是我的第一版猜测，错了 ✓）
 *
 * 仪表化之后（`println` + `simctl launch --console-pty`）看到：
 * ```
 * [ac-e2e] scrollFormToTop: 设 0（content=964.09 view=892.0）
 * [ac-e2e] scrollFormToBottom 被调用   × 3
 * ```
 * `LabeledField` 里 `ref { setText(value) }` 每次组合都会跑 ✓ ⇒ 每个字段各触发一次
 * `textDidChange` ✓ ⇒ 而它当时还调了 `onTap()` ✓ ⇒ **一次开表单 = 三次
 * `scheduleFormScroll()`** ✓ ⇒ 700ms 后三次"滚到底"把刚设好的 0 又拽回去 ✗。
 * 已在 `LabeledField.kt` 把 `textDidChange` 里的 `onTap()` 去掉 ✓（聚焦时的
 * `inputFocus { onTap() }` 保留 —— 那才是"键盘挡住按钮"真正要解决的场景 ✓）。
 *
 * ## 这一版为什么只设一次
 *
 * 去掉那三条迟到的滚动之后，400ms 时 `formScrollerRef` 已经就位 ✓（实测日志 ✓），
 * 设一次 0 就够 ✓。**不再堆重试** ✗ —— 重试只是掩盖根因，还会把用户自己滑的位置拽回去。
 */
internal fun ConsoleCtx.scrollFormToTop() {
    // 400ms：等设置浮层与表单建出来 / 展开到最终高度 ✓（同一帧设会被随后的布局覆盖 ✗）
    setTimeout(pagerId, 400) {
        runCatching { formScrollerRef?.view?.setContentOffset(0f, 0f, false) }
    }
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
