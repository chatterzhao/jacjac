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
     * 设备令牌：首次用连接码配对成功后，服务端发回来的**长随机串**。
     *
     * 带着它重连就**不用再输连接码**——网络抖动导致的重连对用户完全无感。
     * 「手工断开」时会把它清掉（等于撤销授权），下次要新的连接码。
     *
     * 和 [pin] 是两种东西：pin 是 4 位短码（只用来首次配对），
     * 这个是 32 字节随机串（用来日常重连）。短码当长期凭证等于没设防。
     */
    val deviceToken: String = "",

    /**
     * 服务端证书的 SHA-256 指纹（连接串里的 `fp`）。空 = 这条是明文连接。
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
expect fun loadConnHistory(): List<ConnEntry>

/** 整体覆盖写入。写失败静默——缓存不该拖垮连接流程。 */
expect fun saveConnHistory(entries: List<ConnEntry>)

/** 当前时间戳（毫秒）。只为历史排序——KMP 的 commonMain 里没有 `System.currentTimeMillis`。 */
expect fun nowMs(): Long

/**
 * 本机这个 App 安装的**稳定标识**。
 *
 * 首次调用时随机生成一次并持久化，之后一直是同一个——服务端靠它把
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
 * 执行端在"有新设备想连"时会打一句审批提示，**操作员就是照那一行按 y 的**。
 * 而原来客户端报的名字是 `aircontrol-<执行端地址>` ——
 * 于是提示长这样（真机实测，连一台 Windows）：
 *
 *     设备「aircontrol-100.98.221.122:8080」想连接（来自 <这台 Mac 的主机名>）
 *
 * **两处都对不上"是哪台手机"**：那串地址是**执行端自己**的；"来自"那串是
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

/** 省流量模式在存储里的键。 */
const val FLAG_SCREEN_THRIFT: String = "screen-thrift"
