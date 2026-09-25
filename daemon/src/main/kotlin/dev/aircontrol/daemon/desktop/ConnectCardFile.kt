package dev.aircontrol.daemon.desktop

import java.io.File
import java.nio.file.attribute.PosixFilePermission

/**
 * 把**连接卡**落成一个文件，好让"管理窗口"读得到 ✓。
 *
 * ## 为什么需要它（这是管理端带来的新问题 ✓）
 *
 * 以前窗口是**服务进程自己**弹的 ✓，连接码就在手里 ✓，直接画上去就行 ✓。
 * 现在按用户要的语义，窗口可能是一个**接管上去的独立进程** ✗ —— 它没有码 ✓。
 * 而"码"恰恰是用户开这个窗口的**唯一目的** ✓（原文：手机上要连它 ✓）。
 *
 * 所以由**服务**把卡片写下来 ✓（启动时一次 ✓ + **每次换码再写一次** ✓ ——
 * 码 3 分钟就换 ✓，写一次会立刻过期 ✗），窗口只管读 ✓。
 *
 * ## 权限
 *
 * 600 ✓（只有本人能读 ✓）：这文件里是**连接码** ✓ —— 虽然它是短命且一次性可换的 ✓，
 * 但"世界可读的连接码"没有任何理由存在 ✗。写失败不算致命 ✓（窗口那边会显示"读取中" ✓），
 * 但会记一行日志 ✓，不要静默 ✗。
 */
object ConnectCardFile {

    const val FILE_NAME: String = "connect.txt"

    /** 卡片正文：**人能直接 `cat` 出来照抄** ✓（这也是它的兜底用途 ✓）。 */
    fun render(pin: String, addresses: List<Triple<String, String, String>>, expiresAtMs: Long?): String = buildString {
        // ⚠️ **版本写进卡片** ✓✓（2026-09-25 加，用户提的 ✓："服务端显示版本" ✓）：
        // 第一行就带上 ✓ —— 用户 `cat connect.txt` ✓、或者看管理窗口的卡片区 ✓，
        // 一眼就知道**这台机器跑的是哪一版** ✓（排查"你装的是哪版"再也不用问 ✓）。
        appendLine("AirControl 执行端连接卡（v${dev.aircontrol.daemon.protocol.DAEMON_VERSION}）")
        appendLine("连接码\t$pin")
        if (expiresAtMs != null) appendLine("有效期至\t${java.time.Instant.ofEpochMilli(expiresAtMs)}")
        addresses.forEach { (label, host, note) -> appendLine("$label\t$host\t$note") }
    }

    fun write(file: File, pin: String, addresses: List<Triple<String, String, String>>, expiresAtMs: Long?) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(render(pin, addresses, expiresAtMs))
            // 600：见类注释 ✓（Windows 上拿不到 POSIX 权限会抛 ✓ → 那一层用 runCatching 包住 ✓）
            runCatching {
                java.nio.file.Files.setPosixFilePermissions(
                    file.toPath(),
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                )
            }
        }.onFailure { println("[daemon] 连接卡没写成（不影响服务）：${it.message}") }
    }

    /** 读回来给窗口用 ✓；文件不在 / 读不动就返回 null ✓（窗口显示"还没有连接卡" ✓）。 */
    fun read(file: File): String? = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
}
