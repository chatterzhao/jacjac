package dev.aircontrol.daemon.desktop

import java.nio.file.Files
import java.nio.file.Path

/**
 * **"现在有几个 Client客户端 连着"** —— 服务写、浮窗读 ✓（2026-10-03 加 ✓）。
 *
 * ## 为什么要走文件 ✗✓
 *
 * 浮窗是**另一个进程** ✓（服务进程不许自己持有窗口 ✗ —— 见 [StatusFloater] 的注释 ✓），
 * 而它要知道"连了几个" ✓。三条路可选 ✓：
 * ```
 *   ① 让浮窗去连服务的 /ws 问       ✗ 要认证、要端口、服务慢的时候问不出来
 *   ② 让服务开个本机小接口           ✗ 多一个"能被本机连的口子"（本仓对这类很谨慎 ✓）
 *   ③ ★ 服务把数写进实例目录的一个小文件 ✓ 浮窗读它 —— 不联网 ✓、不开口子 ✓、坏了也只影响显示 ✓
 * ```
 * ⇒ 选 ③ ✓（和 `service.pid` / `admin.pid` / `connect.txt` **同一个路子** ✓）。
 *
 * ## 文件长什么样 ✓
 *
 * **一行、就一个数** ✓（人能 `cat` 着看 ✓，坏行一律当"不知道" ✓ —— 不拿半条记录去猜 ✗）。
 */
object ConnectCount {

    const val FILE_NAME: String = "clients.count"

    /** 写文件用 ✓（同时保证单测能逐字比对 ✓）。 */
    fun render(n: Int): String = n.toString()

    /**
     * 解一行 ✓；坏行 / 负数一律 null ✓（**当作"不知道"** ✓，别当成 0 ✗ ——
     * "不知道"要能显示出来 ✓，冒充 0 就是撒谎 ✗）。
     */
    fun parse(text: String): Int? =
        text.trim().lines().firstOrNull()?.trim()?.toIntOrNull()?.takeIf { it >= 0 }

    fun file(home: Path): Path = home.resolve(FILE_NAME)

    /**
     * 服务侧调用 ✓：**尽力而为** ✓（写不进去只是"浮窗显示不知道" ✗，不该把服务带崩 ✗）。
     *
     * ⚠️ 用 `InstanceHome.file(...)` 同一个目录 ✓ —— 别自己拼路径 ✗（换 home 时会对不上 ✓）。
     */
    fun write(home: Path, n: Int) {
        runCatching {
            Files.createDirectories(home)
            Files.writeString(file(home), render(n))
        }
    }

    /** 浮窗侧调用 ✓：读不到 → null（**显示成"不知道"** ✓，不是 0 ✗）。 */
    fun read(home: Path): Int? =
        runCatching { parse(Files.readString(file(home))) }.getOrNull()
}
