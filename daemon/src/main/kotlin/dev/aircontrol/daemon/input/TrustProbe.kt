package dev.aircontrol.daemon.input

// ⚠️ **从 `MacHostInput.kt` 的 `MacHostInput` 里搬出来的** ✗✓。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`MacHostInput.xxx()` 照样调 ✓）。



    internal fun MacHostInput.isTrusted(): Boolean =
    runCatching { appServices?.AXIsProcessTrusted() == true }.getOrDefault(false)


    internal fun MacHostInput.diagnostics(): String =
    "click=${click.available}(${click.reason}) text=${text.available} " +
        "trusted=${isTrusted()} screen=${screen?.let { "${it.first}x${it.second}" } ?: "无"}"
