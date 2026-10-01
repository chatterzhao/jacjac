package dev.aircontrol.app.store

/**
 * 连接历史：记住连过哪台机器，省得每次重敲主机/端口/PIN。
 *
 * ## 安全性判断（这个问题值得写清楚）
 *
 * 缓存里有三类东西，敏感度完全不同：
 *
 * | 项 | 敏感度 | 结论 |
 * |---|---|---|
 * | 主机 / 端口 | 低（就是「哪台机器」） | 缓存，无争议 |
 * | **PIN** | **中高——它是当前唯一的长期凭证** | **有条件缓存**，见下 |
 *
 * **支持缓存的理由**：
 * 1. 存在**应用私有目录**（`MODE_PRIVATE`），其他应用读不到（Android 应用沙箱）；
 * 2. `AndroidManifest` 里 `allowBackup="false"`——**不会被云备份带走**；
 * 3. PIN 本来就是长期共享密钥（ADR-5），会话期间手机内存里也有它，
 *    持久化只是把「会话期间」变成「一直」，没有引入新的秘密。
 *
 * **必须一起接受的代价**：
 * - 它**与 [docs/security.md] ADR-9 相抵触**——那里写着「PIN 是配对凭证，不是会话凭证」，
 *   并规划了「设备密钥对 + 短期 Token + 可吊销」。把 PIN 持久化，等于把它用成了
 *   长期会话凭证，正是 ADR-9 要消除的东西；
 * - 手机在解锁状态下被人拿走、或设备被 root，PIN 就泄漏了，而**现在没有任何吊销机制**。
 *
 * **因此本实现带三条约束**：存私有目录、列表里 **PIN 打码**、随时可删单条或清空。
 * 并且记一笔账：**等 C 期（安全收口）上了设备密钥与短期 Token，
 * 这里该缓存的是「设备身份」，不再是 PIN 本身。**
 */
data class ConnEntry(
    val host: String,
    val port: Int,
    /** 列表里**永远打码显示**，只有真正用它连接时才读出来。 */
    val pin: String,
    val lastUsedMs: Long = 0L,
    /**
     * 设备令牌：首次用连接码配对成功后，Server服务端发回来的**长随机串**。
     *
     * 带着它重连就**不用再输连接码**——网络抖动导致的重连对用户完全无感。
     * 「手工断开」时会把它清掉（等于撤销授权），下次要新的连接码。
     *
     * 和 [pin] 是两种东西：pin 是 4 位短码（只用来首次配对），
     * 这个是 32 字节随机串（用来日常重连）。短码当长期凭证等于没设防。
     */
    val deviceToken: String = "",

    /**
     * Server服务端证书的 SHA-256 指纹（连接串里的 `fp`）。空 = 这条是明文连接。
     *
     * **存下来是必须的**：每次重连都要拿它固定证书 —— 只在配对那一次校验，
     * 之后不校验的话，中间人只要等你重连就赢了。
     */
    val fp: String = "",
) {
    /** 用于去重与比较的键：同一台机器只留最近一条。 */
    val key: String get() = "$host:$port"

    /** 界面上显示的地址。 */
    val label: String get() = "$host:$port"

    /** 打码后的 PIN——避免旁人瞄一眼就把凭证看走。 */
    val maskedPin: String get() = if (pin.isEmpty()) "" else "•".repeat(pin.length.coerceAtMost(8))
}

/** 最多留几条：再多也没人翻，而每多留一条就多一份凭证躺在磁盘上。 */
const val MAX_CONN_HISTORY = 8

/** 读取历史，按最近使用倒序。读不到返回空表，绝不抛。 */
/**
 * 解析历史记录（纯函数，能单测）。
 *
 * ## ⚠️ 为什么必须把**设备令牌**一起读回来（2026-09-23 真机抓到的 bug）
 *
 * 令牌**不存在历史那一行里**，它单独存在 `token:<host>:<port>`（[loadDeviceToken]）。
 * 而原来的解析只读那一行 → 每个从磁盘读回来的条目 `deviceToken` 都是**空串** ✗。
 * 后果不是"少显示一个字段"，而是**功能判反了**：
 *
 * ```
 * 升级/重启后 → 历史是空的令牌 → needsNewCode() 看到 pin 是 4 位一次性码
 *             → 判定"连接码已失效，请修改后连接" ✗
 * ```
 *
 * 而**令牌其实好好地存在别处** ✓ —— 真机实测：拿那个令牌直接连（不带任何连接码）
 * 能一路 Ready（`PairingSurvivesRestartTest` ✓）。也就是说：
 * **Server服务端那边根本不需要重新配对，是界面上把人劝去重新配对了** ✗。
 *
 * [tokenOf] 由平台侧提供（读 SharedPreferences）；纯函数拿它当参数，于是这段逻辑可测 ✓。
 */
