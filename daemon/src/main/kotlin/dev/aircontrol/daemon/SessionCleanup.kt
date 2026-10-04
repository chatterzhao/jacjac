package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import io.ktor.websocket.WebSocketSession
import dev.aircontrol.daemon.DaemonServer.CredKind
import kotlinx.coroutines.cancel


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


internal fun DaemonServer.closeSessionsByCred(kinds: Set<CredKind>, why: String) {
    val victims = sessionCred.entries.filter { it.value in kinds }.map { it.key }
    // ⚠️⚠️ **必须打这一行** ✓✓（2026-09-26 加 ✓）：原来 `victims.isEmpty()` 就【静默 return】✗ ⇒
    // 排查"切换时该断的没断"这类问题时，**分不清【没有匹配的会话】和【匹配了但没关掉】**
    //（实测：切到 perm 后连接数 `2 → 2` ✓，日志里一个字都没有 ✗ ⇒ 我无法下结论 ✓）。
    // 这一行把两件事分开 ✓：在册几条、种类是什么、匹配到几条、以及是谁触发的 ✓。
    println(
        "[daemon] 按凭据关连接：在册 ${sessionCred.size} 条 / 匹配 ${victims.size} 条" +
            "（要关的种类 ${kinds.joinToString("/")}）—— $why",
    )
    if (victims.isEmpty()) return
    for (sess in victims) {
        sessionCred.remove(sess)
        // 用 `cancel()` 而不是 `close()` ✓：后者是 **suspend** 的 ✗ ——
        // 而这里要能被**顶层线程**（临时码过期那条 ✓）调到 ✓。
        runCatching { sess.cancel() }
    }
    println("[daemon] 按连接码策略断开了 ${victims.size} 条连接 ✓（$why）")
}
