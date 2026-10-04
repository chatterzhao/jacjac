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


internal fun DaemonServer.whichSucceeds(command: String): Boolean =
    // ⚠️ **要扫【扩展后的】PATH** ✗✓（2026-09-27 修 ✓）：
    // 默认那份 `PATH` 是**Server服务端自己继承来的** ✓，而它常被 launchd / ssh / 计划任务拉起 ✓
    // ⇒ **读不到 `~/.zshrc` 里那些用户级安装目录** ✗ ⇒
    // `opencode`（在 `~/.opencode/bin` ✓）这类**明明装着却列不出来** ✗。
    // 实测：那台机器上这些目录里一共 **98 个可执行** ✓（`~/.local/bin` 一个就 40 个 ✓）。
    // 详见 [CommandLookup.userBinDirs] 的表 ✓。
    CommandLookup.exists(command, path = CommandLookup.augmentedPath())
