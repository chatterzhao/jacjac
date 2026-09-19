package dev.aircontrol.app.clip

/**
 * 复制一段文本到系统剪贴板。
 *
 * ## 为什么是 expect/actual
 *
 * **剪贴板是平台能力**。Kuikly 核心（`core/src/commonMain`）里没有剪贴板 API——
 * 它的官方模块列表里也没有。所以跟扫码（`scan.QrScan`）一样，每端各写各的。
 *
 * ## 为什么用「桥」而不是直接调
 *
 * Android 上拿剪贴板要一个 **Context**。Kuikly 页面回调里能拿到的是
 * Application context（`ClipboardBridge.appContext`），够用；
 * 但为了不给 shared 模块引入平台依赖，还是走桥：
 * 宿主（`KuiklyRenderActivity`）在 onCreate 时把 context 放进来。
 *
 * 没注册就**静默失败**——复制不成不该让页面崩，用户顶多自己长按选中。
 */
object ClipboardBridge {
    /** 宿主注入的 context。 */
    var appContext: Any? = null
}

/** 把 [text] 放进系统剪贴板。 */
expect fun copyToClipboard(text: String)
