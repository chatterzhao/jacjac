package dev.aircontrol.daemon.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * **"现在有哪几台设备连着" ＋ "过去谁来过"** —— 服务写、桌面窗口读 ✓（2026-10-03 加 ✓）。
 *
 * ## 为什么非走文件不可 ✗✓（这是本条最要紧的一条，**别绕过它** ✗）
 *
 * 用户要的那一页是「**连接设备**」✓（原「终端会话」✓），要列出**设备** ✓
 * （已连接的在上、已断开的在下 ✓，每台下面挂它的终端 ✓）。
 *
 * ⚠️ **而那个数据窗口【拿不到】** ✗✓ —— 原因不是权限、也不是没导出 ✓，是**进程边界** ✗：
 * ```
 *   sessionDevices / sessionCred   ⇒ 活在【服务进程的内存】里 ✓（Main.kt:506 / :524）
 *   桌面窗口                        ⇒ 是【另一个进程】✗✓（服务不许自己持有窗口 ✓，
 *                                      见 StatusFloater 那段 KDoc ✓）
 *   ⇒ 窗口【看不见】那两个 Map ✗✓ —— 它不在那个 JVM 里 ✓
 * ```
 * ⇒ **必须由服务把它落盘** ✓ —— 和 [ConnectCount] / `service.pid` / `admin.pid` **同一个路子** ✓
 *   （**不联网** ✓、**不开新口子** ✓、**坏了也只影响显示** ✓）。
 *
 * ## ⚠️ 只用【真的存在】的字段 ✗✓（不发明字段 ✗）
 *
 * 核对过数据来源 ✓（`文件:行号` ✓）：
 * ```
 *   设备 id    ✓ sessionDevices[WebSocketSession] = String   Main.kt:1263
 *   凭据类型    ✓ sessionCred[WebSocketSession] = CredKind    Main.kt:1256/1355/1372
 *   连上时刻    ✓ 我们自己记（服务知道"现在"✓）
 *   设备【名字】✗ 【没有】✗ —— sessionDevices 里装的就是个 id ✓，没名字 ✓
 * ```
 * ⇒ **所以不写 `name` 字段** ✗✓ —— 界面上显示 id 就好 ✓。
 *   ⚠️ 想显示名字，得先**从协议那头把名字带过来** ✗（那是另一条活 ✓，别在这儿编 ✗）。
 *
 * ## 文件长什么样 ✓
 *
 * 两个文件，都在实例目录 ✓（`<home>/` ✓）：
 * ```
 *   devices.tsv      现在连着的 ✓       每行：<deviceId> \t <cred> \t <sinceEpochSec>
 *   connections.tsv  来过又走了的 ✓     每行：<deviceId> \t <cred> \t <atEpochSec> \t <reason>
 * ```
 * ⚠️ **制表符分隔** ✗✓（设备 id 里**可能有空格** ✗，用空格分会解析错 ✓）。
 * ⚠️ **坏行一律跳过** ✓（**不拿半条记录去猜** ✗ —— 同 [ConnectCount.parse] 那条 ✓）。
 * ⚠️ **历史有上限** ✗✓（[HISTORY_MAX] ✓）：这是个给人看的列表 ✓，不是账本 ✓，
 *   无限涨下去只会让窗口越来越慢 ✓（本仓那条"别让显示拖垮主流程" ✓）。
 */
object ConnectedDevices {

    // ⚠️⚠️ **别叫 `devices.tsv`** ✗✓（2026-10-03 修 ✓✓ —— **这个名字撞车了** ✓✓）
    //
    // `DeviceTokens.defaultFile()` 用的就是 `InstanceHome.file("devices.tsv")` ✓
    // —— 那是【设备令牌表】✓。而我这个文件每次都 **TRUNCATE** 重写 ✓ ⇒
    // **每次落盘都把令牌表擦掉** ✗✓ ⇒ 已配对的设备**再也认不出来** ✓ ⇒
    // 真机表现：「认证失败（码不对）：deviceId=… 带令牌=true」✓✓
    // （而日志里那句 `带令牌=true` 正是"app 明明发了令牌"的证据 ✓ —— 是我把它擦没的 ✓）
    //
    // ⇒ 改叫 `connected.tsv` ✓（**这个坑是"真跑一次"抓到的** ✓，不是读代码读出来的 ✓✓）。
    const val LIVE_FILE: String = "connected.tsv"
    const val HISTORY_FILE: String = "connections.tsv"

    /** 历史最多留这么多条 ✓（新的在前 ✓，超了从尾部丢 ✓）。 */
    const val HISTORY_MAX: Int = 200

    /** 一条记录 ✓。 */
    data class Entry(
        val deviceId: String,
        val cred: String,
        val atEpochSec: Long,
        val reason: String = "",
    )

    fun liveFile(home: Path): Path = home.resolve(LIVE_FILE)
    fun historyFile(home: Path): Path = home.resolve(HISTORY_FILE)

    /**
     * 把「现在连着的」整体覆盖写一遍 ✓。
     *
     * ⚠️ **整体覆盖、不是追加** ✗✓ —— 这个文件回答的是"**此刻**有哪几台" ✓，
     *   追加的话旧设备会**永远赖在列表里** ✗（用户会以为它们还连着 ✓）。
     */
    fun writeLive(home: Path, entries: List<Entry>) {
        runCatching {
            Files.createDirectories(home)
            val text = entries.joinToString("") { render(it) }
            Files.writeString(
                liveFile(home), text,
                Charsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
            )
        }
    }

