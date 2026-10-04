package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import io.ktor.websocket.WebSocketSession


internal fun DaemonServer.abortUploadsOf(session: WebSocketSession) {
    val mine = uploadSessions.keys.filter { it.first === session }
    if (mine.isEmpty()) return
    mine.forEach { key ->
        uploadSessions.remove(key)?.let { s ->
            runCatching { s.abort() }
            println("[daemon] 连接断开：在途上传已作废（${key.second}）")
        }
    }
}