/**
 * **编码**（与 [parseConnHistory] 成对 ✓）—— ⚠️ **必须在 commonMain** ✗✓。
 *
 * ## 为什么（2026-09-30 改 ✓，用户点出的架构问题 ✓）
 *
 * 这一段原来**两端各写一遍** ✗（`ConnHistory.android.kt` 与 `ConnHistory.ios.kt` 里
 * 逐字相同的 `joinToString` ✓，连 `FIELD_SEP`/`LINE_SEP` 都各定义一份 ✗）——
 * 而它**不含任何平台类型** ✗（纯字符串拼接 ✓）⇒ 按 Kuikly 的规矩
 *「**不含 UIKit / Android View 的代码不该待在原生侧**」✓ ⇒ 它就该在这儿 ✓✓。
 *
 * ⚠️ 两份实现的**真实风险不是"多写几行"** ✗，而是**改字段时只改一边** ✗✓：
 * 两端写出的格式一旦不一致 ✓，**同一份历史在换端/同步时就读不出来** ✓
 *（而 [parseConnHistory] 是"坏行跳过" ✓ ⇒ 表现是**静默丢历史** ✗，最难查 ✓）。
 * 有往返测试钉住 ✓（`ConnHistoryRoundTripTest` ✓）。
 *
 * ⚠️ **字段顺序与分隔符是磁盘格式** ✗✓ —— 改了就读不出老数据 ✓
 *（第 5 列 `fp` 是后加的 ✓，靠 [parseConnHistory] 里的 `getOrNull(4)` 兼容老文件 ✓）。
 */
internal fun encodeConnHistory(entries: List<ConnEntry>): String =
    entries.take(MAX_CONN_HISTORY)
        .joinToString(CONN_LINE_SEP.toString()) {
            listOf(it.host, it.port.toString(), it.pin, it.lastUsedMs.toString(), it.fp)
                .joinToString(CONN_FIELD_SEP.toString())
        }

/** 字段分隔符（**磁盘格式** ✓，两端共用一份 ✗✓）。 */
private const val CONN_FIELD_SEP = '\t'

/** 条目分隔符（同上 ✓）。 */
private const val CONN_LINE_SEP = '\n'

/**
 * 历史在平台存储里的**键名** ✓ —— 两端共用一份 ✗✓。
 *
 * ⚠️ **必须一样** ✗：Android 落 `SharedPreferences` ✓、iOS 落 `NSUserDefaults` ✓，
 * 但键名不同就等于**换端后历史全丢** ✓（第 5 列那种"静默丢数据"最难查 ✓）。
 */
internal const val CONN_HISTORY_KEY = "history"

internal fun parseConnHistory(raw: String, tokenOf: (String, Int) -> String): List<ConnEntry> =
    raw.lineSequence()
        .mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val parts = line.split('\t')
            // 坏行跳过，绝不让一条脏数据毁掉整份历史
            if (parts.size < 3) return@mapNotNull null
            val port = parts[1].toIntOrNull() ?: return@mapNotNull null
            ConnEntry(
                host = parts[0],
                port = port,
                pin = parts[2],
                lastUsedMs = parts.getOrNull(3)?.toLongOrNull() ?: 0L,
                // ⚠️ 第 5 列是后加的：老历史文件只有 4 列，读成空串即可
                //（空串 = 明文连接）。不这么写的话，老用户的历史会整条读不出来。
                fp = parts.getOrNull(4) ?: "",
                // ⚠️ **令牌要单独取回来** —— 见本函数 KDoc：漏了它就会把
                // "已配对、可以直接连" 说成 "连接码已失效，请重新配对" ✗
                deviceToken = tokenOf(parts[0], port),
            )
        }
        .sortedByDescending { it.lastUsedMs }
        .take(MAX_CONN_HISTORY)
        .toList()

expect fun loadConnHistory(): List<ConnEntry>

/** 整体覆盖写入。写失败静默——缓存不该拖垮连接流程。 */
expect fun saveConnHistory(entries: List<ConnEntry>)

/** 当前时间戳（毫秒）。只为历史排序——KMP 的 commonMain 里没有 `System.currentTimeMillis`。 */
expect fun nowMs(): Long

/**
 * 本机这个 App 安装的**稳定标识**。
 *
 * 首次调用时随机生成一次并持久化，之后一直是同一个——Server服务端靠它把
 * 「设备令牌」绑到具体一台手机上。
 *
 * 为什么不用 Android ID / IMEI 之类：那些是**平台标识**，会跨 App 泄露用户信息，
 * 而且新版系统也拿不到了。我们自己生成一个随机串，只用于本 App 的配对，
 * 与设备本身的可识别信息无关。
 */
