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
