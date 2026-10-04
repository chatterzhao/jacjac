package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import io.ktor.websocket.WebSocketSession
import dev.aircontrol.daemon.DaemonServer.CredKind


internal fun DaemonServer.markAuthed(sess: WebSocketSession, deviceId: String?, cred: CredKind) {
    if (!deviceId.isNullOrBlank()) sessionDevices[sess] = deviceId
    sessionCred[sess] = cred
    connectedSince[sess] = System.currentTimeMillis() / 1000
    writeLiveDevices()
}


internal fun DaemonServer.constantTimeEquals(a: String, b: String): Boolean {
    val x = a.toByteArray()
    val y = b.toByteArray()
    if (x.size != y.size) return false
    var diff = 0
    for (i in x.indices) diff = diff or (x[i].toInt() xor y[i].toInt())
    return diff == 0
}