/**
 * 这台**手机**自己叫什么（给人看的）。
 *
 * ## 为什么要有它
 *
 * Server服务端在"有新设备想连"时会打一句审批提示，**操作员就是照那一行按 y 的**。
 * 而原来Client客户端报的名字是 `aircontrol-<Server服务端地址>` ——
 * 于是提示长这样（真机实测，连一台 Windows）：
 *
 *     设备「aircontrol-100.98.221.122:8080」想连接（来自 <这台 Mac 的主机名>）
 *
 * **两处都对不上"是哪台手机"**：那串地址是**Server服务端自己**的；"来自"那串是
 * **中间那台机器**的（手机流量经它 NAT 出去）。两台手机从同一个网络连过来，
 * 在提示里就**长得一模一样** —— 而这个决定本来该基于信息。
 *
 * 名字要**人看得懂**：手机型号（如 `Pixel 7`）比地址有用得多。
 */
expect fun deviceDisplayName(): String

expect fun loadOrCreateDeviceId(): String

/**
 * 设备令牌的读写（按 `host:port` 存）。
 *
 * 单独放一对函数而不是塞进 `ConnEntry` 的序列化里：令牌是**凭证**，
 * 跟"我连过哪些机器"这种展示用数据不是一类东西，
 * 将来要给令牌加密存储时也好换。
 */
expect fun loadDeviceToken(key: String): String
expect fun saveDeviceToken(key: String, token: String)


/**
 * 记一条连接历史（最近使用置顶、同机器去重、超量截断）。
 * 纯函数，方便单测——真正的落盘在 [saveConnHistory]。
 */
fun withConnection(entries: List<ConnEntry>, entry: ConnEntry, nowMs: Long): List<ConnEntry> {
    val fresh = entry.copy(lastUsedMs = nowMs)
    return (listOf(fresh) + entries.filter { it.key != entry.key }).take(MAX_CONN_HISTORY)
}

/** 删掉一条。 */
fun withoutConnection(entries: List<ConnEntry>, key: String): List<ConnEntry> =
    entries.filter { it.key != key }

/**
 * 一个持久化的**布尔开关**（与连接历史同一个存储）。
 *
 * 为什么单独给一对函数而不是复用 `loadDeviceToken`：那对函数的名字说的是"令牌"，
 * 拿它存界面开关会让下一个读代码的人先愣一下。名字对不上，就是债。
 */
expect fun loadFlag(key: String, default: Boolean = false): Boolean

expect fun saveFlag(key: String, value: Boolean)

/**
 * **存一个字符串偏好** ✓✓（2026-10-01 加 ✓ —— 画质三档要用 ✓）。
 *
 * ⚠️ **为什么不在布尔上打补丁** ✗✓：三档是**三个值** ✓ ——
 * 用两个布尔拼（"省流吗" ＋ "流畅吗" ✓）会**允许"两个都是 true"这种非法状态** ✗，
 * 而**非法状态迟早会出现** ✓（改代码的人不会记得那条隐含约束 ✓）。
 * ⇒ **一个键存一个值** ✓，**非法状态根本表示不出来** ✓。
 *
 * ⚠️ **认不出的值由调用方兜底** ✗✓（这里只管存取 ✓）——
 * 见 [dev.aircontrol.app.view.ScreenQualityLevel.fromWire] 的"保守方向" ✓。
 *
 * @param default 没设过时回什么 ✓（**字符串没有"分不清"的问题** ✓：
 *   `NSUserDefaults.stringForKey` 与 `SharedPreferences.getString` 对不存在的键都回 null ✓）。
 */
expect fun loadString(key: String, default: String): String

/** 见 [loadString] ✓。 */
expect fun saveString(key: String, value: String)

/** 省流量模式在存储里的键。 */
const val FLAG_SCREEN_THRIFT: String = "screen-thrift"

/**
 * ⭐ **屏幕画质三档** ✓✓（2026-10-01 加 ✓ —— 用户提的 ✓，见 `ScreenQualityLevel`）。
 *
 * ⚠️ **[FLAG_SCREEN_THRIFT] 是它的前身** ✗✓（老版本只有一个布尔 ✓）——
 * 迁移规矩见 `ScreenQualityLevel.fromLegacyThrift` ✓：
 * **"省过流"的老用户继续省流** ✓，**没省过的回原画** ✓
 *（**不是"都变省流"** ✗ —— 那会让另一批用户的画面莫名其妙变糊 ✓）。
 */
const val FLAG_SCREEN_QUALITY: String = "screen-quality"

/** ⭐ 屏幕视图的**输入模式**：true = 光标模式（手指当触控板 ✓），false = 触摸模式（点哪点哪 ✓）。见 docs/input-ux.md ✓ */
const val FLAG_SCREEN_CURSOR: String = "screen_cursor_mode"

