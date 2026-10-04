package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。



internal fun DaemonServer.requestOrOpenScreenRecordingSettings() {
    // ⚠️⚠️ **先查，再决定要不要问** ✓✓（2026-09-25 改 —— 用户实测反馈 ✓：
    // "每次启动应用都要提示权限没有设置，但是打开对应地方 AirControl 又都是滑亮的" ✗✓、
    // "弹窗是很多个，要点好几次" ✗、"正常授权过就不应该重启服务就又要点" ✗）。
    // 病根 ✓：这个函数原来**无条件**去请求 ✗ —— 而 app 每次连上都发这一帧 ✓ → **每次启动都弹** ✓✓。
    // 正解是**先查、再决定要不要问** ✓ —— 那个 `if` 是关键 ✓：
    //   **已授权 → 绝不请求** ✓；只有真没授权、且**这一次是用户要的** → 才弹 ✓。
    //（查 ＝ `CGPreflightScreenCaptureAccess()` ✓；问 ＝ `CGRequestScreenCaptureAccess()` ✓。）
    val granted = dev.aircontrol.daemon.screen.ScreenCaptureKitCapturer.permissionGranted()
    if (granted == true) {
        println("[daemon] /screen 屏幕录制权限**已就位** ✓ —— 不再打扰你（已授权就不该再弹框 ✓）")
        return
    }
    if (screenPermissionAsked) {
        println(
            "[daemon] /screen 屏幕录制权限还没给 ✓（**这一轮已经问过了，不再重复弹框** ✗）——" +
                "真要开：系统设置 → 隐私与安全性 → 屏幕录制 → 勾上 AirControl ✓（给完重启Server服务端 ✓）。",
        )
        return
    }
    screenPermissionAsked = true
    val asked = runCatching { hostInput.requestScreenCaptureAccess() }.getOrElse { false }
    if (asked) {
        println("[daemon] /screen 屏幕录制权限已就位 ✓（不用再打开设置页了 ✓）")
        return
    }
    println(
        "[daemon] /screen 已经**请系统弹了授权框** ✓（屏幕上会问一次「允许 AirControl 录制屏幕」✓）——" +
            "点「允许」之后**重启Server服务端**即可 ✓。若那个框没出现／点了还是不行，" +
            "再去 系统设置 → 隐私与安全性 → 屏幕录制 里，把 **AirControl 那条用「−」删掉再加一次** ✓" +
            "（多半是旧记录匹配不上新版本 ✓）。",
    )
    // 兜底：把设置页也打开 ✓（用户想手动删掉旧记录时用得着 ✓）
    openScreenRecordingSettings()
}


internal fun DaemonServer.openScreenRecordingSettings() {
    val url = dev.aircontrol.daemon.screen.SCREEN_RECORDING_SETTINGS_URL
    val onMac = System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true)
    if (!onMac) {
        // 非 macOS 上没有这一页（Windows/Linux 的采集不走这个权限）→ **如实说** ✓，别假装打开了 ✗
        println("[daemon] /screen 这台机器（${System.getProperty("os.name")}）没有「屏幕录制」这一页 —— 采集不受这个权限管")
        return
    }
    val opened = runCatching {
        ProcessBuilder("/usr/bin/open", url).start().waitFor() == 0
    }.getOrDefault(false)
    if (opened) {
        println("[daemon] /screen 请用户去开权限（屏幕录制）：$url")
    } else {
        println("[daemon] /screen 打不开屏幕录制设置页 —— 手动去 系统设置 → 隐私与安全性 → 屏幕录制")
    }
}
