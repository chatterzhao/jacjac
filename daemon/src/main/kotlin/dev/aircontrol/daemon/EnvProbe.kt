package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。



internal fun DaemonServer.agentCwd(): String {        cwd?.takeIf { it.isNotBlank() }?.let { given ->
        if (java.io.File(given).isDirectory) return java.io.File(given).absolutePath
        // 不静默忽略 ✓：写错一个字母就悄悄换目录，属于"看起来成功了" ✗
        System.err.println("[daemon] --cwd 指向的不是目录，忽略它：$given")
    }
    return runCatching { tmux.describe(tmux.current).second }
        .getOrNull()
        ?.takeIf { it.isNotBlank() && java.io.File(it).isDirectory }
        ?: System.getProperty("user.home")
}


internal fun DaemonServer.apkVersion(): String {
    val name = apkPath?.let { java.io.File(it).name } ?: return ""
    // 取**最后一段**（`…-0.1.14.apk` 的 `0.1.14`），并要求整段恰好是 X.Y.Z。
    // 用宽松的正则去 substring 会把杂音也吃进来——实测：临时文件名
    // `…-9.9.97562672312437152541.apk` 解析出 `9.9.97562672312437152541`。
    // 严格匹配的代价是"读不出就返回空串"，而空串的效果是**手机跳过这个源**——
    // 这是安全的失败方向。
    val candidate = name.removeSuffix(".apk").substringAfterLast('-')
    return candidate.takeIf { Regex("""^\d+\.\d+\.\d+$""").matches(it) } ?: ""
}
