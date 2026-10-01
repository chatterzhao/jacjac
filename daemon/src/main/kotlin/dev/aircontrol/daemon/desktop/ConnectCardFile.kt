package dev.aircontrol.daemon.desktop

import java.io.File
import java.nio.file.attribute.PosixFilePermission

/**
 * 把**连接卡**落成一个文件，好让"Server服务端窗口"读得到 ✓。
 *
 * ## 为什么需要它（这是Server服务端窗口带来的新问题 ✓）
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

    /**
     * 卡片里的一行地址 ✓✓（**主机与端口分开** ✓ —— 2026-09-25 按用户要求改 ✓）。
     *
     * 用户原话 ✓："另外是端口 ✓，既然Client客户端是**分开填**的 ✓ 那么Server服务端也要**分开显示** ✓，
     * 这样不熟悉电脑的用户才减少摩擦 ✓。"
     * 他对 ✓：手机那个表单就是"地址"和"端口"两个框 ✓，卡片却写成 `192.168.43.199:8080` ✗，
     * 用户得自己把冒号两边**拆开抄** ✓ —— 正是"摩擦" ✓。
     */
    data class CardRow(val label: String, val host: String, val port: Int, val note: String)

    /**
     * 卡片解析出来的全部东西 ✓。
     *
     * [uri] 是**手机扫一下就能连**的那条连接串 ✓✓（2026-09-25 加，用户提的 ✓：
     * "Server服务端**还没实现二维码**" ✓）—— Server服务端窗口拿它画二维码 ✓，画的就是命令行横幅里那张的同款 ✓。
     */
    data class Card(val pin: String?, val uri: String?, val rows: List<CardRow>)

    /** 卡片正文：**人能直接 `cat` 出来照抄** ✓（这也是它的兜底用途 ✓）。 */
    fun render(pin: String, addresses: List<CardRow>, expiresAtMs: Long?, uri: String? = null): String = buildString {
        // ⚠️ **版本写进卡片** ✓✓（2026-09-25 加，用户提的 ✓："Server服务端显示版本" ✓）：
        // 第一行就带上 ✓ —— 用户 `cat connect.txt` ✓、或者看Server服务端窗口的卡片区 ✓，
        // 一眼就知道**这台机器跑的是哪一版** ✓（排查"你装的是哪版"再也不用问 ✓）。
        appendLine("AirControl Server服务端连接卡（v${dev.aircontrol.daemon.protocol.DAEMON_VERSION}）")
        appendLine("连接码\t$pin")
        // ⚠️ **连接串也写进去** ✓✓（用户要求"Server服务端要实现二维码" ✓）——
        // 窗口照着它画二维码 ✓；`cat` 出来的人也能直接把它贴进手机 ✓（扫码之外的第二条路 ✓）。
        if (!uri.isNullOrBlank()) appendLine("连接串\t$uri")
        if (expiresAtMs != null) appendLine("有效期至\t${java.time.Instant.ofEpochMilli(expiresAtMs)}")
        // ⚠️ **四列：标签 / 主机 / 端口 / 说明** ✓✓（端口单独一列 ✓ —— 见 [CardRow] 的注释 ✓）
        addresses.forEach { appendLine("${it.label}\t${it.host}\t${it.port}\t${it.note}") }
    }

    fun write(file: File, pin: String, addresses: List<CardRow>, expiresAtMs: Long?, uri: String? = null) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(render(pin, addresses, expiresAtMs, uri))
            // 600：见类注释 ✓（Windows 上拿不到 POSIX 权限会抛 ✓ → 那一层用 runCatching 包住 ✓）
            runCatching {
                java.nio.file.Files.setPosixFilePermissions(
                    file.toPath(),
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                )
            }
        }.onFailure { println("[daemon] 连接卡没写成（不影响服务）：${it.message}") }
    }

    /**
     * **把卡片正文解析成一行行** ✓✓（纯函数 ✓ 单独测 ✓）。
     *
     * 为什么要有它 ✓：窗口要**一行一行地画** ✓（标签 + 主机 + 端口 + 复制按钮 ✓），
     * 而不是把整段文本塞进一个像输入框的东西里 ✗（用户原话："这样的 UI 不合适" ✓）。
     * 解析放在这儿而不是窗口里 ✓ —— 窗口里那部分**测不了** ✓。
     *
     * 认不出的行**跳过** ✓（不猜 ✓）；但"连接码"那一行要认出来 ✓（窗口顶部显示的是它 ✓）。
     */
    fun parse(text: String): Card {
        var pin: String? = null
        var uri: String? = null
        val rows = mutableListOf<CardRow>()
        text.lineSequence().forEach { line ->
            val cols = line.split('\t')
            when {
                cols.size >= 2 && cols[0].trim() == "连接码" -> pin = cols[1].trim()
                cols.size >= 2 && cols[0].trim() == "连接串" -> uri = cols[1].trim()
                // 四列 ✓ = 地址行 ✓；端口不是数字就当没有 ✓（宁可少显示一行，也不显示一行错的 ✗）
                cols.size >= 3 -> {
                    val port = cols[2].trim().toIntOrNull()
                    if (port != null) {
                        rows += CardRow(cols[0].trim(), cols[1].trim(), port, cols.getOrElse(3) { "" }.trim())
                    }
                }
            }
        }
        return Card(pin, uri, rows)
    }

    /** 读回来给窗口用 ✓；文件不在 / 读不动就返回 null ✓（窗口显示"还没有连接卡" ✓）。 */
    fun read(file: File): String? = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
}
