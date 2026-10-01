package dev.aircontrol.daemon

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 认证失败限速 —— **永久码的安全完全依赖它**。
 *
 * ## 为什么必须有
 *
 * 永久码是 60 个字符里取的 6 位（≈466 亿种组合）。局域网里每秒能试几千次——
 * 不限速的话几小时就撞开，快的话几分钟。
 *
 * 临时码（4 位、3 分钟、一次即废）靠**轮换**自保，不靠限速；
 * 永久码没有轮换，**只能靠这里**。所以 [PermCode] 不能单独使用。
 *
 * ## 策略
 *
 * 按**来源**分别计数（默认按 IP）：
 *
 * | 连续失败 | 锁多久 |
 * |---|---|
 * | 5 次 | 30 秒 |
 * | 10 次 | 5 分钟 |
 * | 20 次 | 1 小时 |
 *
 * 指数退避，不设死锁——正常用户输错一次不会被关在门外，
 * 而脚本爆破的代价会迅速变得不可承受。
 *
 * 成功一次就**清零**：用户终于输对了，不该继续被之前的失败拖累。
 *
 * ## 一个诚实的边界
 *
 * 按 IP 计数，**攻击者换 IP 就能重置**。局域网里伪造源 IP 不容易但非不可能，
 * 而且 IPv6 地址空间让"换 IP"变得廉价。真正的防护是：
 * **别把永久码贴到公开的地方** + 用设备令牌（32 字节，不可枚举）。
 * 这个类把爆破成本从"几分钟"抬到"不划算"，不是"不可能"。
 */
class AuthThrottle(
    private val maxTracked: Int = 1_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private class Entry {
        val failures = AtomicInteger(0)
        @Volatile var lockedUntilMs: Long = 0
        @Volatile var lastSeenMs: Long = 0
    }

    private val entries = ConcurrentHashMap<String, Entry>()

    /** 这一来源现在可以试吗。[retryAfterMs] 大于 0 表示还在锁定期。 */
    fun allowed(source: String): Pair<Boolean, Long> {
        pruneIfNeeded()
        val e = entries[source] ?: return true to 0L
        val now = clock()
        val left = e.lockedUntilMs - now
        return if (left > 0) false to left else true to 0L
    }

    /**
     * 记一次失败，返回**还要锁多久**（0 = 没到锁的门槛）。
     *
     * 调用方应当把返回的毫秒数告诉Client客户端，让用户知道"等多久"——
     * 只说"失败"会让人以为是自己密码错了而反复试，把锁越试越长。
     */
    fun recordFailure(source: String): Long {
        val e = entries.computeIfAbsent(source) { Entry() }
        val n = e.failures.incrementAndGet()
        e.lastSeenMs = clock()
        val lockMs = lockFor(n)
        if (lockMs > 0) e.lockedUntilMs = clock() + lockMs
        return lockMs
    }

    /** 成功——清零。用户输对了就不该再背着之前的账。 */
    fun recordSuccess(source: String) {
        entries.remove(source)?.let { it.failures.set(0) }
    }

    /** 当前累计失败次数（用于日志和测试）。 */
    fun failures(source: String): Int = entries[source]?.failures?.get() ?: 0

    private fun lockFor(failures: Int): Long = when {
        failures >= 20 -> 60 * 60 * 1000L      // 1 小时
        failures >= 10 -> 5 * 60 * 1000L        // 5 分钟
        failures >= 5 -> 30 * 1000L             // 30 秒
        else -> 0L
    }

    /**
     * 表不会无限长——只记 IP 的话，一个扫全网段的脚本能把它撑爆。
     * 超过上限就清掉**已经解锁且最久没动**的那批。
     */
    private fun pruneIfNeeded() {
        if (entries.size <= maxTracked) return
        val now = clock()
        val unlocked = entries.entries
            .filter { it.value.lockedUntilMs <= now }
            .sortedBy { it.value.lastSeenMs }
        unlocked.take(unlocked.size / 2).forEach { entries.remove(it.key) }
    }

    /** 把毫秒说成人话——「等 30 秒」而不是「等 30000」。 */
    companion object {
        fun humanWait(ms: Long): String {
            val s = (ms + 999) / 1000
            return when {
                s < 60 -> "${s} 秒"
                s < 3600 -> "${s / 60} 分钟"
                else -> "${s / 3600} 小时"
            }
        }
    }
}