    /**
     * **服务刚起来时对一次账** ✓✓（2026-10-05 加 ✓，**用户实测报的** ✓✓）。
     *
     * ## 用户原话 ✓
     *
     * > 「client 客户端连接断开了，server 端**没有历史发现**，
     * >   浮窗和桌面的页面**都没有历史发现**」✓
     *
     * ## 根因（实测复现了 ✓）
     *
     * 断开是记在 `DaemonServer` 的 `finally` 里的 ✓ —— **而 `kill -9` / 崩溃 / 断电时
     * 那个 `finally` 根本不跑** ✗✓。实测（`kill -9` 掉服务后看文件 ✓）：
     * ```
     *   connected.tsv    → 那台设备【还写着连着】✗（它是假的 ✓）
     *   clients.count    → 还是 1 ✗ ⇒ 浮窗角标【永远显示 1】✗
     *   connections.tsv  → 空的 ✗ ⇒ 一条历史都没有 ✓
     * ```
     * ⇒ 用户看到的正是「**服务端没有历史发现**」✓（桌面的「连接设备」页还把那台
     *   早就没了的设备画成"已连接" ✗）。
     *
     * ## 为什么"起来时清零"是对的 ✗✓
     *
     * **一个刚起的进程，必然是 0 个客户端** ✓ —— 这不是猜测，是**定义** ✓。
     * 所以启动时清掉"现在连着"不是"丢数据" ✓，是**把一句假话改回真话** ✓。
     *
     * ⚠️⚠️ **但不能静默丢掉** ✗✓：那台设备确实来过 ✓，直接清掉等于把线索也扔了 ✓
     * （用户要的恰恰是"**有历史可看**"✓）⇒ **每一条残留都补一笔进历史** ✓，
     * 理由写「服务重启」✓ —— 用户一看就懂"上次不是正常退出的" ✓。
     *
     * ⚠️ **只在【服务真的起来了】这条路上调** ✓（见 `Main.kt` ✓）——
     * 测试里同进程起 `DaemonServer` **不走这条 CLI** ✓ ⇒ 不会把测试自己的状态清掉 ✓。
     *
     * @return 清掉了几条残留 ✓（给日志用 ✓ —— "上次没正常退出"这件事要留痕 ✓）
     */
    fun reconcileOnStartup(home: Path): Int {
        val stale = readLive(home)
        if (stale.isEmpty()) return 0
        val now = System.currentTimeMillis() / 1000
        stale.forEach { e ->
            // ⚠️ **理由要短、要人话** ✗✓ —— 这一行会原样显示在桌面窗口那一行上 ✓
            //   （见 `DeviceList.describe` ✓）。写"进程异常终止后未清理"那种话，
            //   用户读不出"上次是崩了"✓。
            appendHistory(home, e.copy(atEpochSec = now, reason = "服务重启"))
        }
        writeLive(home, emptyList())
        return stale.size
    }

    /** 追加一条"来过又走了"✓（断开时调 ✓）。 */
    fun appendHistory(home: Path, entry: Entry) {
        runCatching {
            Files.createDirectories(home)
            Files.writeString(
                historyFile(home), render(entry),
                Charsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE,
            )
            trimHistory(home)
        }
    }

    /** 读「现在连着的」✓；文件不在 / 坏行 ⇒ 跳过该行 ✓（**返回空表不是 null** ✗：这里空表就是真话 ✓）。 */
    fun readLive(home: Path): List<Entry> = readEntries(liveFile(home))

    /** 读历史 ✓ —— **新的在前** ✓（界面要"已断开的排下面"✓，倒过来正好 ✓）。 */
    fun readHistory(home: Path, limit: Int = 50): List<Entry> =
        readEntries(historyFile(home)).takeLast(limit).reversed()

    /** 超上限就从**头部**丢 ✓（保留最新的 ✓）。 */
    private fun trimHistory(home: Path) {
        runCatching {
            val f = historyFile(home)
            if (!Files.exists(f)) return
            val lines = Files.readAllLines(f, Charsets.UTF_8)
            if (lines.size <= HISTORY_MAX) return
            Files.writeString(
                f, lines.takeLast(HISTORY_MAX).joinToString("", postfix = ""),
                Charsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
            )
        }
    }

    /** 一行 ✓（**制表符分隔** ✓，末尾带换行 ✓）。 */
    fun render(e: Entry): String =
        listOf(e.deviceId, e.cred, e.atEpochSec.toString(), e.reason).joinToString("\t") + "\n"

    /**
     * 解一行 ✓。
     *
     * ⚠️ **字段数不对 / 时间不是数 ⇒ 一律 null** ✗✓（**宁可少显示一条，也不显示一条错的** ✓ ——
     * 界面上一条错行**看不出是错的** ✓，正是本仓最怕的那类 ✗）。
     */
    fun parse(line: String): Entry? {
        val t = line.trimEnd('\n', '\r')
        if (t.isBlank()) return null
        val parts = t.split('\t')
        if (parts.size < 3) return null
        val id = parts[0].trim()
        if (id.isEmpty()) return null
        val at = parts[2].trim().toLongOrNull() ?: return null
        return Entry(id, parts[1].trim(), at, parts.getOrElse(3) { "" }.trim())
    }

    private fun readEntries(f: Path): List<Entry> = runCatching {
        if (!Files.exists(f)) return emptyList()
        Files.readAllLines(f, Charsets.UTF_8).mapNotNull { parse(it) }
    }.getOrDefault(emptyList())
}
