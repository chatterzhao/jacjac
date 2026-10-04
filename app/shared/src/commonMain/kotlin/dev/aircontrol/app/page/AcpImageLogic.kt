package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `addAcpImage`（26 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.addAcpImage()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import com.tencent.kuikly.core.timer.setTimeout
import dev.aircontrol.app.image.ImageBridge
import dev.aircontrol.app.image.startImagePick


internal fun ConsoleCtx.addAcpImage() {
    // 规则在 AcpImageRules 里 ✓（纯函数、有单测 ✓）—— 这里只管用 ✓
    AcpImageRules.limitNote(acpPendingImages.size)?.let {
        acpImageNote = it
        return
    }
    // ⚠️⚠️ **先问一句"接上了没"** ✗✓（2026-10-01 加 ✓）——
    // 以前这里**直接 start** ✓，而在没接上相册的设备上，
    // 那次选图会被 `ImageBridge` 当成"用户没选"✓ ⇒ **界面上一片安静** ✗，
    // 用户只会以为自己点歪了 ✓（和"点了但没选"分不出来 ✗）。
    // ⇒ **明说** ✓：这条提示比"静默空转到超时"有用得多 ✓。
    if (!ImageBridge.hasLauncher()) {
        acpImageNote = "这台设备上还没接上相册，选图用不了 ✗"
        println("[acp] ⚠️ ImageBridge 没有 launcher（宿主没注册）⇒ 这次选图不发起")
        return
    }
    acpImageNote = ""
    startImagePick()
    // ⚠️ **必须轮询，不能让平台回调直接回灌 Kuikly。**
    //
    // 相册回来的那条调用栈是 Activity 的，在那儿碰任何 Kuikly API
    //（连 `setTimeout` 都算）都会断言失败直接 FATAL —— 实测踩过两次，
    // 换成 `onPostResume` 交付也没用。所以平台侧只把结果放槽里，
    // 我们**在自己的事件循环里**去取。
    pollPickedImage(attempt = 0)
}

internal fun ConsoleCtx.removeAcpImage(index: Int) {
    if (index in acpPendingImages.indices) acpPendingImages.removeAt(index)
}

internal fun ConsoleCtx.pollPickedImage(attempt: Int) {
    setTimeout(pagerId, 200) {
        if (!alive) return@setTimeout
        if (!ImageBridge.hasResult()) {
            if (attempt < PICK_TIMEOUT_TICKS) pollPickedImage(attempt + 1)
            return@setTimeout
        }
        val picked = ImageBridge.takeResult() ?: return@setTimeout   // 取消：不打扰用户
        acpPendingImages.add(
            PendingImage(
                dataBase64 = picked.dataBase64,
                mimeType = picked.mimeType,
                label = "约 ${picked.approxBytes / 1024}KB",
            ),
        )
    }
}