/**
 * ⭐ **画面放大到铺满**（而不是缩到装得下）✓✓（2026-09-30 加 ✓ —— 治"点不动" ✓）。
 *
 * 持久化 ✓：和 [FLAG_SCREEN_CURSOR] / [FLAG_SCREEN_THRIFT] 同一条规矩 ✓ ——
 * **竖屏手机看横屏远端是常态** ✓，用户不该每次开 App 重按一遍 ✓。
 */
const val FLAG_SCREEN_FILL: String = "screen_fill"

/**
 * ⭐ **原始尺寸（1:1）那一档** ✓（2026-09-30 加 ✓ —— 适配的第三档 ✓）。
 *
 * 和 [FLAG_SCREEN_FILL] 一样持久化 ✓（**"我要看清楚字"是个长期偏好** ✓）；
 * ⚠️ 但**滚动位置【不】持久化** ✗✓（那是临时位置 ✓，见 `screenOffX` 的注释 ✓）。
 */
const val FLAG_SCREEN_ORIGINAL: String = "screen_original"

/**
 * 这条历史**还需不需要一个新的连接码**。
 *
 * 三条判据（令牌最强、排最前）：
 * 1. **有令牌 → 不需要。** 令牌是长期凭证，带着它重连根本不用连接码 ✓；
 * 2. **存的是永久码（6 位混合）→ 不需要**（除非主动删除，否则一直有效）；
 * 3. **存的是 4 位纯数字 → 需要** —— 那是一次性码：3 分钟有效、**连接一次即废**
 *    （历史里留着它只是"当时用过什么"的记录）。
 *
 * ⚠️ 按**长度**区分不是猜的：一次性码固定 4 位纯数字（`%04d`），永久码固定 6 位混合字符
 *（见 `PinCode` / `PermCode` 的常量）。
 *
 * ⚠️ 判据 1 曾经**永远不成立**：磁盘读回来的条目压根没带令牌（见 [parseConnHistory] 的
 * KDoc）→ 界面对**已配对**的设备说"连接码已失效，请修改后连接" ✗。修好之后这条判据
 * 才真的有用 —— 所以它必须有测试（`ConnHistoryTest`）。
 */
/**
 * 把**磁盘上刚拿到的令牌**补进一份内存里的历史 ✓（2026-09-30 加 ✓）。
 *
 * ## 它治的是什么病 ✗✓
 *
 * 历史只在启动时读一次 ✓ —— 而**首次配对**发生在那之后 ✓：
 * 读的时候还没有令牌 ✗ ⇒ 内存里那条 `deviceToken` 是空串 ✓
 * ⇒ [needsNewCode] 一直是 true ✗ ⇒ 列表那行**永远**写「连接码已失效，请修改后连接」✓、
 * 按钮**永远**是「填新码」✓ —— **而配对其实成功了** ✓、令牌也落盘了 ✓。
 * 表现就是"明明连上了，界面却说码失效"✗，**下次启动才自愈** ✗✓。
 *
 * ## 规矩（**两条，都是"只补不删"** ✓）
 *
 * - **只做「空 → 有」** ✓：撤销令牌走的是别的路 ✓（手工断开 / `disconnectDevice` ✓），
 *   要是这里也跟着清，会把"刚断开"和"还没配对"混成一件事 ✗；
 * - **不碰已有的令牌** ✓：内存里那个可能比磁盘上的**新** ✓（刚配对完、还没落盘完 ✓），
 *   拿旧的盖新的就白丢了 ✓。
 *
 * ⚠️ 它是**纯函数** ✓（进表出表 ✓）—— 所以能单测 ✓（见 `ConnHistoryTest` ✓）。
 * 一开始这段是写在页面里的私有方法 ✗，**测不到** ✓ —— 挪下来才符合本仓那条
 * "行为改动必须有测试" ✓。
 *
 * @param entries 内存里那份历史 ✓
 * @param freshTokens 磁盘上那份（`key -> ConnEntry` ✓，通常来自 [parseConnHistory] ✓）
 */
internal fun mergeDeviceTokens(
    entries: List<ConnEntry>,
    freshTokens: Map<String, ConnEntry>,
): List<ConnEntry> = entries.map { cur ->
    if (cur.deviceToken.isNotBlank()) return@map cur          // 已有的不动 ✓
    val token = freshTokens[cur.key]?.deviceToken.orEmpty()
    if (token.isBlank()) cur else cur.copy(deviceToken = token)
}

internal fun needsNewCode(entry: ConnEntry): Boolean {
    if (entry.deviceToken.isNotBlank()) return false   // 有令牌：不需要码
    return entry.pin.length != 6                      // 6 位 = 永久码；4 位 = 一次性（已消费）
}
