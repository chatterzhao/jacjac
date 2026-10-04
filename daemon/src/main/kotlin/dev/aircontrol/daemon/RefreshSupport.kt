package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import dev.aircontrol.daemon.integration.IntegrationSelector
import dev.aircontrol.daemon.pairing.PairingQr
import dev.aircontrol.daemon.desktop.ConnectCardFile
import java.nio.file.Path


internal fun DaemonServer.refreshConnectCardForCurrentMode() {
    val rows = connectCardRows
    if (rows.isEmpty()) return
    ConnectCardFile.write(
        // ⚠️ `write` 收的是 **File** 不是 Path ✓ —— 第一次漏了 `.toFile()` ✗，
        // 报错是 "Argument type mismatch: actual type is 'java.nio.…'" ✓（编译器的原话 ✓）。
        defaultHome().resolve(ConnectCardFile.FILE_NAME).toFile(),
        connectCode.current,
        rows,
        null,
        // ⚠️ **连接串也得跟着码重算** ✓✓（用户要求二维码 ✓）—— 不然窗口上那个二维码
        // 扫出来还是**旧码** ✗（"扫了连不上"是最难查的那种 ✓）。端口从地址行里拿 ✓。
        rows.firstOrNull()?.let {
            PairingQr.connectUri(PairingQr.advertiseHost(), it.port, connectCode.current, "")
        },
    )
}


internal fun DaemonServer.refreshIntegration(): Boolean {
    val selection = IntegrationSelector.select(requestedIntegration, tmux, hookEvidence)
    val next = selection.integration
    if (next == integration) return false
    integration = next
    println("[daemon] 接入层切换为 ${next.id}：${selection.reason}")
    return true
}


internal fun DaemonServer.refreshTmuxAvailability() {
    // 会话管理这个能力位也会跟着变 ✓ —— Server服务端自己那份 `integration` 要重算 ✓，
    // 免得Client客户端一直收到旧的 `tmux=false` ✓（"Server服务端没有 tmux"那条提示就是这么来的 ✓）。
    runCatching { tmux.refreshAvailability() }
    runCatching { refreshIntegration() }
}
