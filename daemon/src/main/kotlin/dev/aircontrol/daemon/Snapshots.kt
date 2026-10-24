package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import dev.aircontrol.daemon.protocol.AgentOption
import dev.aircontrol.daemon.protocol.Agents
import dev.aircontrol.daemon.protocol.Sessions
import dev.aircontrol.daemon.terminal.worthRemembering
import dev.aircontrol.daemon.terminal.mergeSessionList


internal fun DaemonServer.sessionSnapshot(): Sessions {
    val live = tmux.listSessions()
    // 只在**没见过**的时候去问它跑什么、在哪个目录。每个会话每次都 spawn
    // 几个 tmux 进程太贵，而档案记过一次就够了；我们自己"打开"的会话
    // 会在开的时候显式记一条更准的。
    val nowSec = System.currentTimeMillis() / 1000
    live.forEach { s ->
        if (registry.find(s.name) == null) {
            // ⚠️ **太新的不记** ✗✓（2026-09-28 加 ✓）：旁观到的会话里，
            // 有一类是**别人（测试/脚本）起的临时会话** ✓ —— 它们几秒后就没了 ✓，
            // 而记下来的那条会**永远留在用户档案里** ✗ ⇒ 抽屉里满屏「已结束」✗。
            // 判据用 **tmux 给的创建时间**（比"自己记第一次看到"更准 ✓）。见 worthRemembering ✓。
            if (!worthRemembering(s.createdSec, nowSec)) {
                if (s.createdSec > 0) {
                    println("[daemon] 会话 ${s.name} 才 ${nowSec - s.createdSec} 秒 ⇒ 先不记档（太新）")
                }
            } else {
                val (cmd, cwd) = tmux.describe(s.name)
                registry.remember(s.name, cmd, cwd)
            }
        }
    }
    return Sessions(items = mergeSessionList(live, registry.all()))
}


internal fun DaemonServer.agentSnapshot(): Agents {
    val available = agentProvider.available(::whichSucceeds).map { spec ->
        AgentOption(
            command = spec.command,
            label = spec.label,
            // 「支不支持结构化」由**Server服务端**判定并发给手机 ——
            // 手机不该自己去猜某个 CLI 支不支持 ACP（它也无从验证）
            acp = spec.hasStructured,
            promptImage = spec.promptImage,
            promptAudio = spec.promptAudio,
        )
    }
    println("[daemon] Agents ${available.size} 个：${available.joinToString { it.command }}")
    return Agents(available = available, current = tmux.currentCommand().orEmpty())
}
