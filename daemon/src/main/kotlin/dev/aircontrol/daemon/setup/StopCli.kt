package dev.aircontrol.daemon.setup

import dev.aircontrol.daemon.InstanceHome
import dev.aircontrol.daemon.getOption

/**
 * `daemon stop` —— 把这个实例目录里那个服务进程停掉。
 *
 * ## 为什么必须有它（用户 2026-09-28：「**防止进程泄露**」）
 *
 * 之前「停服务」只有两条路：桌面窗口里点一下，或者自己去 `ps` 找到 pid 再 `kill`。
 * 而**发布脚本**要「每次打包后重启正式那个」—— 没有一句能脚本化的停服命令，
 * 就只能写 `lsof -tiTCP:8080 | xargs kill` 这种 —— 那会**误杀别的**占用该端口的进程。
 *
 * 现在：读 `service.pid`（那是服务自己写的自述）⇒ **只停它自己**。
 *
 * ⚠️ 和 `daemon setup` / `daemon deps` 一样，**这是服务端本地入口，不是 `/ws` 上的消息** ——
 * 它能杀进程，不能由远程设备触发。
 *
 * 退出码：0 = 停掉了；1 = 本来就没在跑（或记录过期，已顺手清掉）。
 */
object StopCli {

    fun run(args: Array<String>): Int {
        args.getOption("--home")?.let { h ->
            InstanceHome.set(java.nio.file.Path.of(h).toAbsolutePath())
        }
        val pidFile = InstanceHome.file(dev.aircontrol.daemon.desktop.ServiceStatus.FILE_NAME)
        val rec = dev.aircontrol.daemon.desktop.ServiceStatus.read(pidFile)
        if (rec == null) {
            println("not running（没有 ${pidFile}）")
            return 1
        }
        if (!dev.aircontrol.daemon.desktop.ServiceStatus.pidAlive(rec)) {
            // 记录还在、进程没了 ⇒ 这是**过期记录**，顺手清掉（不然下次 status 会说"stale"）
            runCatching { pidFile.delete() }
            println("stale pid=${rec.pid} —— 进程已经不在，记录已清掉")
            return 1
        }
        // 先礼：SIGTERM，给它时间自己收尾（关连接、写日志、退 tmux 子进程）
        ProcessHandle.of(rec.pid).ifPresent { it.destroy() }
        var waited = 0
        while (dev.aircontrol.daemon.desktop.ServiceStatus.pidAlive(rec) && waited < 10_000) {
            Thread.sleep(200)
            waited += 200
        }
        if (dev.aircontrol.daemon.desktop.ServiceStatus.pidAlive(rec)) {
            // 后兵：10 秒还不退 ⇒ 强杀，并且**如实说**（别让人以为它是自己退的）
            ProcessHandle.of(rec.pid).ifPresent { it.destroyForcibly() }
            println("强杀 pid=${rec.pid}（它 10 秒内没自己退）")
        } else {
            println("已停 pid=${rec.pid} port=${rec.port} version=${rec.version.ifBlank { "未知" }}")
        }
        return 0
    }
}
